package com.goldskinmc.pocketglobes.common.portal;

import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.settings.ServerConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * The cube of world a portal globe shows: a room's size (14), at the same 1/16, round its partner. The partner sits a little
 * below the middle, at {@link #BELOW} blocks over the cube's floor, so more of what stands round it shows than of the ground
 * under it.
 */
public final class Portals {
	public static final int SIZE = RoomLayout.SIZE;
	public static final int BELOW = 5;
	/** Live while a player stands this close to the globe showing it; a frozen snapshot otherwise. */
	public static final int LIVE_RANGE = 16;
	/** At most this many views live for one player (the nearest), and for the whole server. */
	public static final int PER_PLAYER = 2, PER_SERVER = 16;

	/** The lowest corner of the cube shown round a partner standing at {@code partner}. */
	public static BlockPos origin(BlockPos partner) {
		return partner.offset(-SIZE / 2, -BELOW, -SIZE / 2);
	}

	private Portals() {
	}

	/**
	 * Whether a player may use a pair at all, seeing through its globes and going through them: with
	 * {@code portal_views=owner}, only the player who made the pair (Dec 11: one access rule, so an empty glass never takes
	 * anyone anywhere).
	 */
	public static boolean mayAccess(MinecraftServer server, PortalLink link, ServerPlayer player) {
		return !ServerConfig.portalViewsOwnerOnly()
				|| PortalData.get(server).owner(link.pair()).map(player.getUUID()::equals).orElse(false);
	}
}
