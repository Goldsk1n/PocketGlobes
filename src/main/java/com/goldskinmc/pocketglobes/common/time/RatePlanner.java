package com.goldskinmc.pocketglobes.common.time;

/**
 * How many passes a room gets each server tick: quarters add up, every whole four is a pass, the rest waits for the next
 * tick. Exact and evenly spaced (a half room runs every other tick, a quarter room every fourth), integers only. The rest is
 * kept when the rate changes, so a change never bursts. Pure: no Minecraft classes.
 */
public final class RatePlanner {
	private int acc;

	/** Plans one server tick at this many quarters (0-16) and gives its passes. */
	public int plan(int quarters) {
		if (quarters < 0) {
			throw new IllegalArgumentException("quarters " + quarters);
		}
		acc += quarters;
		int passes = acc / 4;
		acc %= 4;
		return passes;
	}

	/** The quarters carried to the next tick, 0-3. */
	public int carried() {
		return acc;
	}
}
