package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.globe.GlobeBlockEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** A placed globe's live room, drawn inside its glass. The glass and base are the block's own model. */
public final class GlobeRenderer implements BlockEntityRenderer<GlobeBlockEntity, GlobeRenderer.State> {
	public static final class State extends BlockEntityRenderState {
		public int room;
	}

	public GlobeRenderer(BlockEntityRendererProvider.Context context) {
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public void extractRenderState(GlobeBlockEntity globe, State state, float partialTicks, Vec3 camera,
			ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
		BlockEntityRenderer.super.extractRenderState(globe, state, partialTicks, camera, breakProgress);
		state.room = globe.room();
	}

	@Override
	public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		if (state.room > 0) {
			MiniatureRenderer.submitGlobe(state.room, pose, collector, camera);
		}
	}

	@Override
	public int getViewDistance() {
		return 64;
	}
}
