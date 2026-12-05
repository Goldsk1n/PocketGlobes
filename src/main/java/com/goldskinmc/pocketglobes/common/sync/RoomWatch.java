package com.goldskinmc.pocketglobes.common.sync;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.globe.GlobeBlockEntity;
import com.goldskinmc.pocketglobes.common.globe.GlobeIndex;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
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
	/** Bytes sent per kind, for the tests' G4 (data only to players who can see it). */
	public static long snapshotBytes, entityBytes, snapshotsSent;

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
			Set<Integer> all = new HashSet<>();
			watching.values().forEach(all::addAll);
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
		// Entities every tick, for loaded rooms someone watches
		Map<Integer, List<EntitySnap>> entities = new HashMap<>();
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			for (int room : watching.getOrDefault(player.getUUID(), Set.of())) {
				List<EntitySnap> list = entities.computeIfAbsent(room, r -> entitiesIn(pocket, r));
				if (list != null) {
					send(player, new Payloads.Entities(room, now, list), false);
				}
			}
		}
	}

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
		return 16 + s.palette().size() * 3L + s.globeCells().length * 6L + runs(s.cells()) * 3L + runs(s.light()) * 3L;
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
		for (GlobeBlockEntity globe : GlobeIndex.loaded(level)) {
			if (globe.room() > 0 && globe.getBlockPos().distToCenterSqr(player.position()) < range2) {
				rooms.add(globe.room());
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
		// Down into the globes inside, as far as the client draws them
		Deque<int[]> queue = new ArrayDeque<>();
		rooms.forEach(r -> queue.add(new int[] {r, 1}));
		while (!queue.isEmpty()) {
			int[] next = queue.poll();
			RoomSnapshot snapshot = latest.get(next[0]);
			if (snapshot == null || next[1] >= DEPTH) {
				continue;
			}
			for (int inner : snapshot.globeRooms()) {
				if (rooms.add(inner)) {
					queue.add(new int[] {inner, next[1] + 1});
				}
			}
		}
		rooms.removeIf(r -> data.room(r).isEmpty());
		return rooms;
	}

	private static void capture(ServerLevel pocket, RoomData data, int room, int now) {
		Integer at = capturedAt.get(room);
		if (at != null && now - at < CAPTURE_TICKS) {
			return;
		}
		Optional<RoomData.Room> info = data.room(room);
		if (info.isEmpty() || !loaded(pocket, room, info.get().size())) {
			return;
		}
		capturedAt.put(room, now);
		RoomSnapshot fresh = RoomSnapshot.capture(pocket, room, info.get().size());
		RoomSnapshot old = latest.get(room);
		if (old == null) {
			latest.put(room, fresh.withVersion(1));
		} else if (!fresh.sameContent(old)) {
			latest.put(room, fresh.withVersion(old.version() + 1));
		}
	}

	private static boolean loaded(ServerLevel pocket, int room, int size) {
		BlockPos o = Rooms.origin(room);
		return pocket.isLoaded(o) && pocket.isLoaded(o.offset(size - 1, 0, size - 1));
	}

	/** The room's entities in room-local blocks, or null while the room is not loaded. */
	private static List<EntitySnap> entitiesIn(ServerLevel pocket, int room) {
		RoomSnapshot snapshot = latest.get(room);
		if (snapshot == null || !loaded(pocket, room, snapshot.size())) {
			return null;
		}
		BlockPos o = Rooms.origin(room);
		int s = snapshot.size();
		AABB box = new AABB(o.getX(), o.getY(), o.getZ(), o.getX() + s, o.getY() + s, o.getZ() + s);
		List<EntitySnap> out = new ArrayList<>();
		for (Entity e : pocket.getEntities((Entity) null, box, e -> !e.isRemoved() && !e.isInvisible())) {
			byte flags = 0;
			if (e.onGround()) {
				flags |= EntitySnap.ON_GROUND;
			}
			if (e.isCrouching()) {
				flags |= EntitySnap.CROUCHING;
			}
			float head = e.getYHeadRot();
			float body = e instanceof LivingEntity living ? living.yBodyRot : e.getYRot();
			if (e instanceof LivingEntity living && living.isSwinging()) {
				flags |= EntitySnap.SWINGING;
			}
			boolean isPlayer = e instanceof Player;
			out.add(new EntitySnap(e.getId(), e.getType(), (float) (e.getX() - o.getX()), (float) (e.getY() - o.getY()), (float) (e.getZ() - o.getZ()),
					e.getYRot(), e.getXRot(), head, body, flags, isPlayer ? e.getUUID() : null, isPlayer ? ((Player) e).getGameProfile().name() : null));
			if (out.size() >= 128) {
				break;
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
		latest.clear();
		capturedAt.clear();
		sentVersions.clear();
		watching.clear();
		snapshotBytes = entityBytes = snapshotsSent = 0;
		bytesTo.clear();
	}

	private RoomWatch() {
	}
}
