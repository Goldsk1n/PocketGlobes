package com.goldskinmc.pocketglobes.common.portal;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.sync.RoomSnapshot;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.jspecify.annotations.Nullable;

/**
 * Every portal pair, saved with the world: where each end is set down (nowhere while it is an item), who made the pair, and
 * the frozen view of each end: the place round its partner as last seen live, so a globe nobody stood near since a restart
 * still shows it.
 */
public final class PortalData extends SavedData {
	private record Pair(int pair, Optional<GlobalPos> a, Optional<GlobalPos> b, Optional<UUID> owner, List<Integer> stamps) {
		static final Codec<Pair> CODEC = RecordCodecBuilder.create(i -> i.group(
				Codec.INT.fieldOf("pair").forGetter(Pair::pair),
				GlobalPos.CODEC.optionalFieldOf("a").forGetter(Pair::a),
				GlobalPos.CODEC.optionalFieldOf("b").forGetter(Pair::b),
				UUIDUtil.CODEC.optionalFieldOf("owner").forGetter(Pair::owner),
				Codec.INT.listOf().optionalFieldOf("stamps", List.of()).forGetter(Pair::stamps)).apply(i, Pair::new));
	}

	private record Frozen(int view, CompoundTag snapshot) {
		static final Codec<Frozen> CODEC = RecordCodecBuilder.create(i -> i.group(
				Codec.INT.fieldOf("view").forGetter(Frozen::view),
				CompoundTag.CODEC.fieldOf("snapshot").forGetter(Frozen::snapshot)).apply(i, Frozen::new));
	}

	public static final Codec<PortalData> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.INT.fieldOf("next_pair").forGetter(d -> d.nextPair),
			Pair.CODEC.listOf().fieldOf("pairs").forGetter(d -> d.pairs.entrySet().stream().map(e -> new Pair(e.getKey(),
					Optional.ofNullable(e.getValue()[0]), Optional.ofNullable(e.getValue()[1]), Optional.ofNullable(d.owners.get(e.getKey())),
					stampList(d.stamps.get(e.getKey())))).toList()),
			Frozen.CODEC.listOf().optionalFieldOf("frozen", List.of()).forGetter(d -> d.frozen.entrySet().stream()
					.map(e -> new Frozen(e.getKey(), e.getValue())).toList()),
			Codec.INT.listOf().optionalFieldOf("unlinked", List.of()).forGetter(d -> List.copyOf(d.unlinked))
	).apply(i, PortalData::new));

	public static final SavedDataType<PortalData> TYPE = new SavedDataType<>(PocketGlobes.id("portals"), PortalData::new, CODEC,
			DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

	private int nextPair;
	private final Map<Integer, GlobalPos[]> pairs = new HashMap<>();
	private final Map<Integer, UUID> owners = new HashMap<>();
	private final Map<Integer, CompoundTag> frozen = new HashMap<>();
	/**
	 * Each end's stamp: counted up whenever the end is set down, the block keeping the stamp it was set down with. Only the
	 * end with the latest stamp is the pair's (Dec 15, newest copy wins): a creative copy set down later takes over, and the
	 * older block shows empty glass and leads nowhere until it is set down again.
	 */
	private final Map<Integer, int[]> stamps = new HashMap<>();
	/** Pairs unlinked from a globe's screen: their ends still about turn into plain globes when next seen. */
	private final java.util.Set<Integer> unlinked = new java.util.HashSet<>();

	public PortalData() {
		nextPair = 1;
	}

	private PortalData(int nextPair, List<Pair> pairs, List<Frozen> frozen, List<Integer> unlinked) {
		this.nextPair = nextPair;
		for (Pair p : pairs) {
			this.pairs.put(p.pair, new GlobalPos[] {p.a.orElse(null), p.b.orElse(null)});
			p.owner.ifPresent(o -> owners.put(p.pair, o));
			if (p.stamps.size() == 2) {
				stamps.put(p.pair, new int[] {p.stamps.get(0), p.stamps.get(1)});
			}
		}
		frozen.forEach(f -> this.frozen.put(f.view, f.snapshot));
		this.unlinked.addAll(unlinked);
	}

	private static List<Integer> stampList(int @Nullable [] s) {
		return s == null ? List.of() : List.of(s[0], s[1]);
	}

	/** An end set down at {@code pos}: it becomes the pair's, and its new stamp is given for the block to keep. */
	public int place(PortalLink link, GlobalPos pos) {
		if (link.side() < 0 || link.side() > 1 || !pairs.containsKey(link.pair())) {
			return 0;
		}
		int[] s = stamps.computeIfAbsent(link.pair(), p -> new int[2]);
		s[link.side()]++;
		setEnd(link, pos);
		setDirty();
		return s[link.side()];
	}

	/** Whether a set-down end with this stamp is the pair's (the newest set down); ends from before stamps count while none is newer. */
	public boolean current(PortalLink link, int stamp) {
		int[] s = stamps.get(link.pair());
		return s == null || link.side() < 0 || link.side() > 1 || s[link.side()] == stamp;
	}

	/** Forgets a pair: its ends turn into plain globes where they are found ({@link Unlinking}). */
	public void unlink(int pair) {
		pairs.remove(pair);
		owners.remove(pair);
		stamps.remove(pair);
		frozen.remove(PortalLink.viewOf(pair, 0));
		frozen.remove(PortalLink.viewOf(pair, 1));
		unlinked.add(pair);
		setDirty();
	}

	public boolean isUnlinked(int pair) {
		return unlinked.contains(pair);
	}

	/** How many linked pairs a player made. */
	public int pairsOf(UUID player) {
		return (int) owners.entrySet().stream().filter(e -> e.getValue().equals(player) && pairs.containsKey(e.getKey())).count();
	}

	public static PortalData get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	/** A new pair, neither end set down yet. */
	public int create(@Nullable UUID owner) {
		int pair = nextPair++;
		pairs.put(pair, new GlobalPos[2]);
		if (owner != null) {
			owners.put(pair, owner);
		}
		setDirty();
		return pair;
	}

	public boolean exists(int pair) {
		return pairs.containsKey(pair);
	}

	/** Where an end is set down, if it is. */
	public Optional<GlobalPos> end(PortalLink link) {
		GlobalPos[] ends = pairs.get(link.pair());
		return ends == null || link.side() < 0 || link.side() > 1 ? Optional.empty() : Optional.ofNullable(ends[link.side()]);
	}

	/** The end set down here (a portal globe loaded or placed at {@code pos}). */
	public void setEnd(PortalLink link, GlobalPos pos) {
		GlobalPos[] ends = pairs.computeIfAbsent(link.pair(), p -> new GlobalPos[2]);
		if (link.side() < 0 || link.side() > 1 || pos.equals(ends[link.side()])) {
			return;
		}
		ends[link.side()] = GlobalPos.of(pos.dimension(), pos.pos().immutable());
		nextPair = Math.max(nextPair, link.pair() + 1);
		setDirty();
	}

	/** The end taken up from {@code pos} (broken, or picked up): only if it was recorded there, so a copy elsewhere stays. */
	public void clearEnd(PortalLink link, GlobalPos pos) {
		GlobalPos[] ends = pairs.get(link.pair());
		if (ends != null && link.side() >= 0 && link.side() <= 1 && pos.equals(ends[link.side()])) {
			ends[link.side()] = null;
			setDirty();
		}
	}

	public Optional<UUID> owner(int pair) {
		return Optional.ofNullable(owners.get(pair));
	}

	public int pairCount() {
		return pairs.size();
	}

	/** The view an end showed when last live, or null. */
	public @Nullable RoomSnapshot frozen(int view) {
		CompoundTag tag = frozen.get(view);
		return tag == null ? null : read(view, tag);
	}

	public void setFrozen(int view, RoomSnapshot snapshot) {
		frozen.put(view, write(snapshot));
		setDirty();
	}

	/** A snapshot as NBT: block states by name, so it reads back whatever the registries' ids are next time. */
	private static CompoundTag write(RoomSnapshot s) {
		CompoundTag tag = new CompoundTag();
		tag.putInt("size", s.size());
		ListTag palette = new ListTag();
		for (BlockState state : s.palette()) {
			palette.add(BlockState.CODEC.encodeStart(NbtOps.INSTANCE, state).result().orElseGet(CompoundTag::new));
		}
		tag.put("palette", palette);
		tag.putIntArray("cells", s.cells());
		tag.putByteArray("light", s.light());
		tag.putIntArray("data_cells", s.dataCells());
		ListTag data = new ListTag();
		data.addAll(s.data());
		tag.put("data", data);
		return tag;
	}

	private static @Nullable RoomSnapshot read(int view, CompoundTag tag) {
		int size = tag.getIntOr("size", 0);
		int[] cells = tag.getIntArray("cells").orElse(new int[0]);
		byte[] light = tag.getByteArray("light").orElse(new byte[0]);
		if (size <= 0 || cells.length != size * size * size || light.length != cells.length) {
			return null;
		}
		List<BlockState> palette = new ArrayList<>();
		for (Tag t : tag.getListOrEmpty("palette")) {
			palette.add(BlockState.CODEC.parse(NbtOps.INSTANCE, t).result().orElse(Blocks.AIR.defaultBlockState()));
		}
		for (int c : cells) {
			if (c < 0 || c >= palette.size()) {
				return null;
			}
		}
		int[] dataCells = tag.getIntArray("data_cells").orElse(new int[0]);
		List<CompoundTag> data = new ArrayList<>();
		for (Tag t : tag.getListOrEmpty("data")) {
			if (t instanceof CompoundTag c) {
				data.add(c);
			}
		}
		if (dataCells.length != data.size()) {
			dataCells = new int[0];
			data.clear();
		}
		return new RoomSnapshot(view, size, 1, palette, cells, light, new int[0], new int[0], dataCells, data);
	}
}
