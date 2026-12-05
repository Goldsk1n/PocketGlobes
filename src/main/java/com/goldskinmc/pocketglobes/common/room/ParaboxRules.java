package com.goldskinmc.pocketglobes.common.room;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Going into globes and out of rooms, Parabox-style: pure rules, no Minecraft classes, so they are tested in plain JUnit.
 * The caller tells the rules about the world through {@link World} and maps the results onto teleports. Globes are of
 * any type {@code G} the caller picks (on the server, {@link GlobeRef}).
 *
 * <p>Each player keeps a chain of {@link Step}s, outermost first: the globe they went in through and the room it opened.
 *
 * <ul>
 * <li><b>Entering</b> a globe pushes a step. Entering the room you are already in, through its own small globe inside it
 * (a self-containing room), is allowed and pushes a step too: you go one deeper. Entering from the real world starts a
 * new chain, and so does entering from a room the chain does not end in (the chain was stale, say after a teleport by
 * command).</li>
 * <li><b>The chain cap</b> is {@link #MAX_CHAIN} steps. Over it, the step after the first is dropped: the first step
 * (normally the globe in the real world) is the way out and is always kept. Long chains come from going round a loop
 * (a self-containing room, or two rooms holding each other's globes), where the dropped steps are repeats of the kept
 * ones, so leaving still comes out where the player went in, only in fewer steps.</li>
 * <li><b>Leaving</b> pops the last step and puts the player beside its globe, wherever that globe is now: in the real
 * world, or inside a room. That room may be the very room being left (a self-containing room: you arrive in the same
 * room, beside its small globe). That is normal, not a paradox.</li>
 * <li>With an <b>empty chain</b> (or one that does not end in the room being left, which is then thrown away), the
 * room's <b>home</b> globe is used: where it was last placed or entered through. With no home, or a home globe that is
 * gone, the player falls back to the real world ({@link Fallback}).</li>
 * <li><b>Blocked or gone:</b> when the place beside the globe is not free, or a globe from the chain is gone, the player
 * climbs one level further out, as if they had also left the room that globe sits in (the next step of the chain, or
 * that room's home). A blocked globe in the real world falls back to the real world.</li>
 * <li><b>Paradox:</b> working out where the player lands never ends. Two cases:
 * <ol>
 * <li>An arrival by a home globe inside a room whose homes, followed outward, never reach the real world within
 * {@link #MAX_CLIMB} rooms: A's home is in A, or A's home is in B and B's home is in A. Arriving there would leave the
 * player in rooms they can never walk out of.</li>
 * <li>More than {@link #MAX_CLIMB} climbs past blocked or gone globes (a blocked loop, or simply too many).</li>
 * </ol>
 * A paradox sends the player to the infinity room ({@link #INFINITY_ROOM}) with an empty chain. Leaving the infinity
 * room always falls back to the real world: the player's last real-world position, else their spawn point.</li>
 * </ul>
 */
public final class ParaboxRules {
	/**
	 * The infinity room's id. Room ids start at 1 ({@link RoomData} leaves room 0's grid cell, round the pocket
	 * dimension's origin, empty), so 0 never names an ordinary room.
	 */
	public static final int INFINITY_ROOM = 0;
	/** Most climbs past blocked or gone globes in one leave, and most homes followed to find the real world. */
	public static final int MAX_CLIMB = 8;
	/** Most steps a chain keeps. */
	public static final int MAX_CHAIN = 64;

	/** Where a globe or a player is: in the real world, or inside a room. */
	public sealed interface Place {
		Place OUTSIDE = new Outside();

		static Place inside(int room) {
			return new Inside(room);
		}

		/** Any real dimension. */
		record Outside() implements Place {
		}

		/** Inside the room with this id. */
		record Inside(int room) implements Place {
		}
	}

	/** One step of a player's way in: the globe they used and the room it opened. */
	public record Step<G>(G globe, int room) {
	}

	/** What the rules need to know about the world. */
	public interface World<G> {
		/** Where the globe is now (a held globe is where its holder is), or empty when it is gone. */
		Optional<Place> whereIs(G globe);

		/** The room's home globe: where it was last placed or entered through; empty when it has none. */
		Optional<G> home(int room);

		/** True when a player can stand beside the globe. */
		boolean canArriveBeside(G globe);
	}

	/** Where a leaving player ends up, and their chain afterwards. */
	public sealed interface Resolution<G> {
		List<Step<G>> chain();

		/** Beside {@code globe}, which is at {@code place}. */
		record Arrive<G>(G globe, Place place, List<Step<G>> chain) implements Resolution<G> {
		}

		/** The real world: the player's last real-world position, else their spawn point. The chain is empty. */
		record Fallback<G>(String why) implements Resolution<G> {
			@Override
			public List<Step<G>> chain() {
				return List.of();
			}
		}

		/** A paradox: the infinity room, with an empty chain. Leaving it falls back to the real world. */
		record Infinity<G>(String why) implements Resolution<G> {
			@Override
			public List<Step<G>> chain() {
				return List.of();
			}
		}
	}

	/** The chain after going from {@code here} into {@code room} through {@code globe}. */
	public static <G> List<Step<G>> enter(List<Step<G>> chain, Place here, G globe, int room) {
		List<Step<G>> next = new ArrayList<>();
		// Keep the chain only when it leads to where the player is
		if (here instanceof Place.Inside in && in.room() != INFINITY_ROOM && !chain.isEmpty() && chain.getLast().room() == in.room()) {
			next.addAll(chain);
		}
		next.add(new Step<>(globe, room));
		while (next.size() > MAX_CHAIN) {
			next.remove(1);   // the first step is the way out: keep it
		}
		return List.copyOf(next);
	}

	/** Where a player leaving {@code currentRoom} with this chain ends up. Never loops: at most {@link #MAX_CLIMB} climbs. */
	public static <G> Resolution<G> leave(List<Step<G>> chain, int currentRoom, World<G> world) {
		if (currentRoom == INFINITY_ROOM) {
			return new Resolution.Fallback<>("left the infinity room");
		}
		List<Step<G>> left = new ArrayList<>(chain);
		int room = currentRoom;
		for (int climb = 0; climb <= MAX_CLIMB; climb++) {
			G globe;
			boolean byHome = left.isEmpty() || left.getLast().room() != room;
			if (byHome) {
				left.clear();   // an empty chain, or one that does not lead here: the room's home takes over
				Optional<G> home = world.home(room);
				if (home.isEmpty()) {
					return new Resolution.Fallback<>("room " + room + " has no home globe");
				}
				globe = home.get();
			} else {
				globe = left.removeLast().globe();
			}
			Optional<Place> at = world.whereIs(globe);
			if (at.isEmpty()) {
				// The globe is gone. From the chain, the step before says which room it was in: climb out of that one
				if (byHome || left.isEmpty()) {
					return new Resolution.Fallback<>("the globe out of room " + room + " is gone");
				}
				room = left.getLast().room();
				continue;
			}
			Place place = at.get();
			if (byHome && place instanceof Place.Inside in && !grounded(in.room(), world)) {
				return new Resolution.Infinity<>("the homes from room " + in.room() + " never reach the real world");
			}
			if (world.canArriveBeside(globe)) {
				return new Resolution.Arrive<>(globe, place, List.copyOf(left));
			}
			if (!(place instanceof Place.Inside in)) {
				return new Resolution.Fallback<>("no room beside the globe in the real world");
			}
			room = in.room();   // blocked: climb out of the room the globe sits in
		}
		return new Resolution.Infinity<>("more than " + MAX_CLIMB + " climbs past blocked or gone globes");
	}

	/**
	 * True when following homes outward from {@code room} reaches the real world (or a room with no home, or a gone
	 * home globe, both of which fall back to the real world) within {@link #MAX_CLIMB} rooms.
	 */
	public static <G> boolean grounded(int room, World<G> world) {
		int r = room;
		for (int i = 0; i < MAX_CLIMB; i++) {
			Optional<G> home = world.home(r);
			if (home.isEmpty()) {
				return true;
			}
			Optional<Place> at = world.whereIs(home.get());
			if (!(at.orElse(Place.OUTSIDE) instanceof Place.Inside in)) {
				return true;
			}
			r = in.room();
		}
		return false;
	}

	private ParaboxRules() {
	}
}
