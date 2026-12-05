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
	/** The latest outside sent. */
	private static Payloads.@Nullable Outside view;
	/** The outside {@link #mesh} was baked from, drawn until the next bake is done. */
	private static Payloads.@Nullable Outside drawn;
	private static @Nullable RoomMesh mesh;
	private static @Nullable CompletableFuture<@Nullable RoomMesh> baking;
	private static Payloads.@Nullable Outside bakingFor;
	/** A held globe's corner: where it was drawn when the latest move came, that move, and when it came. */
	private static @Nullable Vec3 moveFrom, moveTo;
	private static long moveNanos;
	/** A move takes a tick to glide to, so the outside follows the holder smoothly a tick behind. */
	private static final long GLIDE_NANOS = 50_000_000L;

	public static void onOutside(Payloads.Outside payload) {
		Payloads.Outside before = view;
		view = payload;
		if (before != null && before.room() != payload.room()) {
			mesh = null;
			drawn = null;
			moveFrom = moveTo = null;
		}
		RoomMesh keep = drawn != null && drawn.min().equals(payload.min()) ? mesh : null;
		var bake = RoomMesh.prepare(payload.area().withRoom(standIn(payload.room())), keep);
		bakingFor = payload;
		baking = CompletableFuture.supplyAsync(bake, Util.backgroundExecutor()).exceptionally(e -> {
			PocketGlobes.LOG.error("baking the outside of room {} failed", payload.room(), e);
			return null;
		});
	}

	public static void onMove(Payloads.OutsideMove move) {
		Payloads.Outside v = view;
		if (v == null || v.room() != move.room()) {
			return;
		}
		Vec3 to = new Vec3(move.x(), move.y(), move.z());
		Vec3 now = corner();
		moveFrom = now == null ? to : now;
		moveTo = to;
		moveNanos = System.nanoTime();
	}

	/** Where a held globe's corner is drawn now, gliding to the latest move; null before the first. */
	private static @Nullable Vec3 corner() {
		Vec3 from = moveFrom, to = moveTo;
		if (from == null || to == null) {
			return null;
		}
		double t = Math.min(1.0, (System.nanoTime() - moveNanos) / (double) GLIDE_NANOS);
		return from.lerp(to, t);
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
		Vec3 c = corner();
		return "room " + v.room() + " quads " + (m == null ? -1 : m.quads()) + " cells " + n + (v.held() ? " held "
				+ (c == null ? "-" : String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f", c.x, c.y, c.z)) + " min " + v.min().toShortString() : "");
	}

	public static void clear() {
		view = null;
		drawn = null;
		mesh = null;
		baking = null;
		bakingFor = null;
		moveFrom = moveTo = null;
	}

	/** Draws the outside while the camera is in the room it belongs to. The pose stack is the world's. */
	public static void submit(PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		Minecraft mc = Minecraft.getInstance();
		if (view == null || mc.level == null || mc.level.dimension() != PocketGlobes.POCKET) {
			return;
		}
		if (baking != null && baking.isDone()) {
			RoomMesh baked = baking.getNow(null);
			if (baked != null && bakingFor != null && view != null && bakingFor.room() == view.room()) {
				mesh = baked;
				drawn = bakingFor;
			}
			baking = null;
			bakingFor = null;
		}
		Payloads.Outside v = drawn;
		Vec3 cam = camera.pos;
		if (v == null || mesh == null || RoomLayout.roomAt(Mth.floor(cam.x), Mth.floor(cam.z)) != v.room()) {
			return;
		}
		int r = OutsideWatch.RADIUS;
		MiniatureFrame frame = v.held() ? MiniatureFrame.GLOBE : RoomHolderBlock.frameOf(v.area().state(r, r, r));
		if (frame == null) {
			return;
		}
		// the globe's corner, relative to the cube's lowest corner: the cube's middle cell when placed, its holder's hand when held
		Vec3 at = v.held() ? corner() : null;
		double ax = at == null ? r : at.x - v.min().getX();
		double ay = at == null ? r : at.y - v.min().getY();
		double az = at == null ? r : at.z - v.min().getZ();
		try {
			float k = v.size() / frame.roomWidth();
			pose.pushPose();
			pose.translate(RoomLayout.originX(v.room()) - cam.x, RoomLayout.FLOOR_Y - cam.y, RoomLayout.originZ(v.room()) - cam.z);
			pose.scale(k, k, k);
			pose.translate(-(frame.roomX() + ax), -(frame.roomY() + ay), -(frame.roomZ() + az));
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
