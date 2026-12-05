package com.goldskinmc.pocketglobes.common;

import com.goldskinmc.pocketglobes.common.globe.GlobeIndex;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import com.goldskinmc.pocketglobes.common.sync.RoomWatch;
import net.minecraft.server.MinecraftServer;

/** The server-side hooks each loader calls. */
public final class PocketGlobesServer {
	public static void tick(MinecraftServer server) {
		Rooms.tick(server);
		RoomWatch.tick(server);
	}

	public static void stopped() {
		Rooms.serverStopped();
		RoomWatch.serverStopped();
		GlobeIndex.clear();
	}

	private PocketGlobesServer() {
	}
}
