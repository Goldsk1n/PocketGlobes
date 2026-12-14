package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.globe.Assemblies;
import com.goldskinmc.pocketglobes.common.globe.GlobeItem;
import com.goldskinmc.pocketglobes.common.room.RoomShape;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * A folded room's globe in hand, aimed at a block (Dec 13, slice 2 of shaped rooms): an outline of every block its sections
 * would take, white where free and red where something is in the way. It is set down only when all of them are free.
 */
public final class GhostOutline {
	private static final int FREE = 0xE0FFFFFF, BLOCKED = 0xE0FF3030;

	public static void submit(PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		try {
			draw(pose, collector, camera);
		} catch (RuntimeException e) {
			PocketGlobes.LOG.warn("ghost outline skipped", e);
		}
	}

	private static void draw(PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null || mc.player == null || mc.player.isSecondaryUseActive() || !(mc.hitResult instanceof BlockHitResult hit)
				|| hit.getType() != HitResult.Type.BLOCK) {
			return;
		}
		ItemStack stack = folded(mc.player.getItemInHand(InteractionHand.MAIN_HAND));
		if (stack == null) {
			stack = folded(mc.player.getItemInHand(InteractionHand.OFF_HAND));
		}
		if (stack == null) {
			return;
		}
		RoomShape shape = GlobeItem.placedShape(mc.level, stack);
		BlockPos core = mc.level.getBlockState(hit.getBlockPos()).canBeReplaced() ? hit.getBlockPos() : hit.getBlockPos().relative(hit.getDirection());
		Set<BlockPos> blocked = new HashSet<>(Assemblies.blocked(mc.level, core, shape, mc.player));
		boolean coreFree = mc.level.getBlockState(core).canBeReplaced();
		Vec3 cam = camera.pos;
		float width = mc.gameRenderer.gameRenderState().windowRenderState.appropriateLineWidth;
		pose.pushPose();
		pose.translate(-cam.x, -cam.y, -cam.z);
		collector.submitCustomGeometry(pose, RenderTypes.lines(), (p, out) -> {
			for (int s : shape.sections()) {
				BlockPos b = core.offset(RoomShape.x(s), RoomShape.y(s), RoomShape.z(s));
				boolean free = s == RoomShape.CORE ? coreFree : !blocked.contains(b);
				// a blocked place gets its whole box, just outside the block in the way, so it shows round it
				box(p, out, b, free ? FREE : BLOCKED, width, free ? shape : RoomShape.SINGLE, free ? s : RoomShape.CORE, free ? 0.002F : 0.03F);
			}
		});
		pose.popPose();
	}

	/**
	 * The scroll wheel while the outline shows: turns it a quarter, clockwise scrolling down (the turn is the held stack's, sent
	 * to the server, and set here at once so the outline turns without waiting). True when it was used.
	 */
	public static boolean scroll(double wheel) {
		Minecraft mc = Minecraft.getInstance();
		if (wheel == 0 || mc.level == null || mc.player == null || mc.player.isSecondaryUseActive() || !(mc.hitResult instanceof BlockHitResult hit)
				|| hit.getType() != HitResult.Type.BLOCK) {
			return false;
		}
		ItemStack stack = folded(mc.player.getItemInHand(InteractionHand.MAIN_HAND));
		if (stack == null) {
			stack = folded(mc.player.getItemInHand(InteractionHand.OFF_HAND));
		}
		if (stack == null) {
			return false;
		}
		int q = Math.floorMod(GlobeItem.turnOf(stack) + (wheel < 0 ? 1 : -1), 4);
		if (q == 0) {
			stack.remove(PocketGlobes.TURN.get());
		} else {
			stack.set(PocketGlobes.TURN.get(), q);
		}
		com.goldskinmc.pocketglobes.common.sync.Payloads.toServer.accept(new com.goldskinmc.pocketglobes.common.sync.Payloads.TurnFolded(q));
		return true;
	}

	private static ItemStack folded(ItemStack stack) {
		List<Integer> sections = stack.get(PocketGlobes.SHAPE.get());
		return sections != null && sections.size() > 1 && stack.get(PocketGlobes.ROOM.get()) != null ? stack : null;
	}

	/** One block's edges, leaving out those shared with a neighbouring section of the same shape (one outline round it all). */
	private static void box(PoseStack.Pose p, VertexConsumer out, BlockPos b, int colour, float width, RoomShape shape, int s, float e) {
		float x0 = b.getX() - e, y0 = b.getY() - e, z0 = b.getZ() - e, x1 = b.getX() + 1 + e, y1 = b.getY() + 1 + e, z1 = b.getZ() + 1 + e;
		int sx = RoomShape.x(s), sy = RoomShape.y(s), sz = RoomShape.z(s);
		// an edge is drawn unless both faces meeting at it open onto sections of the room (then it is inside the outline)
		for (int i = 0; i < 12; i++) {
			int axis = i / 4, corner = i % 4;
			int da = corner & 1, db = corner >> 1;
			// the two directions off the edge, across the other two axes
			int[] n1 = new int[3], n2 = new int[3];
			int a1 = (axis + 1) % 3, a2 = (axis + 2) % 3;
			n1[a1] = da == 0 ? -1 : 1;
			n2[a2] = db == 0 ? -1 : 1;
			boolean h1 = shape.has(sx + n1[0], sy + n1[1], sz + n1[2]), h2 = shape.has(sx + n2[0], sy + n2[1], sz + n2[2]);
			if (h1 && h2 && shape.has(sx + n1[0] + n2[0], sy + n1[1] + n2[1], sz + n1[2] + n2[2]) || h1 != h2) {
				continue;   // inside a run of sections, or along a flat joined face
			}
			float[] lo = {x0, y0, z0}, hi = {x1, y1, z1};
			float[] a = new float[3], c = new float[3];
			a[a1] = c[a1] = da == 0 ? lo[a1] : hi[a1];
			a[a2] = c[a2] = db == 0 ? lo[a2] : hi[a2];
			a[axis] = lo[axis];
			c[axis] = hi[axis];
			float nx = axis == 0 ? 1 : 0, ny = axis == 1 ? 1 : 0, nz = axis == 2 ? 1 : 0;
			out.addVertex(p, a[0], a[1], a[2]).setColor(colour).setNormal(p, nx, ny, nz).setLineWidth(width);
			out.addVertex(p, c[0], c[1], c[2]).setColor(colour).setNormal(p, nx, ny, nz).setLineWidth(width);
		}
	}

	private GhostOutline() {
	}
}
