package com.goldskinmc.pocketglobes.common.room;

import static com.goldskinmc.pocketglobes.common.room.RoomShape.Kind.FLOOR;
import static com.goldskinmc.pocketglobes.common.room.RoomShape.Kind.FRAME;
import static com.goldskinmc.pocketglobes.common.room.RoomShape.Kind.GLASS;
import static com.goldskinmc.pocketglobes.common.room.RoomShape.Kind.NONE;
import static com.goldskinmc.pocketglobes.common.room.RoomShape.Kind.ROOM;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RoomShapeTest {
	private static RoomShape shape(int... xyz) {
		int[] packed = new int[xyz.length / 3];
		for (int i = 0; i < packed.length; i++) {
			packed[i] = RoomShape.pack(xyz[i * 3], xyz[i * 3 + 1], xyz[i * 3 + 2]);
		}
		return RoomShape.of(packed);
	}

	@Test
	void oneSectionIsTheShellRoomsHaveAlwaysHad() {
		RoomShape s = RoomShape.SINGLE;
		int n = RoomLayout.SIZE;
		for (int x = -1; x <= n; x++) {
			for (int y = -1; y <= n; y++) {
				for (int z = -1; z <= n; z++) {
					boolean edgeX = x < 0 || x == n, edgeZ = z < 0 || z == n;
					RoomShape.Kind expected = y < 0 ? FLOOR : y == n ? (edgeX || edgeZ ? FRAME : GLASS)
							: edgeX && edgeZ ? FRAME : edgeX || edgeZ ? GLASS : ROOM;
					assertEquals(expected, s.kind(x, y, z), x + "," + y + "," + z);
				}
			}
		}
		assertEquals(NONE, s.kind(-2, 5, 5));
		assertEquals(NONE, s.kind(15, 5, 5));
		assertEquals(NONE, s.kind(5, -2, 5));
		assertEquals(NONE, s.kind(5, 15, 5));
	}

	@Test
	void twoInARowOpenTheShellBetween() {
		RoomShape s = shape(0, 0, 0, 1, 0, 0);
		assertEquals(ROOM, s.kind(14, 5, 5));
		assertEquals(ROOM, s.kind(15, 5, 5));
		assertEquals(ROOM, s.kind(29, 5, 5));
		assertEquals(GLASS, s.kind(30, 5, 5));   // the far wall
		assertEquals(GLASS, s.kind(14, 5, -1));  // the north wall runs on across the join
		assertEquals(GLASS, s.kind(15, 5, 14));
		assertEquals(GLASS, s.kind(14, 14, 5));  // and the roof
		assertEquals(FLOOR, s.kind(15, -1, 5));
		assertEquals(FRAME, s.kind(14, 14, -1)); // the rail along the roof's edge
		assertEquals(FRAME, s.kind(30, 5, -1));  // the far posts
		assertEquals(30, 16 * s.spanX() - 2);
	}

	@Test
	void anInnerCornerKeepsItsPost() {
		RoomShape s = shape(0, 0, 0, 1, 0, 0, 0, 0, 1);
		assertEquals(FRAME, s.kind(14, 5, 14));
		assertEquals(FRAME, s.kind(15, 5, 14));
		assertEquals(NONE, s.kind(15, 5, 15));   // the missing section's corner: the post is an L of three
		assertEquals(GLASS, s.kind(16, 5, 14));  // the +x section's south wall
		assertEquals(GLASS, s.kind(14, 5, 16));  // the +z section's east wall
		assertEquals(NONE, s.kind(20, 5, 20));   // the missing corner
		assertEquals(FLOOR, s.kind(14, -1, 14)); // the post's foot is floor
	}

	@Test
	void stackedSectionsOpenTheirFloorAndRoof() {
		RoomShape s = shape(0, 0, 0, 0, 1, 0);
		assertEquals(ROOM, s.kind(5, 14, 5));
		assertEquals(ROOM, s.kind(5, 15, 5));
		assertEquals(GLASS, s.kind(-1, 14, 5));  // walls run on past the join
		assertEquals(FRAME, s.kind(-1, 15, -1)); // and the posts
		assertEquals(GLASS, s.kind(5, 30, 5));   // the roof on top
	}

	@Test
	void anOverhangHasAFloorOfItsOwn() {
		RoomShape s = shape(0, 0, 0, 0, 1, 0, 1, 1, 0);
		assertEquals(FLOOR, s.kind(20, 15, 5));   // under the section beside the upper one
		assertEquals(NONE, s.kind(20, 14, 5));   // nothing below it
		assertEquals(GLASS, s.kind(14, 5, 5));   // the lower section's east wall
	}

	@Test
	void shapesStayInOnePiece() {
		assertTrue(shape(0, 0, 0, 1, 0, 0, 2, 0, 0).connected());
		assertFalse(shape(0, 0, 0, 2, 0, 0).connected());
		assertFalse(shape(0, 0, 0, 1, 1, 0).connected());
		assertTrue(shape(0, 0, 0, 1, 0, 0, 2, 0, 0).without(RoomShape.pack(2, 0, 0)).connected());
		assertFalse(shape(0, 0, 0, 1, 0, 0, 2, 0, 0).without(RoomShape.pack(1, 0, 0)).connected());
	}

	@Test
	void sectionsPackBothWays() {
		for (int x = -32; x < 32; x += 7) {
			int p = RoomShape.pack(x, -x / 2, 31 - Math.abs(x));
			assertEquals(x, RoomShape.x(p));
			assertEquals(-x / 2, RoomShape.y(p));
			assertEquals(31 - Math.abs(x), RoomShape.z(p));
		}
		assertTrue(RoomShape.of(new int[0]).single());
		assertEquals(RoomShape.SINGLE, RoomShape.of(new int[] {RoomShape.CORE}));
	}

	/** A turned room's blocks land where the turned shape has the same kind: the shell turns with the contents (Dec 14). */
	@Test
	void turningKeepsKinds() {
		RoomShape l = RoomShape.of(new int[] {RoomShape.CORE, RoomShape.pack(1, 0, 0), RoomShape.pack(1, 0, 1), RoomShape.pack(0, 1, 0)});
		for (int q = 0; q < 4; q++) {
			RoomShape t = l.turned(q);
			assertEquals(l.count(), t.count());
			assertTrue(t.has(RoomShape.CORE));
			for (int y = 16 * l.minY - 1; y <= 16 * l.maxY + 14; y++) {
				for (int z = -17; z <= 31; z++) {
					for (int x = -17; x <= 31; x++) {
						int[] xz = RoomShape.turnedBlock(x, z, q);
						assertEquals(l.kind(x, y, z), t.kind(xz[0], y, xz[1]), "q " + q + " at " + x + "," + y + "," + z);
					}
				}
			}
		}
		assertEquals(java.util.Arrays.toString(l.sections()), java.util.Arrays.toString(l.turned(4).sections()));
		assertTrue(l.turned(1).has(RoomShape.pack(0, 0, 1)));   // east turns to south
	}
}
