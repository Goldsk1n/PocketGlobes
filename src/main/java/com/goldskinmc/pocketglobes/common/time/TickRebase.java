package com.goldskinmc.pocketglobes.common.time;

/**
 * Scheduled ticks keep their trigger as an absolute time. A room's ticks are kept in its own time, so a tick made against
 * another clock (the server's, or another room's during a pass) is moved by the difference. Pure: no Minecraft classes.
 */
public final class TickRebase {
	/** A trigger made at {@code basis} on one clock, moved to the same delay on a clock now at {@code roomTime}. */
	public static long rebase(long trigger, long basis, long roomTime) {
		return trigger + (roomTime - basis);
	}

	private TickRebase() {
	}
}
