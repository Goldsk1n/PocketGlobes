package com.goldskinmc.pocketglobes.common.holder;

/**
 * Where a room's miniature sits in its holder, in the holder's block units (0..1 for one block; a display spanning several
 * blocks uses its whole span): the room is drawn as a cube {@code roomWidth} wide with its floor's corner at
 * {@code (roomX, roomY, roomZ)}, and the room's sky as a box behind it. Plain numbers, so it is safe on a dedicated server.
 */
public record MiniatureFrame(float roomX, float roomY, float roomZ, float roomWidth,
		float skyMinX, float skyMinZ, float skyMaxX, float skyMaxZ, float skyBottom, float skyTop) {
	/**
	 * The globe: the room 11 pixels wide on the base's top (3.5 pixels up); the sky just inside the glass (at 2 and 14
	 * pixels), from the base's top at 3 to under the lid at 13.5.
	 */
	public static final MiniatureFrame GLOBE = new MiniatureFrame(2.5F / 16, 3.5F / 16, 2.5F / 16, 11F / 16,
			2.2F / 16, 2.2F / 16, 13.8F / 16, 13.8F / 16, 3.0F / 16, 13.35F / 16);

	/** How big the miniature is against a globe's: 1 for a globe. The sun, moon, stars and snowflakes are sized by it. */
	public float scale() {
		return roomWidth / GLOBE.roomWidth;
	}

	public float skyCentreX() {
		return (skyMinX + skyMaxX) / 2;
	}

	public float skyCentreZ() {
		return (skyMinZ + skyMaxZ) / 2;
	}
}
