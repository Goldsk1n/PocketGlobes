package com.goldskinmc.pocketglobes.common.time;

import java.util.List;
import java.util.function.LongSupplier;

/**
 * Runs one server tick's room passes within the budgets. Pure: no Minecraft classes, the clock and the pass are handed in.
 *
 * <p>Pass 1 of every room runs first and is never cut: it is the work the server would have done anyway. Passes 2 and up
 * ("extras") run breadth-first (every room's second pass, then every room's third...), starting from a different room each
 * tick, and each is started only if its predicted cost (the room's moving average) fits three gates: the room's own extra
 * budget, the server-wide extra budget left, and the server's deadline. A pass that does not fit is dropped, never carried
 * over. So the worst overshoot of a budget is one pass that cost more than its prediction.
 */
public final class PassScheduler {
	/** Runs one pass of a room. */
	public interface Runner {
		void run(Slot slot);
	}

	/** Extra budgets in nanoseconds, and the clock time after which no extra pass may start. */
	public record Limits(long roomExtraNs, long serverExtraNs, long deadlineNs) {
	}

	/** One room's plan and results for this tick; the moving average of its pass cost is kept across ticks. */
	public static final class Slot {
		public final int room;
		private int planned;
		private int run;
		private int dropped;
		private long firstNs;
		private long extraNs;
		private long maxNs;
		private long averageNs;
		/** Passes dropped since the start because the server's tick was due (it ran late), or for the budgets. */
		private long droppedLate, droppedBudget;

		public Slot(int room) {
			this.room = room;
		}

		/** Starts a tick with this many planned passes. */
		public void plan(int passes) {
			planned = passes;
			run = 0;
			dropped = 0;
			firstNs = 0;
			extraNs = 0;
			maxNs = 0;
		}

		public int planned() {
			return planned;
		}

		public int run() {
			return run;
		}

		public int dropped() {
			return dropped;
		}

		public long firstNs() {
			return firstNs;
		}

		public long extraNs() {
			return extraNs;
		}

		/** The longest single pass this tick. */
		public long maxNs() {
			return maxNs;
		}

		public long droppedLate() {
			return droppedLate;
		}

		public long droppedBudget() {
			return droppedBudget;
		}

		/** The predicted cost of one pass. */
		public long averageNs() {
			return averageNs;
		}

		private void measured(long ns) {
			maxNs = Math.max(maxNs, ns);
			averageNs = averageNs == 0 ? ns : averageNs - averageNs / 8 + ns / 8;
		}
	}

	/** Runs the tick's passes. {@code rotation} picks the room extras start from (the tick count works). Gives the extras' ns. */
	public static long run(List<Slot> slots, Limits limits, LongSupplier clock, Runner runner, int rotation) {
		int maxPlanned = 0;
		for (Slot slot : slots) {
			maxPlanned = Math.max(maxPlanned, slot.planned);
			if (slot.planned >= 1) {
				long t0 = clock.getAsLong();
				runner.run(slot);
				long dt = clock.getAsLong() - t0;
				slot.run++;
				slot.firstNs = dt;
				slot.measured(dt);
			}
		}
		int n = slots.size();
		if (n == 0) {
			return 0;
		}
		int start = Math.floorMod(rotation, n);
		long extrasLeft = limits.serverExtraNs;
		long extras = 0;
		for (int k = 2; k <= maxPlanned; k++) {
			for (int i = 0; i < n; i++) {
				Slot slot = slots.get((start + i) % n);
				if (slot.planned < k) {
					continue;
				}
				long estimate = slot.averageNs;
				if (clock.getAsLong() + estimate > limits.deadlineNs) {
					slot.dropped++;
					slot.droppedLate++;
					continue;
				}
				if (slot.extraNs + estimate > limits.roomExtraNs || estimate > extrasLeft) {
					slot.dropped++;
					slot.droppedBudget++;
					continue;
				}
				long t0 = clock.getAsLong();
				runner.run(slot);
				long dt = clock.getAsLong() - t0;
				slot.run++;
				slot.extraNs += dt;
				slot.measured(dt);
				extrasLeft -= dt;
				extras += dt;
			}
		}
		return extras;
	}

	private PassScheduler() {
	}
}
