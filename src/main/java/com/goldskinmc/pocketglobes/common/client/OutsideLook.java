package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.env.RoomEnv;
import com.goldskinmc.pocketglobes.common.env.RoomEnvs;
import com.goldskinmc.pocketglobes.common.holder.RoomHolderBlock;
import com.goldskinmc.pocketglobes.common.room.RoomShellBlock;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
import com.goldskinmc.pocketglobes.common.sync.RoomSnapshot;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

/**
 * The world round a room's globe as it looks right now, for the opening a player makes to leave (owner, Dec 7-8): not a second
 * picture of the world, which would need the world drawn again inside the opening, but its colour in every direction from
 * the globe. Rays are traced from the globe's middle through the blocks round it, as the client holds them for the giant view
 * ({@link OutsideView}, block states and light): a ray that meets a block takes the block's map colour, lit by the light in
 * front of it at the outside's time; a ray that leaves the blocks it has takes the outside's sky (its haze at the horizon)
 * where sky light reaches it, and the darkness of the place where none does. So a globe in a field shows sky above and grass
 * below, one in a cave its stone in its torchlight, in a house its walls and floor and the sky through its windows, in the
 * Nether its netherrack in its haze, in the End its stone under its dark sky; a globe in another room shows that room's walls
 * and its sky through its glass, a held one what is round its holder. Render thread.
 */
public final class OutsideLook {
	/** The heights the colours are found at (degrees), finer about the horizon, where they change most. */
	private static final float[] ELEV = {-90, -60, -35, -15, -5, 0, 5, 15, 35, 60, 90};
	/** The ways round (every 22.5 degrees), and the rays averaged for each (a little to either side). */
	private static final int AZ = 16;
	private static final float[] SPREAD = {0, -7, 7};

	/** What one ray met: a block's map colour and the light in front of it, or nothing, and the light where it left. */
	private record Ray(boolean hit, boolean shell, int colour, int block, int sky, float dy) {
	}

	private record Traced(Payloads.Outside from, Ray[][][] rays) {
	}

	/** The latest rays per room (the one the player is in, and the one its globe stands in), kept while their area is. */
	private static final java.util.Map<Integer, Traced> traced = new java.util.HashMap<>();

	/** The outside's colour every way, opaque ARGB: by height and way round, or by height alone for a held globe. */
	public record Colours(int[][] grid, boolean byHeight) {
		/** The outside seen along a direction (in the world's axes, any length). */
		public int toward(double dx, double dy, double dz) {
			double len = Math.sqrt(dx * dx + dy * dy + dz * dz) + 1e-9;
			float e = (float) (Math.asin(Mth.clamp(dy / len, -1, 1)) * Mth.RAD_TO_DEG);
			int i = 0;
			while (i < ELEV.length - 2 && e > ELEV[i + 1]) {
				i++;
			}
			float fi = Mth.clamp((e - ELEV[i]) / (ELEV[i + 1] - ELEV[i]), 0, 1);
			float a = (float) (Mth.atan2(dz, dx) * Mth.RAD_TO_DEG);
			float az = ((a % 360) + 360) % 360 / (360.0F / AZ);
			int j = (int) az % AZ, j1 = (j + 1) % AZ;
			float fj = az - (int) az;
			if (byHeight) {
				return mix(grid[i][0], grid[i + 1][0], fi);
			}
			return mix(mix(grid[i][j], grid[i][j1], fj), mix(grid[i + 1][j], grid[i + 1][j1], fj), fi);
		}
	}

	private static int mix(int a, int b, float t) {
		return ARGB.color(255, (int) Mth.lerp(t, ARGB.red(a), ARGB.red(b)), (int) Mth.lerp(t, ARGB.green(a), ARGB.green(b)),
				(int) Mth.lerp(t, ARGB.blue(a), ARGB.blue(b)));
	}

	/** The outside's state, or null while it is not known. */
	public static @Nullable RoomEnv env(int room) {
		return ClientRoomEnvs.get(RoomEnvs.outsideId(room));
	}

	/**
	 * Whether the outside looks unlike the room from inside (another sky colour, light or rain): only then does the opening
	 * show it; alike, the room's own view through it (its sky, the giant world round the globe) is the outside already.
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
		float[] skyC = {sky.x(), sky.y(), sky.z()}, haze = {fog.x(), fog.y(), fog.z()};
		// a world with no sky light (the Nether, the End) is lit everywhere as its sky is: what leaves the blocks is its haze
		boolean skyLit = out.fixed == null;
		Payloads.Outside around = OutsideView.outsideOf(room);
		Traced t = traced.get(room);
		if (around != null && (t == null || t.from != around)) {
			t = trace(around);
			traced.put(room, t);
			traced.keySet().removeIf(r -> OutsideView.outsideOf(r) == null && r != room);
		}
		int[][] grid = new int[ELEV.length][AZ];
		if (t == null || t.from.room() != room) {
			// nothing round the globe known yet: the outside as an open field, its sky above and its grass below
			int ground = groundColour(out, table);
			for (int i = 0; i < ELEV.length; i++) {
				float dy = Mth.sin(ELEV[i] * Mth.DEG_TO_RAD);
				java.util.Arrays.fill(grid[i], dy >= 0 ? gradient(skyC, haze, dy) : mix(gradient(skyC, haze, dy), ground, smooth(-dy / 0.12F)));
			}
			return new Colours(grid, false);
		}
		for (int i = 0; i < ELEV.length; i++) {
			for (int j = 0; j < AZ; j++) {
				float r = 0, g = 0, b = 0;
				Ray[] rays = t.rays[i][j];
				for (Ray ray : rays) {
					int c = colourOf(ray, table, skyC, haze, skyLit);
					r += ARGB.red(c);
					g += ARGB.green(c);
					b += ARGB.blue(c);
				}
				grid[i][j] = ARGB.color(255, (int) (r / rays.length), (int) (g / rays.length), (int) (b / rays.length));
			}
		}
		if (around.held()) {
			// a held globe turns with its holder: by height only, the way round averaged
			for (int[] row : grid) {
				float r = 0, g = 0, b = 0;
				for (int c : row) {
					r += ARGB.red(c);
					g += ARGB.green(c);
					b += ARGB.blue(c);
				}
				java.util.Arrays.fill(row, ARGB.color(255, (int) (r / AZ), (int) (g / AZ), (int) (b / AZ)));
			}
		}
		return new Colours(grid, around.held());
	}

	/**
	 * How much a ray met ground or things rather than open sky: a block it hit, the dark of a place the sky does not reach,
	 * and open air below the horizon (the ground beyond what the area holds) all cover; open sky above does not.
	 */
	private static float coverOf(Ray ray, boolean skyLit) {
		if (ray.hit) {
			return 1;
		}
		if (ray.shell) {
			return 0;   // another room's glass: its own sky beyond
		}
		float below = ray.dy < 0 ? smooth(-ray.dy / 0.12F) : 0;
		float dark = skyLit && ray.sky < 15 ? 1 - ray.sky / 15.0F : 0;
		return Math.max(below, dark);
	}

	private static int colourOf(Ray ray, float[] table, float[] sky, float[] haze, boolean skyLit) {
		if (ray.hit) {
			// the block's map colour as maps draw it on level ground, lit by the light in front of it
			int base = ARGB.scaleRGB(0xFF000000 | ray.colour, 220.0F / 255.0F);
			return MiniatureSky.relitColour(table, base, ray.block * 16 | ray.sky * 16 << 16);
		}
		int open = gradient(sky, haze, ray.dy);
		if (ray.shell || !skyLit || ray.sky >= 15) {
			return open;
		}
		// leaving the blocks where the sky does not reach (a cave, a house's dark corner): the place's own dimness
		int dark = MiniatureSky.relitColour(table, 0xFF2A2A2E, ray.block * 16);
		return mix(dark, open, ray.sky / 15.0F);
	}

	/** The open sky along a height: its haze at the horizon, its colour above, the haze darkening below. */
	private static int gradient(float[] sky, float[] haze, float dy) {
		float[] to = dy >= 0 ? sky : new float[] {haze[0] * 0.55F, haze[1] * 0.55F, haze[2] * 0.55F};
		float t = dy >= 0 ? smooth(dy / 0.35F) : smooth(-dy / 0.5F);
		return ARGB.colorFromFloat(1, Mth.lerp(t, haze[0], to[0]), Mth.lerp(t, haze[1], to[1]), Mth.lerp(t, haze[2], to[2]));
	}

	private static float smooth(float x) {
		x = Mth.clamp(x, 0, 1);
		return x * x * (3 - 2 * x);
	}

	/** The biome's grass lit by the outside's daylight, for before the blocks round the globe are known. */
	private static int groundColour(RoomEnv out, float[] table) {
		int grass = 0xFF7CB342;
		var level = Minecraft.getInstance().level;
		if (level != null) {
			var biome = level.registryAccess().lookupOrThrow(Registries.BIOME).get(out.biome);
			if (biome.isPresent()) {
				grass = 0xFF000000 | biome.get().value().getGrassColor(0, 0);
			}
		}
		return ARGB.scaleRGB(MiniatureSky.relitColour(table, grass, 15 * 16 << 16), 0.8F);
	}

	/** One ray per corner of a dome's grid, per area (the backdrop's, finer than the look's): kept while the area is. */
	private static final java.util.Map<Integer, Traced> domes = new java.util.HashMap<>();

	/**
	 * The world round {@code room}'s globe seen from its middle along each corner of a grid of {@code rows} steps from straight
	 * down to straight up and {@code cols} ways round (from east, toward south): ARGB, its alpha how much ground or things
	 * cover it there ({@link #coverOf}). A held globe's is by height only. Null while its outside is not known.
	 */
	public static int @Nullable [][] dome(int room, int rows, int cols) {
		RoomEnv out = env(room);
		float[] table = out == null ? null : MiniatureSky.lightTable(RoomEnvs.outsideId(room));
		Payloads.Outside around = OutsideView.outsideOf(room);
		if (out == null || table == null || around == null) {
			return null;
		}
		Traced t = domes.get(room);
		if (t == null || t.from != around || t.rays.length != rows + 1 || t.rays[0].length != cols + 1) {
			RoomSnapshot area = around.area();
			int c = area.size() / 2;
			Ray[][][] rays = new Ray[rows + 1][cols + 1][1];
			for (int i = 0; i <= rows; i++) {
				float e = (-90 + 180.0F * i / rows) * Mth.DEG_TO_RAD;
				for (int j = 0; j <= cols; j++) {
					float a = 360.0F * j / cols * Mth.DEG_TO_RAD;
					rays[i][j][0] = ray(area, c, Mth.cos(e) * Mth.cos(a), Mth.sin(e), Mth.cos(e) * Mth.sin(a));
				}
			}
			t = new Traced(around, rays);
			domes.put(room, t);
			domes.keySet().removeIf(r -> OutsideView.outsideOf(r) == null && r != room);
		}
		Vector3fc sky = out.get(EnvironmentAttributes.SKY_COLOR);
		Vector3fc fog = out.get(EnvironmentAttributes.FOG_COLOR);
		float[] skyC = {sky.x(), sky.y(), sky.z()}, haze = {fog.x(), fog.y(), fog.z()};
		boolean skyLit = out.fixed == null;
		int[][] grid = new int[rows + 1][cols + 1];
		for (int i = 0; i <= rows; i++) {
			float r = 0, g = 0, b = 0, k = 0;
			for (int j = 0; j <= cols; j++) {
				Ray ray = t.rays[i][j][0];
				float cover = coverOf(ray, skyLit);
				int c = colourOf(ray, table, skyC, haze, skyLit);
				grid[i][j] = ARGB.color(Math.round(cover * 255), c);
				if (j < cols) {
					r += ARGB.red(c);
					g += ARGB.green(c);
					b += ARGB.blue(c);
					k += cover;
				}
			}
			if (around.held()) {
				// a held globe turns with its holder: by height only, the way round averaged
				java.util.Arrays.fill(grid[i], ARGB.color(Math.round(k / cols * 255), (int) (r / cols), (int) (g / cols), (int) (b / cols)));
			}
		}
		return grid;
	}

	/** Every ray from the middle of the area round the globe (the globe's own block), through its cells. */
	private static Traced trace(Payloads.Outside around) {
		RoomSnapshot area = around.area();
		int n = area.size(), c = n / 2;
		Ray[][][] rays = new Ray[ELEV.length][AZ][SPREAD.length];
		for (int i = 0; i < ELEV.length; i++) {
			for (int j = 0; j < AZ; j++) {
				for (int k = 0; k < SPREAD.length; k++) {
					float e = Mth.clamp(ELEV[i] + (i == 0 || i == ELEV.length - 1 ? 0 : SPREAD[k] * 0.5F), -90, 90) * Mth.DEG_TO_RAD;
					float a = (j * 360.0F / AZ + SPREAD[k]) * Mth.DEG_TO_RAD;
					rays[i][j][k] = ray(area, c, Mth.cos(e) * Mth.cos(a), Mth.sin(e), Mth.cos(e) * Mth.sin(a));
				}
			}
		}
		return new Traced(around, rays);
	}

	/** One ray from the middle of cell {@code c, c, c}, cell by cell (each cell it passes through, in order). */
	private static Ray ray(RoomSnapshot area, int c, double dx, double dy, double dz) {
		int n = area.size();
		int x = c, y = c, z = c;
		int sx = dx > 0 ? 1 : -1, sy = dy > 0 ? 1 : -1, sz = dz > 0 ? 1 : -1;
		double tx = Math.abs(dx) < 1e-9 ? Double.MAX_VALUE : 0.5 / Math.abs(dx), ty = Math.abs(dy) < 1e-9 ? Double.MAX_VALUE : 0.5 / Math.abs(dy),
				tz = Math.abs(dz) < 1e-9 ? Double.MAX_VALUE : 0.5 / Math.abs(dz);
		double ddx = Math.abs(dx) < 1e-9 ? Double.MAX_VALUE : 1 / Math.abs(dx), ddy = Math.abs(dy) < 1e-9 ? Double.MAX_VALUE : 1 / Math.abs(dy),
				ddz = Math.abs(dz) < 1e-9 ? Double.MAX_VALUE : 1 / Math.abs(dz);
		int block = area.blockLight(c, c, c), sky = area.skyLight(c, c, c);
		while (true) {
			if (tx <= ty && tx <= tz) {
				x += sx;
				tx += ddx;
			} else if (ty <= tz) {
				y += sy;
				ty += ddy;
			} else {
				z += sz;
				tz += ddz;
			}
			if (x < 0 || y < 0 || z < 0 || x >= n || y >= n || z >= n) {
				return new Ray(false, false, 0, block, sky, (float) dy);
			}
			BlockState state = area.state(x, y, z);
			if (state.getBlock() instanceof RoomShellBlock) {
				return new Ray(false, true, 0, block, 15, (float) dy);   // another room's glass: that room's sky beyond
			}
			if (!state.isAir() && !(state.getBlock() instanceof RoomHolderBlock)) {
				MapColor colour = state.getMapColor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
				if (colour != MapColor.NONE) {
					return new Ray(true, false, colour.col, block, sky, (float) dy);
				}
			}
			// see-through or empty: the light here is what lights the next block met
			block = area.blockLight(x, y, z);
			sky = area.skyLight(x, y, z);
		}
	}

	private OutsideLook() {
	}
}
