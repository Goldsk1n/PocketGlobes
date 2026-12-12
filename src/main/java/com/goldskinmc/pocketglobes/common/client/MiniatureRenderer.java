package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.holder.MiniatureFrame;
import com.goldskinmc.pocketglobes.common.holder.RoomHolderBlock;
import com.goldskinmc.pocketglobes.common.sync.RoomSnapshot;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import org.joml.Vector3f;

/**
 * Draws a room inside its holder (a globe): its baked blocks, its entities, and the holders standing in it, each drawing its own room the
 * same way, smaller, until a globe would be under {@link #MIN_PIXELS} pixels on screen or {@link #MAX_DEPTH} levels deep.
 * Everything goes through the frame's submit collector, so it is drawn and depth-tested with the world; the blocks as nodes
 * of {@link MiniatureFeatureRenderer}, drawn from buffers kept on the graphics card ({@link MiniatureGpu}).
 *
 * <p>The caller's pose stack maps the holder's block units to the camera; its {@link MiniatureFrame} places the room in it. A
 * holder inside a room is drawn with its own block's frame.
 */
public final class MiniatureRenderer {
	public static final int MAX_DEPTH = 4;
	public static final float MIN_PIXELS = 0.5f;   // the plan: levels show down to under a pixel
	/** Time spent submitting miniatures this frame and the last, in ns (uploads and draws on the GPU way are not in it). */
	public static long frameNanos, lastFrameNanos;
	public static int globesDrawn, lastGlobesDrawn, deepest, lastDeepest;
	/** For measuring: the largest on-screen size (pixels) of a nested globe left out for being too small, last frame; 0 if none. */
	public static float cutPixels, lastCutPixels;
	/** For measuring, last frame: how far from the camera the cut globe and the nearest outermost globe were (blocks), and how many outermost. */
	public static float cutDistance, lastCutDistance, nearestTop, lastNearestTop;
	public static int tops, lastTops;
	/** For measuring: when a globe was last drawn ({@link System#nanoTime}). */
	public static long lastSubmitNanos;
	private static long frameMarker = -1;
	/** Dev only, for measuring: parts left out ({@code -Dpocketglobes.debug.skip=sky,blocks,nested,all}). */
	private static final java.util.Set<String> SKIP = java.util.Set.of(System.getProperty("pocketglobes.debug.skip", "").split(","));

	/** The depth of the room being drawn now, 0 outside any: a globe drawn inside a miniature goes one deeper. */
	private static int depthNow;

	/** Pops the pose stack back to {@code mark}: a draw that threw halfway leaves its pushes behind, and the game stops on them. */
	static void restore(PoseStack pose, PoseStack.Pose mark) {
		while (!pose.isEmpty() && pose.last() != mark) {
			pose.popPose();
		}
	}

	public static void submit(int room, MiniatureFrame frame, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		if (depthNow > 0) {
			// a globe inside a miniature: dropped on its floor, in a creature's hand, in a frame. One level deeper, as placed ones
			// are, so a room's own globe lying in it ends at MAX_DEPTH (owner, Dec 10: thrown in its room, it drew itself in
			// itself until the stack ran out, and the game stopped on the pushes left behind)
			if (depthNow < MAX_DEPTH) {
				submitRoom(room, frame, pose, collector, camera, depthNow + 1);
			}
			return;
		}
		long t0 = System.nanoTime();
		lastSubmitNanos = t0;
		Minecraft mc = Minecraft.getInstance();
		long frameTime = mc.getFrameTimeNs();
		if (frameTime != frameMarker) {
			frameMarker = frameTime;
			lastFrameNanos = frameNanos;
			lastGlobesDrawn = globesDrawn;
			lastDeepest = deepest;
			lastCutPixels = cutPixels;
			cutPixels = 0;
			lastCutDistance = cutDistance;
			cutDistance = 0;
			lastTops = tops;
			tops = 0;
			lastNearestTop = nearestTop;
			nearestTop = Float.MAX_VALUE;
			frameNanos = 0;
			globesDrawn = 0;
			deepest = 0;
		}
		try {
			if (!SKIP.contains("all")) {
				tops++;
				nearestTop = Math.min(nearestTop, distance(pose));
				submitRoom(room, frame, pose, collector, camera, 1);
			}
		} finally {
			frameNanos += System.nanoTime() - t0;
		}
	}

	private static void submitRoom(int room, MiniatureFrame frame, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera, int depth) {
		int was = depthNow;
		depthNow = depth;
		try {
			submitRoomAt(room, frame, pose, collector, camera, depth);
		} finally {
			depthNow = was;
		}
	}

	private static void submitRoomAt(int room, MiniatureFrame frame, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera, int depth) {
		RoomMesh mesh = ClientRooms.mesh(room);
		RoomSnapshot snapshot = ClientRooms.snapshot(room);
		if (mesh == null || snapshot == null) {
			return;
		}
		globesDrawn++;
		deepest = Math.max(deepest, depth);
		if (!SKIP.contains("sky") && !inside(frame, pose)) {
			// the room's own sky and weather behind it; fading as the camera flies into the globe, where the world round the
			// globe stands for the room's outside, and left out with the camera inside it
			MiniatureSky.submit(room, frame, pose, collector, depth == 1 ? GlobeZoom.skyFade(room) : 1);
		}
		float scale = frame.roomWidth() / mesh.size;
		pose.pushPose();
		pose.translate(frame.roomX(), frame.roomY(), frame.roomZ());
		pose.scale(scale, scale, scale);
		if (!SKIP.contains("blocks")) {   // left out for measuring
			// the room being flown into: written each frame through the pose, so its fog is measured from the camera
			submitBlocks(mesh, pose, collector, depth == 1 && GlobeZoom.room() == room);
		}
		submitEntities(room, snapshot, pose, collector, camera);
		// signs, chests, banners: only while a block of the miniature is big enough on screen to make them out (G5, Dec 10:
		// drawn at any size they cost the frame for nothing)
		if (snapshot.dataCells().length > 0 && !SKIP.contains("blockentities") && pixels(pose) >= SnapshotBlockEntities.MIN_PIXELS) {
			SnapshotBlockEntities.submit(snapshot, room, pose, collector, camera);
		}
		// The holders inside, each drawing its own room in its own frame, while they are big enough on screen to see
		int s = snapshot.size();
		int[] cells = snapshot.holderCells();
		int[] rooms = snapshot.holderRooms();
		for (int i = 0; i < cells.length; i++) {
			int x = cells[i] % s, z = cells[i] / s % s, y = cells[i] / (s * s);
			MiniatureFrame inner = RoomHolderBlock.frameOf(snapshot.palette().get(snapshot.cells()[cells[i]]));
			if (inner == null) {
				continue;
			}
			pose.pushPose();
			pose.translate(x, y, z);
			if (depth < MAX_DEPTH && !SKIP.contains("nested")) {
				float px = pixels(pose);
				if (px >= MIN_PIXELS) {
					submitRoom(rooms[i], inner, pose, collector, camera, depth + 1);
				} else {
					if (px > cutPixels) {
						cutPixels = px;
						cutDistance = distance(pose);
					}
				}
			}
			pose.popPose();
		}
		pose.popPose();
	}

	/** Whether the camera is inside the frame's sky box (the pose is the holder's, camera-relative). */
	private static boolean inside(MiniatureFrame frame, PoseStack pose) {
		Vector3f c = new org.joml.Matrix4f(pose.last().pose()).invert().transformPosition(new Vector3f());
		return c.x > frame.skyMinX() && c.x < frame.skyMaxX() && c.z > frame.skyMinZ() && c.z < frame.skyMaxZ()
				&& c.y > frame.skyBottom() && c.y < frame.skyTop();
	}

	/** A mesh's blocks under the pose (mesh-local blocks): from the graphics card's buffers, or the old way. */
	static void submitBlocks(RoomMesh mesh, PoseStack pose, SubmitNodeCollector collector) {
		submitBlocks(mesh, pose, collector, false);
	}

	/**
	 * As {@link #submitBlocks(RoomMesh, PoseStack, SubmitNodeCollector)}; {@code exact} writes the vertices this frame
	 * through the pose, camera-relative, so fog is measured from the camera (the graphics card's buffers measure it from the
	 * mesh's corner in its own blocks, which shows once the fog is near: flying into a globe).
	 */
	static void submitBlocks(RoomMesh mesh, PoseStack pose, SubmitNodeCollector collector, boolean exact) {
		submitBlocks(mesh, pose, collector, exact, false);
	}

	/** As above; {@code early}: translucent faces drawn before the level's own (see {@link MiniatureGpu#submit}). */
	static void submitBlocks(RoomMesh mesh, PoseStack pose, SubmitNodeCollector collector, boolean exact, boolean early) {
		if (exact || !MiniatureGpu.submit(mesh, pose, collector, early)) {
			// the old way: every vertex written again this frame
			submitLayer(mesh, ChunkSectionLayer.SOLID, RenderTypes.solidMovingBlock(), pose, collector);
			submitLayer(mesh, ChunkSectionLayer.CUTOUT, RenderTypes.cutoutMovingBlock(), pose, collector);
			submitLayer(mesh, ChunkSectionLayer.TRANSLUCENT, RenderTypes.translucentMovingBlock(), pose, collector);
		}
	}

	/** How far the unit block at the pose's origin is from the camera, in the camera's blocks. */
	private static float distance(PoseStack pose) {
		return pose.last().pose().transformPosition(0.5f, 0.5f, 0.5f, new Vector3f()).length();
	}

	/** How many pixels across the unit block at the pose's origin is on screen, roughly. */
	private static float pixels(PoseStack pose) {
		var m = pose.last().pose();
		Vector3f centre = m.transformPosition(0.5f, 0.5f, 0.5f, new Vector3f());
		Vector3f edge = m.transformPosition(1.5f, 0.5f, 0.5f, new Vector3f());
		float width = edge.distance(centre);
		float distance = Math.max(0.05f, centre.length());
		Minecraft mc = Minecraft.getInstance();
		double fov = Math.toRadians(mc.options.fov().get());
		float pixelsPerUnit = (float) (mc.getWindow().getHeight() / (2 * Math.tan(fov / 2)));
		return width / distance * pixelsPerUnit;
	}

	private static void submitLayer(RoomMesh mesh, ChunkSectionLayer layer, RenderType type, PoseStack pose, SubmitNodeCollector collector) {
		for (RoomMesh.Section section : mesh.sections()) {
			RoomMesh.Layer data = section.layer(layer);
			if (data != null && data.vertices() > 0) {
				collector.submitCustomGeometry(pose, type, MiniatureSky.relit(mesh.room, data::write));
			}
		}
	}

	private static void submitEntities(int room, RoomSnapshot snapshot, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		Minecraft mc = Minecraft.getInstance();
		EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();
		float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		int s = snapshot.size();
		int self = GlobeZoom.room() == room && mc.player != null ? mc.player.getId() : Integer.MIN_VALUE;
		for (Entity entity : ClientRooms.entities(room)) {
			if (entity.getId() == self) {
				continue;   // flying out of a room: its last list still has the player where the camera starts
			}
			PoseStack.Pose mark = pose.last();
			try {
				EntityRenderState state = dispatcher.extractEntity(entity, partial);
				double x = Mth.lerp(partial, entity.xOld, entity.getX());
				double y = Mth.lerp(partial, entity.yOld, entity.getY());
				double z = Mth.lerp(partial, entity.zOld, entity.getZ());
				int cx = Mth.clamp(Mth.floor(x), 0, s - 1), cy = Mth.clamp(Mth.floor(y + 0.5), 0, s - 1), cz = Mth.clamp(Mth.floor(z), 0, s - 1);
				state.lightCoords = MiniatureSky.entityLight(room, snapshot.blockLight(cx, cy, cz), snapshot.skyLight(cx, cy, cz));
				if (state.leashStates != null) {
					// the rope lit as the creature is (the game read the light where the stand-in's room-local place falls)
					int block = state.lightCoords >> 4 & 15, sky = state.lightCoords >> 20 & 15;
					for (var leash : state.leashStates) {
						leash.startBlockLight = leash.endBlockLight = block;
						leash.startSkyLight = leash.endSkyLight = sky;
					}
				}
				state.shadowPieces.clear();
				state.shadowRadius = 0;
				state.nameTag = null;
				dispatcher.submit(state, camera, x, y, z, pose, collector);
			} catch (Throwable ignored) {
				// an entity that cannot be drawn outside its level is left out
				restore(pose, mark);
			}
		}
	}

	private MiniatureRenderer() {
	}
}
