package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.env.RoomEnv;
import com.goldskinmc.pocketglobes.common.env.RoomEnvs;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.Registries;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.attribute.EnvironmentAttributes;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

/**
 * The world round a room's globe as it looks right now, for the opening a player makes to leave (owner, Dec 7): its sky,
 * the haze at its horizon and its ground, at its own time, weather and light, from the state the server sends under
 * {@link RoomEnvs#outsideId}. Not a second picture of the world, which would need the world drawn again inside the opening:
 * a gradient by height, sky above, haze at the horizon, the ground's colour below, lit as the world outside is lit, so the
 * opening shows the outside's light before the move and the flight out continues it. Render thread.
 */
public final class OutsideLook {
	/** The colours for one frame: sky, horizon haze and ground, 0..1 each. */
	public record Colours(float[] sky, float[] haze, float[] ground) {
		/** The outside seen along a direction whose height is {@code dy} (unit vector's y): opaque ARGB. */
		public int along(float dy, float alpha) {
			float[] a, b;
			float t;
			if (dy >= 0) {
				a = haze;
				b = sky;
				t = smooth(dy / 0.35F);
			} else {
				a = haze;
				b = ground;
				t = smooth(-dy / 0.12F);
			}
			return ARGB.colorFromFloat(alpha, Mth.lerp(t, a[0], b[0]), Mth.lerp(t, a[1], b[1]), Mth.lerp(t, a[2], b[2]));
		}

		private static float smooth(float x) {
			x = Mth.clamp(x, 0, 1);
			return x * x * (3 - 2 * x);
		}
	}

	/** The outside's state, or null while it is not known. */
	public static @Nullable RoomEnv env(int room) {
		return ClientRoomEnvs.get(RoomEnvs.outsideId(room));
	}

	/**
	 * Whether the outside looks unlike the room from inside (another sky colour, light or rain): only then does the opening
	 * show it; alike, the room's own view through it is the outside already.
	 */
	public static boolean differs(int room) {
		RoomEnv in = ClientRoomEnvs.get(room), out = env(room);
		if (in == null || out == null) {
			return false;
		}
		Vector3fc a = in.get(EnvironmentAttributes.SKY_COLOR), b = out.get(EnvironmentAttributes.SKY_COLOR);
		float gap = Math.max(Math.abs(a.x() - b.x()), Math.max(Math.abs(a.y() - b.y()), Math.abs(a.z() - b.z())));
		return gap > 0.06F || Math.abs(in.darken - out.darken) >= 2 || Math.abs(in.weather.rainLevel(1.0F) - out.weather.rainLevel(1.0F)) > 0.3F;
	}

	/** The outside's colours now, or null while it is not known. */
	public static @Nullable Colours colours(int room) {
		RoomEnv out = env(room);
		float[] table = out == null ? null : MiniatureSky.lightTable(RoomEnvs.outsideId(room));
		if (out == null || table == null) {
			return null;
		}
		Vector3fc sky = out.get(EnvironmentAttributes.SKY_COLOR);
		Vector3fc fog = out.get(EnvironmentAttributes.FOG_COLOR);
		// the ground: the biome's grass, lit by the outside's daylight (its light table at full sky light)
		int grass = 0xFF7CB342;
		var level = Minecraft.getInstance().level;
		if (level != null) {
			var biome = level.registryAccess().lookupOrThrow(Registries.BIOME).get(out.biome);
			if (biome.isPresent()) {
				grass = 0xFF000000 | biome.get().value().getGrassColor(0, 0);
			}
		}
		int lit = MiniatureSky.relitColour(table, grass, 15 * 16 << 16);
		float[] ground = {ARGB.red(lit) / 255.0F * 0.8F, ARGB.green(lit) / 255.0F * 0.8F, ARGB.blue(lit) / 255.0F * 0.8F};
		return new Colours(new float[] {sky.x(), sky.y(), sky.z()}, new float[] {fog.x(), fog.y(), fog.z()}, ground);
	}

	private OutsideLook() {
	}
}
