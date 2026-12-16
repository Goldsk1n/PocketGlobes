package com.goldskinmc.pocketglobes.common.portal;

import com.goldskinmc.pocketglobes.common.settings.ServerConfig;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jspecify.annotations.Nullable;

/**
 * The most portal pairs one player may make with Globe Links ({@code portal_pairs_per_player}, below 0 no limit, the default);
 * unlinked pairs do not count. A
 * pair counts for both its makers, the Link's binder and its user.
 */
final class PairLimit {
	/** For tests: the last refusal's key, or empty. */
	static volatile String last = "";

	/** Why the pair may not be made: the user or the Link's binder (each counts it) is at the limit; the message says whose. */
	static @Nullable Component refusal(MinecraftServer server, ServerPlayer user, @Nullable UUID binder) {
		int most = ServerConfig.portalPairsPerPlayer();
		if (most < 0) {
			return null;
		}
		PortalData data = PortalData.get(server);
		if (data.pairsOf(user.getUUID()) >= most) {
			return Component.translatable("pocketglobes.link.limit", most);
		}
		if (binder != null && !binder.equals(user.getUUID()) && data.pairsOf(binder) >= most) {
			return Component.translatable("pocketglobes.link.limit.binder", Unlinking.nameOf(server, binder), most);
		}
		return null;
	}

	private PairLimit() {
	}
}
