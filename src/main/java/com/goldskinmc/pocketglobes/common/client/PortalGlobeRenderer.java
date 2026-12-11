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
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * A portal globe's view (Dec 11): the place round its partner, drawn as a room's miniature under the end's view id. A partner
 * carried in a hand: the place round its carrier, turned in quarter turns so the way they face is away from the globe's
 * south side (a cube turned part way would stick out of the glass). A partner put away (in a pack or a chest): dark glass.
 * A partner set down nowhere that could be found: empty glass. The casing is the block's own model.
 */
public final class PortalGlobeRenderer implements BlockEntityRenderer<PortalGlobeBlockEntity, PortalGlobeRenderer.State> {
	public static final class State extends BlockEntityRenderState {
		public int view;
		public int partner;
		public float turn;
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
		state.partner = link == null ? PortalGlobeBlockEntity.GONE : end.partner();
		state.view = link == null ? 0 : link.view();
		state.turn = end.partner() == PortalGlobeBlockEntity.HELD ? Direction.from2DDataValue(end.facing()).toYRot() - 180 : 0;
	}

	@Override
	public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		if (state.partner == PortalGlobeBlockEntity.AWAY) {
			MiniatureSky.submitDark(MiniatureFrame.GLOBE, pose, collector);
			return;
		}
		if (state.view == 0 || (state.partner != PortalGlobeBlockEntity.PLACED && state.partner != PortalGlobeBlockEntity.HELD)) {
			return;
		}
		if (state.turn != 0) {
			pose.pushPose();
			pose.translate(0.5F, 0, 0.5F);
			pose.mulPose(new org.joml.Matrix4f().rotationY(state.turn * net.minecraft.util.Mth.DEG_TO_RAD));
			pose.translate(-0.5F, 0, -0.5F);
			MiniatureRenderer.submit(state.view, MiniatureFrame.GLOBE, pose, collector, camera);
			pose.popPose();
		} else {
			MiniatureRenderer.submit(state.view, MiniatureFrame.GLOBE, pose, collector, camera);
		}
	}

	@Override
	public int getViewDistance() {
		return 64;
	}
}
