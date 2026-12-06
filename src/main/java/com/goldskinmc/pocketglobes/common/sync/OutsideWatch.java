package com.goldskinmc.pocketglobes.common.sync;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.holder.HolderIndex;
import com.goldskinmc.pocketglobes.common.holder.MiniatureFrame;
import com.goldskinmc.pocketglobes.common.holder.RoomHolder;
import com.goldskinmc.pocketglobes.common.room.GlobeRef;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The world round a room's globe, for the players inside the room, who see it giant beyond the room's walls (the client's
 * {@code OutsideView}): the blocks and light within {@link #RADIUS} of the globe, as a cube snapshot centred on it, captured
 * every {@link #CAPTURE_TICKS} for rooms someone is in and sent when it changed. The chunks round the globe are kept loaded
 * (not ticking) by a ticket while someone is inside; chunks not loaded yet count as air. A globe held in a hand moves with
 * its holder: where it is goes to the players inside every tick it moved ({@link Payloads.OutsideMove}), and the cube is
 * taken again round it once it has moved {@link #RECENTRE} blocks from the last one's middle. The creatures in that area (a
 * holder among them) go every tick ({@link Payloads.OutsideEntities}), to be drawn giant too.
 */
public final class OutsideWatch {
	/** Blocks round the globe; seen from inside a 16³ room each is about 23 blocks, so 12 reaches some 280 blocks out. */
	public static final int RADIUS = 12;
	private static final int CAPTURE_TICKS = 20;
	/** How far a held globe moves from the middle of the last cube before the cube is taken again round it. */
	private static final int RECENTRE = 3;
	/** The fewest ticks between two cubes taken round a moving held globe. */
	private static final int RECENTRE_TICKS = 4;

	private record Captured(int tick, ResourceKey<Level> dimension, BlockPos centre, BlockPos min, RoomSnapshot area) {
	}

	/** Where a room's globe is: placed at {@code centre}, or in the hand of {@code holder}, who stands in {@code centre}. */
	private record Spot(ServerLevel level, BlockPos centre, @Nullable LivingEntity holder) {
	}

	private static final Map<Integer, Captured> latest = new HashMap<>();
	/** What each player was last sent: room and area. */
	private static final Map<UUID, Payloads.Outside> sent = new HashMap<>();
	/** Where each player was last told a held globe is, and how far it is turned (as a fourth number). */
	private static final Map<UUID, double[]> sentMove = new HashMap<>();
	/** Where each player's creature places are measured from, for as long as they are in the room, and how many were sent last. */
	private static final Map<UUID, BlockPos> entityOrigin = new HashMap<>();
	private static final Map<UUID, Integer> sentEntities = new HashMap<>();
	/** For each player, what each creature's equipment was when last sent to them (a hash), so it goes only when it changed. */
	private static final Map<UUID, Map<Integer, Integer>> sentEquipment = new HashMap<>();
	/** The most creatures sent round one globe. */
	private static final int MAX_ENTITIES = 128;
	public static long captureNanos;

	public static void tick(MinecraftServer server) {
		int now = server.getTickCount();
		boolean refresh = now % CAPTURE_TICKS == 0;
		RoomData data = RoomData.get(server);
		if (refresh) {
			latest.keySet().removeIf(room -> now - latest.get(room).tick > CAPTURE_TICKS * 4);
		}
		Map<Integer, Optional<Spot>> spots = new HashMap<>();
		Map<Integer, List<Entity>> creatures = new HashMap<>();
		Map<Integer, GlobalPos> kept = new HashMap<>();
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			UUID id = player.getUUID();
			if (player.level().dimension() != PocketGlobes.POCKET) {
				sent.remove(id);
				sentMove.remove(id);
				entityOrigin.remove(id);
				sentEntities.remove(id);
				sentEquipment.remove(id);
				continue;
			}
			int room = RoomLayout.roomAt(player.getBlockX(), player.getBlockZ());
			RoomData.Room info = room > 0 ? data.room(room).orElse(null) : null;
			if (info == null) {
				continue;
			}
			Spot spot = spots.computeIfAbsent(room, r -> Optional.ofNullable(where(server, info))).orElse(null);
			if (spot == null) {
				continue;
			}
			Captured c = latest.get(room);
			// a held globe's ticket moves only with its cube: its holder may be a creature nobody else keeps loaded
			BlockPos keep = spot.holder != null && c != null && c.dimension == spot.level.dimension() ? c.centre : spot.centre;
			kept.put(room, GlobalPos.of(spot.level.dimension(), keep));
			if (!spot.level.isLoaded(spot.centre)) {
				continue;   // loading: the ticket below was put on it last time, or is put on it now
			}
			if (c == null || c.tick != now && due(c, spot, now, refresh)) {
				long t0 = System.nanoTime();
				BlockPos min = spot.centre.offset(-RADIUS, -RADIUS, -RADIUS);
				c = new Captured(now, spot.level.dimension(), spot.centre, min, capture(spot.level, min, room, 2 * RADIUS + 1));
				latest.put(room, c);
				captureNanos = System.nanoTime() - t0;
			}
			boolean held = spot.holder != null;
			Payloads.Outside last = sent.get(id);
			if (last == null || last.room() != room || last.held() != held
					|| c.tick == now && (!last.min().equals(c.min) || !last.area().sameContent(c.area))) {
				Payloads.Outside payload = new Payloads.Outside(room, info.size(), c.min, c.area, held);
				sent.put(id, payload);
				PocketGlobes.platform.send(player, payload);
				sentMove.remove(id);
				if (last == null || last.room() != room) {
					entityOrigin.put(id, c.min);
					sentEquipment.remove(id);   // the client drops its stand-ins with a new room
				}
			}
			List<Entity> around = creatures.computeIfAbsent(room, r -> creaturesAround(spot));
			if (!around.isEmpty() || sentEntities.getOrDefault(id, 0) > 0) {
				BlockPos origin = entityOrigin.computeIfAbsent(id, k -> sent.get(k).min());
				List<EntitySnap> snaps = new ArrayList<>(around.size());
				Map<Integer, Integer> equipped = sentEquipment.computeIfAbsent(id, k -> new HashMap<>());
				Set<Integer> present = new HashSet<>();
				for (Entity e : around) {
					EntitySnap snap = EntitySnap.of(e, origin);
					if (e instanceof LivingEntity living) {
						List<ItemStack> stacks = equipment(living, room);
						int hash = hash(stacks);
						Integer was = equipped.put(e.getId(), hash);
						if (was == null || was != hash) {
							snap = snap.withEquipment(stacks);
						}
						present.add(e.getId());
					}
					snaps.add(snap);
				}
				equipped.keySet().retainAll(present);
				sentEntities.put(id, snaps.size());
				PocketGlobes.platform.send(player, new Payloads.OutsideEntities(room, origin, now, snaps));
			}
			if (held) {
				Vec3 at = anchor(spot.holder);
				float yaw = Mth.wrapDegrees(spot.holder.yBodyRot);
				double[] told = sentMove.get(id);
				if (told == null || at.distanceToSqr(told[0], told[1], told[2]) > 1.0E-6 || Math.abs(Mth.wrapDegrees(yaw - told[3])) > 0.01) {
					sentMove.put(id, new double[] {at.x, at.y, at.z, yaw});
					PocketGlobes.platform.send(player, new Payloads.OutsideMove(room, at.x, at.y, at.z, yaw));
				}
			}
		}
		if (refresh) {
			sent.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
			sentMove.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
			entityOrigin.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
			sentEntities.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
			sentEquipment.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
		}
		updateTickets(server, kept);
	}

	/** The creatures within the area round a globe (its holder among them), nearest first, at most {@link #MAX_ENTITIES}. */
	private static List<Entity> creaturesAround(Spot spot) {
		AABB box = new AABB(spot.centre).inflate(RADIUS);
		List<Entity> found = spot.level.getEntities((Entity) null, box, e -> !e.isRemoved() && !e.isInvisible() && !e.isSpectator());
		if (found.size() > MAX_ENTITIES) {
			Vec3 c = Vec3.atCenterOf(spot.centre);
			found.sort(java.util.Comparator.comparingDouble(e -> e.distanceToSqr(c)));
			found = found.subList(0, MAX_ENTITIES);
		}
		return found;
	}

	/**
	 * What a creature holds and wears, in {@link EntitySnap#SLOTS} order. The globe of the room the player is in is left out of
	 * its holder's hand: drawn giant it would stand round the room itself, and the hand's exact place is not the globe's.
	 */
	private static List<ItemStack> equipment(LivingEntity living, int room) {
		List<ItemStack> stacks = new ArrayList<>(EntitySnap.SLOTS.length);
		for (EquipmentSlot slot : EntitySnap.SLOTS) {
			ItemStack stack = living.getItemBySlot(slot);
			Integer in = stack.get(PocketGlobes.ROOM.get());
			stacks.add(in != null && in == room ? ItemStack.EMPTY : stack.copy());
		}
		return stacks;
	}

	private static int hash(List<ItemStack> stacks) {
		int h = 1;
		for (ItemStack stack : stacks) {
			h = 31 * h + (stack.isEmpty() ? 0 : ItemStack.hashItemAndComponents(stack) * 31 + stack.getCount());
		}
		return h;
	}

	/** Whether the room's cube is taken again this tick. */
	private static boolean due(Captured c, Spot spot, int now, boolean refresh) {
		if (refresh || c.dimension != spot.level.dimension()) {
			return true;
		}
		if (spot.holder == null) {
			return !c.centre.equals(spot.centre);
		}
		return now - c.tick >= RECENTRE_TICKS && c.centre.distChessboard(spot.centre) >= RECENTRE;
	}

	/**
	 * Where a held globe is: the lowest corner of the block it would fill, placed so its room cube's middle is in the holder's
	 * hand (at their side, a little forward, at hand height).
	 */
	private static Vec3 anchor(LivingEntity holder) {
		MiniatureFrame f = MiniatureFrame.GLOBE;
		float yaw = holder.yBodyRot * Mth.DEG_TO_RAD;
		double fx = -Mth.sin(yaw), fz = Mth.cos(yaw);   // forward
		boolean main = holder.getMainHandItem().get(PocketGlobes.ROOM.get()) != null || holder.getOffhandItem().get(PocketGlobes.ROOM.get()) == null;
		HumanoidArm arm = main ? holder.getMainArm() : holder.getMainArm().getOpposite();
		double side = arm == HumanoidArm.RIGHT ? 1 : -1;   // the right of someone facing (fx, fz) is (-fz, fx)
		double half = f.roomWidth() / 2;
		Vec3 centre = holder.position().add(fx * 0.3 - fz * 0.35 * side, holder.getBbHeight() * 0.45, fz * 0.3 + fx * 0.35 * side);
		return centre.subtract(f.roomX() + half, f.roomY() + half, f.roomZ() + half);
	}

	/** The chunks a ticket keeps loaded round each globe someone is inside of, and where. */
	private record Held(GlobalPos at, List<ChunkPos> chunks) {
	}

	private static final Map<Integer, Held> tickets = new HashMap<>();

	/**
	 * Keeps the chunks round each seen globe loaded but not ticking (the world there stands still, as it does with nobody
	 * near: only its blocks are read), and lets go of the rest.
	 */
	private static void updateTickets(MinecraftServer server, Map<Integer, GlobalPos> seen) {
		tickets.entrySet().removeIf(e -> {
			if (e.getValue().at.equals(seen.get(e.getKey()))) {
				return false;
			}
			ServerLevel level = server.getLevel(e.getValue().at.dimension());
			if (level != null) {
				for (ChunkPos chunk : e.getValue().chunks) {
					level.getChunkSource().removeTicketWithRadius(PocketGlobes.OUTSIDE_TICKET.get(), chunk, 0);
				}
			}
			return true;
		});
		for (Map.Entry<Integer, GlobalPos> e : seen.entrySet()) {
			if (tickets.containsKey(e.getKey())) {
				continue;
			}
			ServerLevel level = server.getLevel(e.getValue().dimension());
			BlockPos p = e.getValue().pos();
			List<ChunkPos> chunks = new ArrayList<>();
			for (int cx = (p.getX() - RADIUS) >> 4; cx <= (p.getX() + RADIUS) >> 4; cx++) {
				for (int cz = (p.getZ() - RADIUS) >> 4; cz <= (p.getZ() + RADIUS) >> 4; cz++) {
					ChunkPos chunk = new ChunkPos(cx, cz);
					level.getChunkSource().addTicketWithRadius(PocketGlobes.OUTSIDE_TICKET.get(), chunk, 0);
					chunks.add(chunk);
				}
			}
			tickets.put(e.getKey(), new Held(e.getValue(), chunks));
		}
	}

	/**
	 * Where the room's globe is: its home when placed there (or not loaded yet), else a creature holding it in a hand (its
	 * recorded holder first), else a loaded globe holding it (one placed by a command, or whose home is not recorded yet);
	 * null when it is nowhere to be found (in a chest, on the ground, its holder gone).
	 */
	private static @Nullable Spot where(MinecraftServer server, RoomData.Room room) {
		GlobeRef home = room.home().orElse(null);
		if (home != null && home.placed().isPresent()) {
			GlobalPos at = home.placed().get();
			ServerLevel level = server.getLevel(at.dimension());
			if (level != null && (!level.isLoaded(at.pos())
					|| level.getBlockEntity(at.pos()) instanceof RoomHolder holder && holder.room() == room.id())) {
				return new Spot(level, at.pos(), null);
			}
		}
		if (home != null && home.holder().isPresent()) {
			for (ServerLevel level : server.getAllLevels()) {
				if (level.getEntity(home.holder().get()) instanceof LivingEntity living && Rooms.heldRooms(living).contains(room.id())) {
					return held(living);
				}
			}
		}
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (Rooms.heldRooms(player).contains(room.id())) {
				return held(player);
			}
		}
		for (ServerLevel level : server.getAllLevels()) {
			for (RoomHolder holder : HolderIndex.loaded(level)) {
				if (holder.room() == room.id()) {
					return new Spot(level, holder.getBlockPos(), null);
				}
			}
		}
		return null;
	}

	private static Spot held(LivingEntity holder) {
		Vec3 a = anchor(holder);
		MiniatureFrame f = MiniatureFrame.GLOBE;
		double half = f.roomWidth() / 2;
		BlockPos centre = BlockPos.containing(a.x + f.roomX() + half, a.y + f.roomY() + half, a.z + f.roomZ() + half);
		return new Spot((ServerLevel) holder.level(), centre, holder);
	}

	/** The cube of {@code size} from {@code min}, read only from chunks already loaded. */
	private static RoomSnapshot capture(ServerLevel level, BlockPos min, int room, int size) {
		int n = size * size * size;
		int[] cells = new int[n];
		byte[] light = new byte[n];
		List<BlockState> palette = new ArrayList<>();
		Map<BlockState, Integer> ids = new HashMap<>();
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		int i = 0;
		for (int y = 0; y < size; y++) {
			for (int z = 0; z < size; z++) {
				for (int x = 0; x < size; x++, i++) {
					p.set(min.getX() + x, min.getY() + y, min.getZ() + z);
					LevelChunk chunk = chunk(level, p);
					BlockState state = chunk == null || level.isOutsideBuildHeight(p) ? Blocks.AIR.defaultBlockState() : chunk.getBlockState(p);
					Integer id = ids.get(state);
					if (id == null) {
						id = palette.size();
						palette.add(state);
						ids.put(state, id);
					}
					cells[i] = id;
					light[i] = chunk == null ? 15 : (byte) (level.getBrightness(LightLayer.BLOCK, p) << 4 | level.getBrightness(LightLayer.SKY, p));
				}
			}
		}
		return new RoomSnapshot(room, size, 0, palette, cells, light, new int[0], new int[0]);
	}

	private static @Nullable LevelChunk chunk(ServerLevel level, BlockPos p) {
		return level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
	}

	public static void serverStopped() {
		tickets.clear();   // never saved: tickets go with the server
		latest.clear();
		sent.clear();
		sentMove.clear();
		entityOrigin.clear();
		sentEntities.clear();
		sentEquipment.clear();
	}

	private OutsideWatch() {
	}
}
