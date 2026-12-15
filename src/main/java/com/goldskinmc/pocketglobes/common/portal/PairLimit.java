package com.goldskinmc.pocketglobes.common.portal;

import com.goldskinmc.pocketglobes.common.settings.ServerConfig;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;

/** The most portal pairs one player may make with Globe Links ({@code portal_pairs_per_player}); unlinked pairs do not count. */
final class PairLimit {
	/** For tests: the last refusal's key, or empty. */
	static volatile String last = "";

	static @Nullable Component refusal(MinecraftServer server, ServerPlayer player) {
		int most = ServerConfig.portalPairsPerPlayer();
		if (PortalData.get(server).pairsOf(player.getUUID()) < most) {
			return null;
		}
		return Component.translatable("pocketglobes.link.limit", most);
	}

	private PairLimit() {
	}
}
