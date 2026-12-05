package com.goldskinmc.pocketglobes.common.swap;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.holder.RoomHolderBlock;
import com.goldskinmc.pocketglobes.common.room.GlobeRef;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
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
 * set down facing south is turned a quarter to the right.
 */
public final class Swap {
	public static final TagKey<Block> IMMOVABLE = TagKey.create(Registries.BLOCK, PocketGlobes.id("immovable"));
	static final String JOURNAL_DIR = "pocketglobes_swaps";
	/** Placing: neighbours told, clients told (as structure placement with updates). */
	private static final int PLACE_FLAGS = Block.UPDATE_ALL;
	/** Emptying: clients told, no drops, no shape or neighbour updates ({@code /clone}'s strict flags). */
	private static final int CLEAR_FLAGS = Block.UPDATE_CLIENTS | 816;

	/** Where a swap goes: the room, and the box of the world (its lowest corner, size and the way the player faced). */
	public record Plan(int room, int size, ResourceKey<Level> dimension, BlockPos min, Direction facing) {
		public BlockPos max() {
			return min.offset(size - 1, size - 1, size - 1);
		}

		public AABB box() {
			return AABB.encapsulatingFullBlocks(min, max());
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
	}

	/** Why a swap cannot go ahead, or null when it can. */
	public static @Nullable Component check(ServerPlayer player, Swap.Plan plan) {
		MinecraftServer server = player.level().getServer();
		Optional<RoomData.Room> room = RoomData.get(server).room(plan.room);
		if (room.isEmpty() || room.get().size() != plan.size) {
			return Component.translatable("pocketglobes.swap.no_room");
		}
		ServerLevel pocket = Rooms.pocket(server);
		for (Player other : pocket.players()) {
			if (RoomLayout.roomAt(other.getBlockX(), other.getBlockZ()) == plan.room) {
				return Component.translatable("pocketglobes.swap.player_in_room", other.getDisplayName());
			}
		}
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		BlockPos origin = Rooms.origin(plan.room);
		for (int y = 0; y < plan.size; y++) {
			for (int z = 0; z < plan.size; z++) {
				for (int x = 0; x < plan.size; x++) {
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
		for (int y = 0; y < plan.size; y++) {
			for (int z = 0; z < plan.size; z++) {
				for (int x = 0; x < plan.size; x++) {
					p.set(min.getX() + x, min.getY() + y, min.getZ() + z);
					BlockState state = level.getBlockState(p);
					if (state.isAir()) {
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

	/** Does the swap after {@link #check}; false (with the reason logged) when it could not be done. */
	public static boolean run(MinecraftServer server, Plan plan) {
		long t0 = System.nanoTime();
		ServerLevel level = server.getLevel(plan.dimension);
		ServerLevel pocket = Rooms.pocket(server);
		BlockPos origin = Rooms.origin(plan.room);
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
		boolean done = apply(server, journal);
		if (done) {
			try {
				Files.deleteIfExists(file);
			} catch (IOException e) {
				PocketGlobes.LOG.warn("swap journal {} could not be deleted", file, e);
			}
		}
		lastNanos = System.nanoTime() - t0;
		PocketGlobes.LOG.info("swapped room {} ({}³) with {} {} facing {} in {} ms (copy {}, journal {}, empty {}, place {})", plan.room, plan.size,
				plan.dimension.identifier(), plan.min.toShortString(), plan.facing.getName(), ms(lastNanos), ms(copyNanos), ms(journalNanos), ms(emptyNanos),
				ms(placeNanos));
		return done;
	}

	/** How long the last swap took, in ns (copying, writing the journal, emptying and placing), and its parts. */
	public static long lastNanos, copyNanos, journalNanos, emptyNanos, placeNanos;

	/**
	 * Empties both boxes and places both sides. The same from the start every time, so a swap half done when the server
	 * stopped is finished by doing it again. If placing throws, the old contents go back where they were.
	 */
	private static boolean apply(MinecraftServer server, Journal j) {
		Plan plan = j.plan;
		ServerLevel level = server.getLevel(plan.dimension);
		ServerLevel pocket = Rooms.pocket(server);
		if (level == null) {
			PocketGlobes.LOG.error("swap of room {}: dimension {} is gone; journal kept", plan.room, plan.dimension.identifier());
			return false;
		}
		BlockPos origin = Rooms.origin(plan.room);
		try {
			long t0 = System.nanoTime();
			empty(level, plan.min, plan.size);
			empty(pocket, origin, plan.size);
			long t1 = System.nanoTime();
			place(server, j.world, plan.min, pocket, origin, plan.toRoom());
			place(server, j.room, origin, level, plan.min, plan.toWorld());
			long t2 = System.nanoTime();
			moveHolders(server, j);
			emptyNanos = t1 - t0;
			placeNanos = t2 - t1;
			return true;
		} catch (RuntimeException e) {
			PocketGlobes.LOG.error("swap of room {} failed while placing; putting both sides back", plan.room, e);
			try {
				empty(level, plan.min, plan.size);
				empty(pocket, origin, plan.size);
				place(server, j.world, plan.min, level, plan.min, Rotation.NONE);
				place(server, j.room, origin, pocket, origin, Rotation.NONE);
				return false;
			} catch (RuntimeException again) {
				PocketGlobes.LOG.error("putting back room {} failed too; journal kept in {}", plan.room, JOURNAL_DIR, again);
				throw again;
			}
		}
	}

	/** Removes every block and every entity but players from the box, with nothing dropped. */
	private static void empty(ServerLevel level, BlockPos min, int size) {
		AABB box = AABB.encapsulatingFullBlocks(min, min.offset(size - 1, size - 1, size - 1));
		for (Entity e : level.getEntitiesOfClass(Entity.class, box, e -> !(e instanceof Player))) {
			e.discard();
		}
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		List<BlockPos> taken = new ArrayList<>();
		for (int y = size - 1; y >= 0; y--) {   // top down: nothing left hanging to fall
			for (int z = 0; z < size; z++) {
				for (int x = 0; x < size; x++) {
					p.set(min.getX() + x, min.getY() + y, min.getZ() + z);
					if (level.getBlockState(p).isAir()) {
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
	private static void place(MinecraftServer server, StructureTemplate template, BlockPos from, ServerLevel level, BlockPos min, Rotation rotation) {
		BlockPos zero = template.getZeroPositionWithTransform(min, Mirror.NONE, rotation);
		StructurePlaceSettings settings = new StructurePlaceSettings().setRotation(rotation).setIgnoreEntities(false).setKnownShape(false);
		leadsMoved(server, template, from, zero, settings).placeInWorld(level, zero, zero, settings, RandomSource.create(), PLACE_FLAGS);
	}

	/**
	 * The template with every lead tied to a fence knot inside the box pointing at where the knot goes. A lead names its knot by
	 * block position, which templates leave as it was, so a tied animal came loose (the lead dropped) after every swap.
	 */
	private static StructureTemplate leadsMoved(MinecraftServer server, StructureTemplate template, BlockPos from, BlockPos zero,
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
	private static void moveHolders(MinecraftServer server, Journal j) {
		Plan plan = j.plan;
		RoomData data = RoomData.get(server);
		BlockPos origin = Rooms.origin(plan.room);
		moveHolders(data, j.world, plan.dimension, plan.min, Rotation.NONE, PocketGlobes.POCKET, origin, plan.toRoom());
		moveHolders(data, j.room, PocketGlobes.POCKET, origin, Rotation.NONE, plan.dimension, plan.min, plan.toWorld());
	}

	private static void moveHolders(RoomData data, StructureTemplate from, ResourceKey<Level> fromDim, BlockPos fromMin, Rotation fromRot,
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
			for (Path file : files.filter(f -> f.getFileName().toString().endsWith(".nbt")).toList()) {
				try {
					Journal j = Journal.read(server, file);
					PocketGlobes.LOG.warn("finishing a swap the server stopped in: room {} with {} {}", j.plan.room, j.plan.dimension.identifier(),
							j.plan.min.toShortString());
					Rooms.pocket(server).getChunk(Rooms.origin(j.plan.room));   // loads the room
					if (apply(server, j)) {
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
			CompoundTag tag = new CompoundTag();
			tag.putInt("room", plan.room);
			tag.putInt("size", plan.size);
			tag.putString("dimension", plan.dimension.identifier().toString());
			tag.putInt("x", plan.min.getX());
			tag.putInt("y", plan.min.getY());
			tag.putInt("z", plan.min.getZ());
			tag.putString("facing", plan.facing.getName());
			tag.put("world", world.save(new CompoundTag()));
			tag.put("room_contents", room.save(new CompoundTag()));
			Path dir = server.getWorldPath(LevelResource.ROOT).resolve(JOURNAL_DIR);
			Files.createDirectories(dir);
			Path file = dir.resolve("room_" + plan.room + ".nbt");
			Path temp = dir.resolve("room_" + plan.room + ".tmp");
			NbtIo.write(tag, temp);   // uncompressed: the server waits for this, and it lives only until the swap is done
			Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			return file;
		}

		static Journal read(MinecraftServer server, Path file) throws IOException {
			CompoundTag tag = NbtIo.read(file);
			if (tag == null) {
				throw new IOException("empty swap journal " + file);
			}
			ResourceKey<Level> dimension = ResourceKey.create(Registries.DIMENSION, Identifier.parse(tag.getStringOr("dimension", "minecraft:overworld")));
			Direction facing = Optional.ofNullable(Direction.byName(tag.getStringOr("facing", "north"))).orElse(Direction.NORTH);
			Plan plan = new Plan(tag.getIntOr("room", 0), tag.getIntOr("size", 0), dimension,
					new BlockPos(tag.getIntOr("x", 0), tag.getIntOr("y", 0), tag.getIntOr("z", 0)), facing);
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
