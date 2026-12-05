package com.goldskinmc.pocketglobes.common.time;

import java.util.Locale;
import java.util.Optional;

/** How fast time runs in a room, in quarters of the server's rate. Pure: no Minecraft classes. */
public enum Rate {
	FROZEN(0),
	QUARTER(1),
	HALF(2),
	NORMAL(4),
	DOUBLE(8),
	QUADRUPLE(16);

	/** Room ticks per four server ticks. */
	public final int quarters;

	Rate(int quarters) {
		this.quarters = quarters;
	}

	public String id() {
		return name().toLowerCase(Locale.ROOT);
	}

	/** The rate as a factor of the server's: 0, 0.25 ... 4. */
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
