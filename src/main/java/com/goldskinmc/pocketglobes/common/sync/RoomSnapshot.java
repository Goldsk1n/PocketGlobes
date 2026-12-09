package com.goldskinmc.pocketglobes.common.sync;

import com.goldskinmc.pocketglobes.common.holder.RoomHolder;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A room as the client draws it: every interior cell's block state and light (block and sky, 4 bits each), and the rooms of
 * the globes standing in it (so the client can draw them inside, recursively). Sent whole whenever it changes, run-length
 * coded: a 16³ room of grass and air is under a kilobyte. Cells are indexed {@code (y * size + z) * size + x}.
 */
public record RoomSnapshot(int room, int size, int version, List<BlockState> palette, int[] cells, byte[] light, int[] holderCells, int[] holderRooms) {
	public static final StreamCodec<RegistryFriendlyByteBuf, RoomSnapshot> CODEC = StreamCodec.of(RoomSnapshot::write, RoomSnapshot::read);
	/**
	 * The most cells a side a snapshot may have: rooms are at most 32, the world round a globe at most
	 * {@code 2 * (OutsideWatch.MAX_RADIUS + OutsideWatch.MARGIN) + 1} (was 64, which a 65 a side area round a small room's
	 * globe, seen from 22 chunks or more, went over).
	 */
	public static final int MAX_SIZE = 128;
	private static final StreamCodec<io.netty.buffer.ByteBuf, BlockState> STATE = ByteBufCodecs.idMapper(Block.BLOCK_STATE_REGISTRY);

	public int index(int x, int y, int z) {
		return (y * size + z) * size + x;
	}

	public BlockState state(int x, int y, int z) {
		return palette.get(cells[index(x, y, z)]);
	}

	public int blockLight(int x, int y, int z) {
		return light[index(x, y, z)] >> 4 & 15;
	}

	public int skyLight(int x, int y, int z) {
		return light[index(x, y, z)] & 15;
	}

	public boolean sameContent(RoomSnapshot other) {
		return other != null && other.size == size && Arrays.equals(other.light, light) && Arrays.equals(other.holderRooms, holderRooms)
				&& Arrays.equals(other.holderCells, holderCells) && sameCells(other);
	}

	private boolean sameCells(RoomSnapshot other) {
		for (int i = 0; i < cells.length; i++) {
			if (palette.get(cells[i]) != other.palette.get(other.cells[i])) {
				return false;
			}
		}
		return true;
	}

	public RoomSnapshot withVersion(int version) {
		return new RoomSnapshot(room, size, version, palette, cells, light, holderCells, holderRooms);
	}

	/** Reads a loaded room from the pocket dimension. */
	public static RoomSnapshot capture(ServerLevel pocket, int room, int size) {
		return capture(pocket, Rooms.origin(room), room, size);
	}

	/** Reads the cube of {@code size} whose lowest corner is {@code o} from any level, as the snapshot of {@code room}. */
	public static RoomSnapshot capture(ServerLevel pocket, BlockPos o, int room, int size) {
		int n = size * size * size;
		int[] cells = new int[n];
		byte[] light = new byte[n];
		List<BlockState> palette = new ArrayList<>();
		Map<BlockState, Integer> ids = new HashMap<>();
		List<Integer> holderCells = new ArrayList<>();
		List<Integer> holderRooms = new ArrayList<>();
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		int i = 0;
		for (int y = 0; y < size; y++) {
			for (int z = 0; z < size; z++) {
				for (int x = 0; x < size; x++, i++) {
					p.set(o.getX() + x, o.getY() + y, o.getZ() + z);
					BlockState state = pocket.getBlockState(p);
					Integer id = ids.get(state);
					if (id == null) {
						id = palette.size();
						palette.add(state);
						ids.put(state, id);
					}
					cells[i] = id;
					light[i] = (byte) (pocket.getBrightness(LightLayer.BLOCK, p) << 4 | pocket.getBrightness(LightLayer.SKY, p));
					if (state.hasBlockEntity() && pocket.getBlockEntity(p) instanceof RoomHolder holder && holder.room() > 0) {
						holderCells.add(i);
						holderRooms.add(holder.room());
					}
				}
			}
		}
		return new RoomSnapshot(room, size, 0, palette, cells, light, toArray(holderCells), toArray(holderRooms));
	}

	/**
	 * The same cube turned round its vertical middle as a structure placed with {@code rotation} turns it: cells move, block
	 * states turn (a furnace's front), light goes with its cell.
	 */
	public RoomSnapshot rotated(Rotation rotation) {
		if (rotation == Rotation.NONE) {
			return this;
		}
		int n = cells.length, s = size;
		int[] c = new int[n];
		byte[] l = new byte[n];
		int[] to = new int[n];
		for (int y = 0, i = 0; y < s; y++) {
			for (int z = 0; z < s; z++) {
				for (int x = 0; x < s; x++, i++) {
					int nx, nz;
					switch (rotation) {
						case CLOCKWISE_90 -> {
							nx = s - 1 - z;
							nz = x;
						}
						case CLOCKWISE_180 -> {
							nx = s - 1 - x;
							nz = s - 1 - z;
						}
						default -> {
							nx = z;
							nz = s - 1 - x;
						}
					}
					int j = index(nx, y, nz);
					c[j] = cells[i];
					l[j] = light[i];
					to[i] = j;
				}
			}
		}
		List<BlockState> turned = new ArrayList<>(palette.size());
		for (BlockState state : palette) {
			turned.add(state.rotate(rotation));
		}
		int[] holders = new int[holderCells.length];
		for (int k = 0; k < holders.length; k++) {
			holders[k] = to[holderCells[k]];
		}
		return new RoomSnapshot(room, size, version, turned, c, l, holders, holderRooms);
	}

	/** The same cells as the snapshot of another room id (the client's stand-ins for a swap's two sides). */
	public RoomSnapshot withRoom(int room) {
		return new RoomSnapshot(room, size, version, palette, cells, light, holderCells, holderRooms);
	}

	private static int[] toArray(List<Integer> list) {
		return list.stream().mapToInt(Integer::intValue).toArray();
	}

	private static void write(RegistryFriendlyByteBuf buf, RoomSnapshot s) {
		VarInt.write(buf, s.room);
		VarInt.write(buf, s.size);
		VarInt.write(buf, s.version);
		VarInt.write(buf, s.palette.size());
		for (BlockState state : s.palette) {
			STATE.encode(buf, state);
		}
		writeRuns(buf, s.cells);
		int[] light = new int[s.light.length];
		for (int i = 0; i < light.length; i++) {
			light[i] = s.light[i] & 0xFF;
		}
		writeRuns(buf, light);
		VarInt.write(buf, s.holderCells.length);
		for (int i = 0; i < s.holderCells.length; i++) {
			VarInt.write(buf, s.holderCells[i]);
			VarInt.write(buf, s.holderRooms[i]);
		}
	}

	private static RoomSnapshot read(RegistryFriendlyByteBuf buf) {
		int room = VarInt.read(buf);
		int size = VarInt.read(buf);
		int version = VarInt.read(buf);
		int count = VarInt.read(buf);
		if (size <= 0 || size > MAX_SIZE || count > 1 << 16) {
			throw new IllegalArgumentException("bad room snapshot");
		}
		List<BlockState> palette = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			palette.add(STATE.decode(buf));
		}
		int n = size * size * size;
		int[] cells = readRuns(buf, n);
		int[] lightInts = readRuns(buf, n);
		byte[] light = new byte[n];
		for (int i = 0; i < n; i++) {
			light[i] = (byte) lightInts[i];
			if (cells[i] >= count) {
				throw new IllegalArgumentException("bad room snapshot");
			}
		}
		int globes = VarInt.read(buf);
		int[] holderCells = new int[globes];
		int[] holderRooms = new int[globes];
		for (int i = 0; i < globes; i++) {
			holderCells[i] = VarInt.read(buf);
			holderRooms[i] = VarInt.read(buf);
		}
		return new RoomSnapshot(room, size, version, palette, cells, light, holderCells, holderRooms);
	}

	static void writeRuns(RegistryFriendlyByteBuf buf, int[] values) {
		int i = 0;
		while (i < values.length) {
			int value = values[i];
			int run = 1;
			while (i + run < values.length && values[i + run] == value) {
				run++;
			}
			VarInt.write(buf, run);
			VarInt.write(buf, value);
			i += run;
		}
	}

	static int[] readRuns(RegistryFriendlyByteBuf buf, int n) {
		int[] values = new int[n];
		int i = 0;
		while (i < n) {
			int run = VarInt.read(buf);
			int value = VarInt.read(buf);
			if (run <= 0 || i + run > n) {
				throw new IllegalArgumentException("bad room snapshot");
			}
			Arrays.fill(values, i, i + run, value);
			i += run;
		}
		return values;
	}
}
