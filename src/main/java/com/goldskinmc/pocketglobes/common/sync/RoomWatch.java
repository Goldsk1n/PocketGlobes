package com.goldskinmc.pocketglobes.common.sync;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.holder.HolderIndex;
import com.goldskinmc.pocketglobes.common.holder.RoomHolder;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import com.goldskinmc.pocketglobes.common.room.RoomShape;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;

/**
 * Sends each player the rooms they can see: those of globes placed or held within {@link #RANGE} blocks, and the rooms of the
 * globes inside those, {@link #DEPTH} levels down. A room is read again every {@link #CAPTURE_TICKS} ticks while it is
 * loaded and sent only when it changed; its entities go out every tick. Watching never loads a room: an unloaded room keeps
 * showing the last snapshot taken of it.
 */
public final class RoomWatch {
	public static final int RANGE = 48;
	public static final int DEPTH = 3;
	private static final int CAPTURE_TICKS = 10;

	private static final Map<Integer, RoomSnapshot> latest = new HashMap<>();
	private static final Map<Integer, Integer> capturedAt = new HashMap<>();
	private static final Map<UUID, Map<Integer, Integer>> sentVersions = new HashMap<>();
	private static final Map<UUID, Set<Integer>> watching = new HashMap<>();
	/** What each player was last sent of the rooms' creatures (only changes go out). */
	static final ViewTracker DATA = new ViewTracker();
	/** The most creatures or gone ids in one packet (the codec's list limit). */
	private static final int PER_PACKET = 256;
	/** The most creatures sent from one room, for each of its sections. */
	public static final int MAX_ENTITIES = 64;
	/** Bytes sent per kind, for the tests' G4 (data only to players who can see it). */
	public static long snapshotBytes, entityBytes, entityPackets, snapshotsSent;
	/** Time spent reading rooms since the counters were last zeroed (the tests' cost measurements). */
	public static long captureNanos, captures, captureMaxNanos, skippedReads;
	/** A single room with nothing marked is read anyway every this many reads (a safety net against a missed change). */
	private static final int SAFETY_EVERY = 8;

	public static void tick(MinecraftServer server) {
		ServerLevel pocket = server.getLevel(PocketGlobes.POCKET);
		if (pocket == null) {
			return;
		}
		int now = server.getTickCount();
		if (now % CAPTURE_TICKS == 0) {
			RoomData data = RoomData.get(server);
			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				watching.put(player.getUUID(), visibleRooms(player, data));
			}
			watching.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
			sentVersions.keySet().removeIf(id -> !watching.containsKey(id));
			DATA.retainPlayers(watching.keySet());
			watching.forEach(DATA::retainViews);
			Set<Integer> all = new HashSet<>();
			watching.values().forEach(all::addAll);
			viewTickets(pocket, data, all);
			for (int room : all) {
				capture(pocket, data, room, now);
			}
			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				Map<Integer, Integer> sent = sentVersions.computeIfAbsent(player.getUUID(), p -> new HashMap<>());
				for (int room : watching.getOrDefault(player.getUUID(), Set.of())) {
					RoomSnapshot snapshot = latest.get(room);
					if (snapshot != null && sent.getOrDefault(room, -1) != snapshot.version()) {
						sent.put(room, snapshot.version());
						send(player, new Payloads.Snapshot(snapshot), true);
					}
				}
			}
		}
		// Entities each tick, for loaded rooms someone watches: only what changed (ViewTracker)
		Map<Integer, List<Entity>> entities = new HashMap<>();
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			for (int room : watching.getOrDefault(player.getUUID(), Set.of())) {
				List<Entity> found = entities.computeIfAbsent(room, r -> entitiesIn(pocket, r));
				if (found != null) {
					ViewTracker.Pass pass = DATA.pass(player.getUUID(), room, room, Rooms.origin(room), now);
					for (Entity e : found) {
						pass.add(e);
					}
					ViewTracker.Update u = pass.end();
					if (!u.empty()) {
						// at most 256 of each to a packet (the codec's limit): a room's cap grows with its sections, so a big
						// room's list goes in several, the first whole if this one is (Dec 13: 125 sections of cows crashed)
						int n = Math.max(u.snaps().size(), u.gone().size());
						for (int from = 0; from == 0 || from < n; from += PER_PACKET) {
							List<com.goldskinmc.pocketglobes.common.sync.EntitySnap> snaps = u.snaps().subList(Math.min(from, u.snaps().size()),
									Math.min(from + PER_PACKET, u.snaps().size()));
							List<Integer> gone = u.gone().subList(Math.min(from, u.gone().size()), Math.min(from + PER_PACKET, u.gone().size()));
							send(player, new Payloads.Entities(room, now, snaps, gone, u.full() && from == 0), false);
						}
					}
				}
			}
		}
	}

	/**
	 * Lightning in the pocket (Dec 16): every player watching the room it struck in is told, so the miniature flashes and
	 * shows the bolt, which lives too short to be caught by the room's twice-a-second reads.
	 */
	public static void struck(ServerLevel pocket, BlockPos at) {
		int room = com.goldskinmc.pocketglobes.common.room.RoomLayout.roomAt(at.getX(), at.getZ());
		if (room <= 0) {
			return;
		}
		BlockPos o = com.goldskinmc.pocketglobes.common.room.Rooms.origin(room);
		Payloads.Strike strike = new Payloads.Strike(room, at.getX() - o.getX(), at.getY() - o.getY(), at.getZ() - o.getZ());
		lastStrike = strike;
		for (ServerPlayer player : pocket.getServer().getPlayerList().getPlayers()) {
			if (watching.getOrDefault(player.getUUID(), Set.of()).contains(room)) {
				PocketGlobes.platform.send(player, strike);
			}
		}
	}

	/** The last strike told to viewers, for tests. */
	public static volatile Payloads.@org.jspecify.annotations.Nullable Strike lastStrike;

	private static void send(ServerPlayer player, Payloads.Snapshot payload, boolean snapshot) {
		PocketGlobes.platform.send(player, payload);
		if (snapshot) {
			snapshotsSent++;
			long n = size(player, Payloads.Snapshot.CODEC, payload);
			snapshotBytes += n;
			bytesTo.merge(player.getUUID(), n, Long::sum);
		}
	}

	private static void send(ServerPlayer player, Payloads.Entities payload, boolean unused) {
		PocketGlobes.platform.send(player, payload);
		long n = size(player, Payloads.Entities.CODEC, payload);
		entityBytes += n;
		entityPackets++;
		bytesTo.merge(player.getUUID(), n, Long::sum);
	}

	/** The payload's encoded size, as it goes on the wire before compression (its type id not counted). */
	private static <T> long size(ServerPlayer player, net.minecraft.network.codec.StreamCodec<net.minecraft.network.RegistryFriendlyByteBuf, T> codec, T payload) {
		var buf = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), player.level().registryAccess());
		try {
			codec.encode(buf, payload);
			return buf.readableBytes();
		} finally {
			buf.release();
		}
	}

	/** Bytes sent to each player since the server started: G4 checks only players who can see a globe get its room. */
	private static final Map<UUID, Long> bytesTo = new HashMap<>();

	public static long bytesTo(UUID player) {
		return bytesTo.getOrDefault(player, 0L);
	}

	private static long estimate(RoomSnapshot s) {
		return 16 + s.palette().size() * 3L + s.holderCells().length * 6L + runs(s.cells()) * 3L + runs(s.light()) * 3L;
	}

	private static int runs(int[] values) {
		int runs = values.length == 0 ? 0 : 1;
		for (int i = 1; i < values.length; i++) {
			if (values[i] != values[i - 1]) {
				runs++;
			}
		}
		return runs;
	}

	private static int runs(byte[] values) {
		int runs = values.length == 0 ? 0 : 1;
		for (int i = 1; i < values.length; i++) {
			if (values[i] != values[i - 1]) {
				runs++;
			}
		}
		return runs;
	}

	/** Rooms of globes placed, held or in item frames near the player, then the rooms inside those, {@link #DEPTH} levels down. */
	private static Set<Integer> visibleRooms(ServerPlayer player, RoomData data) {
		Set<Integer> rooms = new HashSet<>();
		ServerLevel level = player.level();
		double range2 = RANGE * RANGE;
		for (RoomHolder holder : HolderIndex.loaded(level)) {
			if (holder.room() > 0 && holder.bounds().distanceToSqr(player.position()) < range2) {
				rooms.add(holder.room());
			}
		}
		for (Player other : level.players()) {
			if (other.distanceToSqr(player) < range2) {
				rooms.addAll(Rooms.heldRooms(other));
			}
		}
		// Globes held by mobs and armour stands, or hung in item frames
		AABB around = player.getBoundingBox().inflate(RANGE);
		for (Entity e : level.getEntities((Entity) null, around, e -> e instanceof ItemFrame || e instanceof LivingEntity && !(e instanceof Player))) {
			if (e instanceof ItemFrame frame) {
				Integer room = frame.getItem().get(PocketGlobes.ROOM.get());
				if (room != null && room > 0) {
					rooms.add(room);
				}
			} else {
				rooms.addAll(Rooms.heldRooms((LivingEntity) e));
			}
		}
		// From inside a room: the globes in the giant world round it, which the client draws with their rooms (owner, Dec 10: the
		// globe beside the hall's on the plaza showed empty glass)
		if (level.dimension() == PocketGlobes.POCKET) {
			int here = com.goldskinmc.pocketglobes.common.room.RoomLayout.roomAt(player.getBlockX(), player.getBlockZ());
			if (here > 0) {
				rooms.addAll(OutsideWatch.areaHolderRooms(player.getUUID(), here));
				// the room itself: leaving flies out of its miniature, and a player who joined in the room never saw its globe
				// from outside (owner, Dec 10: the first leave after joining showed the game's loading screen)
				rooms.add(here);
			}
		}
		// Down into the globes inside, as far as the client draws them
		Deque<int[]> queue = new ArrayDeque<>();
		rooms.forEach(r -> queue.add(new int[] {r, 1}));
		while (!queue.isEmpty()) {
			int[] next = queue.poll();
			RoomSnapshot snapshot = latest.get(next[0]);
			if (snapshot == null || next[1] >= DEPTH) {
				continue;
			}
			for (int inner : snapshot.holderRooms()) {
				if (rooms.add(inner)) {
					queue.add(new int[] {inner, next[1] + 1});
				}
			}
		}
		rooms.removeIf(r -> data.room(r).isEmpty());
		return rooms;
	}

	/**
	 * Reads waiting for the light engine (owner, Dec 17: a blinking redstone lamp in a globe drawn lit over a dark room, and
	 * off over a lit one, for long stretches). The game works light out a tick or so after the blocks change, on its own
	 * thread, so a read made at once could pair a lamp's new state with its old light; a blink in step with the reads kept
	 * catching the same mismatch. A read now waits until the light engine has caught up with the room's chunks, and runs
	 * between ticks, when no block changes.
	 */
	private static final Map<Integer, Integer> settling = new HashMap<>();
	/** For comparisons: {@code -Dpocketglobes.readAtOnce=true} reads at once, as before. */
	private static final boolean READ_AT_ONCE = Boolean.getBoolean("pocketglobes.readAtOnce");

	private static void capture(ServerLevel pocket, RoomData data, int room, int now) {
		Integer at = capturedAt.get(room);
		if (at != null && now - at < CAPTURE_TICKS) {
			return;
		}
		Integer waiting = settling.get(room);
		if (waiting != null && now - waiting < 40) {
			return;   // a read is waiting for the light engine (given up after 2 s, in case it never answers)
		}
		Optional<RoomData.Room> info = data.room(room);
		if (info.isEmpty() || !loaded(pocket, room, info.get().size(), info.get().shape())) {
			return;
		}
		capturedAt.put(room, now);
		RoomShape shape = info.get().shape();
		com.goldskinmc.pocketglobes.common.room.RoomSkyLight.check(pocket, room, shape, now);
		int[] packed = shape.sections();
		RoomSnapshot old = latest.get(room);
		// read again only the sections that changed since (PocketChanges); a room nobody changes costs nothing. As a safety
		// net against a change the marks missed, one section of each room is read anyway now and then.
		boolean whole = PocketChanges.FULL_READS || old == null || old.shaped() == shape.single() || shape.single() == false && !Arrays.equals(old.shape(), packed);
		boolean[] reread = new boolean[packed.length];
		boolean any = false;
		int pass = now / CAPTURE_TICKS + room;
		for (int k = 0; k < packed.length; k++) {
			reread[k] = PocketChanges.take(PocketChanges.sectionOf(room, packed[k]));
			any |= reread[k];
		}
		if (!whole && !any) {
			// nothing marked: the safety read, a single room every SAFETY_EVERY reads, a shaped one a section each read
			if (shape.single() ? pass % SAFETY_EVERY != 0 : false) {
				skippedReads++;
				return;
			}
			reread[shape.single() ? 0 : Math.floorMod(pass, packed.length)] = true;
		}
		if (READ_AT_ONCE) {
			read(pocket, room, info.get(), shape, whole, reread);
			return;
		}
		settling.put(room, now);
		settle(pocket, room, shape, whole, reread, 0);
	}

	/**
	 * Waits for the light engine to finish what is queued for the room's chunks, then, between ticks, reads the room; when
	 * its blocks changed while it waited (their light queued after the wait), waits again, at most 4 times.
	 */
	private static void settle(ServerLevel pocket, int room, RoomShape shape, boolean whole, boolean[] reread, int tries) {
		var engine = pocket.getChunkSource().getLightEngine();
		List<net.minecraft.world.level.ChunkPos> chunks = Rooms.interiorChunks(room, shape);
		CompletableFuture<?>[] waits = new CompletableFuture<?>[chunks.size()];
		for (int i = 0; i < waits.length; i++) {
			waits[i] = engine.waitForPendingTasks(chunks.get(i).x(), chunks.get(i).z());
		}
		int changes = blockChanges(room, shape);
		CompletableFuture.allOf(waits).thenRunAsync(() -> {
			if (!settling.containsKey(room)) {
				return;   // forgotten meanwhile (server stopping, or given up)
			}
			if (blockChanges(room, shape) != changes && tries < 4) {
				settle(pocket, room, shape, whole, reread, tries + 1);
				return;
			}
			settling.remove(room);
			settleTries[Math.min(tries, settleTries.length - 1)]++;
			Optional<RoomData.Room> again = RoomData.get(pocket.getServer()).room(room);
			if (again.isPresent() && again.get().shape().equals(shape) && loaded(pocket, room, again.get().size(), shape)) {
				read(pocket, room, again.get(), shape, whole, reread);
			}
		}, pocket.getServer());
	}

	/** How many reads waited 0, 1, ... 4 times again, for tests. */
	public static final int[] settleTries = new int[5];

	private static int blockChanges(int room, RoomShape shape) {
		int n = 0;
		for (int packed : shape.sections()) {
			n += PocketChanges.blockChanges(PocketChanges.sectionOf(room, packed));
		}
		return n;
	}

	/**
	 * A watched room's sections just changed (a Globe Extension set against it or taken off): read and sent at once, ahead of
	 * the blocks' own change, instead of at its next turn up to half a second later (owner, Dec 17: until then the globe
	 * showed a frame with no floor, or a sky with no frame). The light engine has not seen the new sections yet, so they go
	 * out under full sky, as they will be; the next read, once the light is worked out, puts right whatever differs.
	 */
	public static void reshaped(MinecraftServer server, int room, RoomShape before) {
		RoomSnapshot old = latest.get(room);
		ServerLevel pocket = server.getLevel(PocketGlobes.POCKET);
		Optional<RoomData.Room> info = RoomData.get(server).room(room);
		if (READ_AT_ONCE || old == null || pocket == null || info.isEmpty() || !loaded(pocket, room, info.get().size(), info.get().shape())) {
			return;
		}
		RoomShape shape = info.get().shape();
		RoomSnapshot fresh = RoomSnapshot.capture(pocket, room, info.get().size(), shape);
		byte[] light = fresh.light();
		for (int i = 0; i < light.length; i++) {
			if (!before.has(fresh.boxX() + fresh.cellX(i) + 1 >> 4, fresh.boxY() + fresh.cellY(i) + 1 >> 4, fresh.boxZ() + fresh.cellZ(i) + 1 >> 4)) {
				light[i] |= 15;
			}
		}
		fresh = fresh.withVersion(old.version() + 1);
		latest.put(room, fresh);
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (watching.getOrDefault(player.getUUID(), Set.of()).contains(room)) {
				sentVersions.computeIfAbsent(player.getUUID(), p -> new HashMap<>()).put(room, fresh.version());
				send(player, new Payloads.Snapshot(fresh), true);
			}
		}
	}

	private static void read(ServerLevel pocket, int room, RoomData.Room info, RoomShape shape, boolean whole, boolean[] reread) {
		RoomSnapshot old = latest.get(room);
		whole |= old == null;
		long t0 = System.nanoTime();
		RoomSnapshot fresh = whole || shape.single() ? RoomSnapshot.capture(pocket, room, info.size(), shape)
				: RoomSnapshot.recapture(pocket, old, room, info.size(), shape, reread);
		long took = System.nanoTime() - t0;
		captureNanos += took;
		captures++;
		captureMaxNanos = Math.max(captureMaxNanos, took);
		if (old == null) {
			latest.put(room, fresh.withVersion(1));
		} else if (fresh != old && (!whole && !shape.single() || !fresh.sameContent(old))) {
			latest.put(room, fresh.withVersion(old.version() + 1));
		}
	}

	/** The chunks each watched room holds a load-only ticket on. */
	private static final Map<Integer, List<net.minecraft.world.level.ChunkPos>> viewTicketed = new HashMap<>();

	/**
	 * Watched rooms are loaded so they can be read, but not run (Dec 13, owner: the moss room's globe inside the Stone hall's
	 * miniature showed empty glass). A room seen through another globe's miniature had no ticket, since only rooms of globes
	 * in the world or beside a player in a room get a running one, and an unloaded room is never read. These tickets only
	 * load: blocks and creatures stand still unless something else runs the room.
	 */
	private static void viewTickets(ServerLevel pocket, RoomData data, Set<Integer> watched) {
		viewTicketed.entrySet().removeIf(e -> {
			Optional<RoomData.Room> info = data.room(e.getKey());
			boolean keep = watched.contains(e.getKey()) && info.isPresent()
					&& e.getValue().equals(Rooms.interiorChunks(e.getKey(), info.get().shape()));
			if (!keep) {
				for (net.minecraft.world.level.ChunkPos chunk : e.getValue()) {
					pocket.getChunkSource().removeTicketWithRadius(PocketGlobes.OUTSIDE_TICKET.get(), chunk, 0);
				}
			}
			return !keep;
		});
		for (int room : watched) {
			Optional<RoomData.Room> info = data.room(room);
			if (info.isEmpty() || viewTicketed.containsKey(room)) {
				continue;
			}
			List<net.minecraft.world.level.ChunkPos> chunks = Rooms.interiorChunks(room, info.get().shape());
			for (net.minecraft.world.level.ChunkPos chunk : chunks) {
				pocket.getChunkSource().addTicketWithRadius(PocketGlobes.OUTSIDE_TICKET.get(), chunk, 0);
			}
			viewTicketed.put(room, chunks);
		}
	}

	private static boolean loaded(ServerLevel pocket, int room, int size) {
		BlockPos o = Rooms.origin(room);
		return pocket.isLoaded(o) && pocket.isLoaded(o.offset(size - 1, 0, size - 1));
	}

	/** Whether every chunk a room's sections are in is loaded. */
	private static boolean loaded(ServerLevel pocket, int room, int size, com.goldskinmc.pocketglobes.common.room.RoomShape shape) {
		if (shape.single()) {
			return loaded(pocket, room, size);
		}
		for (net.minecraft.world.level.ChunkPos c : Rooms.interiorChunks(room, shape)) {
			if (!pocket.isLoaded(new BlockPos(c.getMinBlockX(), com.goldskinmc.pocketglobes.common.room.RoomLayout.FLOOR_Y, c.getMinBlockZ()))) {
				return false;
			}
		}
		return true;
	}

	/**
	 * The room's entities, at most {@link #MAX_ENTITIES} for each of its sections (Dec 13, owner: the cap grows with the
	 * room), looked for in each section's cube rather than the box round them; null while the room is not loaded.
	 */
	private static List<Entity> entitiesIn(ServerLevel pocket, int room) {
		RoomSnapshot snapshot = latest.get(room);
		com.goldskinmc.pocketglobes.common.room.RoomShape shape = snapshot == null ? null : com.goldskinmc.pocketglobes.common.room.RoomShape.of(snapshot.shape());
		if (snapshot == null || !loaded(pocket, room, snapshot.size(), shape)) {
			return null;
		}
		int cap = MAX_ENTITIES * shape.count();
		List<AABB> boxes = new ArrayList<>();
		BlockPos o = Rooms.origin(room);
		if (!snapshot.shaped()) {
			boxes.add(new AABB(o.getX(), o.getY(), o.getZ(), o.getX() + snapshot.sx(), o.getY() + snapshot.sy(), o.getZ() + snapshot.sz()));
		} else {
			for (int p : shape.sections()) {
				double x = o.getX() + 16 * com.goldskinmc.pocketglobes.common.room.RoomShape.x(p) - 1;
				double y = o.getY() + 16 * com.goldskinmc.pocketglobes.common.room.RoomShape.y(p) - 1;
				double z = o.getZ() + 16 * com.goldskinmc.pocketglobes.common.room.RoomShape.z(p) - 1;
				boxes.add(new AABB(x, y, z, x + 16, y + 16, z + 16));
			}
		}
		List<Entity> out = new ArrayList<>();
		java.util.Set<Entity> seen = new java.util.HashSet<>();
		for (AABB box : boxes) {
			for (Entity e : pocket.getEntities((Entity) null, box, e -> !e.isRemoved() && !e.isInvisible())) {
				if (seen.add(e)) {
					out.add(e);
					if (out.size() >= cap) {
						return out;
					}
				}
			}
		}
		return out;
	}


	/** The latest snapshot of a room on the server (for tests and commands). */
	public static RoomSnapshot latest(int room) {
		return latest.get(room);
	}

	public static Set<Integer> watchedBy(UUID player) {
		return watching.getOrDefault(player, Set.of());
	}

	public static void serverStopped() {
		PocketChanges.clear();
		latest.clear();
		capturedAt.clear();
		settling.clear();
		com.goldskinmc.pocketglobes.common.room.RoomSkyLight.forget();
		sentVersions.clear();
		watching.clear();
		viewTicketed.clear();
		DATA.clear();
		snapshotBytes = entityBytes = entityPackets = snapshotsSent = 0;
		bytesTo.clear();
	}

	private RoomWatch() {
	}
}
