package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.env.PocketSystem;
import com.goldskinmc.pocketglobes.common.env.RoomClock;
import com.goldskinmc.pocketglobes.common.env.RoomEnv;
import com.goldskinmc.pocketglobes.common.env.RoomEnvSync;
import com.goldskinmc.pocketglobes.common.env.RoomEnvs;
import com.goldskinmc.pocketglobes.common.env.RoomWeather;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.RegistryAccess;
import org.jspecify.annotations.Nullable;

/**
 * The client's room clocks and weather: made from the server's syncs, stepped each client tick between them as the server
 * steps them, and read by the pocket level (the sky, light and weather inside a room) and by the miniatures in globes.
 * Client thread only.
 */
public final class ClientRoomEnvs {
	private static @Nullable RegistryAccess session;

	/** A client level was made: the pocket's reads go to rooms; a new connection forgets the last one's rooms. */
	public static void onLevel(ClientLevel level) {
		RoomEnvs.camera = () -> Minecraft.getInstance().gameRenderer.mainCamera().position();
		if (level.registryAccess() != session) {
			session = level.registryAccess();
			RoomEnvs.CLIENT.clear();
		}
		RoomEnvs.CLIENT.shapes = LeaveHold::shapeOf;
		if (level.dimension() == PocketGlobes.POCKET) {
			((PocketSystem) level.environmentAttributes()).pocketglobes$setRooms(RoomEnvs.CLIENT);
		}
	}

	public static void onState(RoomEnvSync.State s) {
		RoomEnv env = RoomEnvs.CLIENT.get(s.room());
		if (env == null) {
			env = RoomEnvs.CLIENT.add(new RoomEnv(s.room(), s.size(), new RoomClock(s.ticks(), s.rate(), s.paused()),
					new RoomWeather(s.rain(), s.precipitation(), s.ticksLeft(), s.ramp(), s.thunder(), s.storm())));
		} else {
			env.size = s.size();
			env.clock.set(s.ticks());
			env.clock.setRate(s.rate());
			env.clock.setPaused(s.paused());
			env.weather.set(s.rain(), s.precipitation(), s.ticksLeft(), s.ramp(), s.thunder(), s.storm());
		}
		env.ownSky = s.ownSky();
		env.biome = s.biome();
		env.fixed = s.fixed();
		ClientLevel level = Minecraft.getInstance().level;
		if (level != null) {
			env.build(level.registryAccess());
		}
		env.refresh();
	}

	/** Each client tick, from the level's tick. */
	public static void tick(ClientLevel level) {
		for (RoomEnv env : RoomEnvs.CLIENT.all()) {
			env.clock.tick(true);   // paused (or advance_time off) comes with the sync
			env.weather.tick();
			env.build(level.registryAccess());
			env.refresh();
		}
	}

	public static @Nullable RoomEnv get(int room) {
		RoomEnv env = RoomEnvs.CLIENT.get(room);
		return env != null && env.system() != null ? env : null;
	}

	private ClientRoomEnvs() {
	}
}
