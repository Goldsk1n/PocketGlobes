package com.goldskinmc.pocketglobes.common;

import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

/** What the shared code needs from a loader. */
public interface Platform {
	/** Sends a payload registered in {@link com.goldskinmc.pocketglobes.common.sync.Payloads} to one player. */
	void send(ServerPlayer player, CustomPacketPayload payload);

	boolean isModLoaded(String id);
}
