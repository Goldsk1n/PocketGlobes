package com.goldskinmc.pocketglobes.common.env;

/**
 * Added to every {@code Level} by a mixin: the room whose entity, player or chunk the server is ticking now (-1 for none), so
 * reads with no position (is it dark outside?) can answer for that room. Server thread only.
 */
public interface RoomContext {
	int pocketglobes$room();

	void pocketglobes$setRoom(int room);
}
