package com.goldskinmc.pocketglobes.common.time;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.IntToLongFunction;
import org.junit.jupiter.api.Test;

class PassSchedulerTest {
	private static final long MS = 1_000_000L;

	/** A clock that moves only when a pass runs: each pass costs what {@code cost} says for its room. */
	private static final class FakeClock {
		long now;
		final List<Integer> order = new ArrayList<>();

		PassScheduler.Runner runner(IntToLongFunction cost) {
			return slot -> {
				order.add(slot.room);
				now += cost.applyAsLong(slot.room);
			};
		}
	}

	private static List<PassScheduler.Slot> slots(int rooms, int planned) {
		List<PassScheduler.Slot> slots = new ArrayList<>();
		for (int i = 0; i < rooms; i++) {
			PassScheduler.Slot slot = new PassScheduler.Slot(i);
			slot.plan(planned);
			slots.add(slot);
		}
		return slots;
	}

	private static PassScheduler.Limits limits(long roomMs, long serverMs) {
		return new PassScheduler.Limits(roomMs * MS, serverMs * MS, Long.MAX_VALUE);
	}

	@Test
	void underBudgetEverythingRuns() {
		FakeClock clock = new FakeClock();
		List<PassScheduler.Slot> slots = slots(3, 4);
		PassScheduler.run(slots, limits(100, 100), () -> clock.now, clock.runner(r -> MS), 0);
		for (PassScheduler.Slot slot : slots) {
			assertEquals(4, slot.run());
			assertEquals(0, slot.dropped());
		}
	}

	@Test
	void passOneIsNeverCut() {
		FakeClock clock = new FakeClock();
		List<PassScheduler.Slot> slots = slots(5, 4);
		PassScheduler.run(slots, new PassScheduler.Limits(0, 0, 0), () -> clock.now, clock.runner(r -> 50 * MS), 0);
		for (PassScheduler.Slot slot : slots) {
			assertEquals(1, slot.run());
			assertEquals(3, slot.dropped());
			assertEquals(50 * MS, slot.firstNs());
			assertEquals(0, slot.extraNs());
		}
	}

	@Test
	void roomBudgetCutsItsOwnExtras() {
		FakeClock clock = new FakeClock();
		List<PassScheduler.Slot> slots = slots(3, 4);
		PassScheduler.run(slots, limits(2, 100), () -> clock.now, clock.runner(r -> MS), 0);
		for (PassScheduler.Slot slot : slots) {
			assertEquals(3, slot.run(), "pass 1 plus two 1 ms extras in a 2 ms budget");
			assertEquals(1, slot.dropped());
			assertEquals(2 * MS, slot.extraNs());
		}
	}

	@Test
	void extrasAreBreadthFirst() {
		FakeClock clock = new FakeClock();
		List<PassScheduler.Slot> slots = slots(4, 4);
		// server budget for exactly four extras: every room gets its second pass, nobody a third
		PassScheduler.run(slots, limits(100, 4), () -> clock.now, clock.runner(r -> MS), 0);
		for (PassScheduler.Slot slot : slots) {
			assertEquals(2, slot.run());
			assertEquals(2, slot.dropped());
		}
		assertEquals(List.of(0, 1, 2, 3, 0, 1, 2, 3), clock.order);
	}

	@Test
	void rotationSharesExtrasFairly() {
		FakeClock clock = new FakeClock();
		int rooms = 10;
		List<PassScheduler.Slot> slots = new ArrayList<>();
		for (int i = 0; i < rooms; i++) {
			slots.add(new PassScheduler.Slot(i));
		}
		long[] runs = new long[rooms];
		for (int tick = 0; tick < 100; tick++) {
			for (PassScheduler.Slot slot : slots) {
				slot.plan(4);
			}
			// room for five extras a tick among ten rooms that want three each
			PassScheduler.run(slots, limits(100, 5), () -> clock.now, clock.runner(r -> MS), tick);
			for (int i = 0; i < rooms; i++) {
				runs[i] += slots.get(i).run();
			}
		}
		for (int i = 0; i < rooms; i++) {
			assertEquals(150, runs[i], "room " + i + ": 100 first passes and half of the 100 ticks' extras");
		}
	}

	@Test
	void neverMoreThanOnePassOverBudget() {
		Random random = new Random(42);
		FakeClock clock = new FakeClock();
		int rooms = 12;
		List<PassScheduler.Slot> slots = new ArrayList<>();
		for (int i = 0; i < rooms; i++) {
			slots.add(new PassScheduler.Slot(i));
		}
		long serverBudget = 10 * MS, roomBudget = 2 * MS;
		for (int tick = 0; tick < 2000; tick++) {
			for (PassScheduler.Slot slot : slots) {
				slot.plan(random.nextInt(5) == 0 ? 0 : 1 + random.nextInt(4));
			}
			long[] maxPass = new long[1];
			// costs swing: mostly near 0.8 ms, now and then a spike up to 4 ms the average did not see coming
			PassScheduler.Runner runner = slot -> {
				long cost = random.nextInt(20) == 0 ? (1 + random.nextInt(4)) * MS : 500_000 + random.nextInt(600_000);
				maxPass[0] = Math.max(maxPass[0], cost);
				clock.now += cost;
			};
			long extras = PassScheduler.run(slots, new PassScheduler.Limits(roomBudget, serverBudget, Long.MAX_VALUE), () -> clock.now, runner, tick);
			assertTrue(extras <= serverBudget + maxPass[0], "tick " + tick + ": extras " + extras + " over budget by more than one pass");
			for (PassScheduler.Slot slot : slots) {
				assertTrue(slot.extraNs() <= roomBudget + maxPass[0], "room budget at tick " + tick);
				assertEquals(slot.planned(), slot.run() + slot.dropped(), "every planned pass is run or dropped");
			}
		}
	}

	@Test
	void deadlineStopsExtrasOnly() {
		FakeClock clock = new FakeClock();
		clock.now = 1000 * MS;
		List<PassScheduler.Slot> slots = slots(3, 4);
		// the tick is already late: no extras, pass 1 still runs
		PassScheduler.run(slots, new PassScheduler.Limits(100 * MS, 100 * MS, 999 * MS), () -> clock.now, clock.runner(r -> MS), 0);
		for (PassScheduler.Slot slot : slots) {
			assertEquals(1, slot.run());
			assertEquals(3, slot.dropped());
		}
		// a deadline with room for two more 1 ms passes
		clock.now = 0;
		for (PassScheduler.Slot slot : slots) {
			slot.plan(4);
		}
		PassScheduler.run(slots, new PassScheduler.Limits(100 * MS, 100 * MS, 5 * MS), () -> clock.now, clock.runner(r -> MS), 0);
		int extras = slots.stream().mapToInt(s -> s.run() - 1).sum();
		assertEquals(2, extras);
	}

	@Test
	void dropsAreNotRepaid() {
		FakeClock clock = new FakeClock();
		List<PassScheduler.Slot> slots = slots(2, 4);
		PassScheduler.run(slots, limits(100, 0), () -> clock.now, clock.runner(r -> MS), 0);
		assertEquals(3, slots.get(0).dropped());
		// next tick, budget to spare: exactly the planned passes, none owed from before
		for (PassScheduler.Slot slot : slots) {
			slot.plan(4);
		}
		PassScheduler.run(slots, limits(100, 100), () -> clock.now, clock.runner(r -> MS), 1);
		for (PassScheduler.Slot slot : slots) {
			assertEquals(4, slot.run());
			assertEquals(0, slot.dropped());
		}
	}

	@Test
	void slowAndFrozenRoomsPlanNothingExtra() {
		FakeClock clock = new FakeClock();
		List<PassScheduler.Slot> slots = slots(2, 0);
		slots.get(1).plan(1);
		PassScheduler.run(slots, limits(100, 100), () -> clock.now, clock.runner(r -> MS), 0);
		assertEquals(0, slots.get(0).run());
		assertEquals(1, slots.get(1).run());
		assertEquals(List.of(1), clock.order);
	}

	@Test
	void statsRing() {
		PassStats stats = new PassStats();
		for (int i = 0; i < 150; i++) {
			stats.record(4, 3, 1, 1000, 2000 + i, 900);
		}
		assertEquals(PassStats.SIZE, stats.filled());
		assertEquals(300, stats.recentRun());
		assertEquals(100, stats.recentDropped());
		assertEquals(450, stats.totalRun());
		assertEquals(2149, stats.recentMaxExtraNs());
		assertEquals(150, stats.ticks());
		assertEquals(900, stats.recentMaxPassNs());
		assertEquals(0, stats.recentOverBudget(2000));
		assertEquals(PassStats.SIZE, stats.recentOverBudget(1000));
	}
}
