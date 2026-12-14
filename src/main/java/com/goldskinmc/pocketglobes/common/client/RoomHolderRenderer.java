package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.holder.MiniatureFrame;
import com.goldskinmc.pocketglobes.common.holder.RoomHolder;
import com.goldskinmc.pocketglobes.common.holder.RoomHolderBlock;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * A placed room holder's live room, drawn in its block's {@link MiniatureFrame}. The casing (a globe's glass and base) is the
 * block's own model.
 */
public final class RoomHolderRenderer<T extends BlockEntity & RoomHolder> implements BlockEntityRenderer<T, RoomHolderRenderer.State> {
	public static final class State extends BlockEntityRenderState {
		public int room;
		public @Nullable MiniatureFrame frame;
		/** A globe with Globe Extensions joined: the room's shape, drawn section by section (Dec 12); null otherwise. */
		public com.goldskinmc.pocketglobes.common.room.@Nullable RoomShape shape;
	}

	public RoomHolderRenderer(BlockEntityRendererProvider.Context context) {
	}

	@Override
	public State createRenderState() {
		return new State();
	}

	@Override
	public void extractRenderState(T holder, State state, float partialTicks, Vec3 camera,
			ModelFeatureRenderer.@Nullable CrumblingOverlay breakProgress) {
		BlockEntityRenderer.super.extractRenderState(holder, state, partialTicks, camera, breakProgress);
		state.room = holder.room();
		state.frame = RoomHolderBlock.frameOf(holder.getBlockState());
		state.shape = holder instanceof com.goldskinmc.pocketglobes.common.globe.GlobeBlockEntity globe && !globe.shape().single() ? globe.shape() : null;
	}

	@Override
	public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		if (state.room > 0 && state.shape != null) {
			MiniatureRenderer.submitSection(state.room, com.goldskinmc.pocketglobes.common.room.RoomShape.CORE, state.shape, pose, collector, camera,
					state.lightCoords);
		} else if (state.room > 0 && state.frame != null) {
			if (MeshedMiniatures.ENABLED) {
				MeshedMiniatures.check(state.blockPos, state.room);
				MiniatureRenderer.skipTopBlocks = true;
			}
			try {
				MiniatureRenderer.submit(state.room, state.frame, pose, collector, camera);
			} finally {
				MiniatureRenderer.skipTopBlocks = false;
			}
		}
	}

	@Override
	public int getViewDistance() {
		return 64;
	}
}
