package com.goldskinmc.pocketglobes.common.room;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RoomLayoutTest {
	@Test
	void everyRoomIsFoundFromItsOwnInterior() {
		for (int id : new int[] {0, 1, 2, 1023, 1024, 1025, 5000, 1_000_000}) {
			for (int size : RoomLayout.SIZES) {
				int ox = RoomLayout.originX(id);
				int oz = RoomLayout.originZ(id);
				assertEquals(id, RoomLayout.roomAt(ox, oz), "origin of " + id);
				assertEquals(id, RoomLayout.roomAt(ox + size - 1, oz + size - 1), "far corner of " + id);
				// the shell, one block out, belongs to the same room
				assertEquals(id, RoomLayout.roomAt(ox - 1, oz - 1), "shell of " + id);
				assertEquals(id, RoomLayout.roomAt(ox + size, oz + size), "far shell of " + id);
			}
		}
	}

	@Test
	void roomsAreFarApart() {
		// the biggest room plus a 3x3-chunk ticket round its origin chunk must never reach the next room's chunks
		int reach = 32 + 16 + 16;
		assertTrue(reach < RoomLayout.SPACING / 2);
	}

	@Test
	void exitSides() {
		assertEquals(-1, RoomLayout.exitSide(16, 8, 1, 8));
		assertEquals(1, RoomLayout.exitSide(16, 8, 16.2, 8));
		assertEquals(2, RoomLayout.exitSide(16, 8, 1, -0.1));
		assertEquals(3, RoomLayout.exitSide(16, 8, 1, 16));
		assertEquals(4, RoomLayout.exitSide(16, -0.01, 1, 8));
		assertEquals(5, RoomLayout.exitSide(16, 16.5, 1, 8));
		assertEquals(0, RoomLayout.exitSide(16, 8, -0.5, 8));
	}

	@Test
	void insideAndSizes() {
		assertTrue(RoomLayout.inside(8, 0, 0, 0));
		assertFalse(RoomLayout.inside(8, 8, 0, 0));
		assertTrue(RoomLayout.validSize(16));
		assertFalse(RoomLayout.validSize(12));
		assertEquals(-1, RoomLayout.roomAt(-200, 0));
	}
}
