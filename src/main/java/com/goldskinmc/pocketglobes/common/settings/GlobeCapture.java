package com.goldskinmc.pocketglobes.common.settings;

import com.goldskinmc.pocketglobes.common.env.RoomEnv;
import com.goldskinmc.pocketglobes.common.env.RoomEnvData;
import com.goldskinmc.pocketglobes.common.env.RoomEnvServer;
import java.util.Locale;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.biome.Biome;

/**
 * Survival captures, it does not choose (owner, Dec 17). A clock used on a globe (or, inside, on its room's glass) holds the
 * sky as it is now where the globe stands, the time of day and the weather together, and used again lets it go; a compass
 * does the same for the biome. Players who get the settings screen ({@link RoomSettings#screenFor}) get it from the clock
 * instead; the compass holds for everyone.
 */
public final class GlobeCapture {
	/** Tests: what each use did. */
	public static int skyHeld, skyFreed, biomeHeld, biomeFreed;

	/** A clock or compass used on the room's globe, or on its glass from inside. */
	public static void use(ServerPlayer player, int room, ItemStack stack) {
		boolean clock = stack.is(Items.CLOCK);
		if (clock && RoomSettings.screenFor(player)) {
			RoomSettings.open(player, room);
			return;
		}
		if (!RoomSettings.canEdit(player, room)) {
			player.sendOverlayMessage(Component.translatable("pocketglobes.settings.refused"));
			return;
		}
		if (RoomSettings.protectedFrom(player, room)) {
			player.sendOverlayMessage(Component.translatable("pocketglobes.settings.protected"));
			return;
		}
		player.sendOverlayMessage(clock ? sky(player.level().getServer(), room) : biome(player.level().getServer(), room));
	}

	private static Component sky(MinecraftServer server, int room) {
		if (RoomEnvData.get(server).ownSky(room)) {
			RoomEnvServer.releaseSky(server, room);
			skyFreed++;
			return Component.translatable("pocketglobes.capture.sky_free");
		}
		if (!RoomEnvServer.holdSky(server, room)) {
			return Component.translatable("pocketglobes.capture.no_sky");
		}
		skyHeld++;
		RoomEnv env = RoomEnvServer.env(server, room);
		return Component.translatable("pocketglobes.capture.sky_held", time(env.clock.dayTime()), Component.translatable("pocketglobes.settings.weather." + weather(env)));
	}

	private static Component biome(MinecraftServer server, int room) {
		RoomEnvData data = RoomEnvData.get(server);
		boolean hold = data.biomeFollows(room);
		data.setBiomeFollows(room, !hold);
		RoomSettings.GlobeStand at = RoomSettings.globeStands(server, room);
		if (at != null) {
			RoomEnvServer.biomeFrom(server, room, at.level(), at.pos());   // held: the biome there now; let go: follows from here
		}
		if (hold) {
			biomeHeld++;
			return Component.translatable("pocketglobes.capture.biome_held", biomeName(data.biome(room)));
		}
		biomeFreed++;
		return Component.translatable("pocketglobes.capture.biome_free");
	}

	/** "14:30", as the settings screen gives the time of day. */
	public static String time(long dayTime) {
		int d = (int) Math.floorMod(dayTime, 24000L);
		return String.format(Locale.ROOT, "%02d:%02d", (d / 1000 + 6) % 24, d % 1000 * 60 / 1000);
	}

	/** The room's own weather as the screen names it: clear, rain, snow or thunder. */
	public static String weather(RoomEnv env) {
		if (env.weather.ticksLeft() == 0) {
			return "clear";
		}
		return env.weather.storm() ? "thunder" : env.weather.precipitation() == Biome.Precipitation.SNOW ? "snow" : "rain";
	}

	public static Component biomeName(ResourceKey<Biome> biome) {
		return Component.translatable("biome." + biome.identifier().getNamespace() + "." + biome.identifier().getPath());
	}

	private GlobeCapture() {
	}
}
