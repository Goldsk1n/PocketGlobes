package com.goldskinmc.pocketglobes.common.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.systems.ScissorState;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.textures.AddressMode;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuSampler;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.feature.FeatureFrameContext;
import net.minecraft.client.renderer.feature.FeatureRenderer;
import net.minecraft.client.renderer.feature.FeatureRendererType;
import net.minecraft.client.renderer.feature.submit.TranslucentSubmit;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.texture.TextureAtlas;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.joml.Vector3f;
import org.jspecify.annotations.Nullable;

/**
 * Draws rooms' blocks from the vertex buffers {@link GpuRoomMeshes} keeps on the graphics card, with vanilla's block
 * pipelines (those of the moving-block render types the old way used), each instance under its own transform: one
 * upload per room change, any number of globes and depths drawing it. Bound as {@code PreparedRenderType.draw} binds a
 * render type. Translucent layers are drawn unsorted within a room (sorted against other translucent things by the
 * room's middle).
 *
 * <p>Registered per loader: Fabric's {@code FeatureRendererRegistry}, NeoForge's {@code RegisterFeatureRenderersEvent}.
 */
public final class MiniatureFeatureRenderer implements FeatureRenderer<MiniatureFeatureRenderer.Submit> {
	public static final FeatureRendererType<Submit> TYPE = FeatureRendererType.create("Pocket Globes miniature");

	/** One layer of a room under a pose (room-local blocks to the camera). */
	public record Submit(Matrix4f pose, RoomMesh mesh, int section, ChunkSectionLayer layer, int shellLight) implements TranslucentSubmit {
		public Submit(Matrix4f pose, RoomMesh mesh, int section, ChunkSectionLayer layer) {
			this(pose, mesh, section, layer, net.minecraft.util.LightCoordsUtil.FULL_BRIGHT);
		}

		@Override
		public float distanceToCameraSq() {
			RoomMesh.Section cube = mesh.sections()[section];
			float half = cube.span / 2.0F;
			return TranslucentSubmit.computeDistanceToCameraSq(pose, cube.x0 + half, cube.y0 + half, cube.z0 + half);
		}

		@Override
		public FeatureRendererType<Submit> featureType() {
			return TYPE;
		}
	}

	/** {@code ranges}: pairs of first quad and quad count, the groups of faces that can face the camera. */
	private record Draw(GpuBuffer vertices, int indexCount, int[] ranges, VertexFormat format, ChunkSectionLayer layer, GpuBufferSlice transform) {
	}

	private record Group(List<Draw> draws, ScissorState scissor) {
	}

	private final List<Group> groups = new ArrayList<>();
	private @Nullable GpuTextureView atlas, lightmap;
	private @Nullable GpuSampler atlasSampler, lightmapSampler;

	public MiniatureFeatureRenderer() {
		MiniatureGpu.rendererMade = true;
	}

	@Override
	public void beginPrepare(FeatureFrameContext context) {
		atlas = context.textureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getTextureView();
		atlasSampler = RenderSystem.getSamplerCache()
				.getSampler(AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE, FilterMode.LINEAR, FilterMode.NEAREST, true);
		lightmap = context.lightmap();
		lightmapSampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
	}

	@Override
	public void prepareGroup(FeatureFrameContext context, List<Submit> submits, boolean strictlyOrdered) {
		List<Draw> draws = new ArrayList<>(submits.size());
		groups.add(new Group(draws, new ScissorState(RenderSystem.getScissorStateForRenderTypeDraws())));
		if (!MiniatureGpu.active()) {
			return;
		}
		try {
			Matrix4f view = RenderSystem.getModelViewMatrixCopy();
			int indices = 0;
			for (Submit submit : submits) {
				VertexFormat format = Objects.requireNonNull(pipeline(submit.layer(), null).getVertexFormatBinding(0));
				GpuRoomMeshes.Buffer buffer = GpuRoomMeshes.get(submit.mesh(), submit.section(), submit.layer(), format);
				if (buffer == null) {
					continue;
				}
				int[] ranges = facingRanges(buffer.bucketStart(), submit.pose(), submit.mesh().sections()[submit.section()]);
				if (ranges.length > 0) {
					GpuBufferSlice transform = transform(view, submit.pose(), submit.mesh().worldScale, null);
					draws.add(new Draw(buffer.vertices(), buffer.indexCount(), ranges, format, submit.layer(), transform));
					indices = Math.max(indices, buffer.indexCount());
				}
				// a shaped room's frame and glass, after the room's quads: in the light where the globe stands
				int shellFrom = buffer.bucketStart()[RoomMesh.Layer.BUCKETS], quads = buffer.indexCount() / 6;
				if (quads > shellFrom) {
					GpuBufferSlice transform = transform(view, submit.pose(), submit.mesh().worldScale, MiniatureSky.worldLightColour(submit.shellLight()));
					draws.add(new Draw(buffer.vertices(), buffer.indexCount(), new int[] {shellFrom, quads - shellFrom}, format, submit.layer(), transform));
					indices = Math.max(indices, buffer.indexCount());
				}
			}
			if (indices > 0) {
				RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS).getBuffer(indices);   // grown here, outside the pass
			}
		} catch (Throwable e) {
			draws.clear();
			MiniatureGpu.fail("Uploading", e);
		}
	}

	@Override
	public void executeGroup(FeatureFrameContext context, @Nullable OitStage stage, RenderPass pass, int groupIndex, List<Submit> submits,
			boolean strictlyOrdered) {
		Group group = groups.get(groupIndex);
		if (group.draws().isEmpty() || !MiniatureGpu.active()) {
			return;
		}
		try {
			RenderSystem.AutoStorageIndexBuffer indices = RenderSystem.getSequentialBuffer(PrimitiveTopology.QUADS);
			GpuBuffer indexBuffer = indices.getBuffer();
			for (Draw draw : group.draws()) {
				RenderPipeline pipeline = pipeline(draw.layer(), stage);
				if (!draw.format().equals(pipeline.getVertexFormatBinding(0)) || !indices.hasStorage(draw.indexCount())) {
					continue;   // uploaded for another format than the pipeline now wants: drawn again next frame
				}
				pass.pushDebugGroup(() -> "Pocket Globes miniature");
				try {
					pass.setPipeline(RenderSystem.getCompiledPipeline(pipeline));
					ScissorState scissor = group.scissor();
					if (scissor.enabled()) {
						pass.enableScissor(scissor.x(), scissor.y(), scissor.width(), scissor.height());
					}
					RenderSystem.bindDefaultUniforms(pass);
					pass.setUniform("DynamicTransforms", draw.transform());
					pass.setVertexBuffer(0, draw.vertices().slice());
					pass.setUniform("Sampler2", lightmap, lightmapSampler);
					pass.setUniform("Sampler0", atlas, atlasSampler);
					pass.setIndexBuffer(indexBuffer, indices.type());
					int[] ranges = draw.ranges();
					for (int r = 0; r < ranges.length; r += 2) {
						pass.drawIndexed(ranges[r + 1] * 6, 1, ranges[r] * 6, 0, 0);   // 6 indices a quad
					}
				} finally {
					pass.popDebugGroup();
				}
			}
		} catch (Throwable e) {
			MiniatureGpu.fail("Drawing", e);
		}
	}

	@Override
	public void finishExecute(FeatureFrameContext context) {
		groups.clear();
		if (MiniatureGpu.active()) {
			GpuRoomMeshes.endFrame();
		} else {
			GpuRoomMeshes.clear();
		}
	}

	/**
	 * The groups of faces that can face the camera, as ranges of quads. The camera sits at the pose's origin (poses are
	 * camera-relative); in room-local blocks a face turned +X can face it only if the camera is past the face's plane on +X,
	 * so when the camera is below the cube's lowest X no +X face in it can (and so on for each side). The GPU culls those faces
	 * anyway; leaving them out saves their vertices, a third to a half of a room seen from outside.
	 */
	private static int[] facingRanges(int[] start, Matrix4f pose, RoomMesh.Section cube) {
		org.joml.Vector3f eye = new Matrix4f(pose).invert().transformPosition(new org.joml.Vector3f());
		boolean[] draw = new boolean[RoomMesh.Layer.BUCKETS];
		int x0 = cube.x0, y0 = cube.y0, z0 = cube.z0, x1 = x0 + cube.span, y1 = y0 + cube.span, z1 = z0 + cube.span;
		draw[0] = eye.y < y1;   // down: faces turned -Y
		draw[1] = eye.y > y0;   // up
		draw[2] = eye.z < z1;   // north: -Z
		draw[3] = eye.z > z0;   // south
		draw[4] = eye.x < x1;   // west: -X
		draw[5] = eye.x > x0;   // east
		draw[6] = true;           // facing no axis
		int[] out = new int[2 * RoomMesh.Layer.BUCKETS];
		int n = 0;
		for (int b = 0; b < draw.length; b++) {
			int first = start[b], count = start[b + 1] - first;
			if (!draw[b] || count == 0) {
				continue;
			}
			if (n > 0 && out[n - 2] + out[n - 1] == first) {
				out[n - 1] += count;   // joins the range before it
			} else {
				out[n++] = first;
				out[n++] = count;
			}
		}
		return Arrays.copyOf(out, n);
	}

	/** The moving-block render types' pipelines; the translucent one's improved-transparency variant for an OIT stage. */
	private static final Vector4f WHITE = new Vector4f(1, 1, 1, 1);
	private static final Matrix4f IDENTITY = new Matrix4f();

	/**
	 * The draw's transform. A miniature's is the view times its pose. A mesh drawn as part of the world (its corners already
	 * at {@code worldScale}) is placed so the block shader's fog, which measures from {@code Position + ModelOffset}, measures
	 * from the camera in real blocks: the offset is the camera in the mesh's own space, and the view takes it back off.
	 */
	private static GpuBufferSlice transform(Matrix4f view, Matrix4f pose, float worldScale, @Nullable Vector4f colour) {
		if (worldScale <= 0) {
			return colour == null ? RenderSystem.getDynamicUniforms().writeTransform(new Matrix4f(view).mul(pose))
					: RenderSystem.getDynamicUniforms().writeTransform(new Matrix4f(view).mul(pose), colour, new Vector3f(), IDENTITY);
		}
		Matrix4f placed = new Matrix4f(pose).scale(1 / worldScale);
		Vector3f camera = new Matrix4f(placed).invert().transformPosition(new Vector3f());
		Matrix4f modelView = new Matrix4f(view).mul(placed).translate(camera);
		return RenderSystem.getDynamicUniforms().writeTransform(modelView, colour == null ? WHITE : colour, camera.negate(new Vector3f()), IDENTITY);
	}

	private static RenderPipeline pipeline(ChunkSectionLayer layer, @Nullable OitStage stage) {
		return switch (layer) {
			case SOLID -> RenderPipelines.SOLID_BLOCK;
			case CUTOUT -> RenderPipelines.CUTOUT_BLOCK;
			case TRANSLUCENT -> stage != null ? RenderPipelines.OIT_TRANSLUCENT_BLOCK.getPipeline(stage) : RenderPipelines.TRANSLUCENT_BLOCK;
		};
	}
}
