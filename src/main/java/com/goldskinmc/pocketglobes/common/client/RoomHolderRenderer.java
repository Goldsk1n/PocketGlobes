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
		/** Extensions just joined whose own renderer has not started: the game starts it once their chunk is built again. */
		public final java.util.List<com.goldskinmc.pocketglobes.common.globe.GlobeExtensionBlockEntity> joining = new java.util.ArrayList<>();
		/** Its first extension was just joined: the globe's model may still be in its chunk. */
		public boolean fresh;
	}

	/** How long after an extension is joined the globe looks after the switch, at most. */
	private static final long JOINING_NANOS = 1_000_000_000L;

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
		state.joining.clear();
		state.fresh = false;
		if (state.shape != null && holder.isRemoved()) {
			state.room = 0;   // taken up with its extensions: gone at once, as they are
		} else if (state.shape != null && holder.getLevel() != null && holder instanceof com.goldskinmc.pocketglobes.common.globe.GlobeBlockEntity globe) {
			long now = System.nanoTime();
			state.fresh = now - globe.joinedAt < JOINING_NANOS;
			for (int s : state.shape.sections()) {
				if (s != com.goldskinmc.pocketglobes.common.room.RoomShape.CORE && holder.getLevel().getBlockEntity(holder.getBlockPos().offset(
						com.goldskinmc.pocketglobes.common.room.RoomShape.x(s), com.goldskinmc.pocketglobes.common.room.RoomShape.y(s),
						com.goldskinmc.pocketglobes.common.room.RoomShape.z(s))) instanceof com.goldskinmc.pocketglobes.common.globe.GlobeExtensionBlockEntity e
						&& !e.drawn && e.room() == state.room && now - e.joinedAt < JOINING_NANOS) {
					state.joining.add(e);
				}
			}
		}
	}

	@Override
	public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		if (state.room > 0 && state.shape != null) {
			if (state.fresh) {
				pose.translate(0, 0.0003F, 0);   // clear of the base of the globe's model, at the same height as the room's floor
			}
			MiniatureRenderer.submitSection(state.room, com.goldskinmc.pocketglobes.common.room.RoomShape.CORE, state.shape, pose, collector, camera,
					state.lightCoords);
			// a new section is there at once, not a frame or two after the room opened onto it (owner, Dec 17); asked again here,
			// since its own renderer may have started this very frame
			for (var e : state.joining) {
				if (!e.drawn) {
					int s = e.section();
					pose.pushPose();
					pose.translate(com.goldskinmc.pocketglobes.common.room.RoomShape.x(s), com.goldskinmc.pocketglobes.common.room.RoomShape.y(s),
							com.goldskinmc.pocketglobes.common.room.RoomShape.z(s));
					MiniatureRenderer.submitSection(state.room, s, state.shape, pose, collector, camera, state.lightCoords);
					pose.popPose();
				}
			}
		} else if (state.room > 0 && state.frame == MiniatureFrame.GLOBE && ClientRooms.mesh(state.room) instanceof RoomMesh mesh && mesh.snapshot.shaped()) {
			// its last extension just came off and the room's picture is still the joined one: its own section of it, not the
			// whole room shrunk into the block as a folded globe's is (owner, Dec 17)
			MiniatureRenderer.submitSection(state.room, com.goldskinmc.pocketglobes.common.room.RoomShape.CORE,
					com.goldskinmc.pocketglobes.common.room.RoomShape.SINGLE, pose, collector, camera, state.lightCoords);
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
