package com.goldskinmc.pocketglobes.common.room;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.holder.HolderIndex;
import com.goldskinmc.pocketglobes.common.holder.RoomHolder;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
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
import net.minecraft.util.Mth;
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
import net.minecraft.world.phys.AABB;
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

	/** Makes a room: empty space over an unbreakable floor, inside the walls and roof the player leaves through. */
	public static RoomData.Room create(MinecraftServer server, int size) {
		if (!RoomLayout.validSize(size)) {
			throw new IllegalArgumentException("a room is whole chunk sections less its shell: sizes " + java.util.Arrays.toString(RoomLayout.SIZES) + ", not " + size);
		}
		RoomData.Room room = RoomData.get(server).create(size);
		// a new room starts as empty space over its floor (owner, Dec 15): no grass or dirt layer
		build(pocket(server), origin(room.id()), size, Blocks.AIR.defaultBlockState());
		PocketGlobes.LOG.info("made room {} ({}³) at {}", room.id(), size, origin(room.id()).toShortString());
		return room;
	}

	private static void build(ServerLevel level, BlockPos o, int size, BlockState ground) {
		BlockState floor = PocketGlobes.ROOM_FLOOR.get().defaultBlockState();
		BlockState wall = PocketGlobes.ROOM_WALL.get().defaultBlockState();
		BlockState frame = PocketGlobes.ROOM_FRAME.get().defaultBlockState();
		int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		for (int x = -1; x <= size; x++) {
			for (int z = -1; z <= size; z++) {
				level.setBlock(p.set(o.getX() + x, o.getY() - 1, o.getZ() + z), floor, flags);
				boolean edgeX = x < 0 || x == size, edgeZ = z < 0 || z == size, edge = edgeX || edgeZ;
				for (int y = 0; y < size; y++) {
					// a post up each corner, glass between
					BlockState state = edgeX && edgeZ ? frame : edge ? wall : y == 0 ? ground : Blocks.AIR.defaultBlockState();
					level.setBlock(p.set(o.getX() + x, o.getY() + y, o.getZ() + z), state, flags);
				}
				// the roof: a rail round its edge, glass inside it
				level.setBlock(p.set(o.getX() + x, o.getY() + size, o.getZ() + z), edge ? frame : wall, flags);
			}
		}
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
		return enter(player, globe, roomId, sideOf(player, globeCentre), RoomShape.CORE);
	}

	/** The side of a globe someone stands on, level: the side of the room they come in by. */
	private static Direction sideOf(Entity entity, Vec3 globeCentre) {
		Direction from = Direction.getApproximateNearest(entity.getX() - globeCentre.x, 0, entity.getZ() - globeCentre.z);
		return from.getAxis().isVertical() ? Direction.SOUTH : from;
	}

	private static boolean enter(ServerPlayer player, GlobeRef globe, int roomId, Direction from, int section) {
		MinecraftServer server = player.level().getServer();
		RoomData data = RoomData.get(server);
		Optional<RoomData.Room> found = data.room(roomId);
		if (found.isEmpty() || !settled(player) || com.goldskinmc.pocketglobes.common.swap.Swap.roomBusy(roomId)) {
			return false;
		}
		RoomData.Room room = found.get();
		ServerLevel level = pocket(server);
		Vec3 arrival = arrival(level, room, from, section);
		ParaboxRules.Place here = placeOf(player);
		if (here == ParaboxRules.Place.OUTSIDE) {
			data.setLastOutside(player.getUUID(), GlobalPos.of(player.level().dimension(), player.blockPosition()));
		}
		globe = GlobeTrail.identify(server, globe, roomId);   // the way out follows this very globe
		data.setChain(player.getUUID(), fromRules(ParaboxRules.enter(toRules(data.chain(player.getUUID())), here, globe, roomId)));
		data.setHome(roomId, globe);
		float yaw = from.getOpposite().toYRot();
		teleport(player, new TeleportTransition(level, arrival, Vec3.ZERO, yaw, 0, TeleportTransition.DO_NOTHING));
		return true;
	}

	/** The longest flight into a globe's miniature before its player is moved in: 1.2 s ({@link Transitions#FULL}). */
	public static final int ZOOM_TICKS = 24;
	/** How far a player may wander while flying in before the flight is called off. */
	private static final double ZOOM_LEAVE = 3;

	/** A player flying into a placed globe: moved in at {@code due}, by the side they stood on when they asked. */
	private record Flight(GlobalPos globe, int room, Direction side, Vec3 from, int due, int section) {
	}

	private static final Map<UUID, Flight> flights = new HashMap<>();

	/**
	 * Going into a placed globe the seamless way: the player's camera flies into its miniature ({@link Payloads.Zoom}) and
	 * they are moved in as it ends, {@link #ZOOM_TICKS} later, so the room they arrive in is the miniature they flew into.
	 * The world round the globe is sent ahead meanwhile ({@link #flyingInto}).
	 */
	public static boolean zoomInto(ServerPlayer player, GlobalPos globe, Vec3 globeCentre, int roomId) {
		return zoomInto(player, globe, globeCentre, roomId, RoomShape.CORE);
	}

	/**
	 * As above, through one of the blocks of a room of several sections: {@code globe} is its globe, {@code blockCentre} the
	 * middle of the block used, {@code section} that block's section, where the player arrives (Dec 12).
	 */
	public static boolean zoomInto(ServerPlayer player, GlobalPos globe, Vec3 globeCentre, int roomId, int section) {
		if (flights.containsKey(player.getUUID())) {
			return true;
		}
		MinecraftServer server = player.level().getServer();
		Optional<RoomData.Room> found = RoomData.get(server).room(roomId);
		if (found.isEmpty() || !settled(player) || com.goldskinmc.pocketglobes.common.swap.Swap.roomBusy(roomId)) {
			return false;   // a room being swapped over ticks is frozen until it is done (Dec 14)
		}
		Direction side = sideOf(player, globeCentre);
		if (!found.get().shape().has(section)) {
			section = RoomShape.CORE;
		}
		Vec3 arrival = arrival(pocket(server), found.get(), side, section);
		BlockPos o = origin(roomId);
		int ticks = Transitions.of(player).inTicks;   // the player's own choice of transition
		flights.put(player.getUUID(), new Flight(globe, roomId, side, player.position(), tickCount + ticks, section));
		PocketGlobes.platform.send(player, new Payloads.Zoom(roomId, globe.pos(), arrival.x - o.getX(), arrival.y - o.getY(), arrival.z - o.getZ(),
				side.getOpposite().toYRot(), ticks, Optional.empty()));
		return true;
	}

	/** The room a player outside is flying into, or -1. */
	public static int flyingInto(UUID player) {
		Flight f = flights.get(player);
		return f == null ? -1 : f.room();
	}

	/** Moves in the players whose flight ended; calls off the flights of those who left, died or lost the globe. */
	private static void flights(MinecraftServer server) {
		for (Map.Entry<UUID, Flight> e : List.copyOf(flights.entrySet())) {
			Flight f = e.getValue();
			ServerPlayer player = server.getPlayerList().getPlayer(e.getKey());
			ServerLevel level = server.getLevel(f.globe().dimension());
			boolean gone = player == null || !player.isAlive() || level == null || player.level() != level
					|| player.position().distanceTo(f.from()) > ZOOM_LEAVE || !(level.getBlockEntity(f.globe().pos()) instanceof RoomHolder);
			if (gone) {
				flights.remove(e.getKey());
				if (player != null) {
					PocketGlobes.platform.send(player, new Payloads.Zoom(f.room(), f.globe().pos(), 0, 0, 0, 0, 0, Optional.empty()));
				}
			} else if (tickCount >= f.due()) {
				flights.remove(e.getKey());
				if (!enter(player, GlobeRef.placed(f.globe()), f.room(), f.side(), f.section())) {
					PocketGlobes.platform.send(player, new Payloads.Zoom(f.room(), f.globe().pos(), 0, 0, 0, 0, 0, Optional.empty()));
				}
			}
		}
	}

	/** Where someone coming in from a side stands: the middle of that edge, on top of whatever is built there. */
	private static Vec3 arrival(ServerLevel level, RoomData.Room room, Direction from, int section) {
		int s = room.size();
		RoomShape shape = room.shape();
		int ox = 16 * RoomShape.x(section), oy = 16 * RoomShape.y(section), oz = 16 * RoomShape.z(section);
		double lx = ox + s / 2.0 + from.getStepX() * (s / 2.0 - 0.5);
		double lz = oz + s / 2.0 + from.getStepZ() * (s / 2.0 - 0.5);
		BlockPos o = origin(room.id());
		int bx = o.getX() + (int) Math.floor(lx);
		int bz = o.getZ() + (int) Math.floor(lz);
		// on whatever is built there; in a section with open floor, on what is below it (down to the room's bottom)
		int bottom = shape.single() ? 0 : 16 * shape.minY;
		int y = oy;
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		for (int ly = oy + s - 2; ly >= bottom; ly--) {
			if (!shape.room((int) Math.floor(lx), ly, (int) Math.floor(lz))) {
				if (ly < oy) {
					y = ly + 1;   // the floor of a section below
					break;
				}
				continue;
			}
			if (!level.getBlockState(p.set(bx, o.getY() + ly, bz)).getCollisionShape(level, p).isEmpty()) {
				y = ly + 1;
				break;
			}
			y = ly;
		}
		return new Vec3(o.getX() + lx, o.getY() + Math.min(y, oy + s - 2), o.getZ() + lz);
	}

	/**
	 * Takes a player out of the room they are in, by the side they walked out of (Parabox rules, {@link ParaboxRules#leave}):
	 * back up their chain to the globe they came in through, beside it on that side. A globe that is gone or walled in is
	 * climbed past; with no chain, the room's home globe; a room whose homes never reach the real world is a paradox and
	 * leads to the infinity room; anything else falls back to where they last stood in a real dimension, else their spawn.
	 */
	public static void leave(ServerPlayer player, Direction side) {
		leave(player, side, -1);
	}

	private static void leave(ServerPlayer player, Direction side, int sectionAsked) {
		MinecraftServer server = player.level().getServer();
		RoomData data = RoomData.get(server);
		int current = RoomLayout.roomAt(player.getBlockX(), player.getBlockZ());
		int section = sectionAsked >= 0 && shapeOf(server, current).has(sectionAsked) ? sectionAsked : sectionLeft(server, current, player, side);
		ParaboxRules.World<GlobeRef> world = world(server, side, player, current, section);
		ParaboxRules.Resolution<GlobeRef> where = ParaboxRules.leave(toRules(data.chain(player.getUUID())), current, world);
		data.setChain(player.getUUID(), fromRules(where.chain()));
		TeleportTransition out = switch (where) {
			case ParaboxRules.Resolution.Arrive<GlobeRef> a -> beside(server, a.globe(), side, player, sectionBeside(server, a.globe(), current, section)).orElse(null);
			case ParaboxRules.Resolution.Infinity<GlobeRef> i -> {
				PocketGlobes.LOG.info("{} reached the infinity room: {}", player.getScoreboardName(), i.why());
				yield new TeleportTransition(pocket(server), infinity(server), Vec3.ZERO, player.getYRot(), 0, TeleportTransition.DO_NOTHING);
			}
			case ParaboxRules.Resolution.Fallback<GlobeRef> f -> {
				PocketGlobes.LOG.debug("{} falls back to the real world: {}", player.getScoreboardName(), f.why());
				yield fallback(server, player);
			}
		};
		if (out != null && where instanceof ParaboxRules.Resolution.Arrive<GlobeRef> a && a.globe().placed().isPresent() && !a.globe().stored()) {
			// the camera flies out of the globe's miniature (Payloads.ZoomOut); sent before the move, so it comes first
			GlobalPos at = a.globe().placed().get();
			BlockPos o = origin(current);
			PocketGlobes.platform.send(player, new Payloads.ZoomOut(current, at.pos(), out.newLevel().getBlockState(at.pos()),
					player.position().subtract(o.getX(), o.getY(), o.getZ()), out.position(), Transitions.of(player).outTicks));
		}
		teleport(player, out != null ? out : fallback(server, player));
	}

	/** The walk-out rule each player was last sent; a player object that is new (joined again) is told again. */
	private static final Map<ServerPlayer, Boolean> toldWalkOut = new java.util.WeakHashMap<>();

	/**
	 * A player asked to leave their room by a side: held use on its glass, or the leave key ({@link Payloads.Leave}). Done
	 * only for a player standing in a room who has settled since they last moved; the floor is no way out.
	 */
	public static boolean leaveBy(ServerPlayer player, int side) {
		return leaveBy(player, side, -1);
	}

	/**
	 * As above; {@code section} (packed, or -1) is the section of a room of several sections whose glass the hold opened,
	 * where the player comes out (beside its block), wherever in the room they stand.
	 */
	public static boolean leaveBy(ServerPlayer player, int side, int section) {
		MinecraftServer server = player.level().getServer();
		if (player.level().dimension() != PocketGlobes.POCKET || player.isSpectator() || !settled(player) || side < 1 || side > 5
				|| flights.containsKey(player.getUUID())) {
			return false;
		}
		int id = RoomLayout.roomAt(player.getBlockX(), player.getBlockZ());
		boolean known = id == ParaboxRules.INFINITY_ROOM || id > 0 && RoomData.get(server).room(id).isPresent();
		if (!known) {
			return false;
		}
		leave(player, Direction.from3DDataValue(side), section);
		return true;
	}

	/** Where the rules' world questions are answered: where a globe is, a room's home, and whether there is room beside a globe. */
	private static ParaboxRules.World<GlobeRef> world(MinecraftServer server, Direction side, ServerPlayer who, int current, int section) {
		RoomData data = RoomData.get(server);
		return new ParaboxRules.World<>() {
			@Override
			public Optional<ParaboxRules.Place> whereIs(GlobeRef globe) {
				return Rooms.whereIs(server, globe);
			}

			@Override
			public Optional<GlobeRef> home(int room) {
				return data.room(room).flatMap(RoomData.Room::home);
			}

			@Override
			public boolean canArriveBeside(GlobeRef globe) {
				return beside(server, globe, side, who, sectionBeside(server, globe, current, section)).isPresent();
			}
		};
	}

	/**
	 * Where a globe is now, or empty when it is gone. A placed globe in an unloaded chunk is taken to be still there (leaving
	 * then loads the chunk); a held one is wherever its holder is, while they still hold a globe.
	 */
	public static Optional<ParaboxRules.Place> whereIs(MinecraftServer server, GlobeRef globe) {
		if (!GlobeTrail.stillThere(server, globe)) {
			return Optional.empty();   // gone, a globe whose room moved to another globe, or not the globe this was
		}
		if (globe.placed().isPresent()) {
			GlobalPos at = globe.placed().get();
			ServerLevel level = server.getLevel(at.dimension());
			return level == null ? Optional.empty() : Optional.of(placeOf(level, at.pos()));
		}
		Entity holder = GlobeTrail.entity(server, globe.holder().orElseThrow());
		return holder == null ? Optional.empty() : Optional.of(placeOf(holder.level(), holder.blockPosition()));
	}

	private static ParaboxRules.Place placeOf(Entity entity) {
		return placeOf(entity.level(), entity.blockPosition());
	}

	private static ParaboxRules.Place placeOf(Level level, BlockPos pos) {
		if (level.dimension() != PocketGlobes.POCKET) {
			return ParaboxRules.Place.OUTSIDE;
		}
		int id = RoomLayout.roomAt(pos.getX(), pos.getZ());
		return id < 0 ? ParaboxRules.Place.OUTSIDE : ParaboxRules.Place.inside(id);
	}

	/** Where they last stood in a real dimension, else their respawn point. */
	private static TeleportTransition fallback(MinecraftServer server, ServerPlayer player) {
		Optional<GlobalPos> last = RoomData.get(server).lastOutside(player.getUUID());
		if (last.isPresent()) {
			ServerLevel level = server.getLevel(last.get().dimension());
			if (level != null) {
				BlockPos feet = last.get().pos();
				for (int up = 0; up < 8 && !fits(level, feet); up++) {
					feet = feet.above();
				}
				return new TeleportTransition(level, Vec3.atBottomCenterOf(feet), Vec3.ZERO, player.getYRot(), 0, TeleportTransition.DO_NOTHING);
			}
		}
		return player.findRespawnPositionAndUseSpawnBlock(false, TeleportTransition.DO_NOTHING);
	}

	private static List<ParaboxRules.Step<GlobeRef>> toRules(List<RoomData.Step> chain) {
		return chain.stream().map(s -> new ParaboxRules.Step<>(s.globe(), s.room())).toList();
	}

	private static List<RoomData.Step> fromRules(List<ParaboxRules.Step<GlobeRef>> chain) {
		return chain.stream().map(s -> new RoomData.Step(s.globe(), s.room())).toList();
	}

	/** The infinity room's size: where paradoxes lead. Built the first time someone lands there. */
	public static final int INFINITY_SIZE = RoomLayout.SIZE;

	/** Builds the infinity room if it is not there yet, and gives where someone lands in it: the middle of its floor. */
	private static Vec3 infinity(MinecraftServer server) {
		ServerLevel level = pocket(server);
		BlockPos o = origin(ParaboxRules.INFINITY_ROOM);
		if (!level.getBlockState(o.below()).is(PocketGlobes.ROOM_FLOOR.get())) {
			build(level, o, INFINITY_SIZE, Blocks.END_STONE.defaultBlockState());
			PocketGlobes.LOG.info("made the infinity room at {}", o.toShortString());
		}
		return Vec3.atBottomCenterOf(o.offset(INFINITY_SIZE / 2, 1, INFINITY_SIZE / 2));
	}

	/**
	 * Beside a globe, on the given side if there is room there, else on any side or on top: next to the middle of the side of
	 * the blocks its holder takes up ({@link RoomHolder#bounds()}; one block for a globe).
	 */
	private static Optional<TeleportTransition> beside(MinecraftServer server, GlobeRef globe, Direction side, Entity who, int section) {
		if (globe.placed().isPresent()) {
			GlobalPos at = globe.placed().get();
			ServerLevel level = server.getLevel(at.dimension());
			if (level == null) {
				return Optional.empty();
			}
			BlockPos pos = at.pos();
			AABB box = section != RoomShape.CORE ? new AABB(pos.offset(RoomShape.x(section), RoomShape.y(section), RoomShape.z(section)))
					: level.getBlockEntity(pos) instanceof RoomHolder holder ? holder.bounds() : new AABB(pos);
			BlockPos min = BlockPos.containing(box.minX, box.minY, box.minZ);
			BlockPos max = BlockPos.containing(box.maxX - 1e-4, box.maxY - 1e-4, box.maxZ - 1e-4);
			Direction[] order = {side, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.UP};
			for (Direction d : order) {
				BlockPos feet = outside(min, max, d);
				if (d != Direction.UP && !fits(level, feet)) {
					feet = feet.below();   // a step down off a ledge is fine
					if (!fits(level, feet) || level.getBlockState(feet.below()).getCollisionShape(level, feet.below()).isEmpty()) {
						continue;
					}
				}
				if (fits(level, feet)) {
					// down onto the ground beside a globe standing on something, up to 4 blocks: set down at the globe's
					// height the player dropped during the flight out (Dec 13, owner: like falling through the world)
					for (int i = 0; i < 4 && d != Direction.UP && level.getBlockState(feet.below()).getCollisionShape(level, feet.below()).isEmpty()
							&& fits(level, feet.below()); i++) {
						feet = feet.below();
					}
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

	/**
	 * The section of their room a player leaves from (Dec 12: rooms of several sections): the one they stand in, or for one
	 * walking out through the glass the one they walked out of. The globe's own for a room of one section.
	 */
	private static int sectionLeft(MinecraftServer server, int room, ServerPlayer player, Direction side) {
		RoomShape shape = shapeOf(server, room);
		if (shape.single()) {
			return RoomShape.CORE;
		}
		BlockPos o = origin(room);
		double lx = player.getX() - o.getX(), ly = player.getY() - o.getY(), lz = player.getZ() - o.getZ();
		int at = RoomShape.sectionAt(lx, ly, lz);
		if (!shape.has(at)) {
			// out through the glass: the block they came from
			at = RoomShape.sectionAt(lx - side.getStepX(), ly - side.getStepY(), lz - side.getStepZ());
		}
		return shape.has(at) ? at : RoomShape.CORE;
	}

	/** The section to land beside: the one left from when the globe left by opens the room left, its own block otherwise. */
	private static int sectionBeside(MinecraftServer server, GlobeRef globe, int current, int section) {
		if (section == RoomShape.CORE || globe.placed().isEmpty()) {
			return RoomShape.CORE;
		}
		GlobalPos at = globe.placed().get();
		ServerLevel level = server.getLevel(at.dimension());
		return level != null && level.getBlockEntity(at.pos()) instanceof com.goldskinmc.pocketglobes.common.globe.GlobeBlockEntity g && g.room() == current
				? section : RoomShape.CORE;
	}

	/** A room's sections: its globe's alone for most rooms, and for the infinity room and rooms not known. */
	public static RoomShape shapeOf(MinecraftServer server, int room) {
		return room <= 0 ? RoomShape.SINGLE : RoomData.get(server).room(room).map(RoomData.Room::shape).orElse(RoomShape.SINGLE);
	}

	/**
	 * Gives a room's pocket blocks a new shape: opens the shell between sections now joined, builds it where a section came
	 * or went (posts, rails, glass and floor by {@link RoomShape#kind}) and clears a section taken off (only ever taken off
	 * empty). Blocks the room holds are never touched: only shell blocks become air.
	 */
	public static void reshape(ServerLevel level, int room, RoomShape before, RoomShape after) {
		BlockState floor = PocketGlobes.ROOM_FLOOR.get().defaultBlockState();
		BlockState wall = PocketGlobes.ROOM_WALL.get().defaultBlockState();
		BlockState frame = PocketGlobes.ROOM_FRAME.get().defaultBlockState();
		BlockState air = Blocks.AIR.defaultBlockState();
		int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
		BlockPos o = origin(room);
		int x0 = 16 * Math.min(before.minX, after.minX) - 1, x1 = 16 * Math.max(before.maxX, after.maxX) + 14;
		int y0 = 16 * Math.min(before.minY, after.minY) - 1, y1 = 16 * Math.max(before.maxY, after.maxY) + 14;
		int z0 = 16 * Math.min(before.minZ, after.minZ) - 1, z1 = 16 * Math.max(before.maxZ, after.maxZ) + 14;
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		int changed = 0;
		for (int y = y0; y <= y1; y++) {
			for (int z = z0; z <= z1; z++) {
				for (int x = x0; x <= x1; x++) {
					RoomShape.Kind was = before.kind(x, y, z), now = after.kind(x, y, z);
					if (was == now) {
						continue;
					}
					p.set(o.getX() + x, o.getY() + y, o.getZ() + z);
					BlockState current = level.getBlockState(p);
					BlockState target = switch (now) {
						case FLOOR -> floor;
						case FRAME -> frame;
						case GLASS -> wall;
						// a newly opened cell is empty space, as a new globe's room is (owner, Dec 15: no ground layer)
						case ROOM -> current.getBlock() instanceof RoomShellBlock ? air : current;
						// a section taken off (only ever empty): its ground layer goes with it
						case NONE -> current.getBlock() instanceof RoomShellBlock || startingGround(before, x, y, z, current) ? air : current;
					};
					if (target != current) {
						level.setBlock(p, target, flags);
						changed++;
					}
				}
			}
		}
		PocketGlobes.LOG.info("room {} reshaped from {} to {}: {} blocks changed", room, before, after, changed);
	}

	/**
	 * Whether a block is the ground layer sections started with until Dec 15: grass (or the dirt it turns to under something)
	 * on the floor of a section with nothing below it. Rooms made since start empty, but older rooms keep that layer, and it
	 * still does not count as something in the room when a section is taken off.
	 */
	public static boolean startingGround(RoomShape shape, int x, int y, int z, BlockState state) {
		return shape.room(x, y, z) && shape.kind(x, y - 1, z) == RoomShape.Kind.FLOOR && (state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT));
	}

	/** The block just past the middle of the box's side {@code d}, at its bottom (on top for UP): {@code pos.relative(d)} for one block. */
	static BlockPos outside(BlockPos min, BlockPos max, Direction d) {
		int cx = Math.floorDiv(min.getX() + max.getX(), 2), cz = Math.floorDiv(min.getZ() + max.getZ(), 2);
		return switch (d) {
			case EAST -> new BlockPos(max.getX() + 1, min.getY(), cz);
			case WEST -> new BlockPos(min.getX() - 1, min.getY(), cz);
			case SOUTH -> new BlockPos(cx, min.getY(), max.getZ() + 1);
			case NORTH -> new BlockPos(cx, min.getY(), min.getZ() - 1);
			case UP -> new BlockPos(cx, max.getY() + 1, cz);
			case DOWN -> new BlockPos(cx, min.getY() - 1, cz);
		};
	}

	private static boolean fits(Level level, BlockPos feet) {
		return level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()
				&& level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty();
	}

	public static void teleport(ServerPlayer player, TeleportTransition transition) {
		lastMove.put(player.getUUID(), player.level().getServer().getTickCount());
		player.teleport(transition);
		transition.newLevel().playSound(null, BlockPos.containing(transition.position()), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 1.0F, 1.4F);
	}

	public static boolean settled(ServerPlayer player) {
		Integer last = lastMove.get(player.getUUID());
		return last == null || player.level().getServer().getTickCount() - last >= SETTLE_TICKS;
	}

	public static void tick(MinecraftServer server) {
		tickCount++;
		com.goldskinmc.pocketglobes.common.globe.Assemblies.tickResends();
		flights(server);
		ServerLevel pocket = server.getLevel(PocketGlobes.POCKET);
		if (pocket == null) {
			return;
		}
		boolean walkOut = com.goldskinmc.pocketglobes.common.swap.SwapSettings.get(server).walkOut();
		RoomShellBlock.serverWalkOut = walkOut;
		for (ServerPlayer player : pocket.players()) {   // their collision must agree with ours: told on arrival and on change
			if (!Boolean.valueOf(walkOut).equals(toldWalkOut.get(player))) {
				toldWalkOut.put(player, walkOut);
				PocketGlobes.platform.send(player, new Payloads.Rules(walkOut));
			}
		}
		// A player in no known room (saved inside a room of an older layout, refused since: RoomData.LAYOUT, Dec 11) would fall
		// through the empty pocket: sent where they last stood in a real dimension, else their spawn
		if (tickCount % 10 == 0) {
			RoomData data = RoomData.get(server);
			for (ServerPlayer player : List.copyOf(pocket.players())) {
				int id = RoomLayout.roomAt(player.getBlockX(), player.getBlockZ());
				int size = id == ParaboxRules.INFINITY_ROOM ? INFINITY_SIZE : id < 0 ? 0 : data.room(id).map(RoomData.Room::size).orElse(0);
				RoomShape shape = shapeOf(server, id);
				// within the room's sections, give or take its shell: a room of the new layout may stand where an old one did,
				// and a player saved in the old one is then far below its floor
				double ly = player.getY() - RoomLayout.FLOOR_Y;
				if (player.isSpectator() || flights.containsKey(player.getUUID()) || size > 0 && ly > 16 * shape.minY - 3 && ly < 16 * shape.maxY + size + 3) {
					continue;
				}
				PocketGlobes.LOG.info("{} stood in the pocket dimension outside any room (at {}): sent out", player.getScoreboardName(),
						player.blockPosition().toShortString());
				data.setChain(player.getUUID(), List.of());
				teleport(player, fallback(server, player));
			}
		}
		if (!walkOut && !NO_HOLD_IN) {
			for (ServerPlayer player : List.copyOf(pocket.players())) {
				holdIn(server, pocket, player);
			}
		}
		// Walking out of a room, where the world allows it; otherwise the glass holds players in too (leaveBy)
		for (ServerPlayer player : walkOut ? List.copyOf(pocket.players()) : List.<ServerPlayer>of()) {   // leaving takes them out of this list
			if (player.isSpectator() || !settled(player)) {
				continue;
			}
			int id = RoomLayout.roomAt(player.getBlockX(), player.getBlockZ());
			int size = id == ParaboxRules.INFINITY_ROOM ? INFINITY_SIZE : id < 0 ? 0 : RoomData.get(server).room(id).map(RoomData.Room::size).orElse(0);
			if (size == 0) {
				continue;
			}
			BlockPos o = origin(id);
			RoomShape shape = shapeOf(server, id);
			int side = shape.single() ? RoomLayout.exitSide(size, player.getX() - o.getX(), player.getY() - o.getY(), player.getZ() - o.getZ())
					: exitSide(shape, player.getX() - o.getX(), player.getY() - o.getY(), player.getZ() - o.getZ());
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
		// A globe standing in a room someone is in, or carried by them there, runs its room (owner, Dec 10: the moss room's
		// creatures stood still beside a player in the hall). Only from a room with a player in it and one level down, so rooms
		// never keep each other loaded alone; at most ServerConfig.roomsRunFromInside() per player, nearest globes first.
		int cap = com.goldskinmc.pocketglobes.common.settings.ServerConfig.roomsRunFromInside();
		List<RoomHolder> inPocket = HolderIndex.loaded(pocket);
		for (ServerPlayer player : pocket.players()) {
			int id = RoomLayout.roomAt(player.getBlockX(), player.getBlockZ());
			if (id < 0) {
				continue;
			}
			reached.add(id);
			java.util.LinkedHashSet<Integer> theirs = new java.util.LinkedHashSet<>(heldRooms(player));
			inPocket.stream().filter(h -> h.room() > 0 && RoomLayout.roomAt(h.getBlockPos().getX(), h.getBlockPos().getZ()) == id)
					.sorted(java.util.Comparator.comparingDouble(h -> h.getBlockPos().distToCenterSqr(player.position())))
					.forEach(h -> theirs.add(h.room()));
			theirs.remove(id);
			theirs.stream().limit(cap).forEach(reached::add);
		}
		for (ServerLevel level : server.getAllLevels()) {
			if (level == pocket) {
				continue;   // otherwise a globe inside a room loads nothing: no room can keep itself loaded
			}
			for (RoomHolder holder : HolderIndex.loaded(level)) {
				if (holder.room() > 0 && level.shouldTickBlocksAt(holder.getBlockPos())) {
					reached.add(holder.room());
				}
			}
		}
		// Carried globes reach their room as placed ones do, and so do globes in item frames and in mobs' hands near a player
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (player.level() != pocket) {
				reached.addAll(heldRooms(player));
				for (Entity e : player.level().getEntities((Entity) null, player.getBoundingBox().inflate(48),
						e -> e instanceof net.minecraft.world.entity.decoration.ItemFrame || e instanceof LivingEntity && e != player)) {
					GlobeCopies.update(server, e);   // a globe whose room moved or went opens nothing
					if (e instanceof net.minecraft.world.entity.decoration.ItemFrame frame) {
						Integer room = frame.getItem().get(PocketGlobes.ROOM.get());
						if (room != null && room > 0) {
							reached.add(room);
						}
					} else {
						reached.addAll(heldRooms((LivingEntity) e));
					}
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
			// a room of several sections made before Dec 15 has its biome in its globe's chunks only: written over the rest once
			if (!data.room(id).orElseThrow().shape().single() && biomeCovered.add(id)) {
				com.goldskinmc.pocketglobes.common.env.RoomEnvServer.coverShape(server, id);
			}
			List<ChunkPos> chunks = interiorChunks(id, data.room(id).orElseThrow().shape());
			List<ChunkPos> had = ticketed.get(id);
			if (!chunks.equals(had)) {   // newly reached, or its shape changed
				// only the difference: the same ticket twice is one ticket, so taking away a chunk both lists share took the
				// room's own chunk off (Dec 13, owner: after an extension joined, lit TNT froze once the player left)
				List<ChunkPos> old = had == null ? List.of() : had;
				for (ChunkPos chunk : chunks) {
					if (!old.contains(chunk)) {
						pocket.getChunkSource().addTicketWithRadius(PocketGlobes.ROOM_TICKET.get(), chunk, TICKET_RADIUS);
					}
				}
				for (ChunkPos chunk : old) {
					if (!chunks.contains(chunk)) {
						pocket.getChunkSource().removeTicketWithRadius(PocketGlobes.ROOM_TICKET.get(), chunk, TICKET_RADIUS);
					}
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

	/** The chunks a room's sections' interiors are in, each once, in a fixed order. */
	public static List<ChunkPos> interiorChunks(int id, RoomShape shape) {
		if (shape.single()) {
			return interiorChunks(id, RoomLayout.SIZE);
		}
		BlockPos o = origin(id);
		java.util.TreeSet<Long> seen = new java.util.TreeSet<>();
		for (int p : shape.sections()) {
			for (ChunkPos c : interiorChunks(id, RoomLayout.SIZE)) {
				seen.add(ChunkPos.pack(c.x() + RoomShape.x(p), c.z() + RoomShape.z(p)));
			}
		}
		List<ChunkPos> chunks = new ArrayList<>();
		for (long l : seen) {
			chunks.add(ChunkPos.unpack(l));
		}
		return chunks;
	}

	/**
	 * As {@link RoomLayout#exitSide} for a room of several sections: the side a point outside its room blocks left by, the
	 * room block it came from being one or two blocks back that way; -1 inside or with none found.
	 */
	static int exitSide(RoomShape shape, double lx, double ly, double lz) {
		int x = Mth.floor(lx), y = Mth.floor(ly), z = Mth.floor(lz);
		if (shape.room(x, y, z)) {
			return -1;
		}
		Direction[] ways = {Direction.UP, Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST};
		for (int back = 1; back <= 2; back++) {
			for (Direction d : ways) {
				if (shape.room(x - d.getStepX() * back, y - d.getStepY() * back, z - d.getStepZ() * back)) {
					return d.get3DDataValue();
				}
			}
		}
		return -1;
	}

	/** The rooms of several sections whose biome was written over all their chunks this session ({@link #updateTickets}). */
	private static final Set<Integer> biomeCovered = new HashSet<>();

	/** For comparisons: {@code -Dpocketglobes.noHoldIn=true} leaves {@link #holdIn} out, as before Dec 15. */
	private static final boolean NO_HOLD_IN = Boolean.getBoolean("pocketglobes.noHoldIn");

	/** Where each player in a room last stood wholly inside it, room-local, with the room's id ({@link #holdIn}). */
	private static final Map<UUID, Inside> lastInside = new HashMap<>();

	private record Inside(int room, double x, double y, double z) {
	}

	/**
	 * Keeps a player in the room while the walls hold players in (owner, Dec 15: an ender pearl thrown at the glass, then
	 * walking on, went through). The game lets an entity move freely through a block it already overlaps, and a pearl, a
	 * chorus fruit or any teleport can set a player down partly in the shell: a player whose box reaches into the shell is
	 * pushed back so it no longer does; one whose middle is past it is put back where they last stood wholly inside.
	 */
	private static void holdIn(MinecraftServer server, ServerLevel pocket, ServerPlayer player) {
		if (player.isSpectator() || player.isPassenger() || flights.containsKey(player.getUUID()) || !settled(player)) {
			return;
		}
		int id = RoomLayout.roomAt(player.getBlockX(), player.getBlockZ());
		int size = id == ParaboxRules.INFINITY_ROOM ? INFINITY_SIZE : id < 0 ? 0 : RoomData.get(server).room(id).map(RoomData.Room::size).orElse(0);
		if (size == 0) {
			return;
		}
		RoomShape shape = id == ParaboxRules.INFINITY_ROOM ? null : shapeOf(server, id);
		BlockPos o = origin(id);
		double x = player.getX() - o.getX(), y = player.getY() - o.getY(), z = player.getZ() - o.getZ();
		double hw = player.getBbWidth() / 2, h = player.getBbHeight();
		final double in = 1e-3;
		if (!roomCell(shape, size, x, y + h / 2, z)) {
			Inside last = lastInside.get(player.getUUID());
			Vec3 back = last != null && last.room() == id ? new Vec3(last.x(), last.y(), last.z()) : new Vec3(size / 2.0, 0, size / 2.0);
			PocketGlobes.LOG.info("{} got into the shell of room {} (at {}): put back inside", player.getScoreboardName(), id,
					player.blockPosition().toShortString());
			player.teleportTo(pocket, o.getX() + back.x, o.getY() + back.y, o.getZ() + back.z, Set.of(), player.getYRot(), player.getXRot(), false);
			return;
		}
		double nx = x, ny = y, nz = z;
		double mid = y + h / 2;
		if (!roomCell(shape, size, x + hw - in, mid, z)) {
			nx = Math.floor(x + hw - in) - hw - in;
		} else if (!roomCell(shape, size, x - hw + in, mid, z)) {
			nx = Math.floor(x - hw + in) + 1 + hw + in;
		}
		if (!roomCell(shape, size, nx, mid, z + hw - in)) {
			nz = Math.floor(z + hw - in) - hw - in;
		} else if (!roomCell(shape, size, nx, mid, z - hw + in)) {
			nz = Math.floor(z - hw + in) + 1 + hw + in;
		}
		if (!roomCell(shape, size, nx, y + h - in, nz)) {
			ny = Math.floor(y + h - in) - h - in;
		} else if (!roomCell(shape, size, nx, y + in, nz)) {
			ny = Math.floor(y + in) + 1;
		}
		if (nx != x || ny != y || nz != z) {
			player.teleportTo(pocket, o.getX() + nx, o.getY() + ny, o.getZ() + nz, Set.of(), player.getYRot(), player.getXRot(), false);
		}
		lastInside.put(player.getUUID(), new Inside(id, nx, ny, nz));
	}

	/** Whether a room-local point is in the room (for the infinity room, its one cube). */
	private static boolean roomCell(@org.jspecify.annotations.Nullable RoomShape shape, int size, double x, double y, double z) {
		if (shape == null || shape.single()) {
			return RoomLayout.exitSide(size, x, y, z) < 0;
		}
		return shape.room(Mth.floor(x), Mth.floor(y), Mth.floor(z));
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
		flights.clear();
		ticketed.clear();
		biomeCovered.clear();
		toldWalkOut.clear();
		RoomShellBlock.serverWalkOut = false;
	}

	private Rooms() {
	}
}
