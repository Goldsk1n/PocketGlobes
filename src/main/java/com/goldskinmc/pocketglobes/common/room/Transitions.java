package com.goldskinmc.pocketglobes.common.room;

import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.level.ServerPlayer;

/**
 * How going into and out of a globe looks, a client option (owner, Dec 9): the full flights, short ones (the default), or
 * none (a cut, covered while the new place is built). The server times the move by it, so each player's client tells it
 * theirs ({@code Payloads.TransitionChoice}) on joining and when it changes.
 *
 * <p>Short: in 0.8 s; out, from pressing use to free movement in about 1.2 s: the hold, the glide through the opening (the
 * leave is asked as the hold ends, so the move happens while it glides) and the flight out.
 */
public enum Transitions {
	FULL(24, 24, 10, 350_000_000L, false),
	SHORT(16, 9, 6, 250_000_000L, true),
	NONE(1, 0, 6, 0, true);

	/** Ticks of the flight in, after which the server moves the player in. */
	public final int inTicks;
	/** Ticks of the flight out, sent with the move out; 0 for none. */
	public final int outTicks;
	/** Client ticks use is held on the glass before leaving. */
	public final int holdTicks;
	/** The glide through the opening, after the hold. */
	public final long glideNanos;
	/** Whether the leave is asked as the hold ends (the move overlapping the glide), not once the glide is over. */
	public final boolean askAtHold;

	Transitions(int inTicks, int outTicks, int holdTicks, long glideNanos, boolean askAtHold) {
		this.inTicks = inTicks;
		this.outTicks = outTicks;
		this.holdTicks = holdTicks;
		this.glideNanos = glideNanos;
		this.askAtHold = askAtHold;
	}

	public static final Transitions DEFAULT = SHORT;

	public static Transitions byId(int id) {
		Transitions[] all = values();
		return id >= 0 && id < all.length ? all[id] : DEFAULT;
	}

	private static final Map<ServerPlayer, Transitions> CHOSEN = new WeakHashMap<>();

	/** A player's choice, as their client last told it; the default until it has. */
	public static Transitions of(ServerPlayer player) {
		return CHOSEN.getOrDefault(player, DEFAULT);
	}

	/** Server thread. */
	public static void choose(ServerPlayer player, int id) {
		CHOSEN.put(player, byId(id));
	}
}
