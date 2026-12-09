package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import net.minecraft.client.renderer.BindGroupLayouts;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.jspecify.annotations.Nullable;

/**
 * In a room whose globe stands in another room: beyond that room's glass, the world round that room's globe (owner, Dec 10).
 * Seen from two rooms deep that world is giant twice over (a block some 500 blocks wide), so what shows of it is its colour
 * every way, not its blocks: the look {@link OutsideLook} finds for that room's opening. Drawn in the sky pass, after the
 * stars and before anything else, as a dome round the eye: every block and both rooms' glass are drawn over it, so it shows
 * only where the view reaches past them. Its ground and things cover the sky; where that world is open sky it is clear,
 * and the sky (stars, sun, moon) shows as it is.
 */
public final class NestedBackdrop {
	/** Rows every 5 degrees from straight down to straight up, ways round every 5.625 degrees: one ray per corner. */
	private static final int ROWS = 36, COLS = 64;
	private static final float RADIUS = 100;
	/** The sunrise's pipeline, but triangles in one draw, both sides drawn. */
	private static final RenderPipeline PIPELINE = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
			.withBindGroupLayout(BindGroupLayouts.PROJECTION).withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
			.withLocation(PocketGlobes.id("pipeline/nested_backdrop")).withVertexShader("core/position_color").withFragmentShader("core/position_color")
			.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT)).withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
			.withPrimitiveTopology(PrimitiveTopology.TRIANGLES).withCull(false).build();

	private static @Nullable GpuBuffer buffer;
	private static int vertices;
	private static int @Nullable [][] built;
	private static boolean failed;
	/** For tests: triangles drawn last frame. */
	public static int drawnQuads;
	/** For the tests' before-and-after shots: left out while set. */
	public static boolean off;

	/** Called by the sky pass after the stars. Render thread. */
	public static void draw(RenderPass pass) {
		drawnQuads = 0;
		if (failed || off) {
			return;
		}
		try {
			Minecraft mc = Minecraft.getInstance();
			if (mc.level == null || mc.level.dimension() != PocketGlobes.POCKET) {
				return;
			}
			Vec3 cam = mc.gameRenderer.mainCamera().position();
			int room = RoomLayout.roomAt(Mth.floor(cam.x), Mth.floor(cam.z));
			Payloads.Outside beyond = room > 0 ? OutsideView.beyond(room) : null;
			int[][] look = beyond == null ? null : OutsideLook.dome(beyond.room(), ROWS, COLS);
			if (look == null) {
				return;
			}
			if (buffer == null && vertices == 0 || !Arrays.deepEquals(look, built)) {
				build(look);
			}
			if (buffer == null || vertices == 0) {
				return;
			}
			// a held globe's outside turns with its holder: so does what lies beyond it
			Matrix4f view = new Matrix4f(RenderSystem.getModelViewMatrixCopy()).rotateY(-OutsideView.turnNow() * Mth.DEG_TO_RAD);
			pass.setPipeline(RenderSystem.getCompiledPipeline(PIPELINE));
			RenderSystem.bindDefaultUniforms(pass);
			pass.setUniform("DynamicTransforms", RenderSystem.getDynamicUniforms().writeTransform(view, new Vector4f(1, 1, 1, 1)));
			pass.setVertexBuffer(0, buffer.slice());
			pass.draw(vertices, 1, 0, 0);
			drawnQuads = vertices / 6;
		} catch (Throwable e) {
			failed = true;
			PocketGlobes.LOG.error("drawing what lies beyond a room's glass failed; left out from now on", e);
		}
	}

	/** The dome: each corner coloured as that world looks along it, as much there as its ground and things cover it. */
	private static void build(int[][] look) {
		close();
		float[][][] at = new float[ROWS + 1][COLS + 1][];
		for (int i = 0; i <= ROWS; i++) {
			float e = (-90 + 180.0F * i / ROWS) * Mth.DEG_TO_RAD;
			for (int j = 0; j <= COLS; j++) {
				float a = 360.0F * j / COLS * Mth.DEG_TO_RAD;
				at[i][j] = new float[] {Mth.cos(e) * Mth.cos(a) * RADIUS, Mth.sin(e) * RADIUS, Mth.cos(e) * Mth.sin(a) * RADIUS};
			}
		}
		int count = 0;
		try (ByteBufferBuilder bytes = ByteBufferBuilder.exactlySized(ROWS * COLS * 6 * DefaultVertexFormat.POSITION_COLOR.getVertexSize())) {
			BufferBuilder out = new BufferBuilder(bytes, PrimitiveTopology.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
			int[][] order = {{0, 0}, {0, 1}, {1, 1}, {0, 0}, {1, 1}, {1, 0}};
			for (int i = 0; i < ROWS; i++) {
				for (int j = 0; j < COLS; j++) {
					if (ARGB.alpha(look[i][j]) <= 2 && ARGB.alpha(look[i][j + 1]) <= 2 && ARGB.alpha(look[i + 1][j]) <= 2 && ARGB.alpha(look[i + 1][j + 1]) <= 2) {
						continue;   // open sky all round: the sky shows
					}
					for (int[] o : order) {
						float[] p = at[i + o[0]][j + o[1]];
						out.addVertex(p[0], p[1], p[2]).setColor(look[i + o[0]][j + o[1]]);
					}
					count++;
				}
			}
			if (count > 0) {
				try (MeshData mesh = out.buildOrThrow()) {
					buffer = RenderSystem.getDevice().createBuffer(() -> "Pocket Globes nested backdrop", GpuBuffer.USAGE_VERTEX, mesh.vertexBuffer());
				}
			}
		}
		vertices = count * 6;
		built = look;
	}

	private static void close() {
		if (buffer != null) {
			buffer.close();
			buffer = null;
		}
		vertices = 0;
	}

	private NestedBackdrop() {
	}
}
