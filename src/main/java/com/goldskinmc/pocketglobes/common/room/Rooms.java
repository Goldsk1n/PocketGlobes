package com.goldskinmc.pocketglobes.common.room;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.globe.GlobeBlockEntity;
import com.goldskinmc.pocketglobes.common.globe.GlobeIndex;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;

/**
 * Rooms on the server: making them, going in and out (Parabox rules: each player keeps the chain of globes they went in
 * through, and leaving goes back up it), and keeping reached rooms loaded.
 *
 * <p>Loading follows the plan's loop rule: a room is kept loaded only while it is reached from outside, by a player inside
 * it or by one of its globes placed in a loaded chunk of a real dimension. A globe inside a room never loads anything, so
 * rooms that hold each other cannot keep each other loaded.
 */
public final class Rooms {
	private static final int SETTLE_TICKS = 10;
	private static final Map<UUID, Integer> lastMove = new HashMap<>();
	/** Rooms holding tickets now, by id, with the chunks they were put on. */
	private static final Map<Integer, List<ChunkPos>> ticketed = new HashMap<>();
	private static int tickCount;

	public static ServerLevel pocket(MinecraftServer server) {
		ServerLevel level = server.getLevel(PocketGlobes.POCKET);
		if (level == null) {
			throw new IllegalStateException("the pocket dimension is missing (its data pack did not load)");
		}
		return level;
	}

	public static BlockPos origin(int id) {
		return new BlockPos(RoomLayout.originX(id), RoomLayout.FLOOR_Y, RoomLayout.originZ(id));
	}

	/** Makes a room: a grass floor inside an unbreakable floor, and the walls and roof the player leaves through. */
	public static RoomData.Room create(MinecraftServer server, int size) {
		RoomData.Room room = RoomData.get(server).create(size);
		ServerLevel level = pocket(server);
		BlockPos o = origin(room.id());
		BlockState floor = PocketGlobes.ROOM_FLOOR.get().defaultBlockState();
		BlockState wall = PocketGlobes.ROOM_WALL.get().defaultBlockState();
		int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		for (int x = -1; x <= size; x++) {
			for (int z = -1; z <= size; z++) {
				level.setBlock(p.set(o.getX() + x, o.getY() - 1, o.getZ() + z), floor, flags);
				boolean edge = x < 0 || z < 0 || x == size || z == size;
				for (int y = 0; y < size; y++) {
					BlockState state = edge ? wall : y == 0 ? Blocks.GRASS_BLOCK.defaultBlockState() : Blocks.AIR.defaultBlockState();
					level.setBlock(p.set(o.getX() + x, o.getY() + y, o.getZ() + z), state, flags);
				}
				level.setBlock(p.set(o.getX() + x, o.getY() + size, o.getZ() + z), wall, flags);
			}
		}
		PocketGlobes.LOG.info("made room {} ({}³) at {}", room.id(), size, o.toShortString());
		return room;
	}

	/** The room this position in the pocket dimension belongs to, if any. */
	public static Optional<RoomData.Room> roomAt(MinecraftServer server, BlockPos pos) {
		int id = RoomLayout.roomAt(pos.getX(), pos.getZ());
		return id < 0 ? Optional.empty() : RoomData.get(server).room(id);
	}

	/**
	 * Takes an entity into a room through a globe. It arrives on the side of the room it came from (Parabox: going into a
	 * box from the south puts you at its south edge), facing in.
	 */
	public static boolean enter(ServerPlayer player, GlobeRef globe, Vec3 globeCentre, int roomId) {
		MinecraftServer server = player.level().getServer();
		RoomData data = RoomData.get(server);
		Optional<RoomData.Room> found = data.room(roomId);
		if (found.isEmpty() || !settled(player)) {
			return false;
		}
		RoomData.Room room = found.get();
		Direction from = Direction.getApproximateNearest(player.getX() - globeCentre.x, 0, player.getZ() - globeCentre.z);
		if (from.getAxis().isVertical()) {
			from = Direction.SOUTH;
		}
		ServerLevel level = pocket(server);
		Vec3 arrival = arrival(level, room, from);
		data.push(player.getUUID(), new RoomData.Step(globe, roomId));
		data.setHome(roomId, globe);
		float yaw = from.getOpposite().toYRot();
		teleport(player, new TeleportTransition(level, arrival, Vec3.ZERO, yaw, 0, TeleportTransition.DO_NOTHING));
		return true;
	}

	/** Where someone coming in from a side stands: the middle of that edge, on top of whatever is built there. */
	private static Vec3 arrival(ServerLevel level, RoomData.Room room, Direction from) {
		int s = room.size();
		double lx = s / 2.0 + from.getStepX() * (s / 2.0 - 0.5);
		double lz = s / 2.0 + from.getStepZ() * (s / 2.0 - 0.5);
		BlockPos o = origin(room.id());
		int bx = o.getX() + (int) Math.floor(lx);
		int bz = o.getZ() + (int) Math.floor(lz);
		int y = 0;
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		for (int ly = s - 2; ly >= 0; ly--) {
			if (!level.getBlockState(p.set(bx, o.getY() + ly, bz)).getCollisionShape(level, p).isEmpty()) {
				y = ly + 1;
				break;
			}
		}
		return new Vec3(o.getX() + lx, o.getY() + Math.min(y, s - 2), o.getZ() + lz);
	}

	/**
	 * Takes a player out of the room they are in, by the side they walked out of, back to the globe they came in through:
	 * beside it on that side. With no chain (it was lost, or they were put in by command), the room's home globe; failing
	 * that, their respawn point.
	 */
	public static void leave(ServerPlayer player, Direction side) {
		MinecraftServer server = player.level().getServer();
		RoomData data = RoomData.get(server);
		Optional<RoomData.Step> step = data.pop(player.getUUID());
		Optional<GlobeRef> globe = step.map(RoomData.Step::globe);
		if (globe.isEmpty()) {
			globe = roomAt(server, player.blockPosition()).flatMap(RoomData.Room::home);
		}
		Optional<TeleportTransition> out = globe.flatMap(g -> beside(server, g, side, player));
		teleport(player, out.orElseGet(() -> player.findRespawnPositionAndUseSpawnBlock(false, TeleportTransition.DO_NOTHING)));
	}

	/** Beside a globe, on the given side if there is room there, else on any side or on top. */
	private static Optional<TeleportTransition> beside(MinecraftServer server, GlobeRef globe, Direction side, Entity who) {
		if (globe.placed().isPresent()) {
			GlobalPos at = globe.placed().get();
			ServerLevel level = server.getLevel(at.dimension());
			if (level == null) {
				return Optional.empty();
			}
			BlockPos pos = at.pos();
			Direction[] order = {side, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.UP};
			for (Direction d : order) {
				BlockPos feet = pos.relative(d);
				if (d != Direction.UP && !fits(level, feet)) {
					feet = feet.below();   // a step down off a ledge is fine
					if (!fits(level, feet) || level.getBlockState(feet.below()).getCollisionShape(level, feet.below()).isEmpty()) {
						continue;
					}
				}
				if (fits(level, feet)) {
					float yaw = d.getAxis().isHorizontal() ? d.toYRot() : who.getYRot();
					return Optional.of(new TeleportTransition(level, Vec3.atBottomCenterOf(feet), Vec3.ZERO, yaw, who.getXRot(), TeleportTransition.DO_NOTHING));
				}
			}
			return Optional.empty();
		}
		UUID holderId = globe.holder().orElseThrow();
		for (ServerLevel level : server.getAllLevels()) {
			Entity holder = level.getEntity(holderId);
			if (holder != null) {
				Vec3 front = holder.position().add(holder.getLookAngle().multiply(1, 0, 1).normalize());
				return Optional.of(new TeleportTransition(level, front, Vec3.ZERO, holder.getYRot() + 180, 0, TeleportTransition.DO_NOTHING));
			}
		}
		return Optional.empty();
	}

	private static boolean fits(Level level, BlockPos feet) {
		return level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()
				&& level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty();
	}

	private static void teleport(ServerPlayer player, TeleportTransition transition) {
		lastMove.put(player.getUUID(), player.level().getServer().getTickCount());
		player.teleport(transition);
		transition.newLevel().playSound(null, BlockPos.containing(transition.position()), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.0F, 1.4F);
	}

	private static boolean settled(ServerPlayer player) {
		Integer last = lastMove.get(player.getUUID());
		return last == null || player.level().getServer().getTickCount() - last >= SETTLE_TICKS;
	}

	public static void tick(MinecraftServer server) {
		tickCount++;
		ServerLevel pocket = server.getLevel(PocketGlobes.POCKET);
		if (pocket == null) {
			return;
		}
		// Walking out of a room
		for (ServerPlayer player : List.copyOf(pocket.players())) {   // leaving takes them out of this list
			if (player.isSpectator() || !settled(player)) {
				continue;
			}
			int id = RoomLayout.roomAt(player.getBlockX(), player.getBlockZ());
			Optional<RoomData.Room> room = id < 0 ? Optional.empty() : RoomData.get(server).room(id);
			if (room.isEmpty()) {
				continue;
			}
			BlockPos o = origin(id);
			int side = RoomLayout.exitSide(room.get().size(), player.getX() - o.getX(), player.getY() - o.getY(), player.getZ() - o.getZ());
			if (side > 0) {
				leave(player, Direction.from3DDataValue(side));
			}
		}
		if (tickCount % 20 == 0) {
			updateTickets(server, pocket);
		}
	}

	/** The rooms reached from outside get a ticket; the rest lose theirs. Never saved: worked out again every second. */
	private static void updateTickets(MinecraftServer server, ServerLevel pocket) {
		RoomData data = RoomData.get(server);
		Set<Integer> reached = new HashSet<>();
		for (ServerPlayer player : pocket.players()) {
			int id = RoomLayout.roomAt(player.getBlockX(), player.getBlockZ());
			if (id >= 0) {
				reached.add(id);
			}
		}
		for (ServerLevel level : server.getAllLevels()) {
			if (level == pocket) {
				continue;   // a globe inside a room never loads anything: no room can keep itself loaded
			}
			for (GlobeBlockEntity globe : GlobeIndex.loaded(level)) {
				if (globe.room() > 0 && level.shouldTickBlocksAt(globe.getBlockPos())) {
					reached.add(globe.room());
				}
			}
		}
		// Carried globes reach their room as placed ones do
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (player.level() != pocket) {
				for (int room : heldRooms(player)) {
					reached.add(room);
				}
			}
		}
		reached.removeIf(id -> data.room(id).isEmpty());
		ticketed.entrySet().removeIf(e -> {
			if (!reached.contains(e.getKey())) {
				for (ChunkPos chunk : e.getValue()) {
					pocket.getChunkSource().removeTicketWithRadius(PocketGlobes.ROOM_TICKET.get(), chunk, TICKET_RADIUS);
				}
				return true;
			}
			return false;
		});
		for (int id : reached) {
			if (!ticketed.containsKey(id)) {
				List<ChunkPos> chunks = interiorChunks(id, data.room(id).orElseThrow().size());
				for (ChunkPos chunk : chunks) {
					pocket.getChunkSource().addTicketWithRadius(PocketGlobes.ROOM_TICKET.get(), chunk, TICKET_RADIUS);
				}
				ticketed.put(id, chunks);
			}
		}
	}

	/**
	 * A ticket's radius is counted down from the level that only keeps a chunk loaded: radius 1 gives its centre block ticks
	 * but no entity ticks, radius 2 entity ticks too. So every chunk of the interior gets a radius-2 ticket of its own (a 32³
	 * room spans 2x2 chunks).
	 */
	private static final int TICKET_RADIUS = 2;

	static List<ChunkPos> interiorChunks(int id, int size) {
		BlockPos o = origin(id);
		List<ChunkPos> chunks = new ArrayList<>();
		for (int cx = o.getX() >> 4; cx <= (o.getX() + size - 1) >> 4; cx++) {
			for (int cz = o.getZ() >> 4; cz <= (o.getZ() + size - 1) >> 4; cz++) {
				chunks.add(new ChunkPos(cx, cz));
			}
		}
		return chunks;
	}

	public static Set<Integer> ticketedRooms() {
		return Set.copyOf(ticketed.keySet());
	}

	/** The rooms of the globes this entity holds in either hand. */
	public static Set<Integer> heldRooms(LivingEntity entity) {
		Set<Integer> rooms = new HashSet<>();
		for (var hand : net.minecraft.world.InteractionHand.values()) {
			Integer room = entity.getItemInHand(hand).get(PocketGlobes.ROOM.get());
			if (room != null && room > 0) {
				rooms.add(room);
			}
		}
		return rooms;
	}

	/** Forgets per-server state when a server stops (singleplayer opens a new one each time). */
	public static void serverStopped() {
		lastMove.clear();
		ticketed.clear();
	}

	private Rooms() {
	}
}
