package com.goldskinmc.pocketglobes.common.swap;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.holder.RoomHolderBlock;
import com.goldskinmc.pocketglobes.common.room.GlobeRef;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.room.RoomShape;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
import com.goldskinmc.pocketglobes.common.sync.RoomSnapshot;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.Vec3i;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Clearable;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The globe swaps its room with a box of the world: the room's contents go out into the box and the box's into the room, in
 * one step, so nothing is ever made or lost and every swap is undone by swapping again.
 *
 * <p>The copying is vanilla's: {@link StructureTemplate} (what structure blocks use) takes a box's blocks, their block
 * entities' data and every entity but players, and places them back turned. Around it: both sides are written to the world
 * folder before anything changes ({@link #JOURNAL_DIR}), and a server that stopped halfway finishes the swap when it starts
 * again; both boxes are emptied as {@code /clone}'s move does (contents cleared first, then a barrier, then air, with no drops
 * and no neighbour updates), then both sides are placed.
 *
 * <p>The box is the room's size, starting at the block clicked and running the way the player faces; its bottom layer is that
 * block's level, and becomes the room's floor layer. The room's north is the player's forward: a build taken facing east and
 * set down facing south is turned a quarter to the right. A room with Globe Extensions swaps its whole shape ({@link Plan}).
 */
public final class Swap {
	/**
	 * Swaps are off until they are rebalanced (owner, Dec 19, before the first release): sneak + use with a globe places it as a plain use
	 * does, and the commands are not registered. The JVM property {@code pocketglobes.swaps=true} turns them on, for work on
	 * them.
	 */
	public static final boolean ENABLED = Boolean.getBoolean("pocketglobes.swaps");

	public static final TagKey<Block> IMMOVABLE = TagKey.create(Registries.BLOCK, PocketGlobes.id("immovable"));
	static final String JOURNAL_DIR = "pocketglobes_swaps";
	/** Placing: neighbours told, clients told (as structure placement with updates). */
	private static final int PLACE_FLAGS = Block.UPDATE_ALL;
	/** Emptying: clients told, no drops, no shape or neighbour updates ({@code /clone}'s strict flags). */
	private static final int CLEAR_FLAGS = Block.UPDATE_CLIENTS | 816;

	/**
	 * Where a swap goes: the room, and the box of the world (its lowest corner, the way the player faced). A room of one section
	 * swaps a cube of {@code size}; a room with Globe Extensions (Dec 14) swaps its whole shape: the box round its sections, of
	 * which only the blocks that are room in the shape move ({@link #swapped}); the rest of the box (corners the shape leaves out,
	 * the posts at inner corners) stays where it is on both sides.
	 */
	public record Plan(int room, int size, ResourceKey<Level> dimension, BlockPos min, Direction facing, RoomShape shape) {
		public Plan(int room, int size, ResourceKey<Level> dimension, BlockPos min, Direction facing) {
			this(room, size, dimension, min, facing, RoomShape.SINGLE);
		}

		/** The room's side: the lowest room-local corner of the box round its sections (interiors and the shell between them). */
		public BlockPos roomMin() {
			return shape.single() ? BlockPos.ZERO : new BlockPos(RoomShape.SECTION * shape.minX, RoomShape.SECTION * shape.minY, RoomShape.SECTION * shape.minZ);
		}

		public Vec3i roomSize() {
			if (shape.single()) {
				return new Vec3i(size, size, size);
			}
			int s = RoomShape.SECTION, gap = s - size;
			return new Vec3i(s * shape.spanX() - gap, s * shape.spanY() - gap, s * shape.spanZ() - gap);
		}

		/** The world's box, the room's turned the player's way. */
		public Vec3i worldSize() {
			Vec3i r = roomSize();
			Rotation t = toWorld();
			return t == Rotation.CLOCKWISE_90 || t == Rotation.COUNTERCLOCKWISE_90 ? new Vec3i(r.getZ(), r.getY(), r.getX()) : r;
		}

		public BlockPos max() {
			Vec3i w = worldSize();
			return min.offset(w.getX() - 1, w.getY() - 1, w.getZ() - 1);
		}

		public AABB box() {
			return AABB.encapsulatingFullBlocks(min, max());
		}

		/** The room's box in the pocket. */
		public BlockPos roomOrigin() {
			return Rooms.origin(room).offset(roomMin());
		}

		private BlockPos zero() {
			Vec3i r = roomSize();
			return StructureTemplate.getZeroPositionWithTransform(BlockPos.ZERO, Mirror.NONE, toWorld(), r.getX(), r.getZ());
		}

		/** Where a block of the room's box (relative to {@link #roomMin}) lands in the world's (relative to {@link #min}). */
		public BlockPos worldOf(BlockPos roomRel) {
			return zero().offset(StructureTemplate.calculateRelativePosition(new StructurePlaceSettings().setRotation(toWorld()), roomRel));
		}

		/** The other way: the block of the room's box a block of the world's box goes to. */
		public BlockPos roomOf(BlockPos worldRel) {
			return StructureTemplate.calculateRelativePosition(new StructurePlaceSettings().setRotation(toRoom()), worldRel.subtract(zero()));
		}

		/** Whether a block of the room's box (relative to {@link #roomMin}) is room, and so swapped. */
		public boolean roomSwapped(BlockPos roomRel) {
			if (shape.single()) {
				return true;
			}
			BlockPos l = roomRel.offset(roomMin());
			return shape.room(l.getX(), l.getY(), l.getZ());
		}

		/** Whether a block of the world's box (relative to {@link #min}) is swapped. */
		public boolean swapped(BlockPos worldRel) {
			return shape.single() || roomSwapped(roomOf(worldRel));
		}

		/** The turn from the room's frame to the world's: the room's north becomes the player's forward. */
		Rotation toWorld() {
			return switch (facing) {
				case EAST -> Rotation.CLOCKWISE_90;
				case SOUTH -> Rotation.CLOCKWISE_180;
				case WEST -> Rotation.COUNTERCLOCKWISE_90;
				default -> Rotation.NONE;
			};
		}

		Rotation toRoom() {
			return switch (toWorld()) {
				case CLOCKWISE_90 -> Rotation.COUNTERCLOCKWISE_90;
				case COUNTERCLOCKWISE_90 -> Rotation.CLOCKWISE_90;
				default -> toWorld();
			};
		}

		/** The box starting at {@code clicked} and running {@code size} blocks the way {@code facing} points, centred across it. */
		public static Plan of(int room, int size, ResourceKey<Level> dimension, BlockPos clicked, Direction facing) {
			Direction right = facing.getClockWise();
			BlockPos a = clicked.relative(right, -size / 2);
			BlockPos b = clicked.relative(facing, size - 1).relative(right, size - 1 - size / 2);
			BlockPos min = new BlockPos(Math.min(a.getX(), b.getX()), clicked.getY(), Math.min(a.getZ(), b.getZ()));
			return new Plan(room, size, dimension, min, facing);
		}

		/**
		 * A room of any shape: its globe's section goes where a single room's cube would ({@link #of}), from the clicked block
		 * the way the player faces, and its other sections where they lie from it, turned the same way (below the clicked
		 * block's level for sections under the globe's).
		 */
		public static Plan of(int room, int size, RoomShape shape, ResourceKey<Level> dimension, BlockPos clicked, Direction facing) {
			Plan core = of(room, size, dimension, clicked, facing);
			if (shape.single()) {
				return core;
			}
			Plan at = new Plan(room, size, dimension, BlockPos.ZERO, facing, shape);
			BlockPos rm = at.roomMin();
			int lx = Integer.MAX_VALUE, ly = Integer.MAX_VALUE, lz = Integer.MAX_VALUE;
			for (int cx = 0; cx < size; cx += size - 1) {
				for (int cy = 0; cy < size; cy += size - 1) {
					for (int cz = 0; cz < size; cz += size - 1) {
						BlockPos w = at.worldOf(new BlockPos(cx, cy, cz).subtract(rm));
						lx = Math.min(lx, w.getX());
						ly = Math.min(ly, w.getY());
						lz = Math.min(lz, w.getZ());
					}
				}
			}
			return new Plan(room, size, dimension, core.min.offset(-lx, -ly, -lz), facing, shape);
		}
	}

	/** Why a swap cannot go ahead, or null when it can. */
	public static @Nullable Component check(ServerPlayer player, Swap.Plan plan) {
		MinecraftServer server = player.level().getServer();
		Optional<RoomData.Room> room = RoomData.get(server).room(plan.room);
		if (room.isEmpty() || room.get().size() != plan.size || !room.get().shape().equals(plan.shape)) {
			return Component.translatable("pocketglobes.swap.no_room");
		}
		ServerLevel pocket = Rooms.pocket(server);
		for (Player other : pocket.players()) {
			if (RoomLayout.roomAt(other.getBlockX(), other.getBlockZ()) == plan.room) {
				return Component.translatable("pocketglobes.swap.player_in_room", other.getDisplayName());
			}
		}
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		BlockPos origin = plan.roomOrigin();
		Vec3i rs = plan.roomSize();
		for (int y = 0; y < rs.getY(); y++) {
			for (int z = 0; z < rs.getZ(); z++) {
				for (int x = 0; x < rs.getX(); x++) {
					if (!plan.roomSwapped(new BlockPos(x, y, z))) {
						continue;
					}
					p.set(origin.getX() + x, origin.getY() + y, origin.getZ() + z);
					BlockState state = pocket.getBlockState(p);
					if (!state.isAir() && immovable(pocket, p, state)) {
						return Component.translatable("pocketglobes.swap.immovable_inside", state.getBlock().getName());
					}
				}
			}
		}
		return checkWorld(player, plan);
	}

	/** The world's side of {@link #check}: who may swap, where, and what the box holds. */
	public static @Nullable Component checkWorld(ServerPlayer player, Swap.Plan plan) {
		MinecraftServer server = player.level().getServer();
		SwapSettings.Mode mode = SwapSettings.get(server).mode();
		if (mode == SwapSettings.Mode.OFF) {
			return Component.translatable("pocketglobes.swap.off");
		}
		if (mode == SwapSettings.Mode.OPERATORS && !Commands.hasPermission(Commands.LEVEL_GAMEMASTERS).test(player.createCommandSourceStack())) {
			return Component.translatable("pocketglobes.swap.operators");
		}
		ServerLevel level = server.getLevel(plan.dimension);
		if (level == null || plan.dimension == PocketGlobes.POCKET) {
			return Component.translatable("pocketglobes.swap.not_here");
		}
		if (busy(plan)) {
			return Component.translatable("pocketglobes.swap.busy");
		}
		BlockPos min = plan.min, max = plan.max();
		if (min.getY() < level.getMinY() || max.getY() > level.getMaxY()) {
			return Component.translatable("pocketglobes.swap.height");
		}
		if (!level.getWorldBorder().isWithinBounds(min) || !level.getWorldBorder().isWithinBounds(max)) {
			return Component.translatable("pocketglobes.swap.border");
		}
		for (int cx = min.getX() >> 4; cx <= max.getX() >> 4; cx++) {
			for (int cz = min.getZ() >> 4; cz <= max.getZ() >> 4; cz++) {
				if (!level.hasChunk(cx, cz)) {
					return Component.translatable("pocketglobes.swap.unloaded");
				}
			}
		}
		for (Player other : level.players()) {
			if (other.getBoundingBox().intersects(plan.box())) {
				return Component.translatable("pocketglobes.swap.player_in_box", other.getDisplayName());
			}
		}
		// Blocks: none that never move; every block taken one the player may break there
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		Vec3i ws = plan.worldSize();
		for (int y = 0; y < ws.getY(); y++) {
			for (int z = 0; z < ws.getZ(); z++) {
				for (int x = 0; x < ws.getX(); x++) {
					p.set(min.getX() + x, min.getY() + y, min.getZ() + z);
					BlockState state = level.getBlockState(p);
					if (state.isAir() || !plan.swapped(new BlockPos(x, y, z))) {
						continue;
					}
					if (immovable(level, p, state)) {
						return Component.translatable("pocketglobes.swap.immovable", state.getBlock().getName(), p.toShortString());
					}
					if (!player.mayInteract(level, p) || !PocketGlobes.platform.mayBreak(player, level, p.immutable(), state)) {
						return Component.translatable("pocketglobes.swap.protected", p.toShortString());
					}
				}
			}
		}
		return null;
	}

	private static boolean immovable(Level level, BlockPos pos, BlockState state) {
		return state.is(IMMOVABLE) || state.getDestroySpeed(level, pos) < 0;
	}

	private static String ms(long ns) {
		return String.format(java.util.Locale.ROOT, "%.1f", ns / 1e6);
	}

	/** Does the swap at once, with nothing shown (the command, tests); false (with the reason logged) when it could not be done. */
	public static boolean run(MinecraftServer server, Plan plan) {
		return run(server, plan, null);
	}

	/**
	 * Does the swap after {@link #check}; false (with the reason logged) when it could not be done. With {@code by} (the player
	 * holding the globe), it is seen: players near the box are sent both sides as they were ({@link Payloads.SwapEffect}), the
	 * box's contents go into the room at once and shrink into the globe on their screens, and the room's contents come out of
	 * the globe and are placed in the box {@link #SETTLE_TICKS} later, once they have grown into it there.
	 */
	public static boolean run(MinecraftServer server, Plan plan, @Nullable ServerPlayer by) {
		if (!plan.shape.single()) {
			// a room with extensions: spread over ticks with both boxes frozen (Dec 14), placed without the shrink and grow (the
			// client draws cubes only)
			return SpreadSwap.start(server, plan);
		}
		long t0 = System.nanoTime();
		ServerLevel level = server.getLevel(plan.dimension);
		ServerLevel pocket = Rooms.pocket(server);
		BlockPos origin = plan.roomOrigin();
		if (by != null) {
			sendEffect(level, pocket, plan, by);
		}
		StructureTemplate world = new StructureTemplate();
		// air is left out of both copies: both boxes are emptied before placing, so it is there anyway (an empty 32³ room is
		// 31 thousand air blocks, which made copying, the journal and placing several times slower)
		world.fillFromWorld(level, plan.min, new BlockPos(plan.size, plan.size, plan.size), true, List.of(Blocks.AIR));
		StructureTemplate room = new StructureTemplate();
		room.fillFromWorld(pocket, origin, new BlockPos(plan.size, plan.size, plan.size), true, List.of(Blocks.AIR));
		Journal journal = new Journal(plan, world, room);
		long tCopied = System.nanoTime();
		copyNanos = tCopied - t0;
		Path file;
		try {
			file = journal.write(server);
			journalNanos = System.nanoTime() - tCopied;
		} catch (IOException e) {
			PocketGlobes.LOG.error("swap of room {} not done: its journal could not be written", plan.room, e);
			return false;
		}
		if (Boolean.getBoolean("pocketglobes.debug.swapStopAfterJournal")) {
			return false;   // dev only, for tests: as if the server stopped right after writing the journal
		}
		boolean done;
		if (by == null) {
			done = apply(server, journal, true);
			if (done) {
				deleteJournal(file);
			}
		} else {
			done = apply(server, journal, false);
			if (done) {
				SETTLING.add(new Settling(journal, file, level.getGameTime() + SETTLE_TICKS));
			}
		}
		lastNanos = System.nanoTime() - t0;
		PocketGlobes.LOG.info("swapped room {} ({}) with {} {} facing {} in {} ms (copy {}, journal {}, empty {}, place {}){}", plan.room,
				plan.shape.single() ? plan.size + "³" : plan.shape.count() + " sections, box " + plan.worldSize().toShortString(),
				plan.dimension.identifier(), plan.min.toShortString(), plan.facing.getName(), ms(lastNanos), ms(copyNanos), ms(journalNanos), ms(emptyNanos),
				ms(placeNanos), by == null ? "" : "; the room's side follows in " + SETTLE_TICKS + " ticks");
		return done;
	}

	/** How long the last swap took, in ns (copying, writing the journal, emptying and placing), and its parts. */
	public static long lastNanos, copyNanos, journalNanos, emptyNanos, placeNanos;
	/** A spread swap's ticks of emptying and placing, and the longest single tick of it (the copy's included). */
	public static int lastTicks;
	public static long lastLongestTickNanos;

	/** Whether a swap spread over ticks is still running (tests wait for this). */
	public static boolean spreading() {
		return SpreadSwap.running();
	}

	/** Whether this room is being swapped over ticks: nobody goes in meanwhile. */
	public static boolean roomBusy(int room) {
		return SpreadSwap.roomBusy(room);
	}

	/**
	 * Ticks from a seen swap to its room side being placed in the box: the shrink ({@link #SHRINK_TICKS}), then the grow
	 * ({@link #GROW_TICKS}) starting {@link #GROW_START} ticks in. The client draws them from these.
	 */
	public static final int SHRINK_TICKS = 20, GROW_START = 16, GROW_TICKS = 20, SETTLE_TICKS = GROW_START + GROW_TICKS;

	/** A seen swap whose room side is still on its way out of the globe. */
	private record Settling(Journal journal, Path file, long due) {
	}

	private static final List<Settling> SETTLING = new ArrayList<>();

	/** Whether a seen swap is still placing its room side (tests wait for this). */
	public static boolean settling() {
		return !SETTLING.isEmpty();
	}

	/** Whether the room, or a box overlapping the plan's, is still in a seen swap. */
	static boolean busy(Plan plan) {
		if (SpreadSwap.busy(plan)) {
			return true;
		}
		for (Settling s : SETTLING) {
			Plan p = s.journal.plan;
			if (p.room == plan.room || p.dimension == plan.dimension && p.box().intersects(plan.box())) {
				return true;
			}
		}
		return false;
	}

	/** Places the room sides that are due. Server tick. */
	public static void tick(MinecraftServer server) {
		SpreadSwap.tickAll(server);
		if (SETTLING.isEmpty()) {
			return;
		}
		for (Iterator<Settling> it = SETTLING.iterator(); it.hasNext(); ) {
			Settling s = it.next();
			ServerLevel level = server.getLevel(s.journal.plan.dimension);
			if (level == null || level.getGameTime() >= s.due) {
				it.remove();
				settle(server, s);
			}
		}
	}

	/** Places every room side still on its way: the server is stopping, and must save the world whole. */
	public static void finishAll(MinecraftServer server) {
		SpreadSwap.finishAll(server);
		List<Settling> all = List.copyOf(SETTLING);
		SETTLING.clear();
		for (Settling s : all) {
			settle(server, s);
		}
	}

	public static void serverStopped() {
		SpreadSwap.serverStopped();
		SETTLING.clear();   // finished at stopping; a crash leaves their journals, which the next start replays
	}

	private static void settle(MinecraftServer server, Settling s) {
		Plan plan = s.journal.plan;
		ServerLevel level = server.getLevel(plan.dimension);
		if (level == null) {
			PocketGlobes.LOG.error("swap of room {}: dimension {} is gone; journal kept", plan.room, plan.dimension.identifier());
			return;
		}
		try {
			long t0 = System.nanoTime();
			makeRoom(level, plan);
			place(server, s.journal.room, plan.roomOrigin(), level, plan.min, plan.toWorld());
			moveRoomHolders(server, s.journal);
			deleteJournal(s.file);
			Vec3 centre = plan.box().getCenter();
			level.sendParticles(ParticleTypes.END_ROD, centre.x, centre.y, centre.z, plan.size * 4, plan.size * 0.3, plan.size * 0.3, plan.size * 0.3, 0.02);
			level.playSound(null, centre.x, centre.y, centre.z, SoundEvents.AMETHYST_CLUSTER_PLACE, SoundSource.BLOCKS, 2.0F, 0.7F);
			PocketGlobes.LOG.info("room {}'s side placed at {} in {} ms", plan.room, plan.min.toShortString(), ms(System.nanoTime() - t0));
		} catch (RuntimeException e) {
			PocketGlobes.LOG.error("placing room {}'s side failed; putting both sides back", plan.room, e);
			putBack(server, s.journal, level);
			deleteJournal(s.file);
		}
	}

	/**
	 * The box cleared for the room side coming out: whatever came into it while that side was on its way (blocks placed,
	 * sand fallen, water flowed) is broken with its drops, and creatures in it are lifted onto its top, so nothing is
	 * lost and nobody is buried.
	 */
	private static void makeRoom(ServerLevel level, Plan plan) {
		AABB box = plan.box();
		for (Entity e : level.getEntitiesOfClass(Entity.class, box, e -> e instanceof LivingEntity)) {
			e.teleportTo(e.getX(), box.maxY, e.getZ());
		}
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		Vec3i ws = plan.worldSize();
		for (int y = ws.getY() - 1; y >= 0; y--) {
			for (int z = 0; z < ws.getZ(); z++) {
				for (int x = 0; x < ws.getX(); x++) {
					p.set(plan.min.getX() + x, plan.min.getY() + y, plan.min.getZ() + z);
					BlockState state = level.getBlockState(p);
					if (state.isAir() || !plan.swapped(new BlockPos(x, y, z))) {
						continue;
					}
					if (state.getBlock() instanceof LiquidBlock) {
						level.setBlock(p, Blocks.AIR.defaultBlockState(), CLEAR_FLAGS);
					} else {
						level.destroyBlock(p, true);
					}
				}
			}
		}
	}

	static void deleteJournal(Path file) {
		try {
			Files.deleteIfExists(file);
		} catch (IOException e) {
			PocketGlobes.LOG.warn("swap journal {} could not be deleted", file, e);
		}
	}

	/**
	 * Empties both boxes and places the world's side in the room, and with {@code whole} the room's side in the box. The same
	 * from the start every time, so a swap half done when the server stopped is finished by doing it again. If placing
	 * throws, the old contents go back where they were.
	 */
	private static boolean apply(MinecraftServer server, Journal j, boolean whole) {
		Plan plan = j.plan;
		ServerLevel level = server.getLevel(plan.dimension);
		ServerLevel pocket = Rooms.pocket(server);
		if (level == null) {
			PocketGlobes.LOG.error("swap of room {}: dimension {} is gone; journal kept", plan.room, plan.dimension.identifier());
			return false;
		}
		BlockPos origin = plan.roomOrigin();
		try {
			long t0 = System.nanoTime();
			empty(level, plan.min, plan.worldSize(), plan::swapped);
			empty(pocket, origin, plan.roomSize(), plan::roomSwapped);
			long t1 = System.nanoTime();
			place(server, j.world, plan.min, pocket, origin, plan.toRoom());
			if (whole) {
				place(server, j.room, origin, level, plan.min, plan.toWorld());
			}
			long t2 = System.nanoTime();
			moveWorldHolders(server, j);
			if (whole) {
				moveRoomHolders(server, j);
			}
			emptyNanos = t1 - t0;
			placeNanos = t2 - t1;
			return true;
		} catch (RuntimeException e) {
			PocketGlobes.LOG.error("swap of room {} failed while placing; putting both sides back", plan.room, e);
			putBack(server, j, level);
			return false;
		}
	}

	static void putBack(MinecraftServer server, Journal j, ServerLevel level) {
		Plan plan = j.plan;
		ServerLevel pocket = Rooms.pocket(server);
		BlockPos origin = plan.roomOrigin();
		try {
			empty(level, plan.min, plan.worldSize(), plan::swapped);
			empty(pocket, origin, plan.roomSize(), plan::roomSwapped);
			place(server, j.world, plan.min, level, plan.min, Rotation.NONE);
			place(server, j.room, origin, pocket, origin, Rotation.NONE);
		} catch (RuntimeException again) {
			PocketGlobes.LOG.error("putting back room {} failed too; journal kept in {}", plan.room, JOURNAL_DIR, again);
			throw again;
		}
	}

	/**
	 * Both sides as they are, to the players who can see the box (and the one swapping): each draws the box's side shrinking
	 * into the globe and the room's growing out of it. The room's side is sent turned as it will be placed.
	 */
	private static void sendEffect(ServerLevel level, ServerLevel pocket, Plan plan, ServerPlayer by) {
		Vec3 centre = plan.box().getCenter();
		List<ServerPlayer> near = new ArrayList<>();
		for (ServerPlayer p : level.players()) {
			if (p == by || p.distanceToSqr(centre) < EFFECT_RANGE * EFFECT_RANGE) {
				near.add(p);
			}
		}
		if (near.isEmpty()) {
			return;
		}
		RoomSnapshot in = RoomSnapshot.capture(level, plan.min, 0, plan.size);
		RoomSnapshot out = RoomSnapshot.capture(pocket, Rooms.origin(plan.room), 0, plan.size).rotated(plan.toWorld());
		Payloads.SwapEffect payload = new Payloads.SwapEffect(by.getId(), plan.min, in, out);
		for (ServerPlayer p : near) {
			PocketGlobes.platform.send(p, payload);
		}
	}

	private static final double EFFECT_RANGE = 128;

	/** Removes every block and every entity but players from the box, with nothing dropped. */
	static void empty(ServerLevel level, BlockPos min, int size) {
		empty(level, min, new Vec3i(size, size, size), rel -> true);
	}

	/** As above, only the blocks (relative to {@code min}) {@code keep} names, and the entities standing in them. */
	static void empty(ServerLevel level, BlockPos min, Vec3i size, java.util.function.Predicate<BlockPos> keep) {
		AABB box = AABB.encapsulatingFullBlocks(min, min.offset(size.getX() - 1, size.getY() - 1, size.getZ() - 1));
		for (Entity e : level.getEntitiesOfClass(Entity.class, box, e -> !(e instanceof Player))) {
			if (keep.test(e.blockPosition().subtract(min))) {
				vanish(e);
			}
		}
		emptyBlocks(level, min, size, keep);
	}

	/**
	 * Removes an entity a swap has copied, leaving nothing behind: a removed chest minecart or chest boat drops its contents (in
	 * 26.3 removing counts as destroying), which doubled them with the copy (Dec 14).
	 */
	static void vanish(Entity e) {
		if (e instanceof net.minecraft.world.Container c) {
			c.clearContent();
		}
		e.discard();
	}

	/** The blocks of {@link #empty} only. */
	static void emptyBlocks(ServerLevel level, BlockPos min, Vec3i size, java.util.function.Predicate<BlockPos> keep) {
		emptyBlocks(level, min, BlockPos.ZERO, new BlockPos(size.getX() - 1, size.getY() - 1, size.getZ() - 1), keep);
	}

	/** As above, only between {@code from} and {@code to} (relative to {@code min}, both included): one section of a spread swap. */
	static void emptyBlocks(ServerLevel level, BlockPos min, BlockPos from, BlockPos to, java.util.function.Predicate<BlockPos> keep) {
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		List<BlockPos> taken = new ArrayList<>();
		for (int y = to.getY(); y >= from.getY(); y--) {   // top down: nothing left hanging to fall
			for (int z = from.getZ(); z <= to.getZ(); z++) {
				for (int x = from.getX(); x <= to.getX(); x++) {
					p.set(min.getX() + x, min.getY() + y, min.getZ() + z);
					if (level.getBlockState(p).isAir() || !keep.test(new BlockPos(x, y, z))) {
						continue;
					}
					BlockEntity be = level.getBlockEntity(p);
					if (be != null) {
						if (be instanceof Clearable clearable) {
							clearable.clearContent();
						}
					}
					level.setBlock(p, Blocks.BARRIER.defaultBlockState(), CLEAR_FLAGS);
					taken.add(p.immutable());
				}
			}
		}
		for (BlockPos pos : taken) {
			level.setBlock(pos, Blocks.AIR.defaultBlockState(), CLEAR_FLAGS);
		}
	}

	/**
	 * Places a side taken from the box at {@code from}, turned by {@code rotation}, filling the box whose lowest corner is
	 * {@code min}.
	 */
	static void place(MinecraftServer server, StructureTemplate template, BlockPos from, ServerLevel level, BlockPos min, Rotation rotation) {
		BlockPos zero = template.getZeroPositionWithTransform(min, Mirror.NONE, rotation);
		StructurePlaceSettings settings = new StructurePlaceSettings().setRotation(rotation).setIgnoreEntities(false).setKnownShape(false);
		leadsMoved(server, template, from, zero, settings).placeInWorld(level, zero, zero, settings, RandomSource.create(), PLACE_FLAGS);
	}

	/** The template with only the blocks and entities at the places (relative to its corner) {@code keep} names. */
	static StructureTemplate masked(MinecraftServer server, StructureTemplate template, java.util.function.Predicate<BlockPos> keep) {
		CompoundTag tag = template.save(new CompoundTag());
		mask(tag, keep);
		StructureTemplate out = new StructureTemplate();
		out.load(server.registryAccess().lookupOrThrow(Registries.BLOCK), tag);
		return out;
	}

	/** A template's tag cut, in place, to the blocks and entities at the places (relative to its corner) {@code keep} names. */
	static void mask(CompoundTag tag, java.util.function.Predicate<BlockPos> keep) {
		ListTag blocks = tag.getListOrEmpty(StructureTemplate.BLOCKS_TAG);
		ListTag keptBlocks = new ListTag();
		for (int i = 0; i < blocks.size(); i++) {
			CompoundTag b = blocks.getCompoundOrEmpty(i);
			ListTag pos = b.getListOrEmpty(StructureTemplate.BLOCK_TAG_POS);
			if (keep.test(new BlockPos(pos.getIntOr(0, 0), pos.getIntOr(1, 0), pos.getIntOr(2, 0)))) {
				keptBlocks.add(b);
			}
		}
		tag.put(StructureTemplate.BLOCKS_TAG, keptBlocks);
		ListTag entities = tag.getListOrEmpty(StructureTemplate.ENTITIES_TAG);
		ListTag keptEntities = new ListTag();
		for (int i = 0; i < entities.size(); i++) {
			CompoundTag e = entities.getCompoundOrEmpty(i);
			ListTag pos = e.getListOrEmpty(StructureTemplate.ENTITY_TAG_BLOCKPOS);
			if (keep.test(new BlockPos(pos.getIntOr(0, 0), pos.getIntOr(1, 0), pos.getIntOr(2, 0)))) {
				keptEntities.add(e);
			}
		}
		tag.put(StructureTemplate.ENTITIES_TAG, keptEntities);
	}

	/**
	 * The template with every lead tied to a fence knot inside the box pointing at where the knot goes. A lead names its knot by
	 * block position, which templates leave as it was, so a tied animal came loose (the lead dropped) after every swap.
	 */
	static StructureTemplate leadsMoved(MinecraftServer server, StructureTemplate template, BlockPos from, BlockPos zero,
			StructurePlaceSettings settings) {
		CompoundTag tag = template.save(new CompoundTag());
		ListTag entities = tag.getListOrEmpty(StructureTemplate.ENTITIES_TAG);
		Vec3i size = template.getSize();
		boolean changed = false;
		for (int i = 0; i < entities.size(); i++) {
			CompoundTag nbt = entities.getCompoundOrEmpty(i).getCompoundOrEmpty(StructureTemplate.ENTITY_TAG_NBT);
			int[] knot = nbt.getIntArray("leash").orElse(null);
			if (knot == null || knot.length != 3) {
				continue;
			}
			BlockPos local = new BlockPos(knot[0], knot[1], knot[2]).subtract(from);
			if (local.getX() < 0 || local.getY() < 0 || local.getZ() < 0 || local.getX() >= size.getX() || local.getY() >= size.getY()
					|| local.getZ() >= size.getZ()) {
				continue;
			}
			BlockPos to = zero.offset(StructureTemplate.calculateRelativePosition(settings, local));
			nbt.putIntArray("leash", new int[] {to.getX(), to.getY(), to.getZ()});
			changed = true;
		}
		if (!changed) {
			return template;
		}
		StructureTemplate moved = new StructureTemplate();
		moved.load(server.registryAccess().lookupOrThrow(Registries.BLOCK), tag);
		return moved;
	}

	/** Globes carried across by the swap: their rooms' homes and every player's way back through them follow them. */
	static void moveWorldHolders(MinecraftServer server, Journal j) {
		Plan plan = j.plan;
		moveHolders(RoomData.get(server), j.world, plan.dimension, plan.min, Rotation.NONE, PocketGlobes.POCKET, plan.roomOrigin(), plan.toRoom());
	}

	static void moveRoomHolders(MinecraftServer server, Journal j) {
		Plan plan = j.plan;
		moveHolders(RoomData.get(server), j.room, PocketGlobes.POCKET, plan.roomOrigin(), Rotation.NONE, plan.dimension, plan.min, plan.toWorld());
	}

	static void moveHolders(RoomData data, StructureTemplate from, ResourceKey<Level> fromDim, BlockPos fromMin, Rotation fromRot,
			ResourceKey<Level> toDim, BlockPos toMin, Rotation toRot) {
		BlockPos zero = from.getZeroPositionWithTransform(toMin, Mirror.NONE, toRot);
		StructurePlaceSettings before = new StructurePlaceSettings().setRotation(fromRot);
		StructurePlaceSettings after = new StructurePlaceSettings().setRotation(toRot);
		for (Block block : BuiltInRegistries.BLOCK) {
			if (!(block instanceof RoomHolderBlock)) {
				continue;
			}
			// the same blocks in the same order, once where they were and once where they went
			List<StructureTemplate.StructureBlockInfo> was = from.filterBlocks(fromMin, before, block, true);
			List<StructureTemplate.StructureBlockInfo> is = from.filterBlocks(zero, after, block, true);
			for (int i = 0; i < was.size() && i < is.size(); i++) {
				CompoundTag nbt = was.get(i).nbt();
				int room = nbt == null ? 0 : nbt.getIntOr("room", 0);
				if (room <= 0) {
					continue;
				}
				GlobeRef now = GlobeRef.placed(GlobalPos.of(toDim, is.get(i).pos()));
				data.moveGlobe(GlobeRef.placed(GlobalPos.of(fromDim, was.get(i).pos())), now);
				data.setHome(room, now);
			}
		}
	}

	/** Finishes swaps a server stopped in the middle of: called once, on the first tick after it starts. */
	public static void resume(MinecraftServer server) {
		Path dir = server.getWorldPath(LevelResource.ROOT).resolve(JOURNAL_DIR);
		if (!Files.isDirectory(dir)) {
			return;
		}
		try (Stream<Path> files = Files.list(dir)) {
			for (Path file : files.filter(f -> f.getFileName().toString().endsWith(".nbt") && !RoomTurn.isTurn(f)).toList()) {
				try {
					Journal j = Journal.read(server, file);
					PocketGlobes.LOG.warn("finishing a swap the server stopped in: room {} with {} {}", j.plan.room, j.plan.dimension.identifier(),
							j.plan.min.toShortString());
					Rooms.pocket(server).getChunk(Rooms.origin(j.plan.room));   // loads the room
					if (apply(server, j, true)) {
						Files.delete(file);
					}
				} catch (IOException | RuntimeException e) {
					PocketGlobes.LOG.error("swap journal {} could not be finished; kept", file, e);
				}
			}
		} catch (IOException e) {
			PocketGlobes.LOG.error("swap journals in {} could not be listed", dir, e);
		}
	}

	/** Both sides of a swap and where they go, as written to the world folder before anything moves. */
	record Journal(Plan plan, StructureTemplate world, StructureTemplate room) {
		Path write(MinecraftServer server) throws IOException {
			return write(server, plan, world.save(new CompoundTag()), room.save(new CompoundTag()));
		}

		/**
		 * A spread swap's journal, made off the server thread from both sides' template tags: written to disk, then the templates
		 * read from them for the swap's end (moving globes, or putting back).
		 */
		static Journal written(MinecraftServer server, Plan plan, CompoundTag world, CompoundTag room) throws IOException {
			write(server, plan, world, room);
			var blocks = server.registryAccess().lookupOrThrow(Registries.BLOCK);
			StructureTemplate w = new StructureTemplate();
			w.load(blocks, world);
			StructureTemplate r = new StructureTemplate();
			r.load(blocks, room);
			return new Journal(plan, w, r);
		}

		private static Path write(MinecraftServer server, Plan plan, CompoundTag world, CompoundTag room) throws IOException {
			CompoundTag tag = new CompoundTag();
			tag.putInt("room", plan.room);
			tag.putInt("size", plan.size);
			tag.putString("dimension", plan.dimension.identifier().toString());
			tag.putInt("x", plan.min.getX());
			tag.putInt("y", plan.min.getY());
			tag.putInt("z", plan.min.getZ());
			tag.putString("facing", plan.facing.getName());
			tag.putIntArray("sections", plan.shape.sections());
			tag.put("world", world);
			tag.put("room_contents", room);
			Path file = file(server, plan.room);
			Path dir = file.getParent();
			Files.createDirectories(dir);
			Path temp = dir.resolve("room_" + plan.room + ".tmp");
			// uncompressed (it lives only until the swap is done), and forced to the disk before it takes its name: a swap
			// removes nothing until this returns (Dec 14)
			try (java.io.FileOutputStream out = new java.io.FileOutputStream(temp.toFile());
					java.io.DataOutputStream data = new java.io.DataOutputStream(new java.io.BufferedOutputStream(out))) {
				NbtIo.write(tag, data);
				data.flush();
				out.getFD().sync();
			}
			Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			return file;
		}

		/** Where a room's journal is kept. */
		static Path file(MinecraftServer server, int room) {
			return server.getWorldPath(LevelResource.ROOT).resolve(JOURNAL_DIR).resolve("room_" + room + ".nbt");
		}

		static Journal read(MinecraftServer server, Path file) throws IOException {
			CompoundTag tag = NbtIo.read(file);
			if (tag == null) {
				throw new IOException("empty swap journal " + file);
			}
			ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, Identifier.parse(tag.getStringOr("dimension", "minecraft:overworld")));
			Direction facing = Optional.ofNullable(Direction.byName(tag.getStringOr("facing", "north"))).orElse(Direction.NORTH);
			int[] sections = tag.getIntArray("sections").orElse(new int[] {RoomShape.CORE});
			Plan plan = new Plan(tag.getIntOr("room", 0), tag.getIntOr("size", 0), dimension,
					new BlockPos(tag.getIntOr("x", 0), tag.getIntOr("y", 0), tag.getIntOr("z", 0)), facing, RoomShape.of(sections));
			var blocks = server.registryAccess().lookupOrThrow(Registries.BLOCK);
			StructureTemplate world = new StructureTemplate();
			world.load(blocks, tag.getCompoundOrEmpty("world"));
			StructureTemplate room = new StructureTemplate();
			room.load(blocks, tag.getCompoundOrEmpty("room_contents"));
			return new Journal(plan, world, room);
		}
	}

	private Swap() {
	}
}
