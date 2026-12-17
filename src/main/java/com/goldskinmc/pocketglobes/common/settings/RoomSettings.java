package com.goldskinmc.pocketglobes.common.settings;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.env.RoomEnv;
import com.goldskinmc.pocketglobes.common.env.RoomEnvData;
import com.goldskinmc.pocketglobes.common.env.RoomEnvServer;
import com.goldskinmc.pocketglobes.common.env.RoomSleep;
import com.goldskinmc.pocketglobes.common.env.RoomWeather;
import com.goldskinmc.pocketglobes.common.room.GlobeRef;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.time.Rate;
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
 * A room's settings (owner, Dec 17: no screen). Players hold its sky with a clock and its biome with a compass
 * ({@link GlobeCapture}) and name it with an anvil; operators set the rest with {@code /pocketglobes room ...}, which goes
 * through {@link #apply}. Who may hold or let go is the server's ({@link ServerConfig}): everyone (the default), the room's
 * owner (who first set its globe down) and operators, or operators; and never where a claim or protection mod keeps the
 * player from using the globe's block.
 */
public final class RoomSettings {
	/** Longest room name. */
	public static final int NAME_LENGTH = 32;
	/** The time presets: day, noon, sunset, night, midnight. */
	public static final int[] TIMES = {1000, 6000, 12000, 13000, 18000};
	/** How long weather set by a command lasts: until changed. */
	private static final int WEATHER_TICKS = -1;

	/** A clock or a compass: used on a globe (or inside on its glass) it holds or lets go the sky or the biome, and never enters. */
	public static boolean opens(net.minecraft.world.item.ItemStack stack) {
		return stack.is(net.minecraft.world.item.Items.CLOCK) || stack.is(net.minecraft.world.item.Items.COMPASS);
	}

	/** Whether the player holds a clock or a compass in either hand: use then never enters or leaves. */
	public static boolean holdsClock(net.minecraft.world.entity.player.Player player) {
		return opens(player.getMainHandItem()) || opens(player.getOffhandItem());
	}

	/** The clock or compass the player uses: the main hand's, else the off hand's. */
	public static net.minecraft.world.item.ItemStack tool(net.minecraft.world.entity.player.Player player) {
		return opens(player.getMainHandItem()) ? player.getMainHandItem() : player.getOffhandItem();
	}
	/** Names the room: an anvil-renamed globe set down, or {@code room name}. */
	public static void rename(MinecraftServer server, int room, String value) {
		String name = value.replaceAll("§.", "").strip();
		name = name.length() > NAME_LENGTH ? name.substring(0, NAME_LENGTH) : name;
		RoomData.get(server).setName(room, name);
		renameItems(server, room, name);
	}
	/** A clock or compass on the glass, from inside: only for the room the player stands in. */
	public static void useFromInside(ServerPlayer player, int room) {
		if (player.level().dimension() == PocketGlobes.POCKET && room > 0 && RoomLayout.roomAt(player.getBlockX(), player.getBlockZ()) == room
				&& holdsClock(player)) {
			GlobeCapture.use(player, room, tool(player));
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
	/**
	 * A change to the room (owner, Dec 17: from operators' commands, the screen is gone): sky own or follow, time (a preset or
	 * any tick of the day), stopped, weather, biome (an id, or here), rate, name. False when the value is not one it takes.
	 */
	public static boolean apply(MinecraftServer server, int room, String key, String value) {
		switch (key) {
			case "name" -> {
				rename(server, room, value);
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
				return t >= 0 && t < 24000 && RoomEnvServer.setTimeOfDay(server, room, t);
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
				RoomEnvData.get(server).setBiomeFollows(room, false);   // chosen by a command: held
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
				if (rate.isEmpty()) {
					return false;
				}
				RoomTimes.setRate(server, room, rate.get());
				return true;
			}
			default -> {
				return false;
			}
		}
	}

	record GlobeStand(ServerLevel level, BlockPos pos) {
	}

	/** Where the room's globe stands: its home globe if placed, else where its holder stands; null when neither is known. */
	static @Nullable GlobeStand globeStands(MinecraftServer server, int room) {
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
