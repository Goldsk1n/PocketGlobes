package com.goldskinmc.pocketglobes.common.env;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.holder.RoomHolder;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.Locale;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceKeyArgument;
import net.minecraft.commands.arguments.TimeArgument;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * {@code /pocketglobes room time ...}, {@code /pocketglobes room weather ...} and {@code /pocketglobes shake}. The room is the
 * one the player stands in, else the globe they look at, else one they hold; shaking prefers the globe.
 */
public final class RoomEnvCommands {
	/** How long {@code room weather rain|snow} lasts without a duration, as vanilla's shortest rain. */
	public static final int DEFAULT_WEATHER_TICKS = 12000;

	public static LiteralArgumentBuilder<CommandSourceStack> room() {
		return Commands.literal("room")
				.then(Commands.literal("time")
						.then(Commands.literal("set")
								.then(Commands.literal("day").executes(c -> time(c, 1000)))
								.then(Commands.literal("noon").executes(c -> time(c, 6000)))
								.then(Commands.literal("sunset").executes(c -> time(c, 12000)))
								.then(Commands.literal("night").executes(c -> time(c, 13000)))
								.then(Commands.literal("midnight").executes(c -> time(c, 18000)))
								.then(Commands.argument("time", TimeArgument.time()).executes(c -> time(c, IntegerArgumentType.getInteger(c, "time")))))
						.then(Commands.literal("query").executes(RoomEnvCommands::query)))
				.then(Commands.literal("info").executes(RoomEnvCommands::info))
				.then(Commands.literal("sky")
						.then(Commands.literal("own").executes(c -> sky(c, true)))
						.then(Commands.literal("follow").executes(c -> sky(c, false))))
				.then(Commands.literal("weather")
						.then(Commands.literal("clear").executes(c -> weather(c, Biome.Precipitation.NONE, 0, false)))
						.then(weatherKind("rain", Biome.Precipitation.RAIN))
						.then(weatherKind("snow", Biome.Precipitation.SNOW))
						.then(Commands.literal("thunder").executes(c -> weather(c, Biome.Precipitation.RAIN, DEFAULT_WEATHER_TICKS, true))
								.then(Commands.argument("duration", TimeArgument.time(1))
										.executes(c -> weather(c, Biome.Precipitation.RAIN, IntegerArgumentType.getInteger(c, "duration"), true)))))
				.then(Commands.literal("sun")
						.then(Commands.literal("stopped").executes(c -> sun(c, true)))
						.then(Commands.literal("running").executes(c -> sun(c, false))))
				.then(Commands.literal("biome")
						.then(Commands.literal("here").executes(c -> biomeHere(c, false)))
						.then(Commands.literal("follow").executes(c -> biomeHere(c, true)))
						.then(Commands.argument("biome", ResourceKeyArgument.key(Registries.BIOME)).executes(RoomEnvCommands::biome)))
				.then(Commands.literal("name")
						.then(Commands.argument("name", com.mojang.brigadier.arguments.StringArgumentType.greedyString()).executes(c -> {
							int room = target(c, false);
							com.goldskinmc.pocketglobes.common.settings.RoomSettings.rename(c.getSource().getServer(), room,
									com.mojang.brigadier.arguments.StringArgumentType.getString(c, "name"));
							c.getSource().sendSuccess(() -> Component.literal("room " + room + " named"), true);
							return room;
						})));
	}

	public static LiteralArgumentBuilder<CommandSourceStack> shake() {
		return Commands.literal("shake").executes(c -> {
			int room = target(c, true);
			RoomEnvServer.shake(c.getSource().getServer(), room, RoomEnvServer.SHAKE_TICKS);
			c.getSource().sendSuccess(() -> Component.literal("shook room " + room + ": snow for " + RoomEnvServer.SHAKE_TICKS / 20 + " s"), true);
			return room;
		});
	}

	private static LiteralArgumentBuilder<CommandSourceStack> weatherKind(String name, Biome.Precipitation kind) {
		return Commands.literal(name).executes(c -> weather(c, kind, DEFAULT_WEATHER_TICKS, false))
				.then(Commands.argument("duration", TimeArgument.time(1)).executes(c -> weather(c, kind, IntegerArgumentType.getInteger(c, "duration"), false)));
	}

	private static int time(CommandContext<CommandSourceStack> c, int timeOfDay) throws CommandSyntaxException {
		int room = target(c, false);
		RoomEnvServer.setTimeOfDay(c.getSource().getServer(), room, timeOfDay);
		c.getSource().sendSuccess(() -> Component.literal("room " + room + " time of day " + Math.floorMod(timeOfDay, RoomClock.DAY)), true);
		return room;
	}

	private static int weather(CommandContext<CommandSourceStack> c, Biome.Precipitation kind, int ticks, boolean storm) throws CommandSyntaxException {
		int room = target(c, false);
		RoomEnvServer.setWeather(c.getSource().getServer(), room, kind, ticks, RoomWeather.VANILLA_RAMP, storm);
		c.getSource().sendSuccess(() -> Component.literal("room " + room + " weather " + (storm ? "thunderstorm" : kind.getSerializedName())
				+ (kind == Biome.Precipitation.NONE ? "" : " for " + ticks + " ticks")), true);
		return room;
	}

	private static int biome(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		int room = target(c, false);
		var key = ResourceKeyArgument.getRegistryKey(c, "biome", Registries.BIOME, UNKNOWN_BIOME);
		var biome = c.getSource().getServer().registryAccess().lookupOrThrow(Registries.BIOME).get(key).orElseThrow(() -> UNKNOWN_BIOME.create(key.identifier()));
		if (!RoomEnvServer.setBiome(c.getSource().getServer(), room, biome)) {
			return 0;
		}
		RoomEnvData.get(c.getSource().getServer()).setBiomeFollows(room, false);   // set by a command: held
		c.getSource().sendSuccess(() -> Component.literal("room " + room + " biome " + key.identifier()), true);
		return room;
	}

	/** {@code biome here}: the biome where the globe stands, held; {@code biome follow}: that, and taken again wherever it is set down. */
	private static int biomeHere(CommandContext<CommandSourceStack> c, boolean follow) throws CommandSyntaxException {
		int room = target(c, false);
		if (!com.goldskinmc.pocketglobes.common.settings.RoomSettings.apply(c.getSource().getServer(), room, "biome", "here")) {
			c.getSource().sendFailure(Component.literal("room " + room + "'s globe stands nowhere known"));
			return 0;
		}
		RoomEnvData.get(c.getSource().getServer()).setBiomeFollows(room, follow);
		c.getSource().sendSuccess(() -> Component.literal("room " + room + " biome " + RoomEnvData.get(c.getSource().getServer()).biome(room).identifier()
				+ (follow ? ", follows where its globe is set down" : ", held")), true);
		return room;
	}

	/** {@code sun stopped|running}: the time of day stays where it is (a sky of its own) while the room runs, or goes on. */
	private static int sun(CommandContext<CommandSourceStack> c, boolean stopped) throws CommandSyntaxException {
		int room = target(c, false);
		RoomEnv env = RoomEnvServer.env(c.getSource().getServer(), room);
		if (env == null) {
			return 0;
		}
		if (stopped) {
			RoomEnvServer.setOwnSky(c.getSource().getServer(), room, true);   // a sky that follows the world would run with it
		}
		RoomEnvServer.setPaused(c.getSource().getServer(), env, stopped);
		c.getSource().sendSuccess(() -> Component.literal("room " + room + (stopped ? " sun stopped" : " sun running")), true);
		return room;
	}

	private static final com.mojang.brigadier.exceptions.DynamicCommandExceptionType UNKNOWN_BIOME =
			new com.mojang.brigadier.exceptions.DynamicCommandExceptionType(id -> Component.literal("Unknown biome " + id));

	private static int sky(CommandContext<CommandSourceStack> c, boolean own) throws CommandSyntaxException {
		int room = target(c, false);
		RoomEnvServer.setOwnSky(c.getSource().getServer(), room, own);
		RoomEnv env = RoomEnvServer.env(c.getSource().getServer(), room);
		boolean still = !own && env != null && env.ownSky;
		c.getSource().sendSuccess(() -> Component.literal("room " + room + (own ? " keeps a sky of its own"
				: still ? " follows the world outside once its time runs at the normal rate" : " follows the sky of the world outside")), true);
		return room;
	}

	private static int query(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		int room = target(c, false);
		RoomEnv env = RoomEnvServer.env(c.getSource().getServer(), room);
		if (env == null) {
			return 0;
		}
		c.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "room %d: time of day %d (day %d), darkening %d, %s %.2f, thunder %.2f, %d ticks left",
				room, env.clock.dayTime(), env.clock.totalTicks() / RoomClock.DAY, env.darken, env.weather.precipitation().getSerializedName(),
				env.weather.rainLevel(1.0F), env.weather.thunderLevel(1.0F), env.weather.ticksLeft())), false);
		c.getSource().sendSuccess(() -> com.goldskinmc.pocketglobes.common.time.RateReport.line(c.getSource().getServer(), room), false);
		return env.clock.dayTime();
	}

	/** {@code room info}: the room's size, whose time and weather it has, and its rate as set and as it ran. */
	private static int info(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		int room = target(c, false);
		return describe(c.getSource().getServer(), room, line -> c.getSource().sendSuccess(() -> line, false)) ? room : 0;
	}

	/** The room's settings in two lines, as {@code room info} gives them; false when the room has none. */
	public static boolean describe(net.minecraft.server.MinecraftServer server, int room, java.util.function.Consumer<Component> out) {
		RoomEnv env = RoomEnvServer.env(server, room);
		if (env == null) {
			return false;
		}
		RoomSleep.Base base = RoomSleep.base(server, room);
		String time = base.level() != null ? "follows " + base.level().dimension().identifier() + " outside its globe"
				: base.room() == room ? "has its own" : "follows room " + base.room() + " round its globe";
		var shape = Rooms.shapeOf(server, room);
		out.accept(com.goldskinmc.pocketglobes.common.globe.GlobeItem.roomLine(room, java.util.Arrays.stream(shape.sections()).boxed().toList())
				.append(Component.literal(String.format(Locale.ROOT, ", %s (%s): time and weather %s; time of day %d%s, %s%s",
				env.biome.identifier(), RoomEnvData.get(server).biomeFollows(room) ? "follows" : "held", time, env.clock.dayTime(),
				env.clock.isPaused() ? " (sun stopped)" : "", env.weather.precipitation().getSerializedName(), env.weather.thundering() ? ", thunder" : ""))));
		out.accept(com.goldskinmc.pocketglobes.common.time.RateReport.line(server, room));
		return true;
	}

	/** The room the command is about; fails when there is none. */
	private static int target(CommandContext<CommandSourceStack> c, boolean globeFirst) throws CommandSyntaxException {
		ServerPlayer player = c.getSource().getPlayerOrException();
		int here = player.level().dimension() == PocketGlobes.POCKET ? RoomLayout.roomAt(player.getBlockX(), player.getBlockZ()) : -1;
		if (here > 0 && RoomEnvServer.env(c.getSource().getServer(), here) == null) {
			here = -1;
		}
		if (!globeFirst && here > 0) {
			return here;
		}
		HitResult hit = player.pick(6.0, 1.0F, false);
		if (hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK
				&& player.level().getBlockEntity(block.getBlockPos()) instanceof RoomHolder globe && globe.room() > 0) {
			return globe.room();
		}
		for (int held : Rooms.heldRooms(player)) {
			return held;
		}
		if (here > 0) {
			return here;
		}
		throw new com.mojang.brigadier.exceptions.SimpleCommandExceptionType(Component.literal("Stand in a room, or look at or hold a globe")).create();
	}

	private RoomEnvCommands() {
	}
}
