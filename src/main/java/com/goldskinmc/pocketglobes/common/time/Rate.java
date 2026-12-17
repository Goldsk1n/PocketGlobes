package com.goldskinmc.pocketglobes.common.time;

import java.util.Locale;
import java.util.Optional;

/**
 * Whether time runs in a room: normally or frozen (owner, Dec 17: faster and slower rates were removed for balance; a saved
 * quarter, half, double or quadruple room loads as normal). Kept in quarters of the server's rate so old saves still read.
 * Pure: no Minecraft classes.
 */
public enum Rate {
	FROZEN(0),
	NORMAL(4);

	/** Room ticks per four server ticks. */
	public final int quarters;

	Rate(int quarters) {
		this.quarters = quarters;
	}

	public String id() {
		return name().toLowerCase(Locale.ROOT);
	}

	/** The rate as a factor of the server's: 0 or 1. */
	public double factor() {
		return quarters / 4.0;
	}

	public static Optional<Rate> byId(String id) {
		for (Rate rate : values()) {
			if (rate.id().equals(id)) {
				return Optional.of(rate);
			}
		}
		return Optional.empty();
	}

	/** The rate with this many quarters, or normal for a value no rate has (a save edited by hand). */
	public static Rate byQuarters(int quarters) {
		for (Rate rate : values()) {
			if (rate.quarters == quarters) {
				return rate;
			}
		}
		return NORMAL;
	}
}
