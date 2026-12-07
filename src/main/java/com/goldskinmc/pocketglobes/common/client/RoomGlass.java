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
 * in. Three looks to choose from (Dec 7, a trial): {@link Look#CLEAR} the glints only, {@link Look#TINT} the globe's glass
 * as it is, {@link Look#FRAME} the glints and the globe's wooden posts and rails at the room's edges.
 */
public final class RoomGlass {
	public enum Look { NONE, CLEAR, TINT, FRAME }

	/** The look drawn; NONE until one is chosen (set by tests while judging). */
	public static volatile Look look = Look.NONE;

	private static final Identifier SHEET = PocketGlobes.id("textures/block/globe.png");
	/** Where the globe's sheet keeps its glass and wood, in texels of the 64-texel sheet: u0, v0, u1, v1. */
	private static final float[] WALL = {38, 0, 28, 10};   // a side's outer face (its glints), seen from inside: mirrored
	private static final float[] ROOF = {58, 0, 48, 10};   // the top's upper face, seen from below
	private static final float[] POST = {10, 14, 11, 24};
	private static final float[] RAIL = {25, 14, 37, 15};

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
		int light = LightCoordsUtil.pack(mc.level.getBrightness(LightLayer.BLOCK, centre), mc.level.getBrightness(LightLayer.SKY, centre));
		int glass = ARGB.color(l == Look.TINT ? 255 : 110, 255, 255, 255);
		float w = s / 10.0F;   // one texel of the globe's glass, at the room's scale
		float e = 0.004F;      // just outside the blocks at the room's edge
		pose.pushPose();
		pose.translate(RoomLayout.originX(room) - cam.x, RoomLayout.FLOOR_Y - cam.y, RoomLayout.originZ(room) - cam.z);
		collector.submitCustomGeometry(pose, RenderTypes.entityTranslucent(SHEET), (p, out) -> {
			// walls, faces turned inward: (corner, right, up) as seen from inside
			face(p, out, new float[] {0, 0, -e}, new float[] {s, 0, 0}, new float[] {0, s, 0}, 0, 0, 1, WALL, glass, light);        // north
			face(p, out, new float[] {s, 0, s + e}, new float[] {-s, 0, 0}, new float[] {0, s, 0}, 0, 0, -1, WALL, glass, light);   // south
			face(p, out, new float[] {-e, 0, s}, new float[] {0, 0, -s}, new float[] {0, s, 0}, 1, 0, 0, WALL, glass, light);       // west
			face(p, out, new float[] {s + e, 0, 0}, new float[] {0, 0, s}, new float[] {0, s, 0}, -1, 0, 0, WALL, glass, light);     // east
			face(p, out, new float[] {0, s + e, 0}, new float[] {s, 0, 0}, new float[] {0, 0, s}, 0, -1, 0, ROOF, glass, light);     // roof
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
