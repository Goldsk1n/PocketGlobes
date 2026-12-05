package com.goldskinmc.pocketglobes.common.room;

/**
 * Where rooms sit in the pocket dimension: pure maths, no Minecraft classes, so it is tested in plain JUnit.
 *
 * <p>Rooms lie on a grid of {@link #SPACING}-block cells (16 chunks), far enough apart that no room's chunk tickets reach
 * another's. A room's interior is {@code size} blocks on each side, from its origin; the floor layer (y = 0) is part of the
 * interior, so a 16³ room has 15 blocks of headroom over its ground. Around it, one block out, is the shell: an unbreakable
 * floor under it and walls and a roof the player walks through to leave.
 */
public final class RoomLayout {
	/** Blocks between room origins along x and z. */
	public static final int SPACING = 256;
	/** Rooms per grid row. */
	public static final int COLUMNS = 1024;
	/** The y of every room's floor layer. */
	public static final int FLOOR_Y = 64;
	/** Room sizes the mod knows. */
	public static final int[] SIZES = {8, 16, 32};

	public static int originX(int id) {
		return Math.floorMod(id, COLUMNS) * SPACING;
	}

	public static int originZ(int id) {
		return Math.floorDiv(id, COLUMNS) * SPACING;
	}

	/** The room whose grid cell holds this x/z, or -1 when it is outside every cell's reach (between rooms). */
	public static int roomAt(int x, int z) {
		if (x < -SPACING / 2 || z < -SPACING / 2) {
			return -1;
		}
		int column = Math.floorDiv(x + SPACING / 2, SPACING);
		int row = Math.floorDiv(z + SPACING / 2, SPACING);
		if (column >= COLUMNS) {
			return -1;
		}
		return row * COLUMNS + column;
	}

	/** True when the local block coordinate (relative to the origin) is inside the interior. */
	public static boolean inside(int size, int lx, int ly, int lz) {
		return lx >= 0 && ly >= 0 && lz >= 0 && lx < size && ly < size && lz < size;
	}

	/**
	 * Which side a point (local coordinates, in blocks, may be fractional) left the interior by, as a direction index:
	 * 0 down, 1 up, 2 north (-z), 3 south (+z), 4 west (-x), 5 east (+x), as Minecraft's {@code Direction.get3DDataValue};
	 * -1 while it is inside. Down is never an exit (the floor is solid), but it is reported so callers can tell.
	 */
	public static int exitSide(int size, double lx, double ly, double lz) {
		if (ly >= size) {
			return 1;
		}
		if (lz < 0) {
			return 2;
		}
		if (lz >= size) {
			return 3;
		}
		if (lx < 0) {
			return 4;
		}
		if (lx >= size) {
			return 5;
		}
		if (ly < 0) {
			return 0;
		}
		return -1;
	}

	public static boolean validSize(int size) {
		for (int s : SIZES) {
			if (s == size) {
				return true;
			}
		}
		return false;
	}

	private RoomLayout() {
	}
}
