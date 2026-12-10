package com.goldskinmc.pocketglobes.common.sync;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/**
 * What turns the outside area a player has into the one the server has now, so the whole cube need not go again: the
 * slabs of the new cube the old one did not cover (it moved with its globe), as boxes, and the cells inside both that
 * changed (a block broken, a light lit). Applied to the same old area it gives the new one cell for cell.
 *
 * @param base    the lowest corner of the area it applies to (a client holding another drops it)
 * @param min     the new area's lowest corner, the same size
 * @param palette the block states its boxes and changes name
 * @param boxes   per box six numbers: its lowest corner in the new area, then its size along x, y and z
 * @param cells   the boxes' cells, box after box, each in y, z, x order: palette ids
 * @param light   the same cells' light (block light in the high four bits, sky light in the low)
 * @param changed cells inside both areas that changed: their index in the new area, ascending
 * @param states  their palette ids
 * @param lights  their light
 * @param holderCells the new area's globes: their cells (sent whole every time, as the block entities are: few)
 * @param holderRooms the rooms those globes show
 */
public record AreaDiff(BlockPos base, BlockPos min, List<BlockState> palette, int[] boxes, int[] cells, byte[] light, int[] changed, int[] states,
		byte[] lights, int[] dataCells, List<CompoundTag> data, int[] holderCells, int[] holderRooms) {
	public static final StreamCodec<RegistryFriendlyByteBuf, AreaDiff> CODEC = StreamCodec.of(AreaDiff::write, AreaDiff::read);
	private static final StreamCodec<io.netty.buffer.ByteBuf, BlockState> STATE = ByteBufCodecs.idMapper(Block.BLOCK_STATE_REGISTRY);
	/** A diff touching more than this share of the area goes as the whole area instead. */
	private static final double MOST = 0.5;

	/** The diff from {@code old} at {@code oldMin} to {@code now} at {@code newMin}, or null when the whole area is better sent. */
	public static @Nullable AreaDiff between(RoomSnapshot old, BlockPos oldMin, RoomSnapshot now, BlockPos newMin) {
		int n = now.size();
		if (old.size() != n) {
			return null;
		}
		int dx = newMin.getX() - oldMin.getX(), dy = newMin.getY() - oldMin.getY(), dz = newMin.getZ() - oldMin.getZ();
		if (Math.abs(dx) >= n || Math.abs(dy) >= n || Math.abs(dz) >= n) {
			return null;
		}
		// the part of the new area the old one covers, in the new area's cells: [ox0, ox1) and so on
		int ox0 = Math.max(0, -dx), ox1 = Math.min(n, n - dx);
		int oy0 = Math.max(0, -dy), oy1 = Math.min(n, n - dy);
		int oz0 = Math.max(0, -dz), oz1 = Math.min(n, n - dz);
		List<int[]> boxList = new ArrayList<>();
		// the new slabs: along x the whole height and depth; along y only above the x overlap; along z inside both
		if (ox0 > 0) {
			boxList.add(new int[] {0, 0, 0, ox0, n, n});
		}
		if (ox1 < n) {
			boxList.add(new int[] {ox1, 0, 0, n - ox1, n, n});
		}
		if (oy0 > 0) {
			boxList.add(new int[] {ox0, 0, 0, ox1 - ox0, oy0, n});
		}
		if (oy1 < n) {
			boxList.add(new int[] {ox0, oy1, 0, ox1 - ox0, n - oy1, n});
		}
		if (oz0 > 0) {
			boxList.add(new int[] {ox0, oy0, 0, ox1 - ox0, oy1 - oy0, oz0});
		}
		if (oz1 < n) {
			boxList.add(new int[] {ox0, oy0, oz1, ox1 - ox0, oy1 - oy0, n - oz1});
		}
		long boxCells = 0;
		for (int[] b : boxList) {
			boxCells += (long) b[3] * b[4] * b[5];
		}
		long most = (long) (MOST * n * n * n);
		if (boxCells > most) {
			return null;
		}
		List<BlockState> palette = new ArrayList<>();
		Map<BlockState, Integer> ids = new HashMap<>();
		int[] cells = new int[(int) boxCells];
		byte[] light = new byte[(int) boxCells];
		int k = 0;
		for (int[] b : boxList) {
			for (int y = b[1]; y < b[1] + b[4]; y++) {
				for (int z = b[2]; z < b[2] + b[5]; z++) {
					for (int x = b[0]; x < b[0] + b[3]; x++) {
						int i = now.index(x, y, z);
						cells[k] = id(palette, ids, now.palette().get(now.cells()[i]));
						light[k++] = now.light()[i];
					}
				}
			}
		}
		// the cells inside both that changed
		int[] changed = new int[64];
		int[] states = new int[64];
		byte[] lights = new byte[64];
		int c = 0;
		for (int y = oy0; y < oy1; y++) {
			for (int z = oz0; z < oz1; z++) {
				for (int x = ox0; x < ox1; x++) {
					int i = now.index(x, y, z);
					int j = old.index(x + dx, y + dy, z + dz);
					BlockState state = now.palette().get(now.cells()[i]);
					if (state != old.palette().get(old.cells()[j]) || now.light()[i] != old.light()[j]) {
						if (boxCells + 4L * (c + 1) > most) {
							return null;   // a changed cell costs about four of a box's (its index, state and light, unpacked)
						}
						if (c == changed.length) {
							changed = Arrays.copyOf(changed, c * 2);
							states = Arrays.copyOf(states, c * 2);
							lights = Arrays.copyOf(lights, c * 2);
						}
						changed[c] = i;
						states[c] = id(palette, ids, state);
						lights[c++] = now.light()[i];
					}
				}
			}
		}
		int[] flat = new int[boxList.size() * 6];
		for (int b = 0; b < boxList.size(); b++) {
			System.arraycopy(boxList.get(b), 0, flat, b * 6, 6);
		}
		// the block entities go whole: few, and their place in the cells moves with the area
		return new AreaDiff(oldMin.immutable(), newMin.immutable(), palette, flat, cells, light, Arrays.copyOf(changed, c), Arrays.copyOf(states, c),
				Arrays.copyOf(lights, c), now.dataCells(), now.data(), now.holderCells(), now.holderRooms());
	}

	/** Whether it changes nothing: the same place and no changed cells. */
	public boolean empty() {
		return base.equals(min) && boxes.length == 0 && changed.length == 0;
	}

	/** The new area: {@code old} (at {@link #base}) moved to {@link #min}, its new slabs and changed cells filled in. */
	public RoomSnapshot apply(RoomSnapshot old) {
		int n = old.size();
		int dx = min.getX() - base.getX(), dy = min.getY() - base.getY(), dz = min.getZ() - base.getZ();
		List<BlockState> outPalette = new ArrayList<>();
		Map<BlockState, Integer> ids = new HashMap<>();
		id(outPalette, ids, Blocks.AIR.defaultBlockState());
		int[] fromOld = new int[old.palette().size()];
		Arrays.fill(fromOld, -1);
		int[] fromDiff = new int[palette.size()];
		for (int i = 0; i < fromDiff.length; i++) {
			fromDiff[i] = id(outPalette, ids, palette.get(i));
		}
		int[] cells = new int[n * n * n];
		byte[] light = new byte[n * n * n];
		Arrays.fill(light, (byte) 15);
		for (int y = 0; y < n; y++) {
			int oy = y + dy;
			if (oy < 0 || oy >= n) {
				continue;
			}
			for (int z = 0; z < n; z++) {
				int oz = z + dz;
				if (oz < 0 || oz >= n) {
					continue;
				}
				for (int x = Math.max(0, -dx); x < Math.min(n, n - dx); x++) {
					int j = old.index(x + dx, oy, oz);
					int id = old.cells()[j];
					if (fromOld[id] < 0) {
						fromOld[id] = id(outPalette, ids, old.palette().get(id));
					}
					int i = old.index(x, y, z);
					cells[i] = fromOld[id];
					light[i] = old.light()[j];
				}
			}
		}
		int k = 0;
		for (int b = 0; b < boxes.length; b += 6) {
			for (int y = boxes[b + 1]; y < boxes[b + 1] + boxes[b + 4]; y++) {
				for (int z = boxes[b + 2]; z < boxes[b + 2] + boxes[b + 5]; z++) {
					for (int x = boxes[b]; x < boxes[b] + boxes[b + 3]; x++) {
						int i = old.index(x, y, z);
						cells[i] = fromDiff[this.cells[k]];
						light[i] = this.light[k++];
					}
				}
			}
		}
		for (int c = 0; c < changed.length; c++) {
			cells[changed[c]] = fromDiff[states[c]];
			light[changed[c]] = lights[c];
		}
		return new RoomSnapshot(old.room(), n, old.version(), outPalette, cells, light, holderCells, holderRooms, dataCells, data);
	}

	private static int id(List<BlockState> palette, Map<BlockState, Integer> ids, BlockState state) {
		Integer id = ids.get(state);
		if (id == null) {
			id = palette.size();
			palette.add(state);
			ids.put(state, id);
		}
		return id;
	}

	private static void write(RegistryFriendlyByteBuf buf, AreaDiff d) {
		BlockPos.STREAM_CODEC.encode(buf, d.base);
		BlockPos.STREAM_CODEC.encode(buf, d.min);
		VarInt.write(buf, d.palette.size());
		for (BlockState state : d.palette) {
			STATE.encode(buf, state);
		}
		VarInt.write(buf, d.boxes.length / 6);
		for (int v : d.boxes) {
			VarInt.write(buf, v);
		}
		int[] ids = d.cells;
		int[] light = new int[d.light.length];
		for (int i = 0; i < light.length; i++) {
			light[i] = d.light[i] & 0xFF;
		}
		RoomSnapshot.writeRuns(buf, ids);
		RoomSnapshot.writeRuns(buf, light);
		VarInt.write(buf, d.changed.length);
		int last = 0;
		for (int c = 0; c < d.changed.length; c++) {
			VarInt.write(buf, d.changed[c] - last);   // ascending: the gaps are small
			last = d.changed[c];
			VarInt.write(buf, d.states[c]);
			buf.writeByte(d.lights[c]);
		}
		RoomSnapshot.writeData(buf, d.dataCells, d.data);
		VarInt.write(buf, d.holderCells.length);
		for (int i = 0; i < d.holderCells.length; i++) {
			VarInt.write(buf, d.holderCells[i]);
			VarInt.write(buf, d.holderRooms[i]);
		}
	}

	private static AreaDiff read(RegistryFriendlyByteBuf buf) {
		BlockPos base = BlockPos.STREAM_CODEC.decode(buf);
		BlockPos min = BlockPos.STREAM_CODEC.decode(buf);
		int count = VarInt.read(buf);
		if (count > 1 << 16) {
			throw new IllegalArgumentException("bad outside diff");
		}
		List<BlockState> palette = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			palette.add(STATE.decode(buf));
		}
		int boxCount = VarInt.read(buf);
		if (boxCount > 6) {
			throw new IllegalArgumentException("bad outside diff");
		}
		int[] boxes = new int[boxCount * 6];
		long cellCount = 0;
		for (int b = 0; b < boxCount; b++) {
			for (int i = 0; i < 6; i++) {
				boxes[b * 6 + i] = VarInt.read(buf);
			}
			int[] box = Arrays.copyOfRange(boxes, b * 6, b * 6 + 6);
			for (int i = 0; i < 3; i++) {
				if (box[i] < 0 || box[i + 3] < 0 || box[i] + box[i + 3] > RoomSnapshot.MAX_SIZE) {
					throw new IllegalArgumentException("bad outside diff");
				}
			}
			cellCount += (long) box[3] * box[4] * box[5];
		}
		int[] cells = RoomSnapshot.readRuns(buf, (int) cellCount);
		int[] lightInts = RoomSnapshot.readRuns(buf, (int) cellCount);
		byte[] light = new byte[(int) cellCount];
		for (int i = 0; i < light.length; i++) {
			light[i] = (byte) lightInts[i];
			if (cells[i] >= count) {
				throw new IllegalArgumentException("bad outside diff");
			}
		}
		int changedCount = VarInt.read(buf);
		int limit = RoomSnapshot.MAX_SIZE * RoomSnapshot.MAX_SIZE * RoomSnapshot.MAX_SIZE;
		if (changedCount < 0 || changedCount > limit) {
			throw new IllegalArgumentException("bad outside diff");
		}
		int[] changed = new int[changedCount];
		int[] states = new int[changedCount];
		byte[] lights = new byte[changedCount];
		int last = 0;
		for (int c = 0; c < changedCount; c++) {
			last += VarInt.read(buf);
			changed[c] = last;
			states[c] = VarInt.read(buf);
			lights[c] = buf.readByte();
			if (states[c] >= count || last >= limit) {
				throw new IllegalArgumentException("bad outside diff");
			}
		}
		Object[] data = RoomSnapshot.readData(buf, limit);
		@SuppressWarnings("unchecked")
		List<CompoundTag> tags = (List<CompoundTag>) data[1];
		int holders = VarInt.read(buf);
		if (holders < 0 || holders > 4096) {
			throw new IllegalArgumentException("bad outside diff");
		}
		int[] holderCells = new int[holders];
		int[] holderRooms = new int[holders];
		for (int i = 0; i < holders; i++) {
			holderCells[i] = VarInt.read(buf);
			holderRooms[i] = VarInt.read(buf);
			if (holderCells[i] < 0 || holderCells[i] >= limit) {
				throw new IllegalArgumentException("bad outside diff");
			}
		}
		return new AreaDiff(base, min, palette, boxes, cells, light, changed, states, lights, (int[]) data[0], tags, holderCells, holderRooms);
	}

	/** Whether it fits an area of {@code size} cells a side (a client checks before applying it). */
	public boolean fits(int size) {
		for (int b = 0; b < boxes.length; b += 6) {
			if (boxes[b] + boxes[b + 3] > size || boxes[b + 1] + boxes[b + 4] > size || boxes[b + 2] + boxes[b + 5] > size) {
				return false;
			}
		}
		for (int cell : dataCells) {
			if (cell >= size * size * size) {
				return false;
			}
		}
		return changed.length == 0 || changed[changed.length - 1] < size * size * size;
	}
}
