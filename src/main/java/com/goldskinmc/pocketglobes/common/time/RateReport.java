package com.goldskinmc.pocketglobes.common.time;

import java.util.Locale;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

/**
 * A room's time rate as set and as it ran over the last minute, for the commands that report a room: extra passes are
 * dropped when the server's tick is due or a budget is spent, so a busy server runs a fast room slower than set.
 */
public final class RateReport {
	public static Component line(MinecraftServer server, int room) {
		Rate set = RoomTimes.rate(server, room);
		String setText = set.id() + " (" + factor(set.factor()) + ")";
		RoomTimes.Achieved achieved = RoomTimes.achieved(room);
		if (achieved == null) {
			return Component.translatable("pocketglobes.rate.not_loaded", setText);
		}
		return Component.translatable("pocketglobes.rate.achieved", setText, Math.max(1, achieved.ticks() / 20), factor(achieved.factor()));
	}

	/** 2 as "2x", 0.25 as "0.25x", 1.9833 as "1.98x". */
	public static String factor(double f) {
		return f == Math.rint(f) ? (long) f + "x" : String.format(Locale.ROOT, "%.2fx", f);
	}

	private RateReport() {
	}
}
