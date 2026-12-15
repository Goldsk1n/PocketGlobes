package com.goldskinmc.pocketglobes.common.swap;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.room.RoomShape;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.storage.LevelResource;

/**
 * A room turned a number of quarter turns, as a folded globe is set down turned (owner, Dec 14). The room keeps the world's
 * compass, as every room does, so it is its contents that turn: each section's whole 16-block cube, shell and all, is copied
 * as swaps copy ({@link StructureTemplate}: blocks turned by their states, block entities' data, every entity but players)
 * and placed into the cube of its turned section. The shell's kinds turn with the shape, so the frame, glass and floor land
 * where the turned shape has them. Players inside are moved and turned with it. The cubes are written to the world folder
 * first, and a server that stopped halfway finishes the turn when it starts again, as a swap does.
 */
public final class RoomTurn {
	private static final String PREFIX = "turn_";

	/** How long the last turn took, in ns. */
	public static long lastNanos;

	/** Turns room {@code room} by {@code quarters} clockwise seen from above; its shape is stored turned. */
	public static boolean turn(MinecraftServer server, int room, int quarters) {
		int q = Math.floorMod(quarters, 4);
		RoomShape before = Rooms.shapeOf(server, room);
		if (q == 0 || before.single()) {
			return true;
		}
		long t0 = System.nanoTime();
		ServerLevel pocket = Rooms.pocket(server);
		BlockPos o = Rooms.origin(room);
		int[] sections = before.sections();
		List<StructureTemplate> cubes = new ArrayList<>();
		for (int s : sections) {
			BlockPos min = cubeMin(o, s);
			pocket.getChunk(min);
			StructureTemplate t = new StructureTemplate();
			t.fillFromWorld(pocket, min, new BlockPos(16, 16, 16), true, List.of(Blocks.AIR));
			cubes.add(t);
		}
		Path file;
		try {
			file = write(server, room, q, sections, cubes);
		} catch (IOException e) {
			PocketGlobes.LOG.error("room {} not turned: its journal could not be written", room, e);
			return false;
		}
		boolean done = apply(server, room, q, sections, cubes);
		if (done) {
			Swap.deleteJournal(file);
		}
		lastNanos = System.nanoTime() - t0;
		PocketGlobes.LOG.info("room {} turned {} quarter{} clockwise: {} sections in {} ms", room, q, q == 1 ? "" : "s", sections.length,
				String.format(java.util.Locale.ROOT, "%.1f", lastNanos / 1e6));
		return done;
	}

	/** The lowest corner of a section's 16-block cube. */
	private static BlockPos cubeMin(BlockPos o, int s) {
		return o.offset(16 * RoomShape.x(s) - 1, 16 * RoomShape.y(s) - 1, 16 * RoomShape.z(s) - 1);
	}

	private static Rotation rotation(int q) {
		return switch (q) {
			case 1 -> Rotation.CLOCKWISE_90;
			case 2 -> Rotation.CLOCKWISE_180;
			case 3 -> Rotation.COUNTERCLOCKWISE_90;
			default -> Rotation.NONE;
		};
	}

	/**
	 * Empties every cube the room had and will have, places each section's cube turned into its turned section's, moves
	 * globes standing in it, stores the turned shape and moves the players inside. The same from the start every time.
	 */
	private static boolean apply(MinecraftServer server, int room, int q, int[] sections, List<StructureTemplate> cubes) {
		ServerLevel pocket = Rooms.pocket(server);
		BlockPos o = Rooms.origin(room);
		RoomShape before = RoomShape.of(sections), after = before.turned(q);
		Rotation rotation = rotation(q);
		RoomData data = RoomData.get(server);
		try {
			for (int s : sections) {
				Swap.empty(pocket, cubeMin(o, s), 16);
				Swap.empty(pocket, cubeMin(o, turned(s, q)), 16);
			}
			// bottom up: nothing placed hangs over a cube still empty
			Integer[] order = new Integer[sections.length];
			for (int i = 0; i < order.length; i++) {
				order[i] = i;
			}
			java.util.Arrays.sort(order, java.util.Comparator.comparingInt(i -> RoomShape.y(sections[i])));
			for (int i : order) {
				int s = sections[i];
				BlockPos from = cubeMin(o, s), to = cubeMin(o, turned(s, q));
				StructureTemplate cube = leadsTurned(server, cubes.get(i), o, q);
				BlockPos zero = cube.getZeroPositionWithTransform(to, Mirror.NONE, rotation);
				StructurePlaceSettings settings = new StructurePlaceSettings().setRotation(rotation).setIgnoreEntities(false).setKnownShape(false);
				cube.placeInWorld(pocket, zero, zero, settings, RandomSource.create(), Block.UPDATE_ALL);
				Swap.moveHolders(data, cubes.get(i), PocketGlobes.POCKET, from, Rotation.NONE, PocketGlobes.POCKET, to, rotation);
			}
			data.setShape(room, after);
			com.goldskinmc.pocketglobes.common.env.RoomEnvServer.coverShape(server, room);
			for (ServerPlayer player : List.copyOf(pocket.players())) {
				if (RoomLayout.roomAt(player.getBlockX(), player.getBlockZ()) != room) {
					continue;
				}
				double x = player.getX() - o.getX(), z = player.getZ() - o.getZ();
				for (int k = 0; k < q; k++) {
					double t = x;
					x = 14 - z;
					z = t;
				}
				player.connection.teleport(o.getX() + x, player.getY(), o.getZ() + z, player.getYRot() + 90 * q, player.getXRot());
			}
			return true;
		} catch (RuntimeException e) {
			PocketGlobes.LOG.error("turning room {} failed while placing; putting it back", room, e);
			try {
				for (int s : sections) {
					Swap.empty(pocket, cubeMin(o, turned(s, q)), 16);
					Swap.empty(pocket, cubeMin(o, s), 16);
				}
				for (int i = 0; i < sections.length; i++) {
					BlockPos from = cubeMin(o, sections[i]);
					cubes.get(i).placeInWorld(pocket, from, from, new StructurePlaceSettings().setIgnoreEntities(false).setKnownShape(false),
							RandomSource.create(), Block.UPDATE_ALL);
				}
				data.setShape(room, before);
			} catch (RuntimeException again) {
				PocketGlobes.LOG.error("putting room {} back failed too; journal kept in {}", room, Swap.JOURNAL_DIR, again);
			}
			return false;
		}
	}

	/** A section turned {@code q} quarters clockwise round the globe's. */
	private static int turned(int s, int q) {
		int x = RoomShape.x(s), z = RoomShape.z(s);
		for (int k = 0; k < q; k++) {
			int t = x;
			x = -z;
			z = t;
		}
		return RoomShape.pack(x, RoomShape.y(s), z);
	}

	/**
	 * The cube with every lead tied to a knot inside the room pointing at where the knot goes, in whichever section it is (a
	 * lead names its knot by block position, which templates leave as it was), and with each entity kept only by the cube
	 * its position is in: one standing across two cubes was copied by both.
	 */
	private static StructureTemplate leadsTurned(MinecraftServer server, StructureTemplate template, BlockPos o, int q) {
		CompoundTag tag = template.save(new CompoundTag());
		ListTag entities = tag.getListOrEmpty(StructureTemplate.ENTITIES_TAG);
		ListTag kept = new ListTag();
		for (int i = 0; i < entities.size(); i++) {
			CompoundTag entry = entities.getCompoundOrEmpty(i);
			ListTag pos = entry.getListOrEmpty(StructureTemplate.ENTITY_TAG_POS);
			double px = pos.getDoubleOr(0, 0), py = pos.getDoubleOr(1, 0), pz = pos.getDoubleOr(2, 0);
			if (px < 0 || py < 0 || pz < 0 || px >= 16 || py >= 16 || pz >= 16) {
				continue;
			}
			CompoundTag nbt = entry.getCompoundOrEmpty(StructureTemplate.ENTITY_TAG_NBT);
			if (nbt.getString("id").isEmpty()) {
				continue;   // not saved as an entity (a lead's fence knot): made again from the lead
			}
			int[] knot = nbt.getIntArray("leash").orElse(null);
			if (knot != null && knot.length == 3 && RoomLayout.roomAt(knot[0], knot[2]) == RoomLayout.roomAt(o.getX(), o.getZ())) {
				int[] xz = RoomShape.turnedBlock(knot[0] - o.getX(), knot[2] - o.getZ(), q);
				nbt.putIntArray("leash", new int[] {o.getX() + xz[0], knot[1], o.getZ() + xz[1]});
			}
			kept.add(entry);
		}
		tag.put(StructureTemplate.ENTITIES_TAG, kept);
		StructureTemplate out = new StructureTemplate();
		out.load(server.registryAccess().lookupOrThrow(Registries.BLOCK), tag);
		return out;
	}

	private static Path write(MinecraftServer server, int room, int q, int[] sections, List<StructureTemplate> cubes) throws IOException {
		CompoundTag tag = new CompoundTag();
		tag.putInt("room", room);
		tag.putInt("quarters", q);
		tag.putIntArray("sections", sections);
		ListTag list = new ListTag();
		for (StructureTemplate cube : cubes) {
			list.add(cube.save(new CompoundTag()));
		}
		tag.put("cubes", list);
		Path dir = server.getWorldPath(LevelResource.ROOT).resolve(Swap.JOURNAL_DIR);
		Files.createDirectories(dir);
		Path file = dir.resolve(PREFIX + room + ".nbt");
		Path temp = dir.resolve(PREFIX + room + ".tmp");
		NbtIo.write(tag, temp);
		Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		return file;
	}

	/** Whether a journal file is a turn's, not a swap's. */
	static boolean isTurn(Path file) {
		return file.getFileName().toString().startsWith(PREFIX);
	}

	/** Finishes turns a server stopped in the middle of: called once, on the first tick after it starts. */
	public static void resume(MinecraftServer server) {
		Path dir = server.getWorldPath(LevelResource.ROOT).resolve(Swap.JOURNAL_DIR);
		if (!Files.isDirectory(dir)) {
			return;
		}
		try (Stream<Path> files = Files.list(dir)) {
			for (Path file : files.filter(f -> isTurn(f) && f.getFileName().toString().endsWith(".nbt")).toList()) {
				try {
					CompoundTag tag = NbtIo.read(file);
					if (tag == null) {
						throw new IOException("empty turn journal " + file);
					}
					int room = tag.getIntOr("room", 0), q = tag.getIntOr("quarters", 0);
					int[] sections = tag.getIntArray("sections").orElse(new int[0]);
					ListTag list = tag.getListOrEmpty("cubes");
					List<StructureTemplate> cubes = new ArrayList<>();
					var blocks = server.registryAccess().lookupOrThrow(Registries.BLOCK);
					for (int i = 0; i < list.size(); i++) {
						StructureTemplate t = new StructureTemplate();
						t.load(blocks, list.getCompoundOrEmpty(i));
						cubes.add(t);
					}
					PocketGlobes.LOG.warn("finishing a turn of room {} the server stopped in", room);
					if (apply(server, room, q, sections, cubes)) {
						Files.delete(file);
					}
				} catch (IOException | RuntimeException e) {
					PocketGlobes.LOG.error("turn journal {} could not be finished; kept", file, e);
				}
			}
		} catch (IOException e) {
			PocketGlobes.LOG.error("turn journals in {} could not be listed", dir, e);
		}
	}

	private RoomTurn() {
	}
}
