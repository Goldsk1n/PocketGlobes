package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.globe.GlobeExtensionBlockEntity;
import com.goldskinmc.pocketglobes.common.room.RoomShape;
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
 * A Globe Extension: its section of its room (Dec 12), the frame and glass round it and the room's blocks, creatures and
 * globes there ({@link MiniatureRenderer#submitSection}). One not joined to a room draws nothing (its model is empty).
 */
public final class AssemblyRenderer implements BlockEntityRenderer<GlobeExtensionBlockEntity, AssemblyRenderer.State> {
	public static final class State extends BlockEntityRenderState {
		public int room, section;
		public @Nullable RoomShape shape;
	}

	public AssemblyRenderer(BlockEntityRendererProvider.Context context) {
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public void extractRenderState(GlobeExtensionBlockEntity part, State state, float partialTicks, Vec3 camera,
			ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
		BlockEntityRenderer.super.extractRenderState(part, state, partialTicks, camera, breakProgress);
		state.room = part.room();
		state.section = part.section();
		// the game goes on drawing a removed block's entity until its chunk is built again: not this one (owner, Dec 17)
		state.shape = part.room() > 0 && part.shape().has(part.section()) && !part.isRemoved() ? part.shape() : null;
		part.drawn |= state.shape != null;
	}

	@Override
	public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		if (state.room > 0 && state.shape != null) {
			MiniatureRenderer.submitSection(state.room, state.section, state.shape, pose, collector, camera, state.lightCoords);
		}
	}

	@Override
	public int getViewDistance() {
		return 64;
	}
}
