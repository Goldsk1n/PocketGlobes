package com.goldskinmc.pocketglobes.common.settings;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.env.RoomEnv;
import com.goldskinmc.pocketglobes.common.env.RoomEnvServer;
import com.goldskinmc.pocketglobes.common.env.RoomSleep;
import com.goldskinmc.pocketglobes.common.env.RoomWeather;
import com.goldskinmc.pocketglobes.common.room.GlobeRef;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
import com.goldskinmc.pocketglobes.common.time.Rate;
import com.goldskinmc.pocketglobes.common.time.RateReport;
import com.goldskinmc.pocketglobes.common.time.RoomTimes;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.biome.Biome;
import org.jspecify.annotations.Nullable;

/**
 * A room's settings screen, server side (owner, Dec 7): its name (shown on its globe item), whether its sky follows the
 * world outside, time presets and stopping its clock, weather, biome (from where its globe stands, or any biome), and its
 * rate with the rate it ran at. Anyone may look; who may change is the server's ({@link ServerConfig}): everyone (the
 * default), the room's owner (who first set its globe down) and operators, or operators; and never where a claim or
 * protection mod keeps the player from using the globe's block. Opened by sneak + use with an empty hand on its globe, or from
 * inside on its glass. Every change goes through the same calls as the room commands.
 */
public final class RoomSettings {
	/** Longest room name. */
	public static final int NAME_LENGTH = 32;
	/** The time presets: day, noon, sunset, night, midnight. */
	public static final int[] TIMES = {1000, 6000, 12000, 13000, 18000};
	/** How long weather set from the screen lasts: until changed. */
	private static final int WEATHER_TICKS = -1;

	/** Changes made, refused, for tests. */
	public static int changes, refused, refusedByClaim;
	/** When each room's rate was last set from the screen, in server ticks: the rate it ran at still counts the old one a while. */
	private static final java.util.Map<Integer, Integer> rateSetAt = new java.util.concurrent.ConcurrentHashMap<>();

	/** Sends the room's settings to the player, asking their client to open the screen. */
	public static void open(ServerPlayer player, int room) {
		Payloads.Settings state = state(player, room, true);
		if (state != null) {
			PocketGlobes.platform.send(player, state);
		}
	}

	/** Asked from inside: only for the room the player stands in. */
	public static void openFromInside(ServerPlayer player, int room) {
		if (player.level().dimension() == PocketGlobes.POCKET && room > 0 && RoomLayout.roomAt(player.getBlockX(), player.getBlockZ()) == room) {
			open(player, room);
		}
	}

	public static boolean canEdit(ServerPlayer player, int room) {
		boolean operator = player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
		return switch (ServerConfig.editors()) {
			case EVERYONE -> true;
			case OPERATORS -> operator;
			case OWNER -> operator || RoomData.get(player.level().getServer()).room(room).flatMap(RoomData.Room::owner)
					.map(o -> o.equals(player.getUUID())).orElse(false);
		};
	}

	/**
	 * Whether a claim or protection mod keeps the player from using the room's globe where it is placed: the change goes
	 * through the same check as a right-click on the globe ({@code Platform.mayUse}), and spawn protection. A held globe,
	 * or one that is nowhere, has no place to protect.
	 */
	public static boolean protectedFrom(ServerPlayer player, int room) {
		MinecraftServer server = player.level().getServer();
		Optional<GlobeRef> home = RoomData.get(server).room(room).flatMap(RoomData.Room::home);
		if (home.isEmpty() || home.get().placed().isEmpty()) {
			return false;
		}
		var at = home.get().placed().get();
		ServerLevel level = server.getLevel(at.dimension());
		return level != null && (!player.mayInteract(level, at.pos()) || !PocketGlobes.platform.mayUse(player, level, at.pos()));
	}

	/** Whether the player may change the room's settings now: the server's rule, and no claim in the way. */
	public static boolean mayChange(ServerPlayer player, int room) {
		return canEdit(player, room) && !protectedFrom(player, room);
	}

	public static Payloads.@Nullable Settings state(ServerPlayer player, int room, boolean open) {
		MinecraftServer server = player.level().getServer();
		Optional<RoomData.Room> found = RoomData.get(server).room(room);
		RoomEnv env = RoomEnvServer.env(server, room);
		if (found.isEmpty() || env == null) {
			return null;
		}
		RoomSleep.Base base = RoomSleep.base(server, room);
		String follows = base.level() != null ? base.level().dimension().identifier().toString() : base.room() == room ? "" : "room " + base.room();
		// as set (a room with its own sky: rain set for a while or for good, cleared at once though it fades), else as it falls
		boolean wet = env.ownSky ? env.weather.ticksLeft() != 0 : env.weather.falling() != net.minecraft.world.level.biome.Biome.Precipitation.NONE;
		boolean storm = env.ownSky ? env.weather.storm() : env.weather.thundering();
		String weather = !wet ? "clear" : storm ? "thunder" : env.weather.precipitation() == net.minecraft.world.level.biome.Biome.Precipitation.SNOW ? "snow" : "rain";
		RoomTimes.Achieved achieved = RoomTimes.achieved(room);
		Rate asked = RoomTimes.rate(server, room);
		String ran = achieved == null ? "" : RateReport.factor(achieved.factor()) + " over " + Math.max(1, achieved.ticks() / 20) + " s";
		GlobeStand at = globeStands(server, room);
		String biomeFrom = at != null && at.level().getBiome(at.pos()).is(env.biome) ? "here" : "chosen";
		return new Payloads.Settings(open, room, env.size, found.get().name(), mayChange(player, room), env.ownSky, follows,
				(int) Math.floorMod(env.clock.dayTime(), 24000L), env.clock.isPaused(), weather, env.biome.identifier().toString(),
				at != null, biomeFrom, asked.id(), ServerConfig.maxRate().id(), ran, why(server, room, asked, achieved));
	}

	/**
	 * Why a room ran at another rate than asked, in a word the screen puts into a sentence: {@code changed} (the rate was
	 * set lately and the figure still counts the old one), {@code late} (the server's own tick was due, so extra room ticks
	 * were dropped), {@code budget} (the room's extra ticks went over their time budget), {@code idle} (it is not running:
	 * nobody near it or its globe); empty when it ran as asked.
	 */
	private static String why(MinecraftServer server, int room, Rate asked, RoomTimes.@Nullable Achieved achieved) {
		if (achieved == null) {
			return asked == Rate.FROZEN ? "" : "idle";
		}
		if (Math.abs(achieved.factor() - asked.factor()) <= 0.05 * asked.factor() + 0.02) {
			return "";
		}
		Integer setAt = rateSetAt.get(room);
		if (setAt != null && server.getTickCount() - setAt < achieved.ticks()) {
			return "changed";
		}
		long[] drops = RoomTimes.dropReasons(room);
		return drops[0] >= drops[1] ? "late" : "budget";
	}

	/** A change from the screen: made if the player may, and the screen sent the room as it is now either way. */
	public static void change(ServerPlayer player, Payloads.SettingsChange change) {
		MinecraftServer server = player.level().getServer();
		int room = change.room();
		if (RoomData.get(server).room(room).isEmpty()) {
			return;
		}
		boolean connected = player.connection != null;   // the tests' stand-in players have none
		if (!canEdit(player, room)) {
			refused++;
			if (connected) {
				player.sendSystemMessage(Component.translatable("pocketglobes.settings.refused"));
			}
		} else if (protectedFrom(player, room)) {
			refused++;
			refusedByClaim++;
			if (connected) {
				player.sendSystemMessage(Component.translatable("pocketglobes.settings.protected"));
			}
		} else if (apply(server, room, change.key(), change.value())) {
			changes++;
		}
		Payloads.Settings state = state(player, room, false);
		if (state != null && connected) {
			PocketGlobes.platform.send(player, state);
		}
	}

	private static boolean apply(MinecraftServer server, int room, String key, String value) {
		switch (key) {
			case "name" -> {
				String name = value.replaceAll("§.", "").strip();
				name = name.length() > NAME_LENGTH ? name.substring(0, NAME_LENGTH) : name;
				RoomData.get(server).setName(room, name);
				renameItems(server, room, name);
				return true;
			}
			case "sky" -> {
				return RoomEnvServer.setOwnSky(server, room, value.equals("own"));
			}
			case "time" -> {
				int t;
				try {
					t = Integer.parseInt(value);
				} catch (NumberFormatException e) {
					return false;
				}
				for (int preset : TIMES) {
					if (preset == t) {
						return RoomEnvServer.setTimeOfDay(server, room, t);
					}
				}
				return false;
			}
			case "stopped" -> {
				RoomEnv env = RoomEnvServer.env(server, room);
				if (env == null) {
					return false;
				}
				RoomEnvServer.setPaused(server, env, value.equals("true"));
				return true;
			}
			case "weather" -> {
				RoomEnv env = RoomEnvServer.env(server, room);
				if (env == null) {
					return false;
				}
				return switch (value) {
					case "clear" -> RoomEnvServer.setWeather(server, room, Biome.Precipitation.NONE, 0, RoomWeather.VANILLA_RAMP, false);
					case "rain" -> RoomEnvServer.setWeather(server, room, RoomEnvServer.naturalPrecipitation(server, env), WEATHER_TICKS,
							RoomWeather.VANILLA_RAMP, false);
					case "thunder" -> RoomEnvServer.setWeather(server, room, Biome.Precipitation.RAIN, WEATHER_TICKS, RoomWeather.VANILLA_RAMP, true);
					default -> false;
				};
			}
			case "biome" -> {
				if (value.equals("here")) {
					GlobeStand at = globeStands(server, room);
					if (at == null) {
						return false;
					}
					RoomEnvServer.biomeFrom(server, room, at.level(), at.pos());
					return true;
				}
				Identifier id = Identifier.tryParse(value);
				if (id == null) {
					return false;
				}
				Optional<Holder.Reference<Biome>> biome = server.registryAccess().lookupOrThrow(Registries.BIOME).get(ResourceKey.create(Registries.BIOME, id));
				return biome.isPresent() && RoomEnvServer.setBiome(server, room, biome.get());
			}
			case "rate" -> {
				Optional<Rate> rate = Rate.byId(value);
				if (rate.isEmpty() || rate.get().quarters > ServerConfig.maxRate().quarters) {
					return false;
				}
				RoomTimes.setRate(server, room, rate.get());
				rateSetAt.put(room, server.getTickCount());
				return true;
			}
			default -> {
				return false;
			}
		}
	}

	private record GlobeStand(ServerLevel level, BlockPos pos) {
	}

	/** Where the room's globe stands: its home globe if placed, else where its holder stands; null when neither is known. */
	private static @Nullable GlobeStand globeStands(MinecraftServer server, int room) {
		Optional<GlobeRef> home = RoomData.get(server).room(room).flatMap(RoomData.Room::home);
		if (home.isEmpty()) {
			return null;
		}
		if (home.get().placed().isPresent()) {
			var at = home.get().placed().get();
			ServerLevel level = server.getLevel(at.dimension());
			return level == null ? null : new GlobeStand(level, at.pos());
		}
		ServerPlayer holder = home.get().holder().map(u -> server.getPlayerList().getPlayer(u)).orElse(null);
		return holder == null ? null : new GlobeStand(holder.level(), holder.blockPosition());
	}

	/** The room's name on every globe item of it that players carry now; others take it when next dropped from their globe. */
	private static void renameItems(MinecraftServer server, int room, String name) {
		for (ServerPlayer p : server.getPlayerList().getPlayers()) {
			var inventory = p.getInventory();
			for (int i = 0; i < inventory.getContainerSize(); i++) {
				name(inventory.getItem(i), room, name);
			}
		}
	}

	/** Puts the room's name on a globe item of that room (or takes it off when the name is empty). */
	public static void name(ItemStack stack, int room, String name) {
		Integer id = stack.get(PocketGlobes.ROOM.get());
		if (id == null || id != room) {
			return;
		}
		if (name.isEmpty()) {
			stack.remove(DataComponents.ITEM_NAME);
		} else {
			stack.set(DataComponents.ITEM_NAME, Component.translatable("item.pocketglobes.globe.named", name));
		}
	}

	private RoomSettings() {
	}
}
