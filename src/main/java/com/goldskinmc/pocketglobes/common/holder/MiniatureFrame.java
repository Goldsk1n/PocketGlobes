package com.goldskinmc.pocketglobes.common.holder;

/**
 * Where a room's miniature sits in its holder, in the holder's block units (0..1 for one block; a display spanning several
 * blocks uses its whole span): the room is drawn as a cube {@code roomWidth} wide with its floor's corner at
 * {@code (roomX, roomY, roomZ)}, and the room's sky as a box behind it. Plain numbers, so it is safe on a dedicated server.
 */
public record MiniatureFrame(float roomX, float roomY, float roomZ, float roomWidth,
		float skyMinX, float skyMinZ, float skyMaxX, float skyMaxZ, float skyBottom, float skyTop) {
	/**
	 * The globe at exactly 1/16 (owner, Dec 11): the globe block is its room's chunk section seen from outside, so the
	 * interior is 14 pixels wide one pixel in from every side, inside the shell (base, posts, rails and glass, one pixel
	 * each); the sky just inside the glass (whose middle is at 0.5 and 15.5 pixels), from the base's top to under the lid.
	 */
	public static final MiniatureFrame GLOBE = new MiniatureFrame(1F / 16, 1F / 16, 1F / 16, 14F / 16,
			0.7F / 16, 0.7F / 16, 15.3F / 16, 15.3F / 16, 1.0F / 16, 15.35F / 16);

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
