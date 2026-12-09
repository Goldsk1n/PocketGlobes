package com.goldskinmc.pocketglobes.common.env;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.sync.RoomWatch;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import org.jspecify.annotations.Nullable;

/**
 * Sends room clocks and weather to the players who see them: those standing in the room and those watching its globes
 * ({@link RoomWatch}). A room goes out when a player first sees it, the tick it changes (command, shake, sleep), and to
 * everyone every {@link #EVERY} ticks; the client steps clocks and weather the same way between.
 */
public final class RoomEnvSync {
	public static final int EVERY = 20;
	/** Set by the client's entry point; a dedicated server never receives these, so it stays a no-op there. */
	public static Consumer<State> onClient = p -> {
	};

	/** One room's clock and weather. {@code paused} is true also while advance_time is off. */
	public record State(int room, int size, long ticks, float rate, boolean paused, float rain, Biome.Precipitation precipitation, int ticksLeft,
			float ramp, float thunder, boolean storm, ResourceKey<Biome> biome, boolean ownSky, RoomEnv.@Nullable FixedSky fixed)
			implements CustomPacketPayload {
		public static final Type<State> TYPE = new Type<>(PocketGlobes.id("room_env"));
		public static final StreamCodec<FriendlyByteBuf, State> CODEC = StreamCodec.ofMember(State::write, State::read);

		static State of(RoomEnv env, boolean advance) {
			RoomWeather w = env.weather;
			return new State(env.room, env.size, env.clock.totalTicks(), env.clock.rate(), env.clock.isPaused() || !advance, w.rainLevel(1.0F),
					w.precipitation(), w.ticksLeft(), w.ramp(), w.thunder(), w.storm(), env.biome, env.ownSky, env.fixed);
		}

		private void write(FriendlyByteBuf buf) {
			buf.writeVarInt(room);
			buf.writeVarInt(size);
			buf.writeLong(ticks);
			buf.writeFloat(rate);
			buf.writeBoolean(paused);
			buf.writeFloat(rain);
			buf.writeByte(precipitation.ordinal());
			buf.writeVarInt(ticksLeft);
			buf.writeFloat(ramp);
			buf.writeFloat(thunder);
			buf.writeBoolean(storm);
			buf.writeResourceKey(biome);
			buf.writeBoolean(ownSky);
			buf.writeBoolean(fixed != null);
			if (fixed != null) {
				buf.writeResourceKey(fixed.dimension());
				buf.writeResourceKey(fixed.biome());
			}
		}

		private static State read(FriendlyByteBuf buf) {
			return new State(buf.readVarInt(), buf.readVarInt(), buf.readLong(), buf.readFloat(), buf.readBoolean(), buf.readFloat(),
					Biome.Precipitation.values()[buf.readByte()], buf.readVarInt(), buf.readFloat(), buf.readFloat(), buf.readBoolean(),
					buf.readResourceKey(Registries.BIOME), buf.readBoolean(),
					buf.readBoolean() ? new RoomEnv.FixedSky(buf.readResourceKey(Registries.DIMENSION_TYPE), buf.readResourceKey(Registries.BIOME)) : null);
		}

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	private static final Map<UUID, Set<Integer>> known = new HashMap<>();
	private static final Set<Integer> dirty = new HashSet<>();
	public static long sent;

	/** Sends this room to everyone who sees it, this tick. */
	public static void markDirty(int room) {
		dirty.add(room);
	}

	static void tick(MinecraftServer server, ServerLevel pocket, boolean advance) {
		boolean all = server.getTickCount() % EVERY == 0;
		Map<Integer, State> states = new HashMap<>();
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			Set<Integer> sees = new HashSet<>(RoomWatch.watchedBy(player.getUUID()));
			if (player.level() == pocket) {
				int here = RoomLayout.roomAt(player.getBlockX(), player.getBlockZ());
				if (here >= 0) {
					sees.add(here);
				}
			}
			Set<Integer> before = known.getOrDefault(player.getUUID(), Set.of());
			Set<Integer> now = new HashSet<>();
			for (int room : sees) {
				RoomEnv env = RoomEnvServer.env(server, room);
				if (env == null) {
					continue;
				}
				now.add(room);
				if (all || dirty.contains(room) || !before.contains(room)) {
					PocketGlobes.platform.send(player, states.computeIfAbsent(room, r -> State.of(env, advance)));
					sent++;
				}
			}
			// the world round the globe of the room they stand in, for the opening they make to leave
			if (player.level() == pocket) {
				int here = RoomLayout.roomAt(player.getBlockX(), player.getBlockZ());
				int outside = RoomEnvs.outsideId(here);
				if (here > 0 && (all || !before.contains(outside))) {
					State state = RoomEnvServer.outsideState(server, here, advance);
					if (state != null) {
						PocketGlobes.platform.send(player, state);
						sent++;
					}
				}
				if (here > 0) {
					now.add(outside);
				}
				// and round the globe of the room this room's globe stands in: its look is painted beyond that room's glass
				int parent = here > 0 ? com.goldskinmc.pocketglobes.common.sync.OutsideWatch.parentRoom(here) : 0;
				if (parent > 0 && parent != here) {
					int beyond = RoomEnvs.outsideId(parent);
					if (all || !before.contains(beyond)) {
						State state = RoomEnvServer.outsideState(server, parent, advance);
						if (state != null) {
							PocketGlobes.platform.send(player, state);
							sent++;
						}
					}
					now.add(beyond);
				}
			}
			known.put(player.getUUID(), now);
		}
		known.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
		dirty.clear();
	}

	static void reset() {
		known.clear();
		dirty.clear();
		sent = 0;
	}

	private RoomEnvSync() {
	}
}
