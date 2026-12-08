package com.goldskinmc.pocketglobes.common.sync;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;

/**
 * Which creatures' synced data each player has been sent, per view (a room seen from outside, or the outside seen from a
 * room), so that it goes with a creature's snapshot only when it changed (owner, Dec 8: a snowy villager was drawn in plains
 * clothes, pink and black sheep white). Caps: a creature's data is looked at again every {@link #CHECK_TICKS} ticks (each
 * creature on its own tick), and at most {@link #PER_TICK} creatures' data go to one player for one view in one tick; the
 * rest go in the next ticks, nearest first where the view sorts them.
 */
final class SnapData {
	static final int CHECK_TICKS = 10;
	static final int PER_TICK = 16;

	private final Map<UUID, Map<Integer, Map<Integer, Integer>>> sent = new HashMap<>();
	long valuesSent;

	/** One player's pass over one view's creatures this tick. */
	final class Pass {
		private final Map<Integer, Integer> mine;
		private final Set<Integer> present = new HashSet<>();
		private int budget = PER_TICK;

		private Pass(Map<Integer, Integer> mine) {
			this.mine = mine;
		}

		EntitySnap attach(Entity e, EntitySnap snap, int now) {
			present.add(e.getId());
			Integer was = mine.get(e.getId());
			if (budget <= 0 || was != null && Math.floorMod(now + e.getId(), CHECK_TICKS) != 0) {
				return snap;
			}
			List<SynchedEntityData.DataValue<?>> values = e.getEntityData().getNonDefaultValues();
			int hash = hash(values);
			if (was != null && was == hash) {
				return snap;
			}
			budget--;
			mine.put(e.getId(), hash);
			valuesSent += values == null ? 0 : values.size();
			return snap.withData(values == null ? List.of() : values);
		}

		/** Forgets the creatures no longer in the view (seen again, they get their data again). */
		void end() {
			mine.keySet().retainAll(present);
		}
	}

	Pass pass(UUID player, int view) {
		return new Pass(sent.computeIfAbsent(player, p -> new HashMap<>()).computeIfAbsent(view, v -> new HashMap<>()));
	}

	/** The player stopped seeing the view: its creatures' data go again when it is seen again. */
	void forget(UUID player, int view) {
		Map<Integer, Map<Integer, Integer>> views = sent.get(player);
		if (views != null) {
			views.remove(view);
		}
	}

	void retainViews(UUID player, Set<Integer> views) {
		Map<Integer, Map<Integer, Integer>> mine = sent.get(player);
		if (mine != null) {
			mine.keySet().retainAll(views);
		}
	}

	void retainPlayers(Set<UUID> players) {
		sent.keySet().retainAll(players);
	}

	void clear() {
		sent.clear();
	}

	private static int hash(List<SynchedEntityData.DataValue<?>> values) {
		if (values == null) {
			return 0;
		}
		int h = 1;
		for (SynchedEntityData.DataValue<?> v : values) {
			Object value = v.value();
			int vh = value instanceof ItemStack stack ? (stack.isEmpty() ? 0 : ItemStack.hashItemAndComponents(stack) * 31 + stack.getCount())
					: value == null ? 0 : value.hashCode();
			h = 31 * h + v.id() * 7919 + vh;
		}
		return h;
	}
}
