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
	public record Submit(Matrix4f pose, RoomMesh mesh, ChunkSectionLayer layer) implements TranslucentSubmit {
		@Override
		public float distanceToCameraSq() {
			float middle = mesh.size / 2.0F;
			return TranslucentSubmit.computeDistanceToCameraSq(pose, middle, middle, middle);
		}

		@Override
		public FeatureRendererType<Submit> featureType() {
			return TYPE;
		}
	}

	private record Draw(GpuBuffer vertices, int indexCount, VertexFormat format, ChunkSectionLayer layer, GpuBufferSlice transform) {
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
				GpuRoomMeshes.Buffer buffer = GpuRoomMeshes.get(submit.mesh(), submit.layer(), format);
				if (buffer == null) {
					continue;
				}
				GpuBufferSlice transform = RenderSystem.getDynamicUniforms().writeTransform(new Matrix4f(view).mul(submit.pose()));
				draws.add(new Draw(buffer.vertices(), buffer.indexCount(), format, submit.layer(), transform));
				indices = Math.max(indices, buffer.indexCount());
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
					pass.drawIndexed(draw.indexCount(), 1, 0, 0, 0);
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

	/** The moving-block render types' pipelines; the translucent one's improved-transparency variant for an OIT stage. */
	private static RenderPipeline pipeline(ChunkSectionLayer layer, @Nullable OitStage stage) {
		return switch (layer) {
			case SOLID -> RenderPipelines.SOLID_BLOCK;
			case CUTOUT -> RenderPipelines.CUTOUT_BLOCK;
			case TRANSLUCENT -> stage != null ? RenderPipelines.OIT_TRANSLUCENT_BLOCK.getPipeline(stage) : RenderPipelines.TRANSLUCENT_BLOCK;
		};
	}
}
