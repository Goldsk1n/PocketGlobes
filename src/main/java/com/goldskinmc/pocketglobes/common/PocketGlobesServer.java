package com.goldskinmc.pocketglobes.common;

import com.goldskinmc.pocketglobes.common.holder.HolderIndex;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import com.goldskinmc.pocketglobes.common.swap.Swap;
import com.goldskinmc.pocketglobes.common.swap.SwapGesture;
import com.goldskinmc.pocketglobes.common.sync.OutsideWatch;
import com.goldskinmc.pocketglobes.common.sync.RoomWatch;
import com.goldskinmc.pocketglobes.common.time.RoomTimes;
import net.minecraft.server.MinecraftServer;

/** The server-side hooks each loader calls. */
public final class PocketGlobesServer {
	private static boolean resumed;

	public static void tick(MinecraftServer server) {
		if (!resumed) {
			resumed = true;
			Swap.resume(server);
			com.goldskinmc.pocketglobes.common.swap.RoomTurn.resume(server);
		}
		Rooms.tick(server);
		com.goldskinmc.pocketglobes.common.room.GlobeTrail.tick(server);
		SwapGesture.tick(server);
		Swap.tick(server);
		RoomWatch.tick(server);
		com.goldskinmc.pocketglobes.common.sync.PortalWatch.tick(server);
		com.goldskinmc.pocketglobes.common.portal.PortalTravel.tick(server);
		com.goldskinmc.pocketglobes.common.portal.GlobeLinking.tick(server);
		OutsideWatch.tick(server);
		com.goldskinmc.pocketglobes.common.sound.GlobeSounds.tick(server);
		RoomTimes.tick(server);
	}

	/** Before the worlds are saved: swaps still placing are finished, so the save holds them whole. */
	public static void stopping(MinecraftServer server) {
		Swap.finishAll(server);
		com.goldskinmc.pocketglobes.common.sync.PortalWatch.stopping(server);
	}

	public static void stopped() {
		resumed = false;
		Rooms.serverStopped();
		SwapGesture.serverStopped();
		Swap.serverStopped();
		RoomTimes.serverStopped();
		RoomWatch.serverStopped();
		com.goldskinmc.pocketglobes.common.sync.PortalWatch.serverStopped();
		com.goldskinmc.pocketglobes.common.portal.PortalTravel.serverStopped();
		com.goldskinmc.pocketglobes.common.portal.GlobeLinking.serverStopped();
		OutsideWatch.serverStopped();
		HolderIndex.clear();
	}

	private PocketGlobesServer() {
	}
}
