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
 * {@code /weather} in a room ({@link RoomTime}): in a room with weather of its own it sets the room's (rain is what the
 * room's biome gives, snow where it is cold, as vanilla's; thunder a storm with it; no duration means until changed) and says so; in a room that follows the world it sets the world's, as
 * vanilla does, and adds a line saying so.
 */
@Mixin(WeatherCommand.class)
abstract class WeatherCommandMixin {
	@Unique
	private static int pocketglobes$weather(CommandSourceStack source, int duration, Biome.Precipitation kind, boolean storm, String key,
			Operation<Integer> original) {
		RoomEnv env = RoomTime.ownRoomAt(source);
		if (env == null) {
			int r = original.call(source, duration);
			if (RoomTime.followsAt(source)) {
				source.sendSuccess(() -> Component.translatable("pocketglobes.weather.world"), false);
			}
			return r;
		}
		Biome.Precipitation falls = kind == Biome.Precipitation.NONE ? kind : RoomEnvServer.naturalPrecipitation(source.getServer(), env);
		RoomEnvServer.setWeather(source.getServer(), env.room, falls, kind == Biome.Precipitation.NONE ? 0 : duration, RoomWeather.VANILLA_RAMP, storm);
		source.sendSuccess(() -> Component.translatable(key), true);
		return duration;
	}

	@WrapMethod(method = "setClear")
	private static int pocketglobes$clear(CommandSourceStack source, int duration, Operation<Integer> original) {
		return pocketglobes$weather(source, duration, Biome.Precipitation.NONE, false, "pocketglobes.weather.room.clear", original);
	}

	@WrapMethod(method = "setRain")
	private static int pocketglobes$rain(CommandSourceStack source, int duration, Operation<Integer> original) {
		return pocketglobes$weather(source, duration, Biome.Precipitation.RAIN, false, "pocketglobes.weather.room.rain", original);
	}

	@WrapMethod(method = "setThunder")
	private static int pocketglobes$thunder(CommandSourceStack source, int duration, Operation<Integer> original) {
		return pocketglobes$weather(source, duration, Biome.Precipitation.RAIN, true, "pocketglobes.weather.room.thunder", original);
	}
}
