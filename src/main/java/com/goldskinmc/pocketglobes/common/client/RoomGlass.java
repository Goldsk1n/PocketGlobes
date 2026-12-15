package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.env.RoomEnv;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.room.RoomShape;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.phys.Vec3;

/**
 * The globe's glass seen from inside its room: the walls and roof drawn with the globe's own glass texture, scaled up as
 * the room is (one texel of the globe's glass is a tenth of the room's side), so a figure in the room sees the glass it is
 * in. Three looks were tried (Dec 7, docs/pocket-globes-glass-looks.png): {@link Look#CLEAR} the glints only, {@link Look#TINT}
 * the globe's glass as it is, {@link Look#FRAME} the glints and the globe's wooden posts and rails at the room's edges; the
 * owner picked the frame.
 */
public final class RoomGlass {
	public enum Look { NONE, CLEAR, TINT, FRAME }

	/** The look drawn: the owner's pick of the three (Dec 7) is the frame; tests switch between them. */
	public static volatile Look look = Look.FRAME;
	/** The glass's highlights keep at least this much block light: lit as a face, they went dark grey at dusk. */
	public static final int GLINT_LIGHT = 10;

	private static final Identifier SHEET = PocketGlobes.id("textures/block/globe.png");
	/** Where the globe's sheet keeps its glass and wood, in texels of the 64-texel sheet: u0, v0, u1, v1. */
	private static final float[] WALL = {38, 0, 28, 10};   // a side's outer face (its glints), seen from inside: mirrored
	private static final float[] ROOF = {58, 0, 48, 10};   // the top's upper face, seen from below
	private static final float[] POST = {10, 14, 11, 24};
	private static final float[] RAIL = {25, 14, 37, 15};
	/** A white texel of the sheet (a glint's), for the flashes. */
	private static final float[] WHITE = {51.4F, 3.4F, 51.6F, 3.6F};
	/** The opening a hold to leave makes: its radius when the hold is done, its rim's width and the glow either side of it. */
	private static final float OPENING = 1.05F, RIM = 0.06F, RIM_GLOW = 0.22F;
	/** Half the side of the square of glass the opening is drawn in. */
	private static final float OPENING_BOX = OPENING + RIM + RIM_GLOW + 0.05F;
	/** Segments round the opening. */
	private static final int OPENING_SEGMENTS = 40;
	/** How long a flash lasts, in ticks. */
	private static final int FLASH_TICKS = 16;

	/**
	 * A patch of glass lit up where something touched it: side 0 roof, 1 north, 2 south, 3 west, 4 east; (a, b) the middle of
	 * the patch along the side's two axes in room coordinates, {@code r} its half width.
	 */
	private record Flash(int room, int side, float a, float b, float r, int born) {
	}

	private static final java.util.List<Flash> FLASHES = new java.util.ArrayList<>();
	/** Entities touching the glass last tick, by id and side, so a flash comes when they touch it, not every tick after. */
	private static java.util.Set<Long> touching = new java.util.HashSet<>();
	private static int ticks;

	/**
	 * Each client tick: things in the camera's room touching its glass (players, mobs, items, arrows: everything the walls hold
	 * in) light a patch of it where they touch it, as the glass shows them the room's edge.
	 */
	public static void tick() {
		ticks++;
		FLASHES.removeIf(f -> ticks - f.born > FLASH_TICKS);
		Minecraft mc = Minecraft.getInstance();
		if (look == Look.NONE || mc.level == null || mc.level.dimension() != PocketGlobes.POCKET || mc.gameRenderer == null) {
			touching = new java.util.HashSet<>();
			return;
		}
		Vec3 cam = mc.gameRenderer.mainCamera().position();
		int room = RoomLayout.roomAt(Mth.floor(cam.x), Mth.floor(cam.z));
		RoomEnv env = room > 0 ? ClientRoomEnvs.get(room) : null;
		if (env == null) {
			touching = new java.util.HashSet<>();
			return;
		}
		int s = env.size;
		double ox = RoomLayout.originX(room), oy = RoomLayout.FLOOR_Y, oz = RoomLayout.originZ(room);
		java.util.Set<Long> now = new java.util.HashSet<>();
		double near = 0.06;
		for (net.minecraft.world.entity.Entity e : mc.level.getEntities((net.minecraft.world.entity.Entity) null,
				new net.minecraft.world.phys.AABB(ox - 1, oy - 1, oz - 1, ox + s + 1, oy + s + 1, oz + s + 1), e -> !e.isSpectator())) {
			var box = e.getBoundingBox().move(-ox, -oy, -oz);
			float cx = (float) ((box.minX + box.maxX) / 2), cy = (float) ((box.minY + box.maxY) / 2), cz = (float) ((box.minZ + box.maxZ) / 2);
			float rx = (float) box.getXsize() / 2 + 0.35F, ry = (float) box.getYsize() / 2 + 0.35F, rz = (float) box.getZsize() / 2 + 0.35F;
			touch(now, e.getId(), 0, box.maxY >= s - near, room, cx, cz, Math.max(rx, rz));
			touch(now, e.getId(), 1, box.minZ <= near, room, cx, cy, Math.max(rx, ry));
			touch(now, e.getId(), 2, box.maxZ >= s - near, room, cx, cy, Math.max(rx, ry));
			touch(now, e.getId(), 3, box.minX <= near, room, cz, cy, Math.max(rz, ry));
			touch(now, e.getId(), 4, box.maxX >= s - near, room, cz, cy, Math.max(rz, ry));
		}
		touching = now;
		while (FLASHES.size() > 64) {
			FLASHES.remove(0);
		}
	}

	private static void touch(java.util.Set<Long> now, int id, int side, boolean touches, int room, float a, float b, float r) {
		if (!touches) {
			return;
		}
		long key = (long) id * 8 + side;
		now.add(key);
		if (!touching.contains(key)) {
			FLASHES.add(new Flash(room, side, a, b, Math.min(r, 3), ticks));
			flashed++;
		}
	}

	/** Flashes since the game started, for tests. */
	public static int flashed;

	/** Flashes now, for tests. */
	public static int flashes() {
		return FLASHES.size();
	}

	/** Draws the glass of the room the camera is in. The pose stack is the world's. */
	/** Dev only, for finding what draws what: {@code -Dpocketglobes.debug.skip=glass} leaves this out. */
	private static final boolean SKIP_GLASS = java.util.Set.of(System.getProperty("pocketglobes.debug.skip", "").split(",")).contains("glass");

	public static void submit(PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		if (SKIP_GLASS) {
			return;
		}
		Look l = look;
		Minecraft mc = Minecraft.getInstance();
		if (l == Look.NONE || mc.level == null || mc.level.dimension() != PocketGlobes.POCKET) {
			return;
		}
		Vec3 cam = camera.pos;
		int room = RoomLayout.roomAt(Mth.floor(cam.x), Mth.floor(cam.z));
		RoomEnv env = room > 0 ? ClientRoomEnvs.get(room) : null;
		if (env == null) {
			return;
		}
		int s = env.size;
		int light = FRAME_LIGHT, glintLight = GLASS_LIGHT;
		int glass = glassColour(l);
		float w = s / 10.0F;   // one texel of the globe's glass, at the room's scale
		float e = 0.004F;      // just outside the blocks at the room's edge
		RoomShape shape = LeaveHold.shapeOf(room);
		if (!shape.single()) {
			submitSections(pose, collector, cam, room, s, shape, glass, glintLight, e);
			return;
		}
		pose.pushPose();
		pose.translate(RoomLayout.originX(room) - cam.x, RoomLayout.FLOOR_Y - cam.y, RoomLayout.originZ(room) - cam.z);
		collector.submitCustomGeometry(pose, RenderTypes.entityTranslucent(SHEET), (p, out) -> {
			float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
			// walls and roof, faces turned inward; where a hold to leave is under way an opening grows in it (LeaveHold)
			LeaveHold.Aim hold = LeaveHold.holdAim();
			float progress = LeaveHold.progress(partial);
			for (int side = 0; side < 5; side++) {
				float[] uv = side == 0 ? ROOF : WALL;
				if (hold != null && hold.room() == room && hold.side() - 1 == side && s > 2 * OPENING_BOX) {
					opening(p, out, side, s, e, uv, hold, progress, glass, glintLight);
				} else {
					rect(p, out, side, s, 0, s, 0, s, e, uv, glass, glintLight);
				}
			}
			for (Flash f : FLASHES) {
				if (f.room() != room) {
					continue;
				}
				float age = (ticks - f.born() + partial) / FLASH_TICKS;
				if (age >= 1) {
					continue;
				}
				// a soft square: a wide faint one and a smaller brighter one in it
				for (int k = 0; k < 2; k++) {
					float r = f.r() * (k == 0 ? 1.4F : 0.8F);
					int c = ARGB.color((int) ((k == 0 ? 50 : 70) * (1 - age)), 235, 248, 255);
					flash(p, out, f, r, s, e * (2 + k), c, glintLight);
				}
			}
		});
		// the room's own posts and rails are blocks since the move to 1/16 (Dec 11): the game draws them
		// the outside's light in the opening when it looks unlike the room (another time, sky or weather): solid, on a plain
		// white texture (drawn see-through, the giant view drawn after it showed through)
		LeaveHold.Aim hold = LeaveHold.holdAim();
		OutsideLook.Colours window = hold != null && hold.room() == room && s > 2 * OPENING_BOX && OutsideLook.differs(room) ? OutsideLook.colours(room) : null;
		windowShown = window != null;
		if (window != null) {
			Vec3 eye = cam.subtract(RoomLayout.originX(room), RoomLayout.FLOOR_Y, RoomLayout.originZ(room));
			float h = OPENING_BOX;
			float ca = Mth.clamp(hold.a(), h, s - h), cb = Mth.clamp(hold.b(), h, s - h);
			float r = 0.02F + OPENING * LeaveHold.progress(mc.getDeltaTracker().getGameTimeDeltaPartialTick(false));
			collector.submitCustomGeometry(pose, RenderTypes.entitySolid(PLAIN_WHITE), (p, out) -> window(p, out, hold.side() - 1, s, e, ca, cb, r, window, eye));
		}
		pose.popPose();
	}

	private static final Identifier PLAIN_WHITE = PocketGlobes.id("textures/misc/white.png");

	/** Each side's step out of a section, and its two axes (as {@link #onSide} has them): roof, north, south, west, east. */
	private static final int[][] OUT = {{0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}};
	private static final int[][] ALONG_A = {{1, 0, 0}, {1, 0, 0}, {1, 0, 0}, {0, 0, 1}, {0, 0, 1}};
	private static final int[][] ALONG_B = {{0, 0, 1}, {0, 1, 0}, {0, 1, 0}, {0, 1, 0}, {0, 1, 0}};

	/**
	 * The glass of a room of several sections (Dec 12), section by section: each side no other section joins, running on over
	 * the open shell to the next section where that one's side is glass too; the opening a hold makes on the section it is in.
	 * Touches do not light the glass here yet.
	 */
	private static void submitSections(PoseStack pose, SubmitNodeCollector collector, Vec3 cam, int room, int s, RoomShape shape, int glass, int light,
			float e) {
		Minecraft mc = Minecraft.getInstance();
		float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		LeaveHold.Aim hold = LeaveHold.holdAim();
		float progress = LeaveHold.progress(partial);
		windowShown = false;
		for (int section : shape.sections()) {
			int sx = RoomShape.x(section), sy = RoomShape.y(section), sz = RoomShape.z(section);
			pose.pushPose();
			pose.translate(RoomLayout.originX(room) + 16 * sx - cam.x, RoomLayout.FLOOR_Y + 16 * sy - cam.y, RoomLayout.originZ(room) + 16 * sz - cam.z);
			collector.submitCustomGeometry(pose, RenderTypes.entityTranslucent(SHEET), (p, out) -> {
				for (int side = 0; side < 5; side++) {
					if (!exposed(shape, sx, sy, sz, side)) {
						continue;
					}
					float[] uv = side == 0 ? ROOF : WALL;
					int[] a = ALONG_A[side], b = ALONG_B[side];
					boolean moreA = exposed(shape, sx + a[0], sy + a[1], sz + a[2], side);
					boolean moreB = exposed(shape, sx + b[0], sy + b[1], sz + b[2], side);
					if (hold != null && hold.room() == room && hold.section() == section && hold.side() - 1 == side && s > 2 * OPENING_BOX) {
						opening(p, out, side, s, e, uv, hold, progress, glass, light);
					} else {
						rect(p, out, side, s, 0, s, 0, s, e, uv, glass, light);
					}
					if (moreA) {
						rect(p, out, side, s, s, s + 2, 0, s, e, uv, glass, light);
					}
					if (moreB) {
						rect(p, out, side, s, 0, s, s, s + 2, e, uv, glass, light);
					}
					if (moreA && moreB && exposed(shape, sx + a[0] + b[0], sy + a[1] + b[1], sz + a[2] + b[2], side)) {
						rect(p, out, side, s, s, s + 2, s, s + 2, e, uv, glass, light);
					}
				}
			});
			OutsideLook.Colours window = hold != null && hold.room() == room && hold.section() == section && s > 2 * OPENING_BOX && OutsideLook.differs(room)
					? OutsideLook.colours(room) : null;
			if (window != null) {
				windowShown = true;
				Vec3 eye = cam.subtract(RoomLayout.originX(room) + 16 * sx, RoomLayout.FLOOR_Y + 16 * sy, RoomLayout.originZ(room) + 16 * sz);
				float h = OPENING_BOX;
				float ca = Mth.clamp(hold.a(), h, s - h), cb = Mth.clamp(hold.b(), h, s - h);
				float r = 0.02F + OPENING * progress;
				collector.submitCustomGeometry(pose, RenderTypes.entitySolid(PLAIN_WHITE), (p, out) -> window(p, out, hold.side() - 1, s, e, ca, cb, r, window, eye));
			}
			pose.popPose();
		}
	}

	/** Whether a section is in the shape and no section joins it on {@code side} (0 roof, 1 north, 2 south, 3 west, 4 east). */
	private static boolean exposed(RoomShape shape, int sx, int sy, int sz, int side) {
		int[] o = OUT[side];
		return shape.has(sx, sy, sz) && !shape.has(sx + o[0], sy + o[1], sz + o[2]);
	}

	/**
	 * A side with an opening growing in it from the crosshair: the glass round a square about the hold drawn whole, the glass
	 * in the square drawn round a circle that widens with the hold, and a bright rim at the circle's edge, soft on both
	 * sides. Near the side's edges the square keeps inside the side, so the opening sits a little off the crosshair there.
	 */
	private static void opening(PoseStack.Pose p, VertexConsumer out, int side, int s, float e, float[] uv, LeaveHold.Aim hold, float progress,
			int glass, int light) {
		float h = OPENING_BOX;
		float ca = Mth.clamp(hold.a(), h, s - h), cb = Mth.clamp(hold.b(), h, s - h);
		rect(p, out, side, s, 0, s, 0, cb - h, e, uv, glass, light);
		rect(p, out, side, s, 0, s, cb + h, s, e, uv, glass, light);
		rect(p, out, side, s, 0, ca - h, cb - h, cb + h, e, uv, glass, light);
		rect(p, out, side, s, ca + h, s, cb - h, cb + h, e, uv, glass, light);
		float r = 0.02F + OPENING * progress;   // evenly over the hold
		int bright = ARGB.color((int) (235 * Math.min(1, progress * 3)), 245, 252, 255);
		int soft = ARGB.color((int) (130 * Math.min(1, progress * 3)), 225, 242, 255);
		int none = ARGB.color(0, 225, 242, 255);
		for (int k = 0; k < OPENING_SEGMENTS; k++) {
			double t0 = Math.PI * 2 * k / OPENING_SEGMENTS, t1 = Math.PI * 2 * (k + 1) / OPENING_SEGMENTS;
			float c0 = (float) Math.cos(t0), s0 = (float) Math.sin(t0), c1 = (float) Math.cos(t1), s1 = (float) Math.sin(t1);
			float q0 = h / Math.max(Math.abs(c0), Math.abs(s0)), q1 = h / Math.max(Math.abs(c1), Math.abs(s1));
			// the glass from the opening's edge out to the square
			ring(p, out, side, s, e, uv, ca, cb, c0, s0, c1, s1, r, r, q0, q1, glass, glass, light);
			// the rim: a soft glow inside it, a bright line, a soft glow outside it (a hair inside the glass, so it shows over it)
			float rin = Math.max(0.01F, r - RIM_GLOW * 0.6F);
			ring(p, out, side, s, -e * 2, WHITE, ca, cb, c0, s0, c1, s1, rin, rin, r, r, none, soft, LightCoordsUtil.FULL_BRIGHT);
			ring(p, out, side, s, -e * 3, WHITE, ca, cb, c0, s0, c1, s1, r, r, r + RIM, r + RIM, bright, bright, LightCoordsUtil.FULL_BRIGHT);
			ring(p, out, side, s, -e * 2, WHITE, ca, cb, c0, s0, c1, s1, r + RIM, r + RIM, r + RIM + RIM_GLOW, r + RIM + RIM_GLOW, soft, none,
					LightCoordsUtil.FULL_BRIGHT);
		}
	}

	/**
	 * Where the opening a hold makes is centred, in the room's blocks on the glass (its middle kept a little in from the
	 * side's edges, as {@link #opening} draws it), or null when the side is too small to hold one.
	 */
	public static @org.jspecify.annotations.Nullable Vec3 openingCentre(LeaveHold.Aim aim, int s) {
		float h = OPENING_BOX;
		if (s <= 2 * h) {
			return null;
		}
		float[] at = onSide(aim.side() - 1, s, 0, Mth.clamp(aim.a(), h, s - h), Mth.clamp(aim.b(), h, s - h));
		return new Vec3(at[0], at[1], at[2]);
	}

	/** The way out through a side (1 north ... 5 is the roof's 0 + 1, as {@link LeaveHold.Aim#side} counts). */
	public static Vec3 outward(int aimSide) {
		return switch (aimSide - 1) {
			case 0 -> new Vec3(0, 1, 0);
			case 1 -> new Vec3(0, 0, -1);
			case 2 -> new Vec3(0, 0, 1);
			case 3 -> new Vec3(-1, 0, 0);
			default -> new Vec3(1, 0, 0);
		};
	}

	/** Whether the last frame's opening showed the outside's light, for tests. */
	public static volatile boolean windowShown;
	/**
	 * Rings the window's disc is drawn in, ever finer toward its middle (radius by the cube of the ring's place): the glide
	 * ends a few hundredths of a block from the middle, where even rings left the whole screen in one ring and its colours
	 * smeared into a blob.
	 */
	private static final int WINDOW_RINGS = 18;

	/**
	 * The outside in the opening: a disc filling it, each corner coloured as the outside looks along the line from the eye
	 * through it ({@link OutsideLook}: what the globe has round it that way, at the outside's light), full bright,
	 * a hair outside the glass so the rim shows over it.
	 */
	private static void window(PoseStack.Pose p, VertexConsumer out, int side, int s, float e, float ca, float cb, float r,
			OutsideLook.Colours look, Vec3 eye) {
		for (int ring = 0; ring < WINDOW_RINGS; ring++) {
			float fi = (float) ring / WINDOW_RINGS, fo = (float) (ring + 1) / WINDOW_RINGS;
			float ri = r * fi * fi * fi, ro = r * fo * fo * fo;
			for (int k = 0; k < OPENING_SEGMENTS; k++) {
				double t0 = Math.PI * 2 * k / OPENING_SEGMENTS, t1 = Math.PI * 2 * (k + 1) / OPENING_SEGMENTS;
				float c0 = (float) Math.cos(t0), s0 = (float) Math.sin(t0), c1 = (float) Math.cos(t1), s1 = (float) Math.sin(t1);
				float[] a = {ca + c0 * ri, ca + c1 * ri, ca + c1 * ro, ca + c0 * ro};
				float[] b = {cb + s0 * ri, cb + s1 * ri, cb + s1 * ro, cb + s0 * ro};
				int[] colour = new int[4];
				for (int n = 0; n < 4; n++) {
					float[] at = onSide(side, s, e * 1.5F, a[n], b[n]);
					colour[n] = look.toward(at[0] - eye.x, at[1] - eye.y, at[2] - eye.z);
				}
				float[][] at = new float[4][];
				for (int n = 0; n < 4; n++) {
					at[n] = onSide(side, s, e * 1.5F, a[n], b[n]);
				}
				// both windings (only the one facing the camera is drawn); lit from above, so its colours are as given
				for (int n = 0; n < 4; n++) {
					windowVertex(p, out, at[n], colour[n]);
				}
				for (int n = 3; n >= 0; n--) {
					windowVertex(p, out, at[n], colour[n]);
				}
			}
		}
	}

	private static void windowVertex(PoseStack.Pose p, VertexConsumer out, float[] at, int colour) {
		out.addVertex(p, at[0], at[1], at[2]).setColor(colour).setUv(0.5F, 0.5F).setOverlay(OverlayTexture.NO_OVERLAY)
				.setLight(LightCoordsUtil.FULL_BRIGHT).setNormal(p, 0, 1, 0);
	}

	/** A point on a side from its two axes, {@code d} out from the room's edge, in the room's blocks. */
	private static float[] onSide(int side, int s, float d, float a, float b) {
		return switch (side) {
			case 0 -> new float[] {a, s + d, b};
			case 1 -> new float[] {a, b, -d};
			case 2 -> new float[] {a, b, s + d};
			case 3 -> new float[] {-d, b, a};
			default -> new float[] {s + d, b, a};
		};
	}

	/**
	 * One segment of a ring on a side, between angles (c0, s0) and (c1, s1) about (ca, cb): from radii {@code i0, i1} (inner
	 * corners) to {@code o0, o1} (outer), coloured {@code inner} to {@code outer}, {@code d} out from the room's edge.
	 */
	private static void ring(PoseStack.Pose p, VertexConsumer out, int side, int s, float d, float[] uv, float ca, float cb, float c0, float s0, float c1,
			float s1, float i0, float i1, float o0, float o1, int inner, int outer, int light) {
		float[] a = {ca + c0 * i0, ca + c1 * i1, ca + c1 * o1, ca + c0 * o0};
		float[] b = {cb + s0 * i0, cb + s1 * i1, cb + s1 * o1, cb + s0 * o0};
		int[] colour = {inner, inner, outer, outer};
		quad(p, out, side, s, d, a, b, uv, colour, light);
	}

	/** A four-cornered piece of a side (corners in its two axes), its texture the side's own there, turned inward. */
	private static void quad(PoseStack.Pose p, VertexConsumer out, int side, int s, float d, float[] a, float[] b, float[] uv, int[] colour, int light) {
		float[][] pos = new float[4][];
		for (int k = 0; k < 4; k++) {
			pos[k] = switch (side) {
				case 0 -> new float[] {a[k], s + d, b[k]};
				case 1 -> new float[] {a[k], b[k], -d};
				case 2 -> new float[] {a[k], b[k], s + d};
				case 3 -> new float[] {-d, b[k], a[k]};
				default -> new float[] {s + d, b[k], a[k]};
			};
		}
		float nx = side == 3 ? 1 : side == 4 ? -1 : 0, ny = side == 0 ? -1 : 0, nz = side == 1 ? 1 : side == 2 ? -1 : 0;
		float ux = pos[1][0] - pos[0][0], uy = pos[1][1] - pos[0][1], uz = pos[1][2] - pos[0][2];
		float vx = pos[3][0] - pos[0][0], vy = pos[3][1] - pos[0][1], vz = pos[3][2] - pos[0][2];
		float cx = uy * vz - uz * vy, cy = uz * vx - ux * vz, cz = ux * vy - uy * vx;
		boolean flip = cx * nx + cy * ny + cz * nz < 0;
		boolean back = side == 2 || side == 3;
		for (int n = 0; n < 4; n++) {
			int k = flip ? 3 - n : n;
			float u = Mth.lerp((back ? s - a[k] : a[k]) / s, uv[0], uv[2]), v = Mth.lerp(b[k] / s, uv[3], uv[1]);
			out.addVertex(p, pos[k][0], pos[k][1], pos[k][2]).setColor(colour[k]).setUv(u / 64.0F, v / 64.0F).setOverlay(OverlayTexture.NO_OVERLAY)
					.setLight(light).setNormal(p, nx, ny, nz);
		}
	}

	/**
	 * A part of a side's glass, {@code a0..a1} by {@code b0..b1} in its two axes (as the flashes take them), a hair outside
	 * the room, turned inward, its texture the part of the side's that falls there (so the parts of a side join up).
	 */
	private static void rect(PoseStack.Pose p, VertexConsumer out, int side, int s, float a0, float a1, float b0, float b1, float e, float[] uv,
			int colour, int light) {
		if (a1 - a0 <= 0 || b1 - b0 <= 0) {
			return;
		}
		// the side's texture runs from uv[0] to uv[2] along u and from uv[3] (bottom) to uv[1] along v; south and west
		// run along their axis backwards, as the whole faces did
		boolean back = side == 2 || side == 3;
		float ta0 = Mth.clamp(a0, 0, s), ta1 = Mth.clamp(a1, 0, s), tb0 = Mth.clamp(b0, 0, s), tb1 = Mth.clamp(b1, 0, s);
		float u0 = Mth.lerp((back ? s - ta0 : ta0) / s, uv[0], uv[2]), u1 = Mth.lerp((back ? s - ta1 : ta1) / s, uv[0], uv[2]);
		float vb = Mth.lerp(tb0 / s, uv[3], uv[1]), vt = Mth.lerp(tb1 / s, uv[3], uv[1]);
		float[] part = {u0, vt, u1, vb};
		float da = a1 - a0, db = b1 - b0;
		switch (side) {
			case 0 -> face(p, out, new float[] {a0, s + e, b0}, new float[] {da, 0, 0}, new float[] {0, 0, db}, 0, -1, 0, part, colour, light);
			case 1 -> face(p, out, new float[] {a0, b0, -e}, new float[] {da, 0, 0}, new float[] {0, db, 0}, 0, 0, 1, part, colour, light);
			case 2 -> face(p, out, new float[] {a0, b0, s + e}, new float[] {da, 0, 0}, new float[] {0, db, 0}, 0, 0, -1, part, colour, light);
			case 3 -> face(p, out, new float[] {-e, b0, a0}, new float[] {0, 0, da}, new float[] {0, db, 0}, 1, 0, 0, part, colour, light);
			default -> face(p, out, new float[] {s + e, b0, a0}, new float[] {0, 0, da}, new float[] {0, db, 0}, -1, 0, 0, part, colour, light);
		}
	}

	/** A flash's square on its side, a hair inside the glass, cut to the side's edges, turned inward. */
	private static void flash(PoseStack.Pose p, VertexConsumer out, Flash f, float r, int s, float inset, int colour, int light) {
		float a0 = Math.max(0, f.a() - r), a1 = Math.min(s, f.a() + r), b0 = Math.max(0, f.b() - r), b1 = Math.min(s, f.b() + r);
		float da = a1 - a0, db = b1 - b0;
		switch (f.side()) {
			case 0 -> face(p, out, new float[] {a0, s - inset, b0}, new float[] {da, 0, 0}, new float[] {0, 0, db}, 0, -1, 0, WHITE, colour, light);
			case 1 -> face(p, out, new float[] {a0, b0, inset}, new float[] {da, 0, 0}, new float[] {0, db, 0}, 0, 0, 1, WHITE, colour, light);
			case 2 -> face(p, out, new float[] {a0, b0, s - inset}, new float[] {da, 0, 0}, new float[] {0, db, 0}, 0, 0, -1, WHITE, colour, light);
			case 3 -> face(p, out, new float[] {inset, b0, a0}, new float[] {0, 0, da}, new float[] {0, db, 0}, 1, 0, 0, WHITE, colour, light);
			default -> face(p, out, new float[] {s - inset, b0, a0}, new float[] {0, 0, da}, new float[] {0, db, 0}, -1, 0, 0, WHITE, colour, light);
		}
	}

	/**
	 * The light the frame and glass are drawn with: the sky's, as the world outside the glass has, the same wherever the
	 * player stands. Lit by the light at the camera's block they brightened and dimmed as the player walked past a lamp
	 * (owner, Dec 10). The glass's glints keep some block light (see {@link #GLINT_LIGHT}).
	 */
	private static final int FRAME_LIGHT = LightCoordsUtil.pack(0, 15), GLASS_LIGHT = LightCoordsUtil.pack(GLINT_LIGHT, 15);

	private static int glassColour(Look l) {
		return ARGB.color(l == Look.TINT ? 255 : 110, 255, 255, 255);
	}

	/**
	 * Another room's posts and rails round a room of size {@code s}, in the room's blocks from its corner: one block thick,
	 * where its frame blocks stand (the room's own are blocks the game draws).
	 */
	private static void frame(PoseStack.Pose p, VertexConsumer out, int s, int light) {
		float w = 1;
		int wood = 0xFFFFFFFF;
		for (int corner = 0; corner < 4; corner++) {
			float x = (corner & 1) == 0 ? -w : s, z = (corner & 2) == 0 ? -w : s;
			box(p, out, x, 0, z, x + w, s + w, z + w, POST, wood, light);
		}
		box(p, out, -w, s, -w, s + w, s + w, 0, RAIL, wood, light);
		box(p, out, -w, s, s, s + w, s + w, s + w, RAIL, wood, light);
		box(p, out, -w, s, 0, 0, s + w, s, RAIL, wood, light);
		box(p, out, s, s, 0, s + w, s + w, s, RAIL, wood, light);
	}

	/**
	 * Another room's glass and frame, as seen from inside it: the room a player's room's globe stands in, drawn giant round
	 * them with the rest of that room (owner, Dec 10: from a room inside a room its glass and frame were missing). The pose
	 * puts the room's corner at the origin, in its own blocks.
	 */
	/** For tests: other rooms' shells left out. */
	public static boolean shellOff;
	/** For tests: only the shell's glass, or only its frame. */
	public static boolean shellGlassOff, shellFrameOff;

	public static void submitShell(int s, PoseStack pose, SubmitNodeCollector collector) {
		Look l = look;
		if (l == Look.NONE || shellOff) {
			return;
		}
		int glass = glassColour(l);
		float e = 0.004F;
		if (!shellGlassOff) {
			collector.submitCustomGeometry(pose, RenderTypes.entityTranslucent(SHEET), (p, out) -> {
				for (int side = 0; side < 5; side++) {
					rect(p, out, side, s, 0, s, 0, s, e, side == 0 ? ROOF : WALL, glass, GLASS_LIGHT);
				}
			});
		}
		if (l == Look.FRAME && !shellFrameOff) {
			// solid, apart from the glass (see the room's own frame)
			collector.submitCustomGeometry(pose, RenderTypes.entityCutout(SHEET), (p, out) -> frame(p, out, s, FRAME_LIGHT));
		}
	}

	/** A box's six faces, each turned outward, the strip of the sheet stretched along its longest side. */
	private static void box(PoseStack.Pose p, VertexConsumer out, float x0, float y0, float z0, float x1, float y1, float z1, float[] uv,
			int colour, int light) {
		float dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
		face(p, out, new float[] {x0, y0, z0}, new float[] {dx, 0, 0}, new float[] {0, dy, 0}, 0, 0, -1, uv, colour, light);
		face(p, out, new float[] {x0, y0, z1}, new float[] {dx, 0, 0}, new float[] {0, dy, 0}, 0, 0, 1, uv, colour, light);
		face(p, out, new float[] {x0, y0, z0}, new float[] {0, 0, dz}, new float[] {0, dy, 0}, -1, 0, 0, uv, colour, light);
		face(p, out, new float[] {x1, y0, z0}, new float[] {0, 0, dz}, new float[] {0, dy, 0}, 1, 0, 0, uv, colour, light);
		face(p, out, new float[] {x0, y1, z0}, new float[] {dx, 0, 0}, new float[] {0, 0, dz}, 0, 1, 0, uv, colour, light);
		face(p, out, new float[] {x0, y0, z0}, new float[] {dx, 0, 0}, new float[] {0, 0, dz}, 0, -1, 0, uv, colour, light);
	}

	/**
	 * A quad from {@code o} along {@code r} (the texture's u) and {@code up} (its v, upward), wound to face along the
	 * normal; {@code uv} in texels of the 64-texel sheet.
	 */
	private static void face(PoseStack.Pose p, VertexConsumer out, float[] o, float[] r, float[] up, float nx, float ny, float nz, float[] uv,
			int colour, int light) {
		float[][] v = {
				{o[0], o[1], o[2], uv[0], uv[3]},
				{o[0] + r[0], o[1] + r[1], o[2] + r[2], uv[2], uv[3]},
				{o[0] + r[0] + up[0], o[1] + r[1] + up[1], o[2] + r[2] + up[2], uv[2], uv[1]},
				{o[0] + up[0], o[1] + up[1], o[2] + up[2], uv[0], uv[1]}};
		float cx = r[1] * up[2] - r[2] * up[1], cy = r[2] * up[0] - r[0] * up[2], cz = r[0] * up[1] - r[1] * up[0];
		boolean flip = cx * nx + cy * ny + cz * nz < 0;
		for (int k = 0; k < 4; k++) {
			float[] q = v[flip ? 3 - k : k];
			out.addVertex(p, q[0], q[1], q[2]).setColor(colour).setUv(q[3] / 64.0F, q[4] / 64.0F).setOverlay(OverlayTexture.NO_OVERLAY)
					.setLight(light).setNormal(p, nx, ny, nz);
		}
	}

	private RoomGlass() {
	}
}
