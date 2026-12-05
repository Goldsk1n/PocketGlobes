package com.goldskinmc.pocketglobes.common.room;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.goldskinmc.pocketglobes.common.room.ParaboxRules.Place;
import com.goldskinmc.pocketglobes.common.room.ParaboxRules.Resolution;
import com.goldskinmc.pocketglobes.common.room.ParaboxRules.Step;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ParaboxRulesTest {
	/** A world of named globes: where each is, which room it opens, rooms' homes and blocked arrivals. */
	private static final class TestWorld implements ParaboxRules.World<String> {
		final Map<String, Place> places = new HashMap<>();
		final Map<String, Integer> opens = new HashMap<>();
		final Map<Integer, String> homes = new HashMap<>();
		final Set<String> blocked = new HashSet<>();

		/** Puts a globe opening {@code room} at {@code place}; placing it makes it the room's home, as in the game. */
		TestWorld globe(String name, int room, Place place) {
			places.put(name, place);
			opens.put(name, room);
			homes.put(room, name);
			return this;
		}

		@Override
		public Optional<Place> whereIs(String globe) {
			return Optional.ofNullable(places.get(globe));
		}

		@Override
		public Optional<String> home(int room) {
			return Optional.ofNullable(homes.get(room));
		}

		@Override
		public boolean canArriveBeside(String globe) {
			return !blocked.contains(globe);
		}
	}

	/** A player walking through a {@link TestWorld}: where they are and their chain. */
	private static final class Walker {
		final TestWorld world;
		Place here = Place.OUTSIDE;
		List<Step<String>> chain = List.of();

		Walker(TestWorld world) {
			this.world = world;
		}

		void enter(String globe) {
			int room = world.opens.get(globe);
			chain = ParaboxRules.enter(chain, here, globe, room);
			world.homes.put(room, globe);   // entering makes the globe its room's home
			here = Place.inside(room);
		}

		Resolution<String> leave() {
			Resolution<String> r = ParaboxRules.leave(chain, ((Place.Inside) here).room(), world);
			chain = r.chain();
			here = switch (r) {
				case Resolution.Arrive<String> a -> a.place();
				case Resolution.Fallback<String> f -> Place.OUTSIDE;
				case Resolution.Infinity<String> i -> Place.inside(ParaboxRules.INFINITY_ROOM);
			};
			return r;
		}

		/** Leaves and checks the player arrived beside {@code globe}, at {@code place}. */
		void leaveTo(String globe, Place place) {
			Resolution<String> r = leave();
			Resolution.Arrive<String> a = assertInstanceOf(Resolution.Arrive.class, r, "leaving to " + globe);
			assertEquals(globe, a.globe());
			assertEquals(place, a.place());
		}
	}

	@Test
	void oneGlobeInAndOut() {
		TestWorld world = new TestWorld().globe("g1", 1, Place.OUTSIDE);
		Walker p = new Walker(world);
		p.enter("g1");
		assertEquals(List.of(new Step<>("g1", 1)), p.chain);
		p.leaveTo("g1", Place.OUTSIDE);
		assertTrue(p.chain.isEmpty());
	}

	@Test
	void nestedFiveDeepInAndOutInOrder() {
		TestWorld world = new TestWorld().globe("g1", 1, Place.OUTSIDE);
		for (int i = 2; i <= 5; i++) {
			world.globe("g" + i, i, Place.inside(i - 1));
		}
		Walker p = new Walker(world);
		for (int i = 1; i <= 5; i++) {
			p.enter("g" + i);
			assertEquals(Place.inside(i), p.here);
		}
		assertEquals(5, p.chain.size());
		for (int i = 5; i >= 2; i--) {
			p.leaveTo("g" + i, Place.inside(i - 1));
			assertEquals(i - 1, p.chain.size());
		}
		p.leaveTo("g1", Place.OUTSIDE);
		assertTrue(p.chain.isEmpty());
	}

	@Test
	void selfContainingGlobe() {
		// gA is room 1's own globe, inside room 1
		TestWorld world = new TestWorld().globe("out", 1, Place.OUTSIDE).globe("gA", 1, Place.inside(1));
		Walker p = new Walker(world);
		p.enter("out");
		for (int i = 0; i < 3; i++) {
			p.enter("gA");
			assertEquals(Place.inside(1), p.here);
		}
		assertEquals(4, p.chain.size());
		for (int i = 0; i < 3; i++) {
			p.leaveTo("gA", Place.inside(1));   // the same room, beside its small globe: not a paradox
		}
		p.leaveTo("out", Place.OUTSIDE);
		assertTrue(p.chain.isEmpty());
	}

	@Test
	void twoRoomsContainingEachOther() {
		// Room 1 holds a globe of room 2, room 2 holds a globe of room 1
		TestWorld world = new TestWorld().globe("out", 1, Place.OUTSIDE)
				.globe("gB", 2, Place.inside(1))
				.globe("gA", 1, Place.inside(2));
		Walker p = new Walker(world);
		p.enter("out");
		p.enter("gB");
		p.enter("gA");
		p.enter("gB");
		assertEquals(Place.inside(2), p.here);
		p.leaveTo("gB", Place.inside(1));
		p.leaveTo("gA", Place.inside(2));
		p.leaveTo("gB", Place.inside(1));
		p.leaveTo("out", Place.OUTSIDE);
	}

	@Test
	void emptyChainWithARealHome() {
		TestWorld world = new TestWorld().globe("g1", 1, Place.OUTSIDE).globe("g2", 2, Place.inside(1));
		Resolution<String> r = ParaboxRules.leave(List.of(), 1, world);
		assertEquals(new Resolution.Arrive<>("g1", Place.OUTSIDE, List.of()), r);
		// A home inside another room is fine while that room's home leads out
		assertEquals(new Resolution.Arrive<>("g2", Place.inside(1), List.of()), ParaboxRules.leave(List.of(), 2, world));
		// No home at all: back to the real world
		assertInstanceOf(Resolution.Fallback.class, ParaboxRules.leave(List.of(), 7, world));
		// A gone home globe: the same
		world.places.remove("g1");
		assertInstanceOf(Resolution.Fallback.class, ParaboxRules.leave(List.of(), 1, world));
	}

	@Test
	void emptyChainWithHomeInsideItselfIsAParadox() {
		TestWorld world = new TestWorld().globe("gA", 1, Place.inside(1));
		assertFalse(ParaboxRules.grounded(1, world));
		assertInstanceOf(Resolution.Infinity.class, ParaboxRules.leave(List.of(), 1, world));
		// The infinity room has a way back
		assertInstanceOf(Resolution.Fallback.class, ParaboxRules.leave(List.of(), ParaboxRules.INFINITY_ROOM, world));
	}

	@Test
	void emptyChainWithHomesInEachOtherIsAParadox() {
		// A's home is in B, B's home is in A
		TestWorld world = new TestWorld().globe("gA", 1, Place.inside(2)).globe("gB", 2, Place.inside(1));
		assertInstanceOf(Resolution.Infinity.class, ParaboxRules.leave(List.of(), 1, world));
		assertInstanceOf(Resolution.Infinity.class, ParaboxRules.leave(List.of(), 2, world));
		// With a chain the same rooms are no paradox: the chain leads out
		world.globe("out", 1, Place.OUTSIDE);
		Walker p = new Walker(world);
		p.enter("out");
		p.enter("gB");
		p.leaveTo("gB", Place.inside(1));
		p.leaveTo("out", Place.OUTSIDE);
	}

	@Test
	void staleChainGivesWayToTheHome() {
		TestWorld world = new TestWorld().globe("g1", 1, Place.OUTSIDE).globe("g2", 2, Place.OUTSIDE);
		// The chain ends in room 2, but the player is in room 1 (put there by command)
		Resolution<String> r = ParaboxRules.leave(List.of(new Step<>("g2", 2)), 1, world);
		assertEquals(new Resolution.Arrive<>("g1", Place.OUTSIDE, List.of()), r);
		// Entering from a room the chain does not end in starts a new chain
		assertEquals(List.of(new Step<>("g1", 1)), ParaboxRules.enter(List.of(new Step<>("g2", 2)), Place.inside(3), "g1", 1));
		// Entering from the real world always starts a new chain
		assertEquals(List.of(new Step<>("g1", 1)), ParaboxRules.enter(List.of(new Step<>("g2", 2)), Place.OUTSIDE, "g1", 1));
	}

	@Test
	void blockedArrivalFallsBack() {
		TestWorld world = new TestWorld().globe("g1", 1, Place.OUTSIDE)
				.globe("g2", 2, Place.inside(1))
				.globe("g3", 3, Place.inside(2));
		Walker p = new Walker(world);
		p.enter("g1");
		p.enter("g2");
		p.enter("g3");
		world.blocked.add("g3");
		p.leaveTo("g2", Place.inside(1));   // no room beside g3: out one more level, beside g2
		assertEquals(List.of(new Step<>("g1", 1)), p.chain);
		// A blocked globe in the real world falls back to the real world
		world.blocked.add("g1");
		assertInstanceOf(Resolution.Fallback.class, p.leave());
		assertTrue(p.chain.isEmpty());
	}

	@Test
	void goneGlobeFallsBackAsBlockedDoes() {
		TestWorld world = new TestWorld().globe("g1", 1, Place.OUTSIDE)
				.globe("g2", 2, Place.inside(1))
				.globe("g3", 3, Place.inside(2));
		Walker p = new Walker(world);
		p.enter("g1");
		p.enter("g2");
		p.enter("g3");
		world.places.remove("g3");   // broken while the player was inside
		p.leaveTo("g2", Place.inside(1));
	}

	@Test
	void blockedClimbIsCappedAtEightSteps() {
		// Rooms 1..n nested, every globe blocked but the real-world one
		for (int n : new int[] {9, 10}) {
			TestWorld world = new TestWorld().globe("g1", 1, Place.OUTSIDE);
			for (int i = 2; i <= n; i++) {
				world.globe("g" + i, i, Place.inside(i - 1));
				world.blocked.add("g" + i);
			}
			Walker p = new Walker(world);
			for (int i = 1; i <= n; i++) {
				p.enter("g" + i);
			}
			Resolution<String> r = ParaboxRules.leave(p.chain, n, world);
			if (n == 9) {
				// 8 climbs past g9..g2, then g1: allowed
				assertEquals(new Resolution.Arrive<>("g1", Place.OUTSIDE, List.of()), r);
			} else {
				assertInstanceOf(Resolution.Infinity.class, r, "9 climbs");
			}
		}
	}

	@Test
	void blockedLoopEndsInTheInfinityRoom() {
		// Two rooms holding each other, both inner globes blocked, a long chain round the loop
		TestWorld world = new TestWorld().globe("out", 1, Place.OUTSIDE)
				.globe("gB", 2, Place.inside(1))
				.globe("gA", 1, Place.inside(2));
		Walker p = new Walker(world);
		p.enter("out");
		for (int i = 0; i < 10; i++) {
			p.enter("gB");
			p.enter("gA");
		}
		world.blocked.add("gA");
		world.blocked.add("gB");
		assertInstanceOf(Resolution.Infinity.class, p.leave());
		assertEquals(Place.inside(ParaboxRules.INFINITY_ROOM), p.here);
		assertInstanceOf(Resolution.Fallback.class, p.leave());
		assertEquals(Place.OUTSIDE, p.here);
	}

	@Test
	void chainIsCappedAndKeepsTheWayOut() {
		TestWorld world = new TestWorld().globe("out", 1, Place.OUTSIDE).globe("gA", 1, Place.inside(1));
		Walker p = new Walker(world);
		p.enter("out");
		for (int i = 0; i < 100; i++) {
			p.enter("gA");
		}
		assertEquals(ParaboxRules.MAX_CHAIN, p.chain.size());
		assertEquals(new Step<>("out", 1), p.chain.getFirst());
		for (int i = 0; i < ParaboxRules.MAX_CHAIN - 1; i++) {
			p.leaveTo("gA", Place.inside(1));
		}
		p.leaveTo("out", Place.OUTSIDE);
	}

	@Test
	void fiftyScriptedRunsAlwaysEndSomewhere() {
		for (int seed = 0; seed < 50; seed++) {
			long s = seed;
			assertTimeoutPreemptively(Duration.ofSeconds(5), () -> scriptedRun(s), "seed " + seed);
		}
	}

	/**
	 * One random run: 6 rooms, 10 globes placed in the real world or in random rooms (their own included), entered,
	 * left, moved, broken and blocked at random. Every leave must end in a defined place, the chain must stay within its
	 * cap, and from any point leaving over and over must reach the real world.
	 */
	private static void scriptedRun(long seed) {
		Random random = new Random(seed);
		int rooms = 6;
		TestWorld world = new TestWorld();
		List<String> globes = new ArrayList<>();
		for (int i = 0; i < 10; i++) {
			String name = "g" + i;
			globes.add(name);
			int room = 1 + random.nextInt(rooms);
			world.globe(name, room, randomPlace(random, rooms));
		}
		Walker p = new Walker(world);
		int leaves = 0;
		for (int move = 0; move < 400; move++) {
			int roll = random.nextInt(100);
			if (roll < 45) {
				List<String> here = globes.stream().filter(g -> p.here.equals(world.places.get(g))).toList();
				if (!here.isEmpty()) {
					p.enter(here.get(random.nextInt(here.size())));
					continue;
				}
			}
			if (roll < 80) {
				if (p.here instanceof Place.Inside) {
					checkLeave(p, world);
					leaves++;
				}
			} else if (roll < 90) {
				String g = globes.get(random.nextInt(globes.size()));
				Place place = randomPlace(random, rooms);
				world.places.put(g, place);
				world.homes.put(world.opens.get(g), g);   // placing makes it the home
			} else if (roll < 95) {
				String g = globes.get(random.nextInt(globes.size()));
				if (!world.blocked.remove(g)) {
					world.blocked.add(g);
				}
			} else {
				world.places.remove(globes.get(random.nextInt(globes.size())));
			}
			assertTrue(p.chain.size() >= 0 && p.chain.size() <= ParaboxRules.MAX_CHAIN);
		}
		assertTrue(leaves > 0, "the run left a room at least once");
		// From wherever the run ended, leaving again and again reaches the real world
		int bound = p.chain.size() + ParaboxRules.MAX_CLIMB + 2;
		for (int i = 0; i < bound && p.here instanceof Place.Inside; i++) {
			checkLeave(p, world);
		}
		assertEquals(Place.OUTSIDE, p.here, "seed " + seed + " never got out");
	}

	private static void checkLeave(Walker p, TestWorld world) {
		int before = p.chain.size();
		Resolution<String> r = p.leave();
		assertTrue(p.chain.size() <= Math.max(0, before - 1), "leaving never grows the chain");
		if (r instanceof Resolution.Arrive<String> a) {
			assertEquals(Optional.of(a.place()), world.whereIs(a.globe()), "arrived where the globe is");
			assertTrue(world.canArriveBeside(a.globe()), "arrived on a free place");
		}
	}

	private static Place randomPlace(Random random, int rooms) {
		return random.nextInt(3) == 0 ? Place.OUTSIDE : Place.inside(1 + random.nextInt(rooms));
	}
}
