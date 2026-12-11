package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.holder.MiniatureFrame;
import com.goldskinmc.pocketglobes.common.portal.PortalGlobeBlockEntity;
import com.goldskinmc.pocketglobes.common.portal.PortalLink;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * A portal globe's view (Dec 11): the place round its partner, drawn as a room's miniature under the end's view id. Empty
 * glass while the partner is set down nowhere. The casing is the block's own model.
 */
public final class PortalGlobeRenderer implements BlockEntityRenderer<PortalGlobeBlockEntity, PortalGlobeRenderer.State> {
	public static final class State extends BlockEntityRenderState {
		public int view;
	}

	public PortalGlobeRenderer(BlockEntityRendererProvider.Context context) {
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public void extractRenderState(PortalGlobeBlockEntity end, State state, float partialTicks, Vec3 camera,
			ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
		BlockEntityRenderer.super.extractRenderState(end, state, partialTicks, camera, breakProgress);
		PortalLink link = end.link();
		state.view = link != null && end.partnerPlaced() ? link.view() : 0;
	}

	@Override
	public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		if (state.view != 0) {
			MiniatureRenderer.submit(state.view, MiniatureFrame.GLOBE, pose, collector, camera);
		}
	}

	@Override
	public int getViewDistance() {
		return 64;
	}
}
