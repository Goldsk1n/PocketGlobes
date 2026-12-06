package com.goldskinmc.pocketglobes.common.time;

/**
 * One room's pass record: the last {@link #SIZE} server ticks in a ring, and running totals since the server started.
 * Pure: no Minecraft classes.
 */
public final class PassStats {
	public static final int SIZE = 100;
	/** Ticks in the window the achieved rate is measured over: a minute. */
	public static final int MINUTE = 1200;

	private final int[] planned = new int[SIZE];
	private final int[] run = new int[SIZE];
	private final int[] dropped = new int[SIZE];
	private final long[] firstNs = new long[SIZE];
	private final long[] extraNs = new long[SIZE];
	private final long[] maxPassNs = new long[SIZE];
	private int next;
	private int filled;
	/** Passes run in each of the last {@link #MINUTE} ticks, and their sum. */
	private final short[] minuteRun = new short[MINUTE];
	private int minuteNext;
	private int minuteFilled;
	private long minuteSum;

	private long totalPlanned;
	private long totalRun;
	private long totalDropped;
	private long totalFirstNs;
	private long totalExtraNs;
	private long ticks;

	/** One tick: passes planned, run and dropped, ns of first passes, ns of extra passes, ns of the longest single pass. */
	public void record(int planned, int run, int dropped, long firstNs, long extraNs, long maxPassNs) {
		this.planned[next] = planned;
		this.run[next] = run;
		this.dropped[next] = dropped;
		this.firstNs[next] = firstNs;
		this.extraNs[next] = extraNs;
		this.maxPassNs[next] = maxPassNs;
		next = (next + 1) % SIZE;
		filled = Math.min(filled + 1, SIZE);
		minuteSum += run - minuteRun[minuteNext];
		minuteRun[minuteNext] = (short) Math.min(run, Short.MAX_VALUE);
		minuteNext = (minuteNext + 1) % MINUTE;
		minuteFilled = Math.min(minuteFilled + 1, MINUTE);
		totalPlanned += planned;
		totalRun += run;
		totalDropped += dropped;
		totalFirstNs += firstNs;
		totalExtraNs += extraNs;
		ticks++;
	}

	/** Ticks the achieved rate is measured over: the last minute, or fewer since the room started ticking. */
	public int minuteTicks() {
		return minuteFilled;
	}

	/** The rate the room ran at over {@link #minuteTicks()}: passes run per tick (2 for a double room that dropped none). */
	public double minuteRate() {
		return minuteFilled == 0 ? 0 : (double) minuteSum / minuteFilled;
	}

	/** Ticks held in the ring (up to {@link #SIZE}). */
	public int filled() {
		return filled;
	}

	public long recentPlanned() {
		return sum(planned);
	}

	public long recentRun() {
		return sum(run);
	}

	public long recentDropped() {
		return sum(dropped);
	}

	public long recentFirstNs() {
		return sum(firstNs);
	}

	public long recentExtraNs() {
		return sum(extraNs);
	}

	public int recentMaxRun() {
		int max = 0;
		for (int i = 0; i < filled; i++) {
			max = Math.max(max, run[i]);
		}
		return max;
	}

	public long recentMaxExtraNs() {
		long max = 0;
		for (int i = 0; i < filled; i++) {
			max = Math.max(max, extraNs[i]);
		}
		return max;
	}

	/** The longest single pass in the ring. */
	public long recentMaxPassNs() {
		long max = 0;
		for (int i = 0; i < filled; i++) {
			max = Math.max(max, maxPassNs[i]);
		}
		return max;
	}

	/** Ticks in the ring whose extras went over {@code budget} by more than that tick's longest pass (should be none). */
	public int recentOverBudget(long budget) {
		int over = 0;
		for (int i = 0; i < filled; i++) {
			if (extraNs[i] > budget + maxPassNs[i]) {
				over++;
			}
		}
		return over;
	}

	public long totalPlanned() {
		return totalPlanned;
	}

	public long totalRun() {
		return totalRun;
	}

	public long totalDropped() {
		return totalDropped;
	}

	public long totalFirstNs() {
		return totalFirstNs;
	}

	public long totalExtraNs() {
		return totalExtraNs;
	}

	public long ticks() {
		return ticks;
	}

	private long sum(int[] a) {
		long s = 0;
		for (int i = 0; i < filled; i++) {
			s += a[i];
		}
		return s;
	}

	private long sum(long[] a) {
		long s = 0;
		for (int i = 0; i < filled; i++) {
			s += a[i];
		}
		return s;
	}
}
