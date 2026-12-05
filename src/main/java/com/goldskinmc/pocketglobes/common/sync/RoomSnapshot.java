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
import net.minecraft.world.level.block.state.BlockState;

/**
 * A room as the client draws it: every interior cell's block state and light (block and sky, 4 bits each), and the rooms of
 * the globes standing in it (so the client can draw them inside, recursively). Sent whole whenever it changes, run-length
 * coded: a 16³ room of grass and air is under a kilobyte. Cells are indexed {@code (y * size + z) * size + x}.
 */
public record RoomSnapshot(int room, int size, int version, List<BlockState> palette, int[] cells, byte[] light, int[] holderCells, int[] holderRooms) {
	public static final StreamCodec<RegistryFriendlyByteBuf, RoomSnapshot> CODEC = StreamCodec.of(RoomSnapshot::write, RoomSnapshot::read);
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
		BlockPos o = Rooms.origin(room);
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
		if (size <= 0 || size > 64 || count > 1 << 16) {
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

	private static void writeRuns(RegistryFriendlyByteBuf buf, int[] values) {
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

	private static int[] readRuns(RegistryFriendlyByteBuf buf, int n) {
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
