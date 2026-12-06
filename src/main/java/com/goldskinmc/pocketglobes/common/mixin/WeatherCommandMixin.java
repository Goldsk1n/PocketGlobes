package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.env.RoomEnv;
import com.goldskinmc.pocketglobes.common.env.RoomEnvServer;
import com.goldskinmc.pocketglobes.common.env.RoomTime;
import com.goldskinmc.pocketglobes.common.env.RoomWeather;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.commands.WeatherCommand;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * {@code /weather} in a room ({@link RoomTime}): in a room with weather of its own it sets the room's (thunder is rain:
 * rooms have none; no duration means until changed) and says so; in a room that follows the world it sets the world's, as
 * vanilla does, and adds a line saying so.
 */
@Mixin(WeatherCommand.class)
abstract class WeatherCommandMixin {
	@Unique
	private static int pocketglobes$weather(CommandSourceStack source, int duration, Biome.Precipitation kind, String key,
			Operation<Integer> original) {
		RoomEnv env = RoomTime.ownRoomAt(source);
		if (env == null) {
			int r = original.call(source, duration);
			if (RoomTime.followsAt(source)) {
				source.sendSuccess(() -> Component.translatable(key.endsWith("thunder") ? "pocketglobes.weather.world_thunder" : "pocketglobes.weather.world"), false);
			}
			return r;
		}
		RoomEnvServer.setWeather(source.getServer(), env.room, kind, kind == Biome.Precipitation.NONE ? 0 : duration, RoomWeather.VANILLA_RAMP);
		source.sendSuccess(() -> Component.translatable(key), true);
		return duration;
	}

	@WrapMethod(method = "setClear")
	private static int pocketglobes$clear(CommandSourceStack source, int duration, Operation<Integer> original) {
		return pocketglobes$weather(source, duration, Biome.Precipitation.NONE, "pocketglobes.weather.room.clear", original);
	}

	@WrapMethod(method = "setRain")
	private static int pocketglobes$rain(CommandSourceStack source, int duration, Operation<Integer> original) {
		return pocketglobes$weather(source, duration, Biome.Precipitation.RAIN, "pocketglobes.weather.room.rain", original);
	}

	@WrapMethod(method = "setThunder")
	private static int pocketglobes$thunder(CommandSourceStack source, int duration, Operation<Integer> original) {
		return pocketglobes$weather(source, duration, Biome.Precipitation.RAIN, "pocketglobes.weather.room.thunder", original);
	}
}
