package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.env.RoomEnv;
import com.goldskinmc.pocketglobes.common.env.RoomClock;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.timeline.Timeline;
import com.goldskinmc.pocketglobes.common.holder.MiniatureFrame;
import com.goldskinmc.pocketglobes.common.room.RoomShape;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.biome.Biome;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector4fc;
import org.jspecify.annotations.Nullable;

/**
 * A holder's room as its own sky and light show it: a backdrop inside the glass in the room's sky colour (warmed by the
 * sunrise colour on the sun's side), the sun, moon and stars at the room's angles, falling snow or rain while the room has
 * it, and the room's blocks lit by the room's time rather than the world's around the globe.
 *
 * <p>Light: the baked mesh carries raw block and sky light, which the game would read through the lightmap of the world
 * around the globe, so a noon room went dark when the world outside was at night. Here each vertex's light is looked up in
 * the room's own lightmap, worked out on the CPU from the room's attributes exactly as {@code lightmap.fsh} does, multiplied
 * into the vertex colour, and the vertex is sent at full light. Under the world's lightmap full light is white, so the colour
 * is the room's light; and since it travels in the vertex colour through the ordinary moving-block render types, shader packs
 * (which ignore the vanilla lightmap and light by the light coordinates) still get the room's day and night. A separate
 * lightmap texture per room would need a render type of our own bound to it, which packs would not use. Meshes kept on the
 * graphics card ({@link GpuRoomMeshes}) carry the same colours, baked in at upload.
 */
public final class MiniatureSky {
	private static final Identifier WHITE = PocketGlobes.id("textures/misc/white.png");
	private static final int GRID = 4;
	private static final int STARS = 40;
	private static final int FLAKES = 56;

	private record Light(int ticks, float gamma, float[] rgb) {
	}

	private static final Map<Integer, Light> LIGHTS = new HashMap<>();

	/** How long a sky takes to come or go when a room gets one or gives it up. */
	private static final long FADE_NANOS = 1_000_000_000L;

	private record Fade(float value, long nanos) {
	}

	private static final Map<Integer, Fade> FADES = new HashMap<>();

	/**
	 * How much of a room's own sky shows: 1 with one, 0 following the world's; easing between over a second when it
	 * changes. A room first seen starts where it is. Render thread.
	 */
	/** Whether the room keeps a sky of its own now, without moving its fade on. */
	public static boolean ownSkyNow(int room) {
		RoomEnv env = ClientRoomEnvs.get(room);
		return env != null && env.ownSky;
	}

	public static float ownSky(int room) {
		RoomEnv env = ClientRoomEnvs.get(room);
		float target = env != null && env.ownSky ? 1 : 0;
		long now = System.nanoTime();
		Fade f = FADES.get(room);
		float value = f == null ? target : f.value;
		if (f != null && value != target) {
			float step = Math.min(now - f.nanos, 100_000_000L) / (float) FADE_NANOS;
			value = target > value ? Math.min(target, value + step) : Math.max(target, value - step);
		}
		FADES.put(room, new Fade(value, now));
		return value;
	}

	/** Draws the room's sky in the frame's sky box; the pose maps the holder's block units. */
	public static void submit(int room, MiniatureFrame f, PoseStack pose, SubmitNodeCollector collector) {
		submit(room, f, pose, collector, 1);
	}

	/**
	 * As {@link #submit(int, MiniatureFrame, PoseStack, SubmitNodeCollector)}, see-through by {@code fade} (1 solid, 0 gone):
	 * flying into a globe the room's sky gives way to the world round the globe, which is the room's outside.
	 */
	public static void submit(int room, MiniatureFrame f, PoseStack pose, SubmitNodeCollector collector, float fade) {
		submit(room, f, pose, collector, fade, 0, null, 0);
	}

	/** Walls of the sky box left out: 1 north, 2 south, 4 west, 8 east, 16 the top (render thread, while one is written). */
	private static int skip;

	/**
	 * One block's part of a room of several sections' sky (Dec 12): the walls toward sections it is joined to ({@code
	 * skipWalls}, as {@link #skip}) left out, the frame's sky reaching the block's edge there. The sun and moon are one for the
	 * whole room (Dec 14): seen from the middle of the room's floor, each sits where its direction leaves the room's sections,
	 * drawn by the block of the section it leaves through ({@link #bodyOnShape}).
	 */
	public static void submit(int room, MiniatureFrame f, PoseStack pose, SubmitNodeCollector collector, float fade, int skipWalls, @Nullable RoomShape shape,
			int section) {
		fade *= ownSky(room);
		if (fade <= 0) {
			return;
		}
		RoomEnv env = ClientRoomEnvs.get(room);
		if (env == null) {
			return;
		}
		Vector3fc sky = env.get(EnvironmentAttributes.SKY_COLOR);
		Vector4fc sunrise = env.get(EnvironmentAttributes.SUNRISE_SUNSET_COLOR);
		float sunAngle = env.get(EnvironmentAttributes.SUN_ANGLE) * Mth.DEG_TO_RAD;
		float moonAngle = env.get(EnvironmentAttributes.MOON_ANGLE) * Mth.DEG_TO_RAD;
		float stars = env.get(EnvironmentAttributes.STAR_BRIGHTNESS);
		float partial = Minecraft.getInstance().getDeltaTracker().getGameTimeDeltaPartialTick(false);
		float rain = env.weather.rainLevel(partial);
		Biome.Precipitation falling = env.weather.precipitation();
		var level = Minecraft.getInstance().level;
		float time = (level == null ? 0 : level.getGameTime()) + partial;
		// lightning struck in the room: the sky flashes white and fades, the bolt shows for its first ticks
		Struck struck = STRUCK.get(room);
		float age = struck == null ? Float.MAX_VALUE : time - struck.time;
		if (struck != null && (age > FLASH_TICKS || age < -2)) {
			STRUCK.remove(room, struck);
			struck = null;
		}
		float flash = struck == null ? 0 : Mth.clamp(1 - age / FLASH_TICKS, 0, 1);
		if (flash > 0) {
			sky = new Vector3f(sky).lerp(new Vector3f(0.92F, 0.94F, 1.0F), 0.75F * flash);
		}
		Vector3fc skyNow = sky;
		Struck bolt = struck != null && age < BOLT_TICKS ? struck : null;
		int sec = shape == null || shape.single() ? RoomShape.CORE : section;
		float all = fade;
		collector.submitCustomGeometry(pose, all < 1 ? RenderTypes.entityTranslucent(WHITE) : RenderTypes.entitySolid(WHITE), (p, out) -> {
			alpha = all;
			skip = skipWalls;
			if (shape != null && !shape.single()) {
				// the sunset glow is the room's, not each section's (owner, Dec 16: a glow on every section of a joined room):
				// measured from the middle of the whole room's floor, its height over the whole room
				MiniatureFrame g = MiniatureFrame.GLOBE;
				glowX = (shape.minX + g.skyMinX() + shape.maxX + g.skyMaxX()) / 2 - RoomShape.x(section);
				glowZ = (shape.minZ + g.skyMinZ() + shape.maxZ + g.skyMaxZ()) / 2 - RoomShape.z(section);
				glowBottom = shape.minY + g.skyBottom() - RoomShape.y(section);
				glowTop = shape.maxY + g.skyTop() - RoomShape.y(section);
				glowShape = true;
			}
			try {
				backdrop(f, p, out, skyNow, sunrise, sunAngle);
				if (stars > 0) {
					stars(f, p, out, skyNow, stars * (1 - rain));
				}
				if (shape == null || shape.single()) {   // one section: the frame's own sky box, as before
					body(f, p, out, skyNow, sunAngle, 0.07F, 0xFFFFF4B8, 1 - rain);
					body(f, p, out, skyNow, moonAngle, 0.05F, 0xFFDDE4F2, (1 - rain) * 0.9F);
				} else {
					bodyOnShape(f, p, out, skyNow, sunAngle, 0.07F, 0xFFFFF4B8, 1 - rain, shape, section);
					bodyOnShape(f, p, out, skyNow, moonAngle, 0.05F, 0xFFDDE4F2, (1 - rain) * 0.9F, shape, section);
				}
				if (falling != Biome.Precipitation.NONE && rain > 0) {
					precipitation(f, p, out, falling, rain, time, room, sec);
				}
				if (bolt != null) {
					bolt(f, p, out, bolt, sec);
				}
			} finally {
				skip = 0;
				glowShape = false;
			}
		});
	}

	/** The sunset glow's middle and height span while a section of a joined room is drawn, in its frame's units. */
	private static boolean glowShape;
	private static float glowX, glowZ, glowBottom, glowTop;

	/**
	 * Behind an inventory icon of a room that follows the world's sky (owner, Dec 11): the sky the viewer stands under now, so
	 * the icon reads as the globe does in the hand, where the world shows through its clear glass; the slot's dark background
	 * showed through instead. {@code amount} is how far the room does not keep a sky of its own (1 - {@link #ownSky}).
	 */
	public static void submitViewerSky(MiniatureFrame f, PoseStack pose, SubmitNodeCollector collector, float amount) {
		Minecraft mc = Minecraft.getInstance();
		if (amount <= 0 || mc.level == null) {
			return;
		}
		Vec3 at = mc.gameRenderer.mainCamera().position();
		var system = mc.level.environmentAttributes();
		Vector3fc sky = system.getValue(EnvironmentAttributes.SKY_COLOR, at, null);
		Vector4fc sunrise = system.getValue(EnvironmentAttributes.SUNRISE_SUNSET_COLOR, at, null);
		float sunAngle = system.getValue(EnvironmentAttributes.SUN_ANGLE, at, null) * Mth.DEG_TO_RAD;
		float moonAngle = system.getValue(EnvironmentAttributes.MOON_ANGLE, at, null) * Mth.DEG_TO_RAD;
		float stars = system.getValue(EnvironmentAttributes.STAR_BRIGHTNESS, at, null);
		float rain = mc.level.getRainLevel(mc.getDeltaTracker().getGameTimeDeltaPartialTick(false));
		collector.submitCustomGeometry(pose, amount < 1 ? RenderTypes.entityTranslucent(WHITE) : RenderTypes.entitySolid(WHITE), (p, out) -> {
			alpha = amount;
			backdrop(f, p, out, sky, sunrise, sunAngle, true);
			if (stars > 0) {
				stars(f, p, out, sky, stars * (1 - rain));
			}
			body(f, p, out, sky, sunAngle, 0.07F, 0xFFFFF4B8, 1 - rain);
			body(f, p, out, sky, moonAngle, 0.05F, 0xFFDDE4F2, (1 - rain) * 0.9F);
		});
	}

	/** Whether a face with this normal (holder space) turns towards the viewer once drawn: its normal's z on screen. */
	private static boolean facesViewer(PoseStack.Pose p, float nx, float ny, float nz) {
		return p.transformNormal(nx, ny, nz, new Vector3f()).z() > 0;
	}

	/** The viewer's sky colour, coarsely, so a cached inventory icon is drawn again as the day goes on. */
	public static int viewerSkyKey() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) {
			return 0;
		}
		Vector3fc sky = mc.level.environmentAttributes().getValue(EnvironmentAttributes.SKY_COLOR, mc.gameRenderer.mainCamera().position(), null);
		return (int) (sky.x() * 15) << 8 | (int) (sky.y() * 15) << 4 | (int) (sky.z() * 15);
	}

	/** The five inner faces of the sky box, each turned inward, so from outside only the far ones draw (culled). */
	private static void backdrop(MiniatureFrame f, PoseStack.Pose p, VertexConsumer out, Vector3fc sky, Vector4fc sunrise, float sunAngle) {
		backdrop(f, p, out, sky, sunrise, sunAngle, false);
	}

	/** As above; {@code allWalls} writes all five and leaves the turned-away ones to the GPU (an inventory icon has no eye). */
	private static void backdrop(MiniatureFrame f, PoseStack.Pose p, VertexConsumer out, Vector3fc sky, Vector4fc sunrise, float sunAngle,
			boolean allWalls) {
		float minX = f.skyMinX(), maxX = f.skyMaxX(), minZ = f.skyMinZ(), maxZ = f.skyMaxZ(), bottom = f.skyBottom(), top = f.skyTop();
		float side = Mth.sin(sunAngle) > 0 ? -1 : 1;   // the sun's direction is (-sin, cos, 0): it sets in the west
		// The walls turned away from the camera are culled by the GPU: not written at all (poses are camera-relative, so
		// the camera is the pose's origin). From outside, two or three of the five are left.
		Vector3f eye = new Matrix4f(p.pose()).invert().transformPosition(new Vector3f());
		boolean north = eye.z > minZ && (skip & 1) == 0, south = eye.z < maxZ && (skip & 2) == 0, west = eye.x > minX && (skip & 4) == 0,
				east = eye.x < maxX && (skip & 8) == 0, up = eye.y < top && (skip & 16) == 0;
		if (allWalls) {
			// an inventory icon is drawn flat (orthographic) and may be mirrored: a wall shows when its inward face turns to the
			// viewer on screen, whatever the eye's place
			north = facesViewer(p, 0, 0, 1);
			south = facesViewer(p, 0, 0, -1);
			west = facesViewer(p, 1, 0, 0);
			east = facesViewer(p, -1, 0, 0);
			up = facesViewer(p, 0, -1, 0);
		}
		for (int i = 0; i < GRID; i++) {
			for (int j = 0; j < GRID; j++) {
				float a0 = (float) i / GRID, a1 = (float) (i + 1) / GRID, b0 = (float) j / GRID, b1 = (float) (j + 1) / GRID;
				float x0 = Mth.lerp(a0, minX, maxX), x1 = Mth.lerp(a1, minX, maxX), y0 = Mth.lerp(b0, bottom, top), y1 = Mth.lerp(b1, bottom, top);
				float z0 = Mth.lerp(a0, minZ, maxZ), z1 = Mth.lerp(a1, minZ, maxZ);
				// north and south walls (x across), west and east walls (z across), the top (x and z)
				if (north) {
					skyQuad(f, p, out, sky, sunrise, side, new float[] {x0, y0, minZ, x1, y0, minZ, x1, y1, minZ, x0, y1, minZ}, 0, 0, 1);
				}
				if (south) {
					skyQuad(f, p, out, sky, sunrise, side, new float[] {x0, y0, maxZ, x1, y0, maxZ, x1, y1, maxZ, x0, y1, maxZ}, 0, 0, -1);
				}
				if (west) {
					skyQuad(f, p, out, sky, sunrise, side, new float[] {minX, y0, z0, minX, y0, z1, minX, y1, z1, minX, y1, z0}, 1, 0, 0);
				}
				if (east) {
					skyQuad(f, p, out, sky, sunrise, side, new float[] {maxX, y0, z0, maxX, y0, z1, maxX, y1, z1, maxX, y1, z0}, -1, 0, 0);
				}
				if (up) {
					float tz0 = Mth.lerp(b0, minZ, maxZ), tz1 = Mth.lerp(b1, minZ, maxZ);
					skyQuad(f, p, out, sky, sunrise, side, new float[] {x0, top, tz0, x1, top, tz0, x1, top, tz1, x0, top, tz1}, 0, -1, 0);
				}
			}
		}
	}

	private static void skyQuad(MiniatureFrame f, PoseStack.Pose p, VertexConsumer out, Vector3fc sky, Vector4fc sunrise, float side, float[] v, float nx, float ny, float nz) {
		int[] colours = new int[4];
		for (int k = 0; k < 4; k++) {
			float x = v[k * 3], y = v[k * 3 + 1], z = v[k * 3 + 2];
			float h = glowShape ? Mth.clamp((y - glowBottom) / (glowTop - glowBottom), 0, 1) : (y - f.skyBottom()) / (f.skyTop() - f.skyBottom());
			float dx = x - (glowShape ? glowX : f.skyCentreX()), dz = z - (glowShape ? glowZ : f.skyCentreZ());
			float toward = Math.max(0, dx * side / (float) Math.sqrt(dx * dx + dz * dz + 1e-6F));
			float glow = Mth.clamp(sunrise.w() * toward * (1 - h) * (1 - h) * 1.4F, 0, 1);
			colours[k] = ARGB.colorFromFloat(1, Mth.lerp(glow, sky.x(), sunrise.x()), Mth.lerp(glow, sky.y(), sunrise.y()), Mth.lerp(glow, sky.z(), sunrise.z()));
		}
		quad(p, out, v, colours, nx, ny, nz);
	}

	/** The sun or moon: a square on the backdrop where the body's direction from the floor's middle meets it. */
	private static void body(MiniatureFrame f, PoseStack.Pose p, VertexConsumer out, Vector3fc sky, float angle, float half, int colour, float strength) {
		Vector3f dir = new Vector3f(-Mth.sin(angle), Mth.cos(angle), 0);
		if (dir.y < 0.02F || strength <= 0) {
			return;   // below the base: hidden, as below the horizon
		}
		half *= f.scale();
		float cx = f.skyCentreX(), cz = f.skyCentreZ();
		float reach = Math.min((f.skyMaxX() - cx - half) / Math.max(1e-4F, Math.abs(dir.x)), (f.skyTop() - f.skyBottom() - half) / dir.y) * 0.985F;
		bodyAt(p, out, sky, new Vector3f(cx, f.skyBottom(), cz).add(new Vector3f(dir).mul(reach)), dir, half, colour, strength);
	}

	/**
	 * The sun or moon of a room of several sections, drawn only by the block of {@code section} when it is the one the
	 * body's direction leaves the room through. Seen from the middle of the floor of the box round the room's sections (in
	 * the globe's block units, section {@code (x, y, z)} spanning {@code x..x+1}), the ray is walked through the sections; the
	 * body sits on the sky of the last section it leaves into no section, a little in from its wall or top.
	 */
	/** For measuring: the section the sun of a room of several sections was last drawn in ({@link RoomShape#pack}). */
	public static volatile int lastSunSection = Integer.MIN_VALUE;

	private static void bodyOnShape(MiniatureFrame f, PoseStack.Pose p, VertexConsumer out, Vector3fc sky, float angle, float half, int colour, float strength,
			RoomShape shape, int section) {
		Vector3f dir = new Vector3f(-Mth.sin(angle), Mth.cos(angle), 0);
		if (dir.y < 0.02F || strength <= 0) {
			return;
		}
		MiniatureFrame g = MiniatureFrame.GLOBE;
		half *= f.scale();
		float ox = (shape.minX + g.skyMinX() + shape.maxX + g.skyMaxX()) / 2, oy = shape.minY + g.skyBottom();
		float oz = (shape.minZ + g.skyMinZ() + shape.maxZ + g.skyMaxZ()) / 2;
		int cz = Mth.floor(oz - 1e-4F);
		// walk the cells the ray crosses (it never moves along z), keeping the last step from a section into none
		int cx = Mth.floor(ox), cy = Mth.floor(oy);
		int stepX = dir.x > 0 ? 1 : -1;
		float tx = Math.abs(dir.x) < 1e-6F ? Float.MAX_VALUE : ((dir.x > 0 ? cx + 1 : cx) - ox) / dir.x;
		float ty = (cy + 1 - oy) / dir.y;
		float dtx = Math.abs(dir.x) < 1e-6F ? Float.MAX_VALUE : 1 / Math.abs(dir.x), dty = 1 / dir.y;
		int hitX = Integer.MIN_VALUE, hitY = 0, hitAxis = -1;
		for (int i = 0; i < 128; i++) {
			boolean here = shape.has(cx, cy, cz);
			int axis = tx < ty ? 0 : 1;
			int nx = axis == 0 ? cx + stepX : cx, ny = axis == 1 ? cy + 1 : cy;
			if (here && !shape.has(nx, ny, cz)) {
				hitX = cx;
				hitY = cy;
				hitAxis = axis;
			}
			if (nx < shape.minX - 1 || nx > shape.maxX + 1 || ny > shape.maxY + 1) {
				break;
			}
			if (axis == 0) {
				tx += dtx;
			} else {
				ty += dty;
			}
			cx = nx;
			cy = ny;
		}
		if (hitAxis < 0 || RoomShape.pack(hitX, hitY, cz) != section) {
			return;
		}
		// the sky's face there: the wall the ray leaves by, or the top, pulled in by the body's size so it sits on it
		float t = hitAxis == 0 ? ((dir.x > 0 ? hitX + g.skyMaxX() - half : hitX + g.skyMinX() + half) - ox) / dir.x
				: (hitY + g.skyTop() - half - oy) / dir.y;
		t *= 0.995F;
		Vector3f c = new Vector3f(ox, oy, oz).add(new Vector3f(dir).mul(t)).sub(RoomShape.x(section), RoomShape.y(section), RoomShape.z(section));
		if (colour == 0xFFFFF4B8) {
			lastSunSection = section;
		}
		bodyAt(p, out, sky, c, dir, half, colour, strength);
	}

	private static void bodyAt(PoseStack.Pose p, VertexConsumer out, Vector3fc sky, Vector3f c, Vector3f dir, float half, int colour, float strength) {
		Vector3f u = new Vector3f(0, 0, half);
		Vector3f w = new Vector3f(dir).cross(0, 0, 1).normalize(half);
		int col = ARGB.colorFromFloat(1, Mth.lerp(strength, sky.x(), ARGB.redFloat(colour)), Mth.lerp(strength, sky.y(), ARGB.greenFloat(colour)),
				Mth.lerp(strength, sky.z(), ARGB.blueFloat(colour)));
		float[] v = {c.x - u.x - w.x, c.y - u.y - w.y, c.z - u.z - w.z, c.x + u.x - w.x, c.y + u.y - w.y, c.z + u.z - w.z,
				c.x + u.x + w.x, c.y + u.y + w.y, c.z + u.z + w.z, c.x - u.x + w.x, c.y - u.y + w.y, c.z - u.z + w.z};
		quad(p, out, v, new int[] {col, col, col, col}, -dir.x, -dir.y, -dir.z);
	}

	/** Small squares on the top and the upper walls, fixed (not turning with the star angle: too small to see). */
	private static void stars(MiniatureFrame f, PoseStack.Pose p, VertexConsumer out, Vector3fc sky, float brightness) {
		float minX = f.skyMinX(), maxX = f.skyMaxX(), minZ = f.skyMinZ(), maxZ = f.skyMaxZ(), bottom = f.skyBottom(), top = f.skyTop();
		float s = 0.12F / 16 * f.scale();
		float k = Mth.clamp(brightness * 2, 0, 1);
		int col = ARGB.colorFromFloat(1, Mth.lerp(k, sky.x(), 1), Mth.lerp(k, sky.y(), 1), Mth.lerp(k, sky.z(), 1));
		int[] cols = {col, col, col, col};
		float in = 0.002F;
		for (int i = 0; i < STARS; i++) {
			float a = hash(i, 1), b = hash(i, 2);
			float x = Mth.lerp(a, minX + s, maxX - s), z = Mth.lerp(b, minZ + s, maxZ - s);
			int wall = i % 3 == 0 ? 16 : i % 3 == 1 ? (b < 0.5F ? 1 : 2) : (a < 0.5F ? 4 : 8);
			if ((skip & wall) != 0) {
				continue;
			}
			switch (i % 3) {
				case 0 -> quad(p, out, new float[] {x - s, top - in, z - s, x + s, top - in, z - s, x + s, top - in, z + s, x - s, top - in, z + s}, cols, 0, -1, 0);
				case 1 -> {
					float y = Mth.lerp(hash(i, 3), (bottom + top) / 2, top - s);
					float wz = b < 0.5F ? minZ + in : maxZ - in;
					quad(p, out, new float[] {x - s, y - s, wz, x + s, y - s, wz, x + s, y + s, wz, x - s, y + s, wz}, cols, 0, 0, b < 0.5F ? 1 : -1);
				}
				default -> {
					float y = Mth.lerp(hash(i, 3), (bottom + top) / 2, top - s);
					float wx = a < 0.5F ? minX + in : maxX - in;
					quad(p, out, new float[] {wx, y - s, z - s, wx, y - s, z + s, wx, y + s, z + s, wx, y + s, z - s}, cols, a < 0.5F ? 1 : -1, 0, 0);
				}
			}
		}
	}

	/** A strike in a room: when (client game time) and where (room-local). */
	private record Struck(float time, int x, int y, int z) {
	}

	private static final Map<Integer, Struck> STRUCK = new java.util.concurrent.ConcurrentHashMap<>();
	private static final float FLASH_TICKS = 10, BOLT_TICKS = 6;

	/** Lightning struck in a room ({@code Payloads.Strike}, Dec 16): its miniatures flash and show the bolt. */
	public static void strike(com.goldskinmc.pocketglobes.common.sync.Payloads.Strike s) {
		var level = Minecraft.getInstance().level;
		STRUCK.put(s.room(), new Struck(level == null ? 0 : level.getGameTime(), s.x(), s.y(), s.z()));
		strikesSeen++;
	}

	/** Strikes the client was told of, for tests. */
	public static volatile int strikesSeen;

	/** For tests: the room-local height drops stop at in a column (the block above the highest that stops rain). */
	public static int rainStop(int room, int x, int z) {
		Tops t = tops(room);
		int hit = t == null ? Integer.MIN_VALUE : t.at(x, z);
		return Math.max(hit + 1, 0);
	}

	/** For tests: whether a room's miniature is flashing now. */
	public static boolean flashing(int room) {
		return STRUCK.containsKey(room);
	}

	/**
	 * The bolt: a jagged white line from the top of the sky down to where it struck, in the section whose columns hold the
	 * strike (the part of it in a section above is drawn by that section).
	 */
	private static void bolt(MiniatureFrame f, PoseStack.Pose p, VertexConsumer out, Struck s, int section) {
		float block = f.roomWidth() / RoomShape.INTERIOR;
		int sx = RoomShape.SECTION * RoomShape.x(section), sy = RoomShape.SECTION * RoomShape.y(section), sz = RoomShape.SECTION * RoomShape.z(section);
		float bx = s.x - sx + 0.5F, bz = s.z - sz + 0.5F, by = s.y - sy;
		if (bx < 0 || bz < 0 || bx > RoomShape.INTERIOR || bz > RoomShape.INTERIOR || by >= RoomShape.INTERIOR) {
			return;
		}
		float bottom = f.roomY() + Math.max(by, 0) * block, top = f.skyTop() - 0.2F / 16 * f.scale();
		if (top - bottom < block) {
			return;
		}
		int n = 6;
		float w = 0.35F * block;
		int[] cols = {0xFFF2F5FF, 0xFFF2F5FF, 0xFFF2F5FF, 0xFFF2F5FF};
		int seed = (int) s.time * 31 + s.x * 7 + s.z;
		float px = f.roomX() + bx * block, pz = f.roomZ() + bz * block, py = bottom;
		for (int i = 1; i <= n; i++) {
			float t = i / (float) n;
			float y = Mth.lerp(t, bottom, top);
			float jx = i == n ? 0 : (hash(seed + i, 11) - 0.5F) * 1.2F * block;
			float jz = i == n ? 0 : (hash(seed + i, 12) - 0.5F) * 1.2F * block;
			float x = f.roomX() + bx * block + jx * (i < n ? 1 : 0), z = f.roomZ() + bz * block + jz;
			float[] a = {px - w, py, pz, px + w, py, pz, x + w, y, z, x - w, y, z};
			float[] b = {px, py, pz - w, px, py, pz + w, x, y, z + w, x, y, z - w};
			quad(p, out, a, cols, 0, 0, 1);
			quad(p, out, a, cols, 0, 0, -1);
			quad(p, out, b, cols, 1, 0, 0);
			quad(p, out, b, cols, -1, 0, 0);
			px = x;
			py = y;
			pz = z;
		}
	}

	/** Each room's highest blocking block per column (room-local y), by snapshot version, for where drops stop. */
	private record Tops(int version, int minX, int minZ, int width, int depth, int[] top) {
		int at(int x, int z) {
			int i = x - minX, k = z - minZ;
			return i < 0 || k < 0 || i >= width || k >= depth ? Integer.MIN_VALUE : top[k * width + i];
		}
	}

	private static final Map<Integer, Tops> TOPS = new HashMap<>();

	/** The highest block that stops rain in each room-local column (not the room's own shell), worked out once per snapshot. */
	private static @Nullable Tops tops(int room) {
		var sn = ClientRooms.snapshot(room);
		if (sn == null) {
			return null;
		}
		Tops t = TOPS.get(room);
		if (t != null && t.version == sn.version()) {
			return t;
		}
		int[] top = new int[sn.sx() * sn.sz()];
		java.util.Arrays.fill(top, Integer.MIN_VALUE);
		for (int z = 0; z < sn.sz(); z++) {
			for (int x = 0; x < sn.sx(); x++) {
				for (int y = sn.sy() - 1; y >= 0; y--) {
					var state = sn.state(x, y, z);
					if (state.isAir() || state.getBlock() instanceof com.goldskinmc.pocketglobes.common.room.RoomShellBlock) {
						continue;
					}
					if (net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING.isOpaque().test(state)) {   // as the rain inside stops
						top[z * sn.sx() + x] = sn.boxY() + y;
						break;
					}
				}
			}
		}
		t = new Tops(sn.version(), sn.boxX(), sn.boxZ(), sn.sx(), sn.sz(), top);
		TOPS.put(room, t);
		return t;
	}

	/**
	 * Flakes (or drops) falling through the room, each a small cross seen from both sides: each in a column of the room, from
	 * the sky down to the highest block there that stops rain (Dec 16: they fell through roofs), none where a block covers
	 * the column at the section's top.
	 */
	private static void precipitation(MiniatureFrame f, PoseStack.Pose p, VertexConsumer out, Biome.Precipitation kind, float level, float time,
			int room, int section) {
		Tops tops = tops(room);
		float block = f.roomWidth() / RoomShape.INTERIOR;
		int ox = RoomShape.SECTION * RoomShape.x(section), oy = RoomShape.SECTION * RoomShape.y(section), oz = RoomShape.SECTION * RoomShape.z(section);
		boolean snow = kind == Biome.Precipitation.SNOW;
		int count = (int) (FLAKES * level);
		float top = f.skyTop();
		float height = top - f.roomY();
		float k = f.scale();
		float w = (snow ? 0.11F / 16 : 0.04F / 16) * k;
		float h = (snow ? 0.11F / 16 : 0.45F / 16) * k;
		int col = snow ? 0xFFFFFFFF : 0xFF8AA4D8;
		int[] cols = {col, col, col, col};
		for (int i = 0; i < count; i++) {
			int cx = (int) (hash(i, 6) * RoomShape.INTERIOR), cz = (int) (hash(i, 7) * RoomShape.INTERIOR);
			int hit = tops == null ? Integer.MIN_VALUE : tops.at(ox + cx, oz + cz);
			if (hit + 1 >= oy + RoomShape.INTERIOR) {
				continue;   // covered at this section's top
			}
			float floor = f.roomY() + Math.max(hit + 1 - oy, 0) * block;
			float span = top - h - floor;
			if (span <= 0) {
				continue;
			}
			float speed = (snow ? 0.0025F : 0.022F) * k * (0.75F + 0.5F * hash(i, 4));
			float fall = (time * speed + hash(i, 5) * height) % span;
			float y = top - h - fall;
			float sway = snow ? Mth.sin(time * 0.05F + i) * 0.25F / 16 * k : 0;
			float x = f.roomX() + (cx + 0.15F + 0.7F * hash(i, 8)) * block + sway;
			float z = f.roomZ() + (cz + 0.15F + 0.7F * hash(i, 9)) * block + sway * 0.6F;
			float[] a = {x - w, y, z, x + w, y, z, x + w, y + h, z, x - w, y + h, z};
			float[] b = {x, y, z - w, x, y, z + w, x, y + h, z + w, x, y + h, z - w};
			quad(p, out, a, cols, 0, 0, 1);
			quad(p, out, a, cols, 0, 0, -1);
			quad(p, out, b, cols, 1, 0, 0);
			quad(p, out, b, cols, -1, 0, 0);
		}
	}

	/** A quad turned to face along the given normal (its winding is fixed to match), lit full and flat. */
	/** The see-through of the sky being written now (render thread). */
	private static float alpha = 1;

	/** The inside of a frame in near black: a portal globe whose partner is put away (in a pack or a chest, Dec 11). */
	public static void submitDark(MiniatureFrame f, PoseStack pose, SubmitNodeCollector collector) {
		float minX = f.skyMinX(), maxX = f.skyMaxX(), minZ = f.skyMinZ(), maxZ = f.skyMaxZ(), b = f.skyBottom(), t = f.skyTop();
		int c = 0xFF0C0B12;
		int[] cs = {c, c, c, c};
		collector.submitCustomGeometry(pose, RenderTypes.entitySolid(WHITE), (p, out) -> {
			alpha = 1;
			quad(p, out, new float[] {minX, b, minZ, maxX, b, minZ, maxX, t, minZ, minX, t, minZ}, cs, 0, 0, 1);
			quad(p, out, new float[] {minX, b, maxZ, maxX, b, maxZ, maxX, t, maxZ, minX, t, maxZ}, cs, 0, 0, -1);
			quad(p, out, new float[] {minX, b, minZ, minX, b, maxZ, minX, t, maxZ, minX, t, minZ}, cs, 1, 0, 0);
			quad(p, out, new float[] {maxX, b, minZ, maxX, b, maxZ, maxX, t, maxZ, maxX, t, minZ}, cs, -1, 0, 0);
			quad(p, out, new float[] {minX, t, minZ, maxX, t, minZ, maxX, t, maxZ, minX, t, maxZ}, cs, 0, -1, 0);
			// the floor a hair over the base's top, which it fought on the very same plane (owner, Dec 11)
			float floor = b + 0.002F;
			quad(p, out, new float[] {minX, floor, minZ, maxX, floor, minZ, maxX, floor, maxZ, minX, floor, maxZ}, cs, 0, 1, 0);
		});
	}

	private static void quad(PoseStack.Pose p, VertexConsumer out, float[] v, int[] colours, float nx, float ny, float nz) {
		float ax = v[3] - v[0], ay = v[4] - v[1], az = v[5] - v[2];
		float bx = v[6] - v[0], by = v[7] - v[1], bz = v[8] - v[2];
		float cx = ay * bz - az * by, cy = az * bx - ax * bz, cz = ax * by - ay * bx;
		boolean flip = cx * nx + cy * ny + cz * nz < 0;
		for (int k = 0; k < 4; k++) {
			int i = flip ? 3 - k : k;
			int colour = alpha < 1 ? ARGB.multiplyAlpha(colours[i], alpha) : colours[i];
			out.addVertex(p, v[i * 3], v[i * 3 + 1], v[i * 3 + 2]).setColor(colour).setUv(0.5F, 0.5F).setOverlay(OverlayTexture.NO_OVERLAY)
					.setLight(LightCoordsUtil.FULL_BRIGHT).setNormal(p, 0, 1, 0);   // flat: the entity shader's light from above is full
		}
	}

	private static float hash(int i, int salt) {
		int h = i * 0x9E3779B1 + salt * 0x85EBCA6B;
		h ^= h >>> 15;
		h *= 0x2C1B3C6D;
		h ^= h >>> 12;
		return (h & 0xFFFFFF) / (float) 0x1000000;
	}

	// The room's light

	/**
	 * The room's light table (16 block x 16 sky levels, RGB), worked out once a tick; null when the room's sky is unknown. For
	 * the view out of a room with a fixed sky ({@link OutsideView}'s stand-in id), the light of the world round its globe.
	 */
	private static float @Nullable [] table(int room) {
		int outsideOf = OutsideView.roomOfStandIn(room);
		if (outsideOf > 0) {
			return worldTable(outsideOf);
		}
		RoomEnv env = ClientRoomEnvs.get(room);
		EnvironmentAttributeSystem system = env == null ? null : env.system();
		if (env == null || system == null) {
			return null;
		}
		float gamma = Minecraft.getInstance().options.gamma().get().floatValue();
		Light light = LIGHTS.get(room);
		if (light == null || light.ticks != env.ticks || light.gamma != gamma) {
			light = new Light(env.ticks, gamma, lightmap(system, env.centre(), gamma));
			LIGHTS.put(room, light);
		}
		return light.rgb;
	}

	private static final Map<RoomEnv.FixedSky, Light> WORLD_LIGHTS = new HashMap<>();
	private static final RoomClock WORLD_NOON = new RoomClock(6000, 0, true);

	/**
	 * The light of the world round a fixed-sky room's globe (owner, Dec 6: the Nether seen through the walls in its own
	 * light, so lava and netherrack show): that world's dimension and biome attributes, its timelines at noon. The room's
	 * daylight would leave a world with no sky light black. Null for a room without a fixed sky: its outside is lit by the
	 * room's light, which is that world's.
	 */
	private static float @Nullable [] worldTable(int room) {
		RoomEnv env = ClientRoomEnvs.get(room);
		RoomEnv.FixedSky fixed = env == null || env.ownSky ? null : env.fixed;
		var level = Minecraft.getInstance().level;
		if (fixed == null || level == null) {
			return null;
		}
		float gamma = Minecraft.getInstance().options.gamma().get().floatValue();
		Light light = WORLD_LIGHTS.get(fixed);
		if (light == null || light.gamma != gamma) {
			var registries = level.registryAccess();
			var type = registries.lookupOrThrow(Registries.DIMENSION_TYPE).get(fixed.dimension());
			if (type.isEmpty()) {
				return null;
			}
			EnvironmentAttributeSystem.Builder builder = EnvironmentAttributeSystem.builder();
			builder.addConstantLayer(type.get().value().attributes());
			registries.lookupOrThrow(Registries.BIOME).get(fixed.biome()).ifPresent(b -> builder.addConstantLayer(b.value().getAttributes()));
			for (Holder<Timeline> timeline : type.get().value().timelines()) {
				builder.addTimelineLayer(timeline, definition -> WORLD_NOON);
			}
			light = new Light(0, gamma, lightmap(builder.build(), Vec3.ZERO, gamma));
			WORLD_LIGHTS.put(fixed, light);
		}
		return light.rgb;
	}

	/** {@code lightmap.fsh} on the CPU with these attributes (no night vision, darkness or boss fog: those are the viewer's). */
	private static float[] lightmap(EnvironmentAttributeSystem system, Vec3 at, float gamma) {
		return lightmap(system.getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR, at, null), system.getValue(EnvironmentAttributes.SKY_LIGHT_COLOR, at, null),
				system.getValue(EnvironmentAttributes.BLOCK_LIGHT_TINT, at, null), system.getValue(EnvironmentAttributes.AMBIENT_LIGHT_COLOR, at, null), gamma);
	}

	private static float[] lightmap(float skyFactor, Vector3fc skyColour, Vector3fc tint, Vector3fc ambient, float gamma) {
		float blockFactor = 1.4F;   // the lightmap's block factor without its flicker
		float[] rgb = new float[16 * 16 * 3];
		for (int b = 0; b < 16; b++) {
			for (int s = 0; s < 16; s++) {
				float bl = b / 15.0F, sl = s / 15.0F;
				float blockBright = curve(bl) * blockFactor, skyBright = curve(sl) * skyFactor;
				float mix = 0.9F * (2 * bl - 1) * (2 * bl - 1);
				float r = ambient.x() + skyColour.x() * skyBright + Mth.lerp(mix, tint.x(), 1) * blockBright;
				float g = ambient.y() + skyColour.y() * skyBright + Mth.lerp(mix, tint.y(), 1) * blockBright;
				float bb = ambient.z() + skyColour.z() * skyBright + Mth.lerp(mix, tint.z(), 1) * blockBright;
				r = Mth.clamp(r, 0, 1);
				g = Mth.clamp(g, 0, 1);
				bb = Mth.clamp(bb, 0, 1);
				float max = Math.max(r, Math.max(g, bb));
				float scaled = max <= 0 ? 0 : (1 - (float) Math.pow(1 - max, 4)) / max;
				int i = (b * 16 + s) * 3;
				rgb[i] = Mth.lerp(gamma, r, r * scaled);
				rgb[i + 1] = Mth.lerp(gamma, g, g * scaled);
				rgb[i + 2] = Mth.lerp(gamma, bb, bb * scaled);
			}
		}
		return rgb;
	}

	private static float curve(float level) {
		return level / (4.0F - 3.0F * level);
	}

	/** The mesh's geometry, its light replaced by the room's (see the class comment); unchanged while the room's sky is unknown. */
	public static SubmitNodeCollector.CustomGeometryRenderer relit(int room, SubmitNodeCollector.CustomGeometryRenderer geometry) {
		float[] table = table(room);
		return table == null ? geometry : (pose, out) -> geometry.render(pose, new Relit(out, table));
	}

	/** The room's light table for meshes uploaded with it baked in ({@link GpuRoomMeshes}); null while the room's sky is unknown. */
	public static float @Nullable [] lightTable(int room) {
		return table(room);
	}

	/** A vertex colour lit by the room's light table at the vertex's (smooth) light coordinates, to be drawn at full light. */
	public static int relitColour(float[] table, int color, int light) {
		// smooth light: block and sky levels times 16 in the low and high halves
		float bl = Mth.clamp((light & 0xFFFF) / 16.0F, 0, 15), sl = Mth.clamp((light >>> 16 & 0xFFFF) / 16.0F, 0, 15);
		int b0 = (int) bl, s0 = (int) sl, b1 = Math.min(b0 + 1, 15), s1 = Math.min(s0 + 1, 15);
		float fb = bl - b0, fs = sl - s0;
		float r = 0, g = 0, b = 0;
		for (int k = 0; k < 4; k++) {
			int bi = (k & 1) == 0 ? b0 : b1, si = (k & 2) == 0 ? s0 : s1;
			float wgt = ((k & 1) == 0 ? 1 - fb : fb) * ((k & 2) == 0 ? 1 - fs : fs);
			int i = (bi * 16 + si) * 3;
			r += table[i] * wgt;
			g += table[i + 1] * wgt;
			b += table[i + 2] * wgt;
		}
		return ARGB.color(ARGB.alpha(color), (int) (ARGB.red(color) * r), (int) (ARGB.green(color) * g), (int) (ARGB.blue(color) * b));
	}

	/**
	 * A light for an entity in the miniature: entities cannot take the room's light in their colour, so they get the block light
	 * level whose (time-free) brightness is nearest the room's light at their place.
	 */
	public static int entityLight(int room, int block, int sky) {
		float[] t = table(room);
		if (t == null) {
			return LightCoordsUtil.pack(block, sky);
		}
		float[] v = byBrightness ? null : viewerTable();
		int want = (Mth.clamp(block, 0, 15) * 16 + Mth.clamp(sky, 0, 15)) * 3;
		if (v == null) {
			// no light of the viewer's to match against: the nearest block light by brightness, as before
			float luma = luma(t, block, sky);
			int best = 0;
			float bestGap = Float.MAX_VALUE;
			for (int b = 0; b < 16; b++) {
				float gap = Math.abs(luma(t, b, 0) - luma);
				if (gap < bestGap) {
					bestGap = gap;
					best = b;
				}
			}
			return LightCoordsUtil.pack(best, 0);
		}
		// the block and sky levels whose colour in the viewer's light is nearest the room's colour here. By brightness among
		// block light alone, every creature got block light's warm tint and the miniature's animals looked yellowish from
		// outside (owner, Dec 10); sky light is the neutral one by day
		int best = 0;
		float bestGap = Float.MAX_VALUE;
		for (int i = 0; i < 256; i++) {
			float dr = v[i * 3] - t[want], dg = v[i * 3 + 1] - t[want + 1], db = v[i * 3 + 2] - t[want + 2];
			float gap = dr * dr + dg * dg + db * db;
			if (gap < bestGap) {
				bestGap = gap;
				best = i;
			}
		}
		return LightCoordsUtil.pack(best / 16, best % 16);
	}

	/** For tests: creatures matched by brightness among block light, as before Dec 10. */
	public static boolean byBrightness;

	private static float @Nullable [] viewer;
	private static long viewerTick = Long.MIN_VALUE;
	private static float viewerGamma = -1;

	/** The light the viewer's world is drawn with now (its lightmap, worked out as {@link #lightmap} does), once a tick. */
	private static float @Nullable [] viewerTable() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) {
			return null;
		}
		long tick = mc.level.getGameTime();
		float gamma = mc.options.gamma().get().floatValue();
		if (viewer == null || tick != viewerTick || gamma != viewerGamma) {
			try {
				var probe = mc.gameRenderer.mainCamera().attributeProbe();
				viewer = lightmap(probe.getValue(EnvironmentAttributes.SKY_LIGHT_FACTOR, 1.0F), probe.getValue(EnvironmentAttributes.SKY_LIGHT_COLOR, 1.0F),
						probe.getValue(EnvironmentAttributes.BLOCK_LIGHT_TINT, 1.0F), probe.getValue(EnvironmentAttributes.AMBIENT_LIGHT_COLOR, 1.0F), gamma);
			} catch (RuntimeException e) {
				viewer = null;
			}
			viewerTick = tick;
			viewerGamma = gamma;
		}
		return viewer;
	}

	/**
	 * The colour the viewer's world gives a white block at this packed light: a joined room's frame and glass, drawn at full
	 * light from the room's mesh, take it as the draw's colour, so they are lit as a lone globe's are.
	 */
	public static org.joml.Vector4f worldLightColour(int light) {
		float[] t = viewerTable();
		if (t == null || light == net.minecraft.util.LightCoordsUtil.FULL_BRIGHT) {
			return new org.joml.Vector4f(1, 1, 1, 1);
		}
		int c = relitColour(t, 0xFFFFFFFF, light);
		return new org.joml.Vector4f(ARGB.redFloat(c), ARGB.greenFloat(c), ARGB.blueFloat(c), 1);
	}

	private static float luma(float[] t, int block, int sky) {
		int i = (block * 16 + sky) * 3;
		return 0.299F * t[i] + 0.587F * t[i + 1] + 0.114F * t[i + 2];
	}

	/** Passes vertices on with the room's light in their colour and full light coordinates (the mesh writes whole vertices). */
	private static final class Relit implements VertexConsumer {
		private final VertexConsumer out;
		private final float[] table;

		Relit(VertexConsumer out, float[] table) {
			this.out = out;
			this.table = table;
		}

		@Override
		public void addVertex(float x, float y, float z, int color, float u, float v, int overlay, int light, float nx, float ny, float nz) {
			out.addVertex(x, y, z, relitColour(table, color, light), u, v, overlay, LightCoordsUtil.FULL_BRIGHT, nx, ny, nz);
		}

		@Override
		public VertexConsumer addVertex(float x, float y, float z) {
			out.addVertex(x, y, z);
			return this;
		}

		@Override
		public VertexConsumer setColor(int r, int g, int b, int a) {
			out.setColor(r, g, b, a);
			return this;
		}

		@Override
		public VertexConsumer setColor(int color) {
			out.setColor(color);
			return this;
		}

		@Override
		public VertexConsumer setUv(float u, float v) {
			out.setUv(u, v);
			return this;
		}

		@Override
		public VertexConsumer setUv1(int u, int v) {
			out.setUv1(u, v);
			return this;
		}

		@Override
		public VertexConsumer setUv2(int u, int v) {
			out.setUv2(u, v);
			return this;
		}

		@Override
		public VertexConsumer setUv3(float u, float v) {
			out.setUv3(u, v);
			return this;
		}

		@Override
		public VertexConsumer setNormal(float x, float y, float z) {
			out.setNormal(x, y, z);
			return this;
		}

		@Override
		public VertexConsumer setLineWidth(float width) {
			out.setLineWidth(width);
			return this;
		}
	}

	private MiniatureSky() {
	}
}
