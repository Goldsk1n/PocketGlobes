package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.holder.MiniatureFrame;
import com.goldskinmc.pocketglobes.common.holder.RoomHolderBlock;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.sync.OutsideWatch;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Seen from inside a room, the world round its globe beyond the walls, as big as the room is to the globe: the globe's own
 * frame and base just past the walls and floor, the block it stands on below, the ground stretching off. Drawn from a mesh
 * baked from {@link Payloads.Outside}, placed so the globe's room cube ({@link MiniatureFrame}) falls exactly on the room;
 * lit by the room's own light, as the room is.
 */
public final class OutsideView {
	private static Payloads.@Nullable Outside view;
	private static @Nullable RoomMesh mesh;
	private static @Nullable CompletableFuture<@Nullable RoomMesh> baking;

	public static void onOutside(Payloads.Outside payload) {
		Payloads.Outside before = view;
		view = payload;
		RoomMesh keep = before != null && before.room() == payload.room() && before.min().equals(payload.min()) ? mesh : null;
		if (keep == null) {
			mesh = null;
		}
		var bake = RoomMesh.prepare(payload.area().withRoom(standIn(payload.room())), keep);
		baking = CompletableFuture.supplyAsync(bake, Util.backgroundExecutor()).exceptionally(e -> {
			PocketGlobes.LOG.error("baking the outside of room {} failed", payload.room(), e);
			return null;
		});
	}

	/** The id its mesh's buffers are kept under, apart from rooms' own. */
	private static int standIn(int room) {
		return -3_000_000 - room;
	}

	/** For tests: the room the outside is for, its quads and how many of its cells hold {@code block}; null when none. */
	public static @Nullable String describe(net.minecraft.world.level.block.Block block) {
		Payloads.Outside v = view;
		RoomMesh m = mesh;
		if (v == null) {
			return null;
		}
		int n = 0;
		var area = v.area();
		for (int cell : area.cells()) {
			if (area.palette().get(cell).is(block)) {
				n++;
			}
		}
		return "room " + v.room() + " quads " + (m == null ? -1 : m.quads()) + " cells " + n;
	}

	public static void clear() {
		view = null;
		mesh = null;
		baking = null;
	}

	/** Draws the outside while the camera is in the room it belongs to. The pose stack is the world's. */
	public static void submit(PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		Payloads.Outside v = view;
		Minecraft mc = Minecraft.getInstance();
		if (v == null || mc.level == null || mc.level.dimension() != PocketGlobes.POCKET) {
			return;
		}
		if (baking != null && baking.isDone()) {
			RoomMesh baked = baking.getNow(null);
			if (baked != null) {
				mesh = baked;
			}
			baking = null;
		}
		Vec3 cam = camera.pos;
		if (mesh == null || RoomLayout.roomAt(Mth.floor(cam.x), Mth.floor(cam.z)) != v.room()) {
			return;
		}
		int r = OutsideWatch.RADIUS;
		MiniatureFrame frame = RoomHolderBlock.frameOf(v.area().state(r, r, r));
		if (frame == null) {
			return;
		}
		try {
			float k = v.size() / frame.roomWidth();
			pose.pushPose();
			pose.translate(RoomLayout.originX(v.room()) - cam.x, RoomLayout.FLOOR_Y - cam.y, RoomLayout.originZ(v.room()) - cam.z);
			pose.scale(k, k, k);
			pose.translate(-(frame.roomX() + r), -(frame.roomY() + r), -(frame.roomZ() + r));
			MiniatureRenderer.submitBlocks(mesh, pose, collector);
			pose.popPose();
		} catch (Throwable e) {
			PocketGlobes.LOG.error("drawing the outside of room {} failed; dropped", v.room(), e);
			clear();
		}
	}

	private OutsideView() {
	}
}
