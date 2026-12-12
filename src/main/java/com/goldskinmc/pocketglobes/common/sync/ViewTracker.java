package com.goldskinmc.pocketglobes.common.sync;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

/**
 * What each player was last sent of each creature, per view (a room's miniature seen from outside, or the outside seen from
 * a room), so that a creature goes out only when something about it changed, as the game's own entity tracking does
 * (owner, Dec 9):
 * <ul>
 * <li>its place, when it moved at least the game's threshold (sqrt of 7.6e-6, about 0.003 blocks) or turned a step of its
 * byte-sized angles, at most once every {@link net.minecraft.world.entity.EntityType#updateInterval()} ticks of its type (3
 * for most creatures, 2 for players); the client glides over the gap;</li>
 * <li>its flags (crouching, on the ground, swinging) at once;</li>
 * <li>what it wears and holds when that changed (players too: a friend seen in a globe shows their armour and items);</li>
 * <li>its synced data (a villager's clothes, a sheep's colour) looked at every {@link #CHECK_TICKS} ticks, at most
 * {@link #PER_TICK} creatures' a view a tick;</li>
 * <li>everything again every {@link #REFRESH_TICKS} ticks (each creature on its own tick), so a client that lost a stand-in
 * gets it back.</li>
 * </ul>
 * A view's first list after the player starts seeing it is whole ({@code full}); later ones carry only changes and the ids that
 * left.
 */
public final class ViewTracker {
	static final int CHECK_TICKS = 10;
	static final int PER_TICK = 16;
	static final int REFRESH_TICKS = 200;
	/** The game's own: {@code ServerEntity} sends a move when the squared distance passes this. */
	static final double MOVE_SQR = 7.62939453125E-6;
	/** For comparisons only: every creature every tick, as before Dec 9. */
	public static boolean sendAll = Boolean.getBoolean("pocketglobes.sendAllMoves");

	private static final class Sent {
		float x, y, z;
		byte yRot, xRot, head, body, flags;
		int lastMove, equipment, data, leash;
		boolean hasData;
	}

	/** What one pass produced: the creatures to send, the ids gone, and whether the list is whole. */
	record Update(List<EntitySnap> snaps, List<Integer> gone, boolean full) {
		boolean empty() {
			return snaps.isEmpty() && gone.isEmpty() && !full;
		}
	}

	private final Map<UUID, Map<Integer, Map<Integer, Sent>>> sent = new HashMap<>();
	long valuesSent;

	/** One player's pass over one view's creatures this tick. */
	final class Pass {
		private final Map<Integer, Sent> mine;
		private final boolean full;
		private final int room;
		private final BlockPos origin;
		private final int now;
		private final Set<Integer> present = new HashSet<>();
		private final List<EntitySnap> snaps = new ArrayList<>();
		private int budget = PER_TICK;

		private Pass(Map<Integer, Sent> mine, boolean full, int room, BlockPos origin, int now) {
			this.mine = mine;
			this.full = full;
			this.room = room;
			this.origin = origin;
			this.now = now;
		}

		void add(Entity e) {
			int id = e.getId();
			present.add(id);
			Sent s = mine.get(id);
			boolean fresh = s == null || full || Math.floorMod(now + id, REFRESH_TICKS) == 0;
			if (s == null) {
				s = new Sent();
				mine.put(id, s);
			}
			EntitySnap snap = EntitySnap.of(e, origin, fresh);
			// what it wears and holds
			List<ItemStack> stacks = null;
			if (e instanceof LivingEntity living) {
				int h = equipmentHash(living, room);
				if (fresh || h != s.equipment) {
					stacks = equipment(living, room);
					s.equipment = h;
				}
			}
			// its synced data
			List<SynchedEntityData.DataValue<?>> values = null;
			if (budget > 0 && (fresh || !s.hasData || Math.floorMod(now + id, CHECK_TICKS) == 0)) {
				List<SynchedEntityData.DataValue<?>> v = e.getEntityData().getNonDefaultValues();
				int h = hash(v);
				if (fresh || !s.hasData || h != s.data) {
					budget--;
					s.data = h;
					s.hasData = true;
					values = v == null ? List.of() : v;
					valuesSent += values.size();
				}
			}
			// who holds its lead
			int leash = e instanceof net.minecraft.world.entity.Leashable l && l.getLeashHolder() != null ? l.getLeashHolder().getId() : 0;
			boolean leashChanged = fresh || leash != s.leash;
			s.leash = leash;
			// its place and facing
			byte yRot = Mth.packDegrees(snap.yRot()), xRot = Mth.packDegrees(snap.xRot()), head = Mth.packDegrees(snap.headYaw()),
					body = Mth.packDegrees(snap.bodyYaw());
			double dx = snap.x() - s.x, dy = snap.y() - s.y, dz = snap.z() - s.z;
			boolean moved = dx * dx + dy * dy + dz * dz >= MOVE_SQR || yRot != s.yRot || xRot != s.xRot || head != s.head || body != s.body;
			int interval = Math.max(1, e.getType().updateInterval());
			byte flags = (byte) (snap.flags() & ~EntitySnap.FULL);   // whole or not is not part of its state
			boolean move = fresh || sendAll || flags != s.flags || moved && now - s.lastMove >= interval;
			if (!move && stacks == null && values == null && !leashChanged) {
				return;
			}
			if (move) {
				s.x = snap.x();
				s.y = snap.y();
				s.z = snap.z();
				s.yRot = yRot;
				s.xRot = xRot;
				s.head = head;
				s.body = body;
				s.flags = flags;
				s.lastMove = now;
			} else {
				// equipment or data only: the pose as last sent, so the client does not jump ahead of its glide
				snap = snap.at(s.x, s.y, s.z, Mth.unpackDegrees(s.yRot), Mth.unpackDegrees(s.xRot), Mth.unpackDegrees(s.head),
						Mth.unpackDegrees(s.body), s.flags);
			}
			if (stacks != null) {
				snap = snap.withEquipment(stacks);
			}
			if (values != null) {
				snap = snap.withData(values);
			}
			if (leashChanged) {
				snap = snap.withLeash(leash);
			}
			snaps.add(snap);
		}

		/** The list to send (empty when nothing changed and nothing left); forgets the creatures no longer in the view. */
		Update end() {
			List<Integer> gone = new ArrayList<>();
			if (!full) {
				for (int id : mine.keySet()) {
					if (!present.contains(id)) {
						gone.add(id);
					}
				}
			}
			mine.keySet().retainAll(present);
			return new Update(snaps, gone, full);
		}
	}

	/** A pass over a view; whole when the player was not seeing it last tick (or it was forgotten). */
	Pass pass(UUID player, int view, int room, BlockPos origin, int now) {
		Map<Integer, Map<Integer, Sent>> views = sent.computeIfAbsent(player, p -> new HashMap<>());
		Map<Integer, Sent> mine = views.get(view);
		boolean full = mine == null;
		if (full) {
			mine = new HashMap<>();
			views.put(view, mine);
		}
		return new Pass(mine, full, room, origin, now);
	}

	/** The player stopped seeing the view (or the client dropped its stand-ins): the next list is whole. */
	void forget(UUID player, int view) {
		Map<Integer, Map<Integer, Sent>> views = sent.get(player);
		if (views != null) {
			views.remove(view);
		}
	}

	void retainViews(UUID player, Set<Integer> views) {
		Map<Integer, Map<Integer, Sent>> mine = sent.get(player);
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

	/** What a creature wears and holds, in {@link EntitySnap#SLOTS} order; the room's own globe left out (it is the view). */
	static List<ItemStack> equipment(LivingEntity living, int room) {
		List<ItemStack> stacks = new ArrayList<>(EntitySnap.SLOTS.length);
		for (EquipmentSlot slot : EntitySnap.SLOTS) {
			ItemStack stack = living.getItemBySlot(slot);
			stacks.add(hidden(stack, room) ? ItemStack.EMPTY : stack.copy());
		}
		return stacks;
	}

	private static boolean hidden(ItemStack stack, int room) {
		Integer in = stack.get(PocketGlobes.ROOM.get());
		return in != null && in == room;
	}

	private static int equipmentHash(LivingEntity living, int room) {
		int h = 1;
		for (EquipmentSlot slot : EntitySnap.SLOTS) {
			ItemStack stack = living.getItemBySlot(slot);
			h = 31 * h + (stack.isEmpty() || hidden(stack, room) ? 0 : ItemStack.hashItemAndComponents(stack) * 31 + stack.getCount());
		}
		return h;
	}

	private static int hash(@Nullable List<SynchedEntityData.DataValue<?>> values) {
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
