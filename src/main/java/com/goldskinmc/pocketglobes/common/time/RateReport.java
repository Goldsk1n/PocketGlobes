package com.goldskinmc.pocketglobes.common.time;

import java.util.Locale;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

/** Whether a room's time runs or is frozen, and whether it is running now, for the commands that report a room. */
public final class RateReport {
	public static Component line(MinecraftServer server, int room) {
		if (RoomTimes.rate(server, room) == Rate.FROZEN) {
			return Component.translatable("pocketglobes.rate.frozen");
		}
		return Component.translatable(RoomTimes.achieved(room) == null ? "pocketglobes.rate.not_loaded" : "pocketglobes.rate.running");
	}

	/** 2 as "2x", 0.25 as "0.25x", 1.9833 as "1.98x". */
	public static String factor(double f) {
		return f == Math.rint(f) ? (long) f + "x" : String.format(Locale.ROOT, "%.2fx", f);
	}

	private RateReport() {
	}
}
