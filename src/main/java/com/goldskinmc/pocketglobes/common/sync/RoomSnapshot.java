package com.goldskinmc.pocketglobes.common.sync;

import com.goldskinmc.pocketglobes.common.holder.RoomHolder;
import com.goldskinmc.pocketglobes.common.room.RoomShape;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.VarInt;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/**
 * A room as the client draws it: every interior cell's block state and light (block and sky, 4 bits each), and the rooms of
 * the globes standing in it (so the client can draw them inside, recursively). Sent whole whenever it changes, run-length
 * coded: a 16³ room of grass and air is under a kilobyte. Cells are indexed {@code (y * size + z) * size + x}. Block entities
 * (signs, chests, banners, heads...) go as their cell and what the game sends a client of them ({@code data}, their update
 * tag with their type's id), so the client draws them as the game does: sign text showed nowhere before (owner, Dec 9).
 */
public final class RoomSnapshot {
	private final int room, size, version;
	private final List<BlockState> palette;
	private final int[] cells;
	private final byte[] light;
	private final int[] holderCells, holderRooms, dataCells;
	private final List<CompoundTag> data;
	/**
	 * A room of several sections (Dec 12): its sections, packed ({@link RoomShape}); empty for a room of one section and for
	 * every other cube (the world round a globe, a portal's view). Such a room's snapshot is the box round all its sections'
	 * cubes, shell included ({@link #boxX}: from {@code 16 * min - 1}), every block that is not room air; {@code size} stays
	 * a section's interior, which sets the miniature's scale.
	 */
	private final int[] shape;
	/** Cells along each axis, and the room-local block of cell 0 (0 for a cube). */
	private final int sx, sy, sz, bx, by, bz;
	/**
	 * A room of several sections keeps only its sections' cubes (Dec 13, owner: an L or a long line must cost by its
	 * sections, not the box round them): {@code slotOf} gives each 16-cube of the box its slot in {@link #cells} (-1 for a
	 * cube no section is in, all air), {@code slotCube} each slot's cube; slots in the order of {@link #shape}. Cell {@code i}
	 * is slot {@code i >> 12}, cell {@code i & 4095} of its cube, x fastest. Null for a cube.
	 */
	private final int @Nullable [] slotOf, slotCube;
	private final int gx, gz;
	/** Cells in one section's cube. */
	public static final int CUBE_CELLS = 16 * 16 * 16;

	public RoomSnapshot(int room, int size, int version, List<BlockState> palette, int[] cells, byte[] light, int[] holderCells, int[] holderRooms,
			int[] dataCells, List<CompoundTag> data, int[] shape) {
		this.room = room;
		this.size = size;
		this.version = version;
		this.palette = palette;
		this.cells = cells;
		this.light = light;
		this.holderCells = holderCells;
		this.holderRooms = holderRooms;
		this.dataCells = dataCells;
		this.data = data;
		this.shape = shape;
		if (shape.length <= 1) {
			sx = sy = sz = size;
			bx = by = bz = 0;
			slotOf = slotCube = null;
			gx = gz = 0;
		} else {
			RoomShape s = RoomShape.of(shape);
			sx = RoomShape.SECTION * s.spanX();
			sy = RoomShape.SECTION * s.spanY();
			sz = RoomShape.SECTION * s.spanZ();
			bx = RoomShape.SECTION * s.minX - 1;
			by = RoomShape.SECTION * s.minY - 1;
			bz = RoomShape.SECTION * s.minZ - 1;
			gx = s.spanX();
			gz = s.spanZ();
			slotOf = new int[gx * s.spanY() * gz];
			Arrays.fill(slotOf, -1);
			slotCube = new int[shape.length];
			for (int k = 0; k < shape.length; k++) {
				int g = ((RoomShape.y(shape[k]) - s.minY) * gz + RoomShape.z(shape[k]) - s.minZ) * gx + RoomShape.x(shape[k]) - s.minX;
				slotOf[g] = k;
				slotCube[k] = g;
			}
		}
	}

	/** Whether box cube (cx, cy, cz) holds cells: always for a cube's one, for a shaped room only its sections' cubes. */
	public boolean hasCube(int cx, int cy, int cz) {
		if (slotOf == null) {
			return true;
		}
		return cx >= 0 && cy >= 0 && cz >= 0 && cx < gx && cz < gz && cy < sy / RoomShape.SECTION && slotOf[(cy * gz + cz) * gx + cx] >= 0;
	}

	public RoomSnapshot(int room, int size, int version, List<BlockState> palette, int[] cells, byte[] light, int[] holderCells, int[] holderRooms,
			int[] dataCells, List<CompoundTag> data) {
		this(room, size, version, palette, cells, light, holderCells, holderRooms, dataCells, data, new int[0]);
	}

	public int room() {
		return room;
	}

	/** A cube's side; for a room of several sections, one section's interior (the miniature's scale), not the box's. */
	public int size() {
		return size;
	}

	public int version() {
		return version;
	}

	public List<BlockState> palette() {
		return palette;
	}

	public int[] cells() {
		return cells;
	}

	public byte[] light() {
		return light;
	}

	public int[] holderCells() {
		return holderCells;
	}

	public int[] holderRooms() {
		return holderRooms;
	}

	public int[] dataCells() {
		return dataCells;
	}

	public List<CompoundTag> data() {
		return data;
	}

	/** The room's sections, packed; empty for a cube. */
	public int[] shape() {
		return shape;
	}

	/** Whether this is a room of several sections, its cells a box round them ({@link #shape}). */
	public boolean shaped() {
		return shape.length > 1;
	}

	public int sx() {
		return sx;
	}

	public int sy() {
		return sy;
	}

	public int sz() {
		return sz;
	}

	/** The room-local block (from the globe's section's interior origin) of cell (0, 0, 0). */
	public int boxX() {
		return bx;
	}

	public int boxY() {
		return by;
	}

	public int boxZ() {
		return bz;
	}

	public int cellX(int i) {
		if (slotCube != null) {
			return slotCube[i >> 12] % gx * 16 + (i & 15);
		}
		return i % sx;
	}

	public int cellZ(int i) {
		if (slotCube != null) {
			return slotCube[i >> 12] / gx % gz * 16 + (i >> 4 & 15);
		}
		return i / sx % sz;
	}

	public int cellY(int i) {
		if (slotCube != null) {
			return slotCube[i >> 12] / (gx * gz) * 16 + (i >> 8 & 15);
		}
		return i / (sx * sz);
	}

	public boolean inside(int x, int y, int z) {
		return x >= 0 && y >= 0 && z >= 0 && x < sx && y < sy && z < sz;
	}
	/** The most block entities a snapshot carries (past it, the rest are left out). */
	public static final int MAX_DATA = 512;

	public RoomSnapshot(int room, int size, int version, List<BlockState> palette, int[] cells, byte[] light, int[] holderCells, int[] holderRooms) {
		this(room, size, version, palette, cells, light, holderCells, holderRooms, new int[0], List.of());
	}

	public static final StreamCodec<RegistryFriendlyByteBuf, RoomSnapshot> CODEC = StreamCodec.of(RoomSnapshot::write, RoomSnapshot::read);
	/**
	 * The most cells a side a snapshot may have: rooms are at most 32, the world round a globe at most
	 * {@code 2 * (OutsideWatch.MAX_RADIUS + OutsideWatch.MARGIN) + 1} (was 64, which a 65 a side area round a small room's
	 * globe, seen from 22 chunks or more, went over).
	 */
	public static final int MAX_SIZE = 128;
	private static final StreamCodec<io.netty.buffer.ByteBuf, BlockState> STATE = ByteBufCodecs.idMapper(Block.BLOCK_STATE_REGISTRY);

	/** The cell at box place (x, y, z); -1 for a place in a shaped room's box that no section's cube holds (air, unlit). */
	public int index(int x, int y, int z) {
		if (slotOf != null) {
			int slot = slotOf[((y >> 4) * gz + (z >> 4)) * gx + (x >> 4)];
			return slot < 0 ? -1 : slot << 12 | ((y & 15) * 16 + (z & 15)) * 16 + (x & 15);
		}
		return (y * sz + z) * sx + x;
	}

	private static final BlockState AIR = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();

	public BlockState state(int x, int y, int z) {
		int i = index(x, y, z);
		return i < 0 ? AIR : palette.get(cells[i]);
	}

	public int blockLight(int x, int y, int z) {
		int i = index(x, y, z);
		return i < 0 ? 0 : light[i] >> 4 & 15;
	}

	public int skyLight(int x, int y, int z) {
		int i = index(x, y, z);
		return i < 0 ? 0 : light[i] & 15;
	}

	public boolean sameContent(RoomSnapshot other) {
		return other != null && other.size == size && Arrays.equals(other.shape, shape) && Arrays.equals(other.light, light) && Arrays.equals(other.holderRooms, holderRooms)
				&& Arrays.equals(other.holderCells, holderCells) && Arrays.equals(other.dataCells, dataCells) && other.data.equals(data) && sameCells(other);
	}

	private boolean sameCells(RoomSnapshot other) {
		for (int i = 0; i < cells.length; i++) {
			if (palette.get(cells[i]) != other.palette.get(other.cells[i])) {
				return false;
			}
		}
		return true;
	}

	/**
	 * The same blocks with one cell made air, or ({@code only}) with every other cell made air; light and the rest kept. The
	 * world round a globe is baked without the globe's own block for the view from inside its room, whose real frame and
	 * glass stand exactly where that block's model is drawn giant (owner, Dec 11: they fought), and that block alone apart.
	 */
	public RoomSnapshot split(int cell, boolean only) {
		return split(new int[] {cell}, only);
	}

	/** As {@link #split(int, boolean)}, for several cells (a joined room's globe and extensions). */
	public RoomSnapshot split(int[] keep, boolean only) {
		java.util.Set<Integer> chosen = new java.util.HashSet<>();
		for (int k : keep) {
			if (k >= 0) {
				chosen.add(k);
			}
		}
		List<BlockState> p = new ArrayList<>(palette);
		int air = p.indexOf(net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
		if (air < 0) {
			air = p.size();
			p.add(net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
		}
		int[] c = new int[cells.length];
		for (int i = 0; i < c.length; i++) {
			c[i] = chosen.contains(i) != only ? air : cells[i];
		}
		return new RoomSnapshot(room, size, version, p, c, light, holderCells, holderRooms, dataCells, data, shape);
	}

	public RoomSnapshot withVersion(int version) {
		return new RoomSnapshot(room, size, version, palette, cells, light, holderCells, holderRooms, dataCells, data, shape);
	}

	/** The same blocks with these block entities. */
	public RoomSnapshot withData(int[] dataCells, List<CompoundTag> data) {
		return new RoomSnapshot(room, size, version, palette, cells, light, holderCells, holderRooms, dataCells, data, shape);
	}

	/**
	 * What a client needs of a block entity to draw it: its update tag with its type's id, or null for one the client draws
	 * otherwise (a globe: its room is drawn inside it).
	 */
	public static @Nullable CompoundTag dataOf(BlockEntity be, net.minecraft.core.HolderLookup.Provider registries) {
		if (be instanceof RoomHolder) {
			return null;
		}
		var key = net.minecraft.core.registries.BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(be.getType());
		if (key == null) {
			return null;
		}
		CompoundTag tag;
		try {
			tag = be.getUpdateTag(registries);
		} catch (RuntimeException e) {
			return null;
		}
		// a spawner's count-down changes every tick: kept, every capture would differ and the room be sent again
		tag.remove("Delay");
		tag.putString("id", key.toString());
		return tag;
	}

	/** Reads a loaded room from the pocket dimension. */
	public static RoomSnapshot capture(ServerLevel pocket, int room, int size) {
		return capture(pocket, Rooms.origin(room), room, size);
	}


	/** Per shape: each cell's kind as room, floor under room (read too), or neither, in slot order. */
	private static final Map<RoomShape, byte[]> KINDS = new java.util.LinkedHashMap<>(16, 0.75F, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<RoomShape, byte[]> eldest) {
			return size() > 64;
		}
	};

	private static byte[] kinds(RoomSnapshot box, RoomShape shape, int n) {
		synchronized (KINDS) {
			return KINDS.computeIfAbsent(shape, k -> {
				byte[] out = new byte[n];
				for (int i = 0; i < n; i++) {
					int x = box.bx + box.cellX(i), y = box.by + box.cellY(i), z = box.bz + box.cellZ(i);
					RoomShape.Kind kind = shape.kind(x, y, z);
					out[i] = (byte) (kind == RoomShape.Kind.ROOM ? 1 : kind == RoomShape.Kind.FLOOR && shape.room(x, y + 1, z) ? 2 : 0);
				}
				return out;
			});
		}
	}

	/**
	 * Reads again only the sections of a room of several sections marked in {@code reread} (Dec 13, owner: a room nobody
	 * builds in should cost next to nothing), the rest kept from {@code old}, which must have the same shape. Gives
	 * {@code old} itself when what was read again is as it was.
	 */
	public static RoomSnapshot recapture(ServerLevel pocket, RoomSnapshot old, int room, int size, RoomShape shape, boolean[] reread) {
		int[] packed = shape.sections();
		int n = packed.length * CUBE_CELLS;
		BlockPos o = Rooms.origin(room).offset(old.bx, old.by, old.bz);
		byte[] kinds = kinds(old, shape, n);
		int[] cells = old.cells.clone();
		byte[] light = old.light.clone();
		List<BlockState> palette = new ArrayList<>(old.palette);
		Map<BlockState, Integer> ids = new HashMap<>();
		for (int i = palette.size() - 1; i >= 0; i--) {
			ids.put(palette.get(i), i);
		}
		// what the other sections hold, kept
		List<Integer> holderCells = new ArrayList<>(), holderRooms = new ArrayList<>(), dataCells = new ArrayList<>();
		List<CompoundTag> data = new ArrayList<>();
		for (int k = 0; k < old.holderCells.length; k++) {
			if (!reread[old.holderCells[k] >> 12]) {
				holderCells.add(old.holderCells[k]);
				holderRooms.add(old.holderRooms[k]);
			}
		}
		for (int k = 0; k < old.dataCells.length; k++) {
			if (!reread[old.dataCells[k] >> 12]) {
				dataCells.add(old.dataCells[k]);
				data.add(old.data.get(k));
			}
		}
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		boolean changed = false;
		for (int slot = 0; slot < packed.length; slot++) {
			if (!reread[slot]) {
				continue;
			}
			for (int i = slot * CUBE_CELLS, end = i + CUBE_CELLS; i < end; i++) {
				int cell = 0;
				byte l = 0;
				if (kinds[i] != 0) {
					p.set(o.getX() + old.cellX(i), o.getY() + old.cellY(i), o.getZ() + old.cellZ(i));
					l = (byte) (pocket.getBrightness(LightLayer.BLOCK, p) << 4 | pocket.getBrightness(LightLayer.SKY, p));
					BlockState state = pocket.getBlockState(p);
					Integer id = ids.get(state);
					if (id == null) {
						id = palette.size();
						palette.add(state);
						ids.put(state, id);
					}
					cell = id;
					if (state.hasBlockEntity()) {
						BlockEntity be = pocket.getBlockEntity(p);
						if (be instanceof RoomHolder holder && holder.room() > 0) {
							holderCells.add(i);
							holderRooms.add(holder.room());
						} else if (be != null && data.size() < MAX_DATA) {
							CompoundTag tag = dataOf(be, pocket.registryAccess());
							if (tag != null) {
								dataCells.add(i);
								data.add(tag);
							}
						}
					}
				}
				changed |= cells[i] != cell || kinds[i] == 1 && light[i] != l;
				cells[i] = cell;
				if (kinds[i] == 1) {
					light[i] = l;
				}
			}
		}
		// block entities' data and the globes standing in the room, compared as lists (cheap: few of them)
		changed |= !holderRooms.equals(boxed(old.holderRooms)) || !holderCells.equals(boxed(old.holderCells)) || !dataCells.equals(boxed(old.dataCells))
				|| !data.equals(old.data);
		if (!changed) {
			return old;
		}
		// the shell's cells take the light of the room beside them: again in the sections read and the ones beside them
		boolean[] refill = new boolean[packed.length];
		for (int slot = 0; slot < packed.length; slot++) {
			if (reread[slot]) {
				refill[slot] = true;
				for (Direction d : Direction.values()) {
					int k = old.slotAt(RoomShape.x(packed[slot]) + d.getStepX(), RoomShape.y(packed[slot]) + d.getStepY(), RoomShape.z(packed[slot]) + d.getStepZ());
					if (k >= 0) {
						refill[k] = true;
					}
				}
			}
		}
		fill(old, kinds, light, refill);
		return new RoomSnapshot(room, size, 0, palette, cells, light, toArray(holderCells), toArray(holderRooms), toArray(dataCells), data, packed);
	}

	private static List<Integer> boxed(int[] a) {
		List<Integer> out = new ArrayList<>(a.length);
		for (int v : a) {
			out.add(v);
		}
		return out;
	}

	/** The slot of room section (x, y, z), or -1. */
	private int slotAt(int x, int y, int z) {
		RoomShape s = RoomShape.of(shape);
		int cx = x - s.minX, cy = y - s.minY, cz = z - s.minZ;
		if (slotOf == null || cx < 0 || cy < 0 || cz < 0 || cx >= gx || cz >= gz || cy >= sy / RoomShape.SECTION) {
			return -1;
		}
		return slotOf[(cy * gz + cz) * gx + cx];
	}

	/**
	 * The shell's cells (and the floor under the room, kind 2) of the slots marked take the light of the room's cells beside
	 * them, twice over, as {@link #capture(ServerLevel, int, int, RoomShape)} does for all. Shell cells of slots not marked
	 * keep their light and are not used as a source (a difference only at a shell's corner where two sections meet).
	 */
	private static void fill(RoomSnapshot box, byte[] kinds, byte[] light, boolean[] slots) {
		int[][] steps = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
		java.util.BitSet known = new java.util.BitSet(light.length);
		for (int i = 0; i < light.length; i++) {
			if (kinds[i] == 1) {
				known.set(i);
			} else if (slots[i >> 12]) {
				light[i] = 0;
			}
		}
		for (int pass = 0; pass < 2; pass++) {
			java.util.BitSet was = (java.util.BitSet) known.clone();
			byte[] from = light.clone();
			for (int slot = 0; slot < slots.length; slot++) {
				if (!slots[slot]) {
					continue;
				}
				for (int i = slot * CUBE_CELLS, end = i + CUBE_CELLS; i < end; i++) {
					if (was.get(i)) {
						continue;
					}
					int x = box.cellX(i), y = box.cellY(i), z = box.cellZ(i);
					int block = 0, sky = 0;
					boolean any = false;
					for (int[] d : steps) {
						int nx = x + d[0], ny = y + d[1], nz = z + d[2];
						if (nx < 0 || ny < 0 || nz < 0 || nx >= box.sx || ny >= box.sy || nz >= box.sz) {
							continue;
						}
						int ni = box.index(nx, ny, nz);
						if (ni < 0 || !was.get(ni)) {
							continue;
						}
						int l = from[ni] & 0xFF;
						block = Math.max(block, l >> 4);
						sky = Math.max(sky, l & 15);
						any = true;
					}
					if (any) {
						light[i] = (byte) (block << 4 | sky);
						known.set(i);
					}
				}
			}
		}
	}

	/**
	 * Reads a loaded room of any shape: one section as above; several as the box round their cubes, every block that is not
	 * room (shell, or outside the room's sections) as air, which the frame and glass its blocks draw stand for.
	 */
	public static RoomSnapshot capture(ServerLevel pocket, int room, int size, RoomShape shape) {
		if (shape.single()) {
			return capture(pocket, room, size);
		}
		int[] packed = shape.sections();
		RoomSnapshot box = new RoomSnapshot(room, size, 0, List.of(), new int[0], new byte[0], new int[0], new int[0], new int[0], List.of(), packed);
		BlockPos o = Rooms.origin(room).offset(box.bx, box.by, box.bz);
		int n = packed.length * CUBE_CELLS;
		int[] cells = new int[n];
		byte[] light = new byte[n];
		List<BlockState> palette = new ArrayList<>();
		Map<BlockState, Integer> ids = new HashMap<>();
		BlockState air = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
		palette.add(air);
		ids.put(air, 0);
		List<Integer> holderCells = new ArrayList<>();
		List<Integer> holderRooms = new ArrayList<>();
		List<Integer> dataCells = new ArrayList<>();
		List<CompoundTag> data = new ArrayList<>();
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		boolean[] known = new boolean[n];
		// only the sections' own cubes: a cell's place in the box from its index, the same order the client reads
		for (int i = 0; i < n; i++) {
			int x = box.cellX(i), y = box.cellY(i), z = box.cellZ(i);
			p.set(o.getX() + x, o.getY() + y, o.getZ() + z);
			RoomShape.Kind kind = shape.kind(box.bx + x, box.by + y, box.bz + z);
			known[i] = kind == RoomShape.Kind.ROOM;
			// the floor's edge under the walls is drawn as the globe's base is (AssemblyShell); the rest as it is
			boolean inner = kind == RoomShape.Kind.FLOOR && shape.room(box.bx + x, box.by + y + 1, box.bz + z);
			if (kind != RoomShape.Kind.ROOM && !inner) {
				continue;   // cell 0 of the palette: air (the shell's frame and glass are drawn from the shape); lit below
			}
			light[i] = (byte) (pocket.getBrightness(LightLayer.BLOCK, p) << 4 | pocket.getBrightness(LightLayer.SKY, p));
			// the floor blocks as they are, so the miniature's floor is the room's (Dec 13: the base's art showed)
			BlockState state = pocket.getBlockState(p);
			Integer id = ids.get(state);
			if (id == null) {
				id = palette.size();
				palette.add(state);
				ids.put(state, id);
			}
			cells[i] = id;
			if (state.hasBlockEntity()) {
				BlockEntity be = pocket.getBlockEntity(p);
				if (be instanceof RoomHolder holder && holder.room() > 0) {
					holderCells.add(i);
					holderRooms.add(holder.room());
				} else if (be != null && data.size() < MAX_DATA) {
					CompoundTag tag = dataOf(be, pocket.registryAccess());
					if (tag != null) {
						dataCells.add(i);
						data.add(tag);
					}
				}
			}
		}
		// the shell's cells take the light of the room beside them (dark, the faces of what stands at the room's edge drew
		// black), twice over: the floor's edge under a wall is two blocks from the room
		byte[] lit = light.clone();
		int[][] steps = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
		for (int pass = 0; pass < 2; pass++) {
			boolean[] was = known.clone();
			byte[] from = lit.clone();
			for (int i = 0; i < n; i++) {
				if (was[i]) {
					continue;
				}
				int x = box.cellX(i), y = box.cellY(i), z = box.cellZ(i);
				int block = 0, sky = 0;
				boolean any = false;
				for (int[] d : steps) {
					int nx = x + d[0], ny = y + d[1], nz = z + d[2];
					if (nx < 0 || ny < 0 || nz < 0 || nx >= box.sx || ny >= box.sy || nz >= box.sz) {
						continue;
					}
					int ni = box.index(nx, ny, nz);
					if (ni < 0 || !was[ni]) {
						continue;
					}
					int l = from[ni] & 0xFF;
					block = Math.max(block, l >> 4);
					sky = Math.max(sky, l & 15);
					any = true;
				}
				if (any) {
					lit[i] = (byte) (block << 4 | sky);
					known[i] = true;
				}
			}
		}
		return new RoomSnapshot(room, size, 0, palette, cells, lit, toArray(holderCells), toArray(holderRooms), toArray(dataCells), data, packed);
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
		List<Integer> dataCells = new ArrayList<>();
		List<CompoundTag> data = new ArrayList<>();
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
					if (state.hasBlockEntity()) {
						BlockEntity be = pocket.getBlockEntity(p);
						if (be instanceof RoomHolder holder && holder.room() > 0) {
							holderCells.add(i);
							holderRooms.add(holder.room());
						} else if (be instanceof com.goldskinmc.pocketglobes.common.portal.PortalGlobeBlockEntity portal && portal.link() != null
								&& portal.partner() == com.goldskinmc.pocketglobes.common.portal.PortalGlobeBlockEntity.PLACED) {
							// a portal globe in view: it shows its own view there (a carried partner's turned view is not nested)
							holderCells.add(i);
							holderRooms.add(portal.link().view());
						} else if (be != null && data.size() < MAX_DATA) {
							CompoundTag tag = dataOf(be, pocket.registryAccess());
							if (tag != null) {
								dataCells.add(i);
								data.add(tag);
							}
						}
					}
				}
			}
		}
		return new RoomSnapshot(room, size, 0, palette, cells, light, toArray(holderCells), toArray(holderRooms), toArray(dataCells), data);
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
		int[] dataAt = new int[dataCells.length];
		for (int k = 0; k < dataAt.length; k++) {
			dataAt[k] = to[dataCells[k]];
		}
		return new RoomSnapshot(room, size, version, turned, c, l, holders, holderRooms, dataAt, data);
	}

	/** The same cells as the snapshot of another room id (the client's stand-ins for a swap's two sides). */
	public RoomSnapshot withRoom(int room) {
		return new RoomSnapshot(room, size, version, palette, cells, light, holderCells, holderRooms, dataCells, data, shape);
	}

	private static int[] toArray(List<Integer> list) {
		return list.stream().mapToInt(Integer::intValue).toArray();
	}

	private static void write(RegistryFriendlyByteBuf buf, RoomSnapshot s) {
		VarInt.write(buf, s.room);
		VarInt.write(buf, s.size);
		VarInt.write(buf, s.shape.length);
		for (int p : s.shape) {
			VarInt.write(buf, p);
		}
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
		writeData(buf, s.dataCells, s.data);
	}

	static void writeData(RegistryFriendlyByteBuf buf, int[] cells, List<CompoundTag> data) {
		VarInt.write(buf, cells.length);
		for (int i = 0; i < cells.length; i++) {
			VarInt.write(buf, cells[i]);
			ByteBufCodecs.COMPOUND_TAG.encode(buf, data.get(i));
		}
	}

	/** Block entities of an area of {@code n} cells: their cells, then their data, as two lists in one. */
	static Object[] readData(RegistryFriendlyByteBuf buf, int n) {
		int count = VarInt.read(buf);
		if (count < 0 || count > MAX_DATA) {
			throw new IllegalArgumentException("bad room snapshot");
		}
		int[] cells = new int[count];
		List<CompoundTag> data = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			cells[i] = VarInt.read(buf);
			if (cells[i] < 0 || cells[i] >= n) {
				throw new IllegalArgumentException("bad room snapshot");
			}
			data.add(ByteBufCodecs.COMPOUND_TAG.decode(buf));
		}
		return new Object[] {cells, data};
	}

	private static RoomSnapshot read(RegistryFriendlyByteBuf buf) {
		int room = VarInt.read(buf);
		int size = VarInt.read(buf);
		int sections = VarInt.read(buf);
		if (sections < 0 || sections > com.goldskinmc.pocketglobes.common.globe.Assemblies.MAX_REACHABLE) {
			throw new IllegalArgumentException("bad room snapshot");
		}
		int[] shape = new int[sections];
		for (int i = 0; i < sections; i++) {
			shape[i] = VarInt.read(buf);
			if (shape[i] < 0 || shape[i] >= 1 << 18) {
				throw new IllegalArgumentException("bad room snapshot");
			}
		}
		int version = VarInt.read(buf);
		int count = VarInt.read(buf);
		if (size <= 0 || size > MAX_SIZE || count > 1 << 16) {
			throw new IllegalArgumentException("bad room snapshot");
		}
		RoomSnapshot box = new RoomSnapshot(room, size, version, List.of(), new int[0], new byte[0], new int[0], new int[0], new int[0], List.of(), shape);
		List<BlockState> palette = new ArrayList<>(count);
		for (int i = 0; i < count; i++) {
			palette.add(STATE.decode(buf));
		}
		int n = box.shaped() ? shape.length * CUBE_CELLS : box.sx * box.sy * box.sz;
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
		Object[] data = readData(buf, n);
		@SuppressWarnings("unchecked")
		List<CompoundTag> tags = (List<CompoundTag>) data[1];
		return new RoomSnapshot(room, size, version, palette, cells, light, holderCells, holderRooms, (int[]) data[0], tags, shape);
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
