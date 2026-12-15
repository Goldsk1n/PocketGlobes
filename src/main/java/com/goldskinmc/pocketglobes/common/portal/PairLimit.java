package com.goldskinmc.pocketglobes.common.portal;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;

/** The limit on portal pairs one player makes, checked when a Link makes a pair (slice 2: none yet). */
final class PairLimit {
	static @Nullable Component refusal(MinecraftServer server, ServerPlayer player) {
		return null;
	}

	private PairLimit() {
	}
}
