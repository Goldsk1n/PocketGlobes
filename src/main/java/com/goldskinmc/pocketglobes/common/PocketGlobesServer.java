package com.goldskinmc.pocketglobes.common;

import com.goldskinmc.pocketglobes.common.holder.HolderIndex;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import com.goldskinmc.pocketglobes.common.sync.RoomWatch;
import com.goldskinmc.pocketglobes.common.time.RoomTimes;
import net.minecraft.server.MinecraftServer;

/** The server-side hooks each loader calls. */
public final class PocketGlobesServer {
	public static void tick(MinecraftServer server) {
		Rooms.tick(server);
		RoomWatch.tick(server);
		RoomTimes.tick(server);
	}

	public static void stopped() {
		Rooms.serverStopped();
		RoomTimes.serverStopped();
		RoomWatch.serverStopped();
		HolderIndex.clear();
	}

	private PocketGlobesServer() {
	}
}
