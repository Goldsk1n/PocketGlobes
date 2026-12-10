package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.sync.RoomSnapshot;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;

/**
 * The block entities of a snapshot (signs' text, chests, banners, heads, pots...), made again on the client from what the
 * server sent of them and drawn by the game's own renderers, in the snapshot's cells under the pose: the baked blocks leave
 * them out, as the game's chunk meshes do (owner, Dec 9: signs showed no text from inside a room). Made once a snapshot.
 */
public final class SnapshotBlockEntities {
	/** For tests: block entities submitted since it last looked. */
	public static long submitted;
	/** The smallest a block of the miniature may be on screen, in pixels, for its block entities to be drawn. */
	public static final float MIN_PIXELS = 2;
	/**
	 * What was made for each snapshot, found by the snapshot itself, not its contents: a map keyed by the snapshot hashed its
	 * whole palette and every block entity's data each frame for each globe (G5 cost doubled with them, Dec 9-10). Weak, so a
	 * snapshot replaced is let go; the oldest go first past {@link #KEEP}.
	 */
	private static final java.util.ArrayDeque<Made> MADE = new java.util.ArrayDeque<>();
	private static final int KEEP = 64;

	private record Made(java.lang.ref.WeakReference<RoomSnapshot> snapshot, List<BlockEntity> list) {
	}

	private static List<BlockEntity> made(RoomSnapshot snapshot) {
		for (java.util.Iterator<Made> it = MADE.iterator(); it.hasNext(); ) {
			Made m = it.next();
			RoomSnapshot s = m.snapshot.get();
			if (s == snapshot) {
				return m.list;
			}
			if (s == null) {
				it.remove();
			}
		}
		List<BlockEntity> list = make(snapshot);
		MADE.addFirst(new Made(new java.lang.ref.WeakReference<>(snapshot), list));
		while (MADE.size() > KEEP) {
			MADE.removeLast();
		}
		return list;
	}
	/** Kinds that failed once: left out from then on, said once each. */
	private static final java.util.Set<net.minecraft.world.level.block.entity.BlockEntityType<?>> BROKEN = new java.util.HashSet<>();

	/** {@code lightRoom}: the room whose light table lights them (as the creatures there). */
	public static void submit(RoomSnapshot snapshot, int lightRoom, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		if (snapshot.dataCells().length == 0) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) {
			return;
		}
		List<BlockEntity> list = made(snapshot);
		BlockEntityRenderDispatcher dispatcher = mc.getBlockEntityRenderDispatcher();
		float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		int s = snapshot.size();
		for (BlockEntity be : list) {
			if (BROKEN.contains(be.getType())) {
				continue;
			}
			try {
				BlockEntityRenderer<BlockEntity, BlockEntityRenderState> renderer = dispatcher.getRenderer(be);
				if (renderer == null) {
					continue;
				}
				BlockPos at = be.getBlockPos();
				BlockEntityRenderState state = renderer.createRenderState();
				// seen from its own block: a sign hides its text past a distance, measured here in the miniature's cells
				renderer.extractRenderState(be, state, partial, Vec3.atCenterOf(at), null);
				int x = Math.clamp(at.getX(), 0, s - 1), y = Math.clamp(at.getY(), 0, s - 1), z = Math.clamp(at.getZ(), 0, s - 1);
				state.lightCoords = MiniatureSky.entityLight(lightRoom, snapshot.blockLight(x, y, z), snapshot.skyLight(x, y, z));
				PoseStack.Pose mark = pose.last();
				pose.pushPose();
				try {
					pose.translate(at.getX(), at.getY(), at.getZ());
					dispatcher.submit(state, pose, collector, camera);
					submitted++;
				} finally {
					MiniatureRenderer.restore(pose, mark);
				}
			} catch (Throwable e) {
				// a kind that cannot be drawn outside its level is left out, and said once
				if (BROKEN.add(be.getType())) {
					PocketGlobes.LOG.warn("a {} in a miniature could not be drawn; that kind is left out from now on", be.getType(), e);
				}
			}
		}
	}

	private static List<BlockEntity> make(RoomSnapshot snapshot) {
		List<BlockEntity> list = new ArrayList<>();
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) {
			return list;
		}
		int s = snapshot.size();
		int[] cells = snapshot.dataCells();
		for (int i = 0; i < cells.length; i++) {
			int c = cells[i];
			BlockPos pos = new BlockPos(c % s, c / (s * s), c / s % s);
			try {
				BlockEntity be = BlockEntity.loadStatic(pos, snapshot.palette().get(snapshot.cells()[c]), snapshot.data().get(i), mc.level.registryAccess());
				if (be != null) {
					// a level the renderers may ask (a chest its neighbour); its light is not used, the snapshot's is
					be.setLevel(mc.level);
					list.add(be);
				}
			} catch (Throwable e) {
				PocketGlobes.LOG.debug("a block entity in a miniature could not be made", e);
			}
		}
		return list;
	}

	private SnapshotBlockEntities() {
	}
}
