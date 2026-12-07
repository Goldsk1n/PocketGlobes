package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.env.RoomEnv;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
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
	/** Half the width of the patch of glass a hold to leave thins, in blocks. */
	private static final float HOLD_RADIUS = 0.9F;
	/** How many faint squares make the hold's glow. */
	private static final int GLOW_STEPS = 7;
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
	public static void submit(PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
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
		BlockPos centre = BlockPos.containing(cam);
		int block = mc.level.getBrightness(LightLayer.BLOCK, centre), sky = mc.level.getBrightness(LightLayer.SKY, centre);
		int light = LightCoordsUtil.pack(block, sky);
		int glintLight = LightCoordsUtil.pack(Math.max(block, GLINT_LIGHT), sky);
		int glass = ARGB.color(l == Look.TINT ? 255 : 110, 255, 255, 255);
		float w = s / 10.0F;   // one texel of the globe's glass, at the room's scale
		float e = 0.004F;      // just outside the blocks at the room's edge
		pose.pushPose();
		pose.translate(RoomLayout.originX(room) - cam.x, RoomLayout.FLOOR_Y - cam.y, RoomLayout.originZ(room) - cam.z);
		collector.submitCustomGeometry(pose, RenderTypes.entityTranslucent(SHEET), (p, out) -> {
			float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
			// walls and roof, faces turned inward; where a hold to leave is under way its glass thins (LeaveHold)
			LeaveHold.Aim hold = LeaveHold.holdAim();
			float progress = LeaveHold.progress(partial);
			for (int side = 0; side < 5; side++) {
				float[] uv = side == 0 ? ROOF : WALL;
				if (hold != null && hold.room() == room && hold.side() - 1 == side) {
					float r = HOLD_RADIUS, a0 = Mth.clamp(hold.a() - r, 0, s), a1 = Mth.clamp(hold.a() + r, 0, s);
					float b0 = Mth.clamp(hold.b() - r, 0, s), b1 = Mth.clamp(hold.b() + r, 0, s);
					int thin = ARGB.color((int) (ARGB.alpha(glass) * (1 - 0.8F * progress)), 255, 255, 255);
					rect(p, out, side, s, 0, s, 0, b0, e, uv, glass, glintLight);    // below the patch
					rect(p, out, side, s, 0, s, b1, s, e, uv, glass, glintLight);    // above it
					rect(p, out, side, s, 0, a0, b0, b1, e, uv, glass, glintLight);  // beside it
					rect(p, out, side, s, a1, s, b0, b1, e, uv, glass, glintLight);
					rect(p, out, side, s, a0, a1, b0, b1, e, uv, thin, glintLight);  // the patch, thinning
				} else {
					rect(p, out, side, s, 0, s, 0, s, e, uv, glass, glintLight);
				}
			}
			if (hold != null && hold.room() == room) {
				// its glow: nested squares, each faint, so it is brightest in the middle and fades out to the sides, growing
				// brighter as the hold goes on
				Flash f = new Flash(room, hold.side() - 1, hold.a(), hold.b(), HOLD_RADIUS, ticks);
				for (int k = 0; k < GLOW_STEPS; k++) {
					float r = HOLD_RADIUS * (1.25F - k * (1.05F / GLOW_STEPS));
					int c = ARGB.color((int) (22 * progress), 235, 248, 255);
					flash(p, out, f, r, s, e * (2 + k * 0.5F), c, glintLight);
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
			if (l == Look.FRAME) {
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
		});
		pose.popPose();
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
		float u0 = Mth.lerp((back ? s - a0 : a0) / s, uv[0], uv[2]), u1 = Mth.lerp((back ? s - a1 : a1) / s, uv[0], uv[2]);
		float vb = Mth.lerp(b0 / s, uv[3], uv[1]), vt = Mth.lerp(b1 / s, uv[3], uv[1]);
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
