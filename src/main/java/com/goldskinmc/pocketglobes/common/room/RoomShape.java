package com.goldskinmc.pocketglobes.common.room;

import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * Which chunk sections a room is made of (owner, Dec 12: rooms of any shape from sections): its globe's section, offset
 * (0, 0, 0), and one more for every Globe Extension joined to it, each offset by whole sections from the globe's. Pure
 * maths, no Minecraft classes, so it is tested in plain JUnit.
 *
 * <p>Room-local block coordinates ({@code L}) count from the globe's section's interior origin, as {@link RoomLayout} has
 * it: the section at offset {@code s} holds {@code 16 s - 1 .. 16 s + 14} on each axis, its interior {@code 16 s .. 16 s +
 * 13} and a one-block shell round it. Where two sections of a room meet, the shell between them (two blocks thick) opens
 * and is room too; where sections meet at an inner corner, the frame's post there is kept ({@link #kind}).
 *
 * <p>Sections are packed into one int each ({@link #pack}), offsets from -32 to 31 on each axis.
 */
public final class RoomShape {
	/** Blocks a section is along each side, and the interior of one. */
	public static final int SECTION = 16, INTERIOR = 14;
	/** The globe's own section. */
	public static final int CORE = pack(0, 0, 0);
	public static final RoomShape SINGLE = new RoomShape(new int[] {CORE});

	/** What a block of a room's sections is: room inside, a part of the shell, or outside the room's sections. */
	public enum Kind { ROOM, FLOOR, FRAME, GLASS, NONE }

	private final int[] packed;
	public final int minX, minY, minZ, maxX, maxY, maxZ;
	private final boolean[] grid;

	private RoomShape(int[] packed) {
		this.packed = packed;
		int x0 = Integer.MAX_VALUE, y0 = x0, z0 = x0, x1 = Integer.MIN_VALUE, y1 = x1, z1 = x1;
		for (int p : packed) {
			x0 = Math.min(x0, x(p));
			y0 = Math.min(y0, y(p));
			z0 = Math.min(z0, z(p));
			x1 = Math.max(x1, x(p));
			y1 = Math.max(y1, y(p));
			z1 = Math.max(z1, z(p));
		}
		minX = x0;
		minY = y0;
		minZ = z0;
		maxX = x1;
		maxY = y1;
		maxZ = z1;
		grid = new boolean[spanX() * spanY() * spanZ()];
		for (int p : packed) {
			grid[cell(x(p), y(p), z(p))] = true;
		}
	}

	/** A shape from its packed sections; the globe's own is always in it, so an empty list is a room of one section. */
	public static RoomShape of(int[] sections) {
		int[] sorted = Arrays.stream(sections).distinct().sorted().toArray();
		if (Arrays.binarySearch(sorted, CORE) < 0) {
			int[] with = Arrays.copyOf(sorted, sorted.length + 1);
			with[sorted.length] = CORE;
			Arrays.sort(with);
			sorted = with;
		}
		return sorted.length == 1 ? SINGLE : new RoomShape(sorted);
	}

	public static int pack(int x, int y, int z) {
		if (x < -32 || x > 31 || y < -32 || y > 31 || z < -32 || z > 31) {
			throw new IllegalArgumentException("section offset out of range: " + x + ", " + y + ", " + z);
		}
		return (x + 32) | (y + 32) << 6 | (z + 32) << 12;
	}

	public static int x(int packed) {
		return (packed & 63) - 32;
	}

	public static int y(int packed) {
		return (packed >> 6 & 63) - 32;
	}

	public static int z(int packed) {
		return (packed >> 12 & 63) - 32;
	}

	/** The sections, packed, sorted, the globe's own included. */
	public int[] sections() {
		return packed.clone();
	}

	public int count() {
		return packed.length;
	}

	/** Whether the room is its globe's section alone (every room before extensions, Dec 12). */
	public boolean single() {
		return packed.length == 1;
	}

	public int spanX() {
		return maxX - minX + 1;
	}

	public int spanY() {
		return maxY - minY + 1;
	}

	public int spanZ() {
		return maxZ - minZ + 1;
	}

	/** Sections in the box round the shape: what a room's snapshot spans. */
	public int boxSections() {
		return spanX() * spanY() * spanZ();
	}

	private int cell(int x, int y, int z) {
		return ((y - minY) * spanZ() + (z - minZ)) * spanX() + (x - minX);
	}

	public boolean has(int x, int y, int z) {
		return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ && grid[cell(x, y, z)];
	}

	public boolean has(int packedSection) {
		return Arrays.binarySearch(packed, packedSection) >= 0;
	}

	public RoomShape with(int packedSection) {
		if (has(packedSection)) {
			return this;
		}
		int[] more = Arrays.copyOf(packed, packed.length + 1);
		more[packed.length] = packedSection;
		return of(more);
	}

	public RoomShape without(int packedSection) {
		if (packedSection == CORE) {
			throw new IllegalArgumentException("the globe's own section stays");
		}
		return of(Arrays.stream(packed).filter(p -> p != packedSection).toArray());
	}

	/**
	 * The shape turned {@code quarters} quarter turns clockwise seen from above, round the globe's own section (Dec 14: a
	 * folded room turned before it is set down). A section at {@code (x, z)} goes to {@code (-z, x)} each quarter.
	 */
	public RoomShape turned(int quarters) {
		int q = Math.floorMod(quarters, 4);
		if (q == 0 || single()) {
			return this;
		}
		int[] out = new int[packed.length];
		for (int i = 0; i < packed.length; i++) {
			int x = x(packed[i]), z = z(packed[i]);
			for (int k = 0; k < q; k++) {
				int t = x;
				x = -z;
				z = t;
			}
			out[i] = pack(x, y(packed[i]), z);
		}
		return of(out);
	}

	/**
	 * Where room-local block {@code (x, z)} goes when its room is turned {@code quarters} clockwise: round the globe's
	 * section's middle, so every section's cube lands exactly on its turned section's cube. Returns {x, z}.
	 */
	public static int[] turnedBlock(int x, int z, int quarters) {
		for (int k = 0; k < Math.floorMod(quarters, 4); k++) {
			int t = x;
			x = 13 - z;
			z = t;
		}
		return new int[] {x, z};
	}

	/** Whether every section reaches the globe's through sections sharing a face. */
	public boolean connected() {
		boolean[] seen = new boolean[grid.length];
		ArrayDeque<int[]> queue = new ArrayDeque<>();
		queue.add(new int[] {0, 0, 0});
		seen[cell(0, 0, 0)] = true;
		int reached = 1;
		int[][] steps = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
		while (!queue.isEmpty()) {
			int[] at = queue.poll();
			for (int[] d : steps) {
				int x = at[0] + d[0], y = at[1] + d[1], z = at[2] + d[2];
				if (has(x, y, z) && !seen[cell(x, y, z)]) {
					seen[cell(x, y, z)] = true;
					reached++;
					queue.add(new int[] {x, y, z});
				}
			}
		}
		return reached == packed.length;
	}

	/** The section whose 16-block cube holds this room-local coordinate on one axis. */
	public static int cubeOf(int l) {
		return Math.floorDiv(l + 1, SECTION);
	}

	/** Which section's interior or shell after it this coordinate belongs to: interior {@code r} 0..13, shell 14 and 15. */
	private static int lowOf(int l) {
		return Math.floorDiv(l, SECTION);
	}

	/**
	 * What the block at room-local {@code (x, y, z)} is in this shape: room where every section it touches is in the room
	 * (inside a section, or in the shell between sections that are both in it), else, inside one of the room's sections'
	 * cubes, the shell: floor where the room is only above it, glass where the room is on one side of one plane (walls and
	 * roof, across joins too), and the frame everywhere else (posts, rails, and the post kept at an inner corner).
	 */
	public Kind kind(int x, int y, int z) {
		int sx = lowOf(x), sy = lowOf(y), sz = lowOf(z);
		boolean bx = x - SECTION * sx >= INTERIOR, by = y - SECTION * sy >= INTERIOR, bz = z - SECTION * sz >= INTERIOR;
		// the cube the block is in: its section's, or the next one's for the block just before it (its shell's -1 side)
		if (!has(cubeOf(x), cubeOf(y), cubeOf(z))) {
			return Kind.NONE;
		}
		int k = (bx ? 1 : 0) + (by ? 1 : 0) + (bz ? 1 : 0);
		int in = 0;
		boolean allUpper = true;
		// for each slab axis, whether every section in the room lies on its low side (0), high side (1), or both (-1)
		int[] side = {-2, -2, -2};
		for (int dx = 0; dx <= (bx ? 1 : 0); dx++) {
			for (int dy = 0; dy <= (by ? 1 : 0); dy++) {
				for (int dz = 0; dz <= (bz ? 1 : 0); dz++) {
					if (!has(sx + dx, sy + dy, sz + dz)) {
						continue;
					}
					in++;
					if (dy == 0) {
						allUpper = false;
					}
					int[] d = {dx, dy, dz};
					for (int a = 0; a < 3; a++) {
						side[a] = side[a] == -2 ? d[a] : side[a] == d[a] ? side[a] : -1;
					}
				}
			}
		}
		if (in == 1 << k) {
			return Kind.ROOM;
		}
		if (by && allUpper) {
			return Kind.FLOOR;
		}
		boolean[] slab = {bx, by, bz};
		for (int a = 0; a < 3; a++) {
			if (slab[a] && side[a] >= 0 && in == 1 << (k - 1)) {
				return Kind.GLASS;
			}
		}
		return Kind.FRAME;
	}

	/** Whether the room-local block is room (inside the room's sections or an open join). */
	public boolean room(int x, int y, int z) {
		return kind(x, y, z) == Kind.ROOM;
	}

	/**
	 * The section a room-local point is in for leaving and walking: the section of the block it is in, or for a block of the
	 * shell between two sections the one before it. Not checked against the shape.
	 */
	public static int sectionAt(double x, double y, double z) {
		return pack(lowOf((int) Math.floor(x)), lowOf((int) Math.floor(y)), lowOf((int) Math.floor(z)));
	}

	@Override
	public boolean equals(Object o) {
		return o instanceof RoomShape other && Arrays.equals(packed, other.packed);
	}

	@Override
	public int hashCode() {
		return Arrays.hashCode(packed);
	}

	@Override
	public String toString() {
		StringBuilder b = new StringBuilder("[");
		for (int p : packed) {
			b.append(b.length() > 1 ? " " : "").append(x(p)).append(',').append(y(p)).append(',').append(z(p));
		}
		return b.append(']').toString();
	}
}
