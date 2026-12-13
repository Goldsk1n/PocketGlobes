package com.goldskinmc.pocketglobes.common.room;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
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
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * Every room and every player's way back, saved with the world (not with a dimension). A room is only its id and size;
 * its blocks are ordinary chunks of the pocket dimension. A player's chain is the globes they went in through, outermost
 * first: leaving goes back up it (Parabox rules).
 */
public final class RoomData extends SavedData {
	/**
	 * One room: its size, the last globe it was entered through or placed as (where a player with no chain leaves to), the
	 * player who first set its globe down (its owner, who may change its settings), the name it was given (shown on its
	 * globe item; empty for none) and which globe opens it: {@code copy} counts the times an operator recovered it, and only a
	 * globe made as the latest copy opens it ({@link GlobeCopies}).
	 */
	public record Room(int id, int size, Optional<GlobeRef> home, Optional<UUID> owner, String name, int copy, List<Integer> sections) {
		static final Codec<Room> CODEC = RecordCodecBuilder.create(i -> i.group(
				Codec.INT.fieldOf("id").forGetter(Room::id),
				Codec.INT.fieldOf("size").forGetter(Room::size),
				GlobeRef.CODEC.optionalFieldOf("home").forGetter(Room::home),
				UUIDUtil.CODEC.optionalFieldOf("owner").forGetter(Room::owner),
				Codec.STRING.optionalFieldOf("name", "").forGetter(Room::name),
				Codec.INT.optionalFieldOf("copy", 0).forGetter(Room::copy),
				Codec.INT.listOf().optionalFieldOf("sections", List.of()).forGetter(Room::sections)).apply(i, Room::new));

		public Room(int id, int size, Optional<GlobeRef> home) {
			this(id, size, home, Optional.empty(), "", 0, List.of());
		}

		public Room(int id, int size, Optional<GlobeRef> home, Optional<UUID> owner, String name, int copy) {
			this(id, size, home, owner, name, copy, List.of());
		}

		/** Its sections (Globe Extensions joined to its globe, Dec 12); its globe's alone for most rooms. */
		public RoomShape shape() {
			return sections.isEmpty() ? RoomShape.SINGLE : RoomShape.of(sections.stream().mapToInt(Integer::intValue).toArray());
		}
	}

	/** One step of a player's way in: the globe they used and the room it opened. */
	public record Step(GlobeRef globe, int room) {
		static final Codec<Step> CODEC = RecordCodecBuilder.create(i -> i.group(
				GlobeRef.CODEC.fieldOf("globe").forGetter(Step::globe),
				Codec.INT.fieldOf("room").forGetter(Step::room)).apply(i, Step::new));
	}

	/** Where a player last stood in a real dimension: where leaving falls back to when no globe leads out. */
	private record Outside(UUID player, GlobalPos pos) {
		static final Codec<Outside> CODEC = RecordCodecBuilder.create(i -> i.group(
				UUIDUtil.CODEC.fieldOf("player").forGetter(Outside::player),
				GlobalPos.CODEC.fieldOf("pos").forGetter(Outside::pos)).apply(i, Outside::new));
	}

	private record Chain(UUID player, List<Step> steps) {
		static final Codec<Chain> CODEC = RecordCodecBuilder.create(i -> i.group(
				UUIDUtil.CODEC.fieldOf("player").forGetter(Chain::player),
				Step.CODEC.listOf().fieldOf("steps").forGetter(Chain::steps)).apply(i, Chain::new));
	}

	public static final Codec<RoomData> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.INT.fieldOf("next_id").forGetter(d -> d.nextId),
			Room.CODEC.listOf().fieldOf("rooms").forGetter(d -> List.copyOf(d.rooms.values())),
			Chain.CODEC.listOf().fieldOf("chains").forGetter(d -> d.chains.entrySet().stream().map(e -> new Chain(e.getKey(), e.getValue())).toList()),
			Outside.CODEC.listOf().optionalFieldOf("outside", List.of()).forGetter(d -> d.outside.entrySet().stream().map(e -> new Outside(e.getKey(), e.getValue())).toList()),
			Seen.CODEC.listOf().optionalFieldOf("seen", List.of()).forGetter(d -> d.seen.entrySet().stream().map(e -> new Seen(e.getKey(), e.getValue())).toList()),
			Codec.INT.optionalFieldOf("layout", 1).forGetter(d -> RoomData.LAYOUT)
	).apply(i, RoomData::new));

	/**
	 * How rooms are laid out: 2 since the move to exactly 1/16 (Dec 11: a room with its shell is one chunk section, 14
	 * blocks inside, one block in from the section's corner). Rooms saved under 1 (16³ and other sizes, the shell outside
	 * the section) are refused when loaded, with a log line: their globes open nothing. Ids go on from the old ones, so no
	 * new room is built where an old one's blocks still stand, and where players last stood outside is kept, so anyone left
	 * in an old room still gets out.
	 */
	public static final int LAYOUT = 2;

	private record Seen(int room, GlobalPos pos) {
		static final Codec<Seen> CODEC = RecordCodecBuilder.create(i -> i.group(
				Codec.INT.fieldOf("room").forGetter(Seen::room),
				GlobalPos.CODEC.fieldOf("pos").forGetter(Seen::pos)).apply(i, Seen::new));
	}

	// The command storage fixer leaves unknown data as it is; saved data of a mod has no fixer of its own
	public static final SavedDataType<RoomData> TYPE = new SavedDataType<>(PocketGlobes.id("rooms"), RoomData::new, CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

	private int nextId;
	private final Map<Integer, Room> rooms = new HashMap<>();
	private final Map<UUID, List<Step>> chains = new HashMap<>();
	private final Map<UUID, GlobalPos> outside = new HashMap<>();
	/** Where each room's globe was last seen while someone was inside (to the chunk), so it is found again after a restart. */
	private final Map<Integer, GlobalPos> seen = new HashMap<>();

	public RoomData() {
		nextId = 1;   // room 0's grid cell is round the dimension's origin; left empty
	}

	private RoomData(int nextId, List<Room> rooms, List<Chain> chains, List<Outside> outside, List<Seen> seen, int layout) {
		this.nextId = nextId;
		outside.forEach(o -> this.outside.put(o.player, o.pos));
		if (layout < LAYOUT && !rooms.isEmpty()) {
			PocketGlobes.LOG.warn("Pocket Globes: {} rooms saved before rooms became one chunk section (layout {}, now {}) are not loaded; "
					+ "their globes open nothing", rooms.size(), layout, LAYOUT);
			setDirty();
			return;
		}
		rooms.forEach(r -> this.rooms.put(r.id, r));
		chains.forEach(c -> this.chains.put(c.player, new ArrayList<>(c.steps)));
		seen.forEach(o -> this.seen.put(o.room, o.pos));
	}

	/** Where the room's globe was last seen, if anywhere. */
	public Optional<GlobalPos> seen(int room) {
		return Optional.ofNullable(seen.get(room));
	}

	/** Records where the room's globe is; saved only when it went to another chunk or dimension, not for every block it moves. */
	public void setSeen(int room, GlobalPos pos) {
		GlobalPos was = seen.get(room);
		if (was == null || was.dimension() != pos.dimension() || (was.pos().getX() >> 4) != (pos.pos().getX() >> 4)
				|| (was.pos().getZ() >> 4) != (pos.pos().getZ() >> 4) || Math.abs(was.pos().getY() - pos.pos().getY()) > 16) {
			seen.put(room, GlobalPos.of(pos.dimension(), pos.pos().immutable()));
			setDirty();
		}
	}

	public static RoomData get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	public Room create(int size) {
		Room room = new Room(nextId++, size, Optional.empty());
		rooms.put(room.id, room);
		setDirty();
		return room;
	}

	public Optional<Room> room(int id) {
		return Optional.ofNullable(rooms.get(id));
	}

	public void setHome(int id, GlobeRef home) {
		Room room = rooms.get(id);
		if (room != null && !room.home.equals(Optional.of(home))) {
			rooms.put(id, new Room(id, room.size, Optional.of(home), room.owner, room.name, room.copy, room.sections));
			setDirty();
		}
	}

	/** Gives the room an owner if it has none yet: the first player to set its globe down. */
	public void claim(int id, UUID player) {
		Room room = rooms.get(id);
		if (room != null && room.owner.isEmpty()) {
			rooms.put(id, new Room(id, room.size, room.home, Optional.of(player), room.name, room.copy, room.sections));
			setDirty();
		}
	}

	public void setName(int id, String name) {
		Room room = rooms.get(id);
		if (room != null && !room.name.equals(name)) {
			rooms.put(id, new Room(id, room.size, room.home, room.owner, name, room.copy, room.sections));
			setDirty();
		}
	}

	/** Gives the room these sections (a Globe Extension joined or taken off). */
	public void setShape(int id, RoomShape shape) {
		Room room = rooms.get(id);
		if (room != null && !room.shape().equals(shape)) {
			List<Integer> sections = shape.single() ? List.of() : java.util.Arrays.stream(shape.sections()).boxed().toList();
			rooms.put(id, new Room(id, room.size, room.home, room.owner, room.name, room.copy, sections));
			setDirty();
		}
	}

	public List<Step> chain(UUID player) {
		return chains.getOrDefault(player, List.of());
	}

	public void push(UUID player, Step step) {
		chains.computeIfAbsent(player, p -> new ArrayList<>()).add(step);
		setDirty();
	}

	public Optional<Step> pop(UUID player) {
		List<Step> chain = chains.get(player);
		if (chain == null || chain.isEmpty()) {
			return Optional.empty();
		}
		Step step = chain.removeLast();
		if (chain.isEmpty()) {
			chains.remove(player);
		}
		setDirty();
		return Optional.of(step);
	}

	public void setChain(UUID player, List<Step> steps) {
		if (steps.isEmpty()) {
			clearChain(player);
			return;
		}
		chains.put(player, new ArrayList<>(steps));
		setDirty();
	}

	public Optional<GlobalPos> lastOutside(UUID player) {
		return Optional.ofNullable(outside.get(player));
	}

	public void setLastOutside(UUID player, GlobalPos pos) {
		if (!pos.equals(outside.put(player, pos))) {
			setDirty();
		}
	}

	public void clearChain(UUID player) {
		if (chains.remove(player) != null) {
			setDirty();
		}
	}

	/** A placed globe moved (by a swap): every player's way back through it follows it. */
	public void moveGlobe(GlobeRef from, GlobeRef to) {
		boolean changed = false;
		for (List<Step> steps : chains.values()) {
			for (int i = 0; i < steps.size(); i++) {
				if (steps.get(i).globe.samePlace(from)) {
					steps.set(i, new Step(to.withId(steps.get(i).globe.id()), steps.get(i).room));
					changed = true;
				}
			}
		}
		if (changed) {
			setDirty();
		}
	}

	/** A new copy of the room's globe: the globes made before it no longer open it. Gives the new copy's number. */
	public int nextCopy(int id) {
		Room room = rooms.get(id);
		if (room == null) {
			return 0;
		}
		rooms.put(id, new Room(id, room.size, room.home, room.owner, room.name, room.copy + 1, room.sections));
		setDirty();
		return room.copy + 1;
	}

	/** Every player's way back through the room's globe goes through {@code to} instead (the room moved to another globe). */
	public void rehome(int room, GlobeRef to) {
		boolean changed = false;
		for (List<Step> steps : chains.values()) {
			for (int i = 0; i < steps.size(); i++) {
				if (steps.get(i).room == room && !steps.get(i).globe.equals(to)) {
					steps.set(i, new Step(to, room));
					changed = true;
				}
			}
		}
		if (changed) {
			setDirty();
		}
	}

	/** The players whose way in passes through the room (in it, or in a room whose globe is inside it), by id. */
	public List<UUID> through(int room) {
		return chains.entrySet().stream().filter(e -> e.getValue().stream().anyMatch(s -> s.room == room)).map(Map.Entry::getKey).toList();
	}

	/** The players whose way in ends in the room: inside it now, or when they come back online. */
	public List<UUID> inside(int room) {
		return chains.entrySet().stream().filter(e -> !e.getValue().isEmpty() && e.getValue().getLast().room == room).map(Map.Entry::getKey).toList();
	}

	public List<Room> rooms() {
		return rooms.values().stream().sorted(java.util.Comparator.comparingInt(Room::id)).toList();
	}

	/** Forgets the room. Its id is never given out again. */
	public void delete(int id) {
		seen.remove(id);
		if (rooms.remove(id) != null) {
			setDirty();
		}
	}

	public int roomCount() {
		return rooms.size();
	}
}
