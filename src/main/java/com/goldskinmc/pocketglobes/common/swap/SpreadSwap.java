package com.goldskinmc.pocketglobes.common.swap;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.RoomShape;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Util;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * A swap of a room with Globe Extensions, spread over ticks (owner, Dec 14): a 64-section swap took up to 250 ms in one tick.
 *
 * <p>First tick: both boxes are frozen ({@link Freeze}) and both sides copied, and the journal (both sides, where they go) is
 * handed to a background thread to write. Nothing is removed until the journal is on disk: each later tick checks it, and
 * only then empties and places sections, both sides of each at once, as many as fit in {@link #budgetNs}. When the last is
 * placed the globes carried across are moved, the journal deleted and both boxes thawed. A server that dies at any point
 * finishes the swap when it starts again from the journal, emptying both boxes whole and placing both sides whole
 * ({@link Swap#resume}), so half-placed sections come out the same; with no journal on disk yet, nothing had changed.
 */
final class SpreadSwap {
	/** Work per tick on emptying and placing, in ms (a 64-section swap: about 11 ticks); read each tick, so tests can set it. */
	private static long budgetNs() {
		return Long.getLong("pocketglobes.swapBudgetMs", 15) * 1_000_000L;
	}
	private static final List<SpreadSwap> JOBS = new ArrayList<>();

	final Swap.Plan plan;
	/** The journal once on disk (with both sides' templates for the end); null before. */
	private Swap.@Nullable Journal journal;
	private final CompletableFuture<Swap.Journal> writing;
	private final Object worldFreeze, roomFreeze;
	/** Per section: the template tags of its part of each side, and the entities copied from it (removed when it is placed). */
	private final Map<Integer, CompoundTag> worldParts = new HashMap<>(), roomParts = new HashMap<>();
	private final Map<Integer, Set<UUID>> worldTaken = new HashMap<>(), roomTaken = new HashMap<>();
	private final List<Integer> left = new ArrayList<>();
	private final int total;
	private final long started = System.nanoTime(), copyNanos;
	private long longestTick, writtenAt;
	private int ticks;
	private boolean halfLogged;

	private SpreadSwap(MinecraftServer server, Swap.Plan plan) {
		this.plan = plan;
		ServerLevel level = server.getLevel(plan.dimension());
		ServerLevel pocket = Rooms.pocket(server);
		BlockPos origin = plan.roomOrigin();
		Vec3i rs = plan.roomSize();
		worldFreeze = Freeze.add(level, plan.min(), plan.max());
		roomFreeze = Freeze.add(pocket, origin, origin.offset(rs.getX() - 1, rs.getY() - 1, rs.getZ() - 1));
		StructureTemplate world = new StructureTemplate();
		world.fillFromWorld(level, plan.min(), new BlockPos(plan.worldSize().getX(), plan.worldSize().getY(), plan.worldSize().getZ()), true,
				List.of(Blocks.AIR));
		StructureTemplate room = new StructureTemplate();
		room.fillFromWorld(pocket, origin, new BlockPos(rs.getX(), rs.getY(), rs.getZ()), true, List.of(Blocks.AIR));
		// one tag per side, cut and split without copies: turning 62-wide boxes to tags and back, and a full copy per section,
		// cost a 64-section swap's first tick about 100 ms (Dec 14)
		CompoundTag worldTag = world.save(new CompoundTag()), roomTag = room.save(new CompoundTag());
		Swap.mask(worldTag, plan::swapped);
		Swap.mask(roomTag, plan::roomSwapped);
		split(worldTag, this::worldSection, worldParts);
		split(roomTag, this::roomSection, roomParts);
		taken(level, plan.min(), plan.worldSize(), rel -> plan.swapped(rel) ? worldSection(rel) : null, worldTaken);
		taken(pocket, origin, rs, rel -> plan.roomSwapped(rel) ? roomSection(rel) : null, roomTaken);
		for (int s : plan.shape().sections()) {
			left.add(s);
		}
		total = left.size();
		copyNanos = System.nanoTime() - started;
		writing = CompletableFuture.supplyAsync(() -> {   // the tags are only read from here on, on either thread
			try {
				return Swap.Journal.written(server, plan, worldTag, roomTag);
			} catch (IOException e) {
				throw new CompletionException(e);
			}
		}, Util.ioPool());
	}

	/** Starts a spread swap after {@link Swap#check}: both boxes frozen and copied, the journal on its way to disk. */
	static boolean start(MinecraftServer server, Swap.Plan plan) {
		SpreadSwap job = new SpreadSwap(server, plan);
		JOBS.add(job);
		PocketGlobes.LOG.info("swap of room {} ({} sections, box {}) with {} {} facing {} started: copied in {} ms, the journal writing",
				plan.room(), job.total, plan.worldSize().toShortString(), plan.dimension().identifier(), plan.min().toShortString(),
				plan.facing().getName(), ms(job.copyNanos));
		halt("copy");
		return true;
	}

	static boolean running() {
		return !JOBS.isEmpty();
	}

	/** Whether a running spread swap has this room or a box overlapping the plan's. */
	static boolean busy(Swap.Plan other) {
		for (SpreadSwap j : JOBS) {
			Swap.Plan p = j.plan;
			if (p.room() == other.room() || p.dimension() == other.dimension() && p.box().intersects(other.box())) {
				return true;
			}
		}
		return false;
	}

	static boolean roomBusy(int room) {
		for (SpreadSwap j : JOBS) {
			if (j.plan.room() == room) {
				return true;
			}
		}
		return false;
	}

	/** Server tick: every running swap goes on as far as its journal and the tick's budget allow. */
	static void tickAll(MinecraftServer server) {
		for (Iterator<SpreadSwap> it = JOBS.iterator(); it.hasNext(); ) {
			if (it.next().tick(server, false)) {
				it.remove();
			}
		}
	}

	/** The server is stopping: every running swap is finished now (waiting for its journal), so the world saves whole. */
	static void finishAll(MinecraftServer server) {
		for (SpreadSwap j : List.copyOf(JOBS)) {
			j.tick(server, true);
		}
		JOBS.clear();
		Freeze.clear();
	}

	static void serverStopped() {
		JOBS.clear();
		Freeze.clear();
	}

	/** One tick's work; true once this swap is over (done, or given up with nothing changed). */
	private boolean tick(MinecraftServer server, boolean all) {
		ServerLevel level = server.getLevel(plan.dimension());
		if (level == null) {
			return false;
		}
		if (!writing.isDone() && !all) {
			return false;   // nothing is removed before the journal is on disk
		}
		try {
			journal = writing.join();
		} catch (CompletionException e) {
			PocketGlobes.LOG.error("swap of room {} not done: its journal could not be written; nothing was changed", plan.room(), e.getCause());
			thaw();
			return true;
		}
		if (writtenAt == 0) {
			writtenAt = System.nanoTime();
		}
		long t0 = System.nanoTime(), budget = budgetNs();
		ServerLevel pocket = Rooms.pocket(server);
		try {
			do {   // at least one section a tick
				section(server, level, pocket, left.remove(0));
			} while (!left.isEmpty() && (all || System.nanoTime() - t0 < budget));
		} catch (RuntimeException e) {
			PocketGlobes.LOG.error("swap of room {} failed while placing; putting both sides back", plan.room(), e);
			Freeze.writing = true;
			try {
				Swap.putBack(server, journal, level);
				Swap.deleteJournal(Swap.Journal.file(server, plan.room()));
			} catch (RuntimeException again) {
				PocketGlobes.LOG.error("putting back room {} failed too; journal kept for the next start", plan.room(), again);
			} finally {
				Freeze.writing = false;
			}
			thaw();
			return true;
		}
		ticks++;
		longestTick = Math.max(longestTick, System.nanoTime() - t0);
		if (ticks == 1) {
			halt("first");
		}
		if (!halfLogged && left.size() <= total / 2) {
			halfLogged = true;
			halt("middle");
		}
		if (!left.isEmpty()) {
			return false;
		}
		halt("last");
		Freeze.writing = true;
		try {
			Swap.moveWorldHolders(server, journal);
			Swap.moveRoomHolders(server, journal);
		} finally {
			Freeze.writing = false;
		}
		Swap.deleteJournal(Swap.Journal.file(server, plan.room()));
		thaw();
		Vec3 centre = plan.box().getCenter();
		level.sendParticles(ParticleTypes.END_ROD, centre.x, centre.y, centre.z, plan.size() * 4, plan.size() * 0.3, plan.size() * 0.3, plan.size() * 0.3, 0.02);
		level.playSound(null, centre.x, centre.y, centre.z, SoundEvents.AMETHYST_CLUSTER_PLACE, SoundSource.BLOCKS, 2.0F, 0.7F);
		Swap.lastNanos = System.nanoTime() - started;
		Swap.lastTicks = ticks;
		Swap.lastLongestTickNanos = Math.max(longestTick, copyNanos);
		PocketGlobes.LOG.info("swapped room {} ({} sections) with {} {} facing {}: copy {} ms on the first tick, journal on disk after {} ms, "
				+ "then {} ticks of at most {} ms; {} ms in all", plan.room(), total, plan.dimension().identifier(), plan.min().toShortString(),
				plan.facing().getName(), ms(copyNanos), ms(writtenAt - started), ticks, ms(longestTick), ms(Swap.lastNanos));
		return true;
	}

	private void thaw() {
		Freeze.remove(worldFreeze);
		Freeze.remove(roomFreeze);
	}

	/** Both sides of one section: its blocks and copied entities emptied on each side, then the other side's part placed. */
	private void section(MinecraftServer server, ServerLevel level, ServerLevel pocket, int s) {
		BlockPos origin = plan.roomOrigin();
		Freeze.writing = true;
		try {
			for (Set<UUID> ids : List.of(worldTaken.getOrDefault(s, Set.of()), roomTaken.getOrDefault(s, Set.of()))) {
				for (UUID id : ids) {
					Entity e = level.getEntity(id);
					if (e == null) {
						e = pocket.getEntity(id);
					}
					if (e != null && !(e instanceof Player)) {
						Swap.vanish(e);
					}
				}
			}
			// only the section's own cube on each side: walking the whole box per section cost a 64-section swap 50 ms a section
			Vec3i rs = plan.roomSize(), ws = plan.worldSize();
			BlockPos r0 = new BlockPos(RoomShape.x(s) * RoomShape.SECTION, RoomShape.y(s) * RoomShape.SECTION, RoomShape.z(s) * RoomShape.SECTION)
					.subtract(plan.roomMin());
			BlockPos rFrom = clip(r0, rs), rTo = clip(r0.offset(RoomShape.SECTION - 1, RoomShape.SECTION - 1, RoomShape.SECTION - 1), rs);
			BlockPos a = plan.worldOf(rFrom), b = plan.worldOf(rTo);
			BlockPos wFrom = clip(new BlockPos(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ())), ws);
			BlockPos wTo = clip(new BlockPos(Math.max(a.getX(), b.getX()), Math.max(a.getY(), b.getY()), Math.max(a.getZ(), b.getZ())), ws);
			Swap.emptyBlocks(pocket, origin, rFrom, rTo, rel -> plan.roomSwapped(rel) && roomSection(rel) == s);
			Swap.emptyBlocks(level, plan.min(), wFrom, wTo, rel -> plan.swapped(rel) && worldSection(rel) == s);
			lift(level, s);
			Swap.place(server, part(server, worldParts.get(s)), plan.min(), pocket, origin, plan.toRoom());
			Swap.place(server, part(server, roomParts.get(s)), origin, level, plan.min(), plan.toWorld());
		} finally {
			Freeze.writing = false;
		}
	}

	/** A player who walked into the section's place in the world while it waited is lifted onto the box's top. */
	private void lift(ServerLevel level, int s) {
		AABB box = plan.box();
		for (ServerPlayer p : level.players()) {
			if (p.getBoundingBox().intersects(box)) {
				BlockPos rel = p.blockPosition().subtract(plan.min());
				if (plan.swapped(rel) && worldSection(rel) == s) {
					p.teleportTo(p.getX(), box.maxY, p.getZ());
				}
			}
		}
	}

	private static BlockPos clip(BlockPos p, Vec3i size) {
		return new BlockPos(Math.clamp(p.getX(), 0, size.getX() - 1), Math.clamp(p.getY(), 0, size.getY() - 1), Math.clamp(p.getZ(), 0, size.getZ() - 1));
	}

	private static StructureTemplate part(MinecraftServer server, @Nullable CompoundTag tag) {
		StructureTemplate t = new StructureTemplate();
		if (tag != null) {
			t.load(server.registryAccess().lookupOrThrow(Registries.BLOCK), tag);
		}
		return t;
	}

	/** The section a block of the room's box (relative to {@link Swap.Plan#roomMin}) belongs to; the shell between two goes with the lower. */
	private int roomSection(BlockPos roomRel) {
		BlockPos l = roomRel.offset(plan.roomMin());
		return RoomShape.pack(Math.floorDiv(l.getX(), RoomShape.SECTION), Math.floorDiv(l.getY(), RoomShape.SECTION),
				Math.floorDiv(l.getZ(), RoomShape.SECTION));
	}

	private int worldSection(BlockPos worldRel) {
		return roomSection(plan.roomOf(worldRel));
	}

	/** A side's template tag split into one per section, each the whole template's size with only that section's blocks and entities. */
	private static void split(CompoundTag whole, java.util.function.Function<BlockPos, Integer> sectionOf, Map<Integer, CompoundTag> out) {
		ListTag blocks = whole.getListOrEmpty(StructureTemplate.BLOCKS_TAG);
		ListTag entities = whole.getListOrEmpty(StructureTemplate.ENTITIES_TAG);
		Map<Integer, ListTag> b = new HashMap<>(), e = new HashMap<>();
		for (int i = 0; i < blocks.size(); i++) {
			CompoundTag t = blocks.getCompoundOrEmpty(i);
			ListTag pos = t.getListOrEmpty(StructureTemplate.BLOCK_TAG_POS);
			b.computeIfAbsent(sectionOf.apply(new BlockPos(pos.getIntOr(0, 0), pos.getIntOr(1, 0), pos.getIntOr(2, 0))), k -> new ListTag()).add(t);
		}
		for (int i = 0; i < entities.size(); i++) {
			CompoundTag t = entities.getCompoundOrEmpty(i);
			ListTag pos = t.getListOrEmpty(StructureTemplate.ENTITY_TAG_BLOCKPOS);
			e.computeIfAbsent(sectionOf.apply(new BlockPos(pos.getIntOr(0, 0), pos.getIntOr(1, 0), pos.getIntOr(2, 0))), k -> new ListTag()).add(t);
		}
		Set<Integer> keys = new HashSet<>(b.keySet());
		keys.addAll(e.keySet());
		for (int s : keys) {
			CompoundTag part = new CompoundTag();   // the rest (size, palette) shared, never changed
			for (String key : whole.keySet()) {
				if (!key.equals(StructureTemplate.BLOCKS_TAG) && !key.equals(StructureTemplate.ENTITIES_TAG)) {
					part.put(key, whole.get(key));
				}
			}
			part.put(StructureTemplate.BLOCKS_TAG, b.getOrDefault(s, new ListTag()));
			part.put(StructureTemplate.ENTITIES_TAG, e.getOrDefault(s, new ListTag()));
			out.put(s, part);
		}
	}

	/** The entities copied from each section (all but players, as the copy takes them). */
	private static void taken(ServerLevel level, BlockPos min, Vec3i size, java.util.function.Function<BlockPos, @Nullable Integer> sectionOf,
			Map<Integer, Set<UUID>> out) {
		AABB box = AABB.encapsulatingFullBlocks(min, min.offset(size.getX() - 1, size.getY() - 1, size.getZ() - 1));
		for (Entity e : level.getEntitiesOfClass(Entity.class, box, e -> !(e instanceof Player))) {
			Integer s = sectionOf.apply(e.blockPosition().subtract(min));
			if (s != null) {
				out.computeIfAbsent(s, k -> new HashSet<>()).add(e.getUUID());
			}
		}
	}

	/** Dev only, for tests: the server dies here, as if killed (-Dpocketglobes.debug.swapHaltAt=copy|first|middle|last). */
	private static void halt(String at) {
		if (at.equals(System.getProperty("pocketglobes.debug.swapHaltAt"))) {
			PocketGlobes.LOG.warn("debug: the server is killed at the swap's {} tick", at);
			Runtime.getRuntime().halt(3);
		}
	}

	private static String ms(long ns) {
		return String.format(java.util.Locale.ROOT, "%.1f", ns / 1e6);
	}
}
