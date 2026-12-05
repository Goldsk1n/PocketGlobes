package com.goldskinmc.pocketglobes.common.time;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

/**
 * The client's copy of the rooms' rates, from {@link RoomRates}. Only frozen rooms change anything on the client so far
 * (C1, C2): their entities stop ticking and stop interpolating, so arrows, items and idle animations stand still. Loads
 * no client classes, so the common mixins may ask it.
 */
public final class ClientRoomRates {
	private static final Int2IntOpenHashMap QUARTERS = new Int2IntOpenHashMap();

	static {
		QUARTERS.defaultReturnValue(Rate.NORMAL.quarters);
	}

	public static void accept(RoomRates rates) {
		QUARTERS.clear();
		QUARTERS.putAll(rates.quarters());
	}

	/** True for a client-side entity, not a player, in a frozen room of the pocket dimension. */
	public static boolean frozen(Entity entity) {
		Level level = entity.level();
		if (!level.isClientSide() || QUARTERS.isEmpty() || entity instanceof Player || entity.countPlayerPassengers() > 0
				|| level.dimension() != PocketGlobes.POCKET) {
			return false;
		}
		int room = RoomLayout.roomAt(entity.getBlockX(), entity.getBlockZ());
		return room >= 0 && QUARTERS.get(room) == Rate.FROZEN.quarters;
	}

	private ClientRoomRates() {
	}
}
