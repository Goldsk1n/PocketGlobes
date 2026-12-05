package com.goldskinmc.pocketglobes.common.time;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RatePlannerTest {
	@Test
	void exactCountsForEveryRate() {
		for (Rate rate : Rate.values()) {
			for (int ticks : new int[] {4, 100, 1000}) {
				RatePlanner planner = new RatePlanner();
				long passes = 0;
				for (int t = 0; t < ticks; t++) {
					passes += planner.plan(rate.quarters);
				}
				assertEquals((long) ticks * rate.quarters / 4, passes, rate + " over " + ticks);
			}
		}
	}

	@Test
	void slowRatesAreEvenlySpaced() {
		for (Rate rate : new Rate[] {Rate.QUARTER, Rate.HALF}) {
			RatePlanner planner = new RatePlanner();
			List<Integer> at = new ArrayList<>();
			for (int t = 0; t < 400; t++) {
				int p = planner.plan(rate.quarters);
				assertTrue(p <= 1, "at most one pass a tick at " + rate);
				if (p == 1) {
					at.add(t);
				}
			}
			int gap = 4 / rate.quarters;
			for (int i = 1; i < at.size(); i++) {
				assertEquals(gap, at.get(i) - at.get(i - 1), rate + " gap");
			}
		}
	}

	@Test
	void fastAndNormalRatesRunTheSameEveryTick() {
		for (Rate rate : new Rate[] {Rate.NORMAL, Rate.DOUBLE, Rate.QUADRUPLE}) {
			RatePlanner planner = new RatePlanner();
			for (int t = 0; t < 100; t++) {
				assertEquals(rate.quarters / 4, planner.plan(rate.quarters), rate + " at tick " + t);
			}
		}
	}

	@Test
	void frozenNeverRuns() {
		RatePlanner planner = new RatePlanner();
		for (int t = 0; t < 1000; t++) {
			assertEquals(0, planner.plan(Rate.FROZEN.quarters));
		}
	}

	@Test
	void rateChangesKeepTheCarryAndNeverBurst() {
		RatePlanner planner = new RatePlanner();
		planner.plan(Rate.QUARTER.quarters);
		planner.plan(Rate.QUARTER.quarters);
		planner.plan(Rate.QUARTER.quarters);   // 3 quarters carried
		assertEquals(3, planner.carried());
		// frozen keeps the carry, nothing runs, nothing piles up
		for (int t = 0; t < 50; t++) {
			assertEquals(0, planner.plan(Rate.FROZEN.quarters));
		}
		assertEquals(3, planner.carried());
		// the next quarter completes the pass that was three quarters along
		assertEquals(1, planner.plan(Rate.QUARTER.quarters));
		// 4x right after: four a tick, never more
		for (int t = 0; t < 20; t++) {
			assertEquals(4, planner.plan(Rate.QUADRUPLE.quarters));
		}
		// back to a quarter from 4x: the first pass waits its four ticks
		assertEquals(0, planner.plan(Rate.QUARTER.quarters));
		assertEquals(0, planner.plan(Rate.QUARTER.quarters));
		assertEquals(0, planner.plan(Rate.QUARTER.quarters));
		assertEquals(1, planner.plan(Rate.QUARTER.quarters));
	}

	@Test
	void continuousCountAcrossChanges() {
		// 4x -> frozen -> 1/4 -> 1x: the total is the sum of each stretch's own count
		RatePlanner planner = new RatePlanner();
		long passes = 0;
		int[][] stretches = {{16, 100}, {0, 100}, {1, 100}, {4, 100}};
		long expected = 0;
		for (int[] s : stretches) {
			for (int t = 0; t < s[1]; t++) {
				passes += planner.plan(s[0]);
			}
			expected += (long) s[0] * s[1] / 4;
		}
		assertEquals(expected, passes);
	}

	@Test
	void ratesByIdAndQuarters() {
		for (Rate rate : Rate.values()) {
			assertEquals(rate, Rate.byId(rate.id()).orElseThrow());
			assertEquals(rate, Rate.byQuarters(rate.quarters));
		}
		assertEquals(Rate.NORMAL, Rate.byQuarters(5));
		assertTrue(Rate.byId("fast").isEmpty());
	}

	@Test
	void rebaseRoundTrip() {
		long server = 10_000, room = 2_345;
		// scheduled from outside a pass with a delay of 7: lands 7 room ticks ahead
		long trigger = TickRebase.rebase(server + 7, server, room);
		assertEquals(room + 7, trigger);
		// made inside the room's own pass: unchanged
		assertEquals(room + 3, TickRebase.rebase(room + 3, room, room));
		// saved as a delay against room time, loaded against a later room time: the same delay
		int saved = (int) (trigger - room);
		long later = room + 500;
		assertEquals(later + 7, later + saved);
		// a tick made in one room's pass for another room keeps its delay there
		assertEquals(900 + 2, TickRebase.rebase(room + 2, room, 900));
	}
}
