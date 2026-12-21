package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.holder.MiniatureFrame;
import com.goldskinmc.pocketglobes.common.room.RoomShape;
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
	/** Of that, the rooms' skies and creatures, and creatures drawn and left out for being under {@link #MIN_CREATURE_PIXELS} (Dec 14). */
	public static long skyNanos, lastSkyNanos, creatureNanos, lastCreatureNanos;
	public static int creaturesDrawn, lastCreaturesDrawn, creaturesSkipped, lastCreaturesSkipped;
	/** A creature is drawn only while it is at least this many pixels on screen (owner, Dec 14). */
	public static final float MIN_CREATURE_PIXELS = Float.parseFloat(System.getProperty("pocketglobes.minCreaturePixels", "1"));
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
		submit(room, frame, pose, collector, camera, true);
	}

	/**
	 * A globe set down in the world round a room, giant from inside it: a room of several sections each where its block
	 * stands, not fitted into the globe's block as a carried globe is (owner, Dec 15: a joined room beside a small room's
	 * globe showed shrunk, its weather only in the globe's section).
	 */
	public static void submitPlaced(int room, MiniatureFrame frame, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		submit(room, frame, pose, collector, camera, OUTSIDE_FITTED);
	}

	/** For comparisons: {@code -Dpocketglobes.outsideFitted=true} fits placed joined rooms into their globe's block, as before. */
	private static final boolean OUTSIDE_FITTED = Boolean.getBoolean("pocketglobes.outsideFitted");

	private static void submit(int room, MiniatureFrame frame, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera, boolean fit) {
		if (depthNow > 0) {
			// a globe inside a miniature: dropped on its floor, in a creature's hand, in a frame. One level deeper, as placed ones
			// are, so a room's own globe lying in it ends at MAX_DEPTH (owner, Dec 10: thrown in its room, it drew itself in
			// itself until the stack ran out, and the game stopped on the pushes left behind)
			if (depthNow < MAX_DEPTH) {
				submitRoom(room, frame, pose, collector, camera, depthNow + 1, fit);
			}
			return;
		}
		long t0 = newFrame();
		try {
			if (!SKIP.contains("all")) {
				tops++;
				nearestTop = Math.min(nearestTop, distance(pose));
				submitRoom(room, frame, pose, collector, camera, 1, fit);
			}
		} finally {
			frameNanos += System.nanoTime() - t0;
		}
	}

	/** The block light the frame and glass of a room of several sections get where its block's own is not known (nested, held). */
	private static final int SHELL_LIGHT = net.minecraft.util.LightCoordsUtil.pack(0, 15);

	/**
	 * One block of a room of several sections (Dec 12): the globe or a Globe Extension, each drawing its own section, the frame
	 * and glass round it from the room's shape, and that section's part of the room. The pose is the block's; {@code light}
	 * lights the frame and glass as the globe's model is lit.
	 */
	public static void submitSection(int room, int section, RoomShape shape, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera,
			int light) {
		if (depthNow > 0) {
			if (depthNow < MAX_DEPTH) {
				submitShaped(room, section, shape, pose, collector, camera, depthNow + 1, light);
			}
			return;
		}
		long t0 = newFrame();
		try {
			if (!SKIP.contains("all")) {
				tops++;
				nearestTop = Math.min(nearestTop, distance(pose));
				submitShaped(room, section, shape, pose, collector, camera, 1, light);
			}
		} finally {
			frameNanos += System.nanoTime() - t0;
		}
	}

	private static void submitShaped(int room, int section, RoomShape shape, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera,
			int depth, int light) {
		int was = depthNow;
		depthNow = depth;
		PoseStack.Pose mark = pose.last();
		try {
			submitShapedAt(room, section, shape, pose, collector, camera, depth, light);
		} finally {
			depthNow = was;
			restore(pose, mark);
		}
	}

	private static void submitShapedAt(int room, int section, RoomShape shape, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera,
			int depth, int light) {
		globesDrawn++;
		deepest = Math.max(deepest, depth);
		int sx = RoomShape.x(section), sy = RoomShape.y(section), sz = RoomShape.z(section);
		if (!SKIP.contains("sky")) {
			// the sky box reaches the block's edge toward the sections it is joined to, whose walls it leaves out
			MiniatureFrame g = MiniatureFrame.GLOBE;
			float minX = g.skyMinX(), maxX = g.skyMaxX(), minZ = g.skyMinZ(), maxZ = g.skyMaxZ(), bottom = g.skyBottom(), top = g.skyTop();
			int skip = 0;
			if (shape.has(sx, sy, sz - 1)) {
				skip |= 1;
				minZ = 0;
			}
			if (shape.has(sx, sy, sz + 1)) {
				skip |= 2;
				maxZ = 1;
			}
			if (shape.has(sx - 1, sy, sz)) {
				skip |= 4;
				minX = 0;
			}
			if (shape.has(sx + 1, sy, sz)) {
				skip |= 8;
				maxX = 1;
			}
			if (shape.has(sx, sy + 1, sz)) {
				skip |= 16;
				top = 1;
			}
			if (shape.has(sx, sy - 1, sz)) {
				bottom = 0;
			}
			MiniatureFrame f = new MiniatureFrame(g.roomX(), g.roomY(), g.roomZ(), g.roomWidth(), minX, minZ, maxX, maxZ, bottom, top);
			if (!inside(f, pose) || flownInto(room, depth)) {
				MiniatureSky.submit(room, f, pose, collector, depth == 1 ? GlobeZoom.skyFade(room) : 1, skip, shape, section);
			}
		}
		pose.pushPose();
		pose.scale(1F / 16, 1F / 16, 1F / 16);
		pose.translate(1 - 16 * sx, 1 - 16 * sy, 1 - 16 * sz);   // room-local blocks from here
		RoomMesh mesh = ClientRooms.mesh(room);
		// while an extension goes on or comes off, the blocks and the room's baked picture can have different shapes for a
		// moment (owner, Dec 17: a new section's sky with no frame, the contents a block aside): the frame and glass then
		// follow the blocks, written now, and the contents the picture, placed by the picture's own box
		RoomSnapshot snapshot = mesh == null ? null : mesh.snapshot;
		boolean fits = snapshot != null && mesh.hasShell && java.util.Arrays.equals(snapshot.shape(), shape.sections());
		if (!fits && !shape.single()) {   // a lone globe's frame and glass are its block's model
			AssemblyShell.submit(shape, section, pose, collector, light);
		}
		if (snapshot != null) {
			int cx = sx - (snapshot.boxX() + 1) / 16, cy = sy - (snapshot.boxY() + 1) / 16, cz = sz - (snapshot.boxZ() + 1) / 16;
			int only = mesh.sectionIndex(cx, cy, cz);
			if (only >= 0) {
				pose.pushPose();
				pose.translate(snapshot.boxX(), snapshot.boxY(), snapshot.boxZ());
				if (!SKIP.contains("blocks")) {
					MiniatureGpu.shellLight = light;
					try {
						leaveShell = !fits;
						submitBlocks(mesh, pose, collector, depth == 1 && GlobeZoom.room() == room, false, only);
					} finally {
						leaveShell = false;
						MiniatureGpu.shellLight = net.minecraft.util.LightCoordsUtil.FULL_BRIGHT;
					}
				}
				if (snapshot.dataCells().length > 0 && !SKIP.contains("blockentities") && pixels(pose) >= SnapshotBlockEntities.MIN_PIXELS) {
					SnapshotBlockEntities.submit(snapshot, room, pose, collector, camera, cx, cy, cz);
				}
				int[] cells = snapshot.holderCells();
				int[] rooms = snapshot.holderRooms();
				for (int i = 0; i < cells.length; i++) {
					int x = snapshot.cellX(cells[i]), y = snapshot.cellY(cells[i]), z = snapshot.cellZ(cells[i]);
					MiniatureFrame inner = RoomHolderBlock.frameOf(snapshot.palette().get(snapshot.cells()[cells[i]]));
					if (inner == null || x >> 4 != cx || y >> 4 != cy || z >> 4 != cz) {
						continue;
					}
					pose.pushPose();
					pose.translate(x, y, z);
					if (depth < MAX_DEPTH && !SKIP.contains("nested") && pixels(pose) >= MIN_PIXELS) {
						submitRoom(rooms[i], inner, pose, collector, camera, depth + 1);
					}
					pose.popPose();
				}
				pose.popPose();
				submitEntities(room, snapshot, pose, collector, camera, cx, cy, cz);
			}
		}
		pose.popPose();
	}

	/** Starts the frame's counts when a new frame begins; gives the time now. */
	private static long newFrame() {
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
			lastSkyNanos = skyNanos;
			lastCreatureNanos = creatureNanos;
			lastCreaturesDrawn = creaturesDrawn;
			lastCreaturesSkipped = creaturesSkipped;
			skyNanos = creatureNanos = 0;
			creaturesDrawn = creaturesSkipped = 0;
			globesDrawn = 0;
			deepest = 0;
		}
		return t0;
	}

	private static void submitRoom(int room, MiniatureFrame frame, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera, int depth) {
		submitRoom(room, frame, pose, collector, camera, depth, false);
	}

	/**
	 * {@code fit}: a room of several sections drawn whole inside one block, scaled down (a folded globe in a hand, a frame,
	 * on the ground, as an icon); otherwise each section at its place beside the globe, where a placed assembly's blocks are.
	 */
	private static void submitRoom(int room, MiniatureFrame frame, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera, int depth,
			boolean fit) {
		int was = depthNow;
		depthNow = depth;
		try {
			submitRoomAt(room, frame, pose, collector, camera, depth, fit);
		} finally {
			depthNow = was;
		}
	}

	private static void submitRoomAt(int room, MiniatureFrame frame, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera, int depth,
			boolean fit) {
		RoomMesh mesh = ClientRooms.mesh(room);
		if (mesh == null) {
			return;
		}
		RoomSnapshot snapshot = mesh.snapshot;   // what the mesh shows, not a later one it is being baked from
		if (snapshot.shaped()) {
			// a room of several sections seen where only its globe is known (owner, Dec 13: the whole assembly, not its globe's
			// section alone): inside another room each section where its block stands; folded, the whole of it in one block
			RoomShape shape = RoomShape.of(snapshot.shape());
			pose.pushPose();
			if (fit) {
				float k = 1F / Math.max(shape.spanX(), Math.max(shape.spanY(), shape.spanZ()));
				pose.translate(0.5F, 0, 0.5F);
				pose.scale(k, k, k);
				pose.translate(-(shape.minX + shape.spanX() / 2F), -shape.minY, -(shape.minZ + shape.spanZ() / 2F));
			}
			for (int s : shape.sections()) {
				pose.pushPose();
				pose.translate(RoomShape.x(s), RoomShape.y(s), RoomShape.z(s));
				submitShapedAt(room, s, shape, pose, collector, camera, depth, SHELL_LIGHT);
				pose.popPose();
			}
			pose.popPose();
			return;
		}
		globesDrawn++;
		deepest = Math.max(deepest, depth);
		if (!SKIP.contains("sky") && (!inside(frame, pose) || flownInto(room, depth))) {
			// the room's own sky and weather behind it; fading as the camera flies into the globe, where the world round the
			// globe stands for the room's outside, and left out with the camera inside it (kept for a sky of its own flown into)
			long ts = System.nanoTime();
			MiniatureSky.submit(room, frame, pose, collector, depth == 1 ? GlobeZoom.skyFade(room) : 1);
			skyNanos += System.nanoTime() - ts;
		}
		float scale = frame.roomWidth() / mesh.size;
		pose.pushPose();
		pose.translate(frame.roomX(), frame.roomY(), frame.roomZ());
		pose.scale(scale, scale, scale);
		if (!SKIP.contains("blocks") && !(skipTopBlocks && depth == 1)) {   // left out for measuring; meshed with the chunk (spike)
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

	/**
	 * A room with a sky of its own being flown into: its sky stays drawn with the camera inside the glass, or the flight's end
	 * showed the world round the globe under the outside's sky, then the room's own (owner, Dec 21).
	 */
	private static boolean flownInto(int room, int depth) {
		return depth == 1 && GlobeZoom.room() == room && MiniatureSky.ownSkyNow(room);
	}

	/** Whether the camera is inside the frame's sky box (the pose is the holder's, camera-relative). */
	private static boolean inside(MiniatureFrame frame, PoseStack pose) {
		Vector3f c = new org.joml.Matrix4f(pose.last().pose()).invert().transformPosition(new Vector3f());
		return c.x > frame.skyMinX() && c.x < frame.skyMaxX() && c.z > frame.skyMinZ() && c.z < frame.skyMaxZ()
				&& c.y > frame.skyBottom() && c.y < frame.skyTop();
	}

	/** Spike (Dec 14): the globe being drawn has its room's blocks in its chunk section's mesh ({@link MeshedMiniatures}). */
	public static boolean skipTopBlocks;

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
		submitBlocks(mesh, pose, collector, exact, early, -1);
	}

	/** As above, only the mesh's cube {@code only} ({@code -1}: all). */
	/**
	 * Set while an item's room is submitted (held, in an inventory, in a frame): drawn the old way. On the graphics card's
	 * route a held globe lost its glass blocks and redstone dust, though not its rails or flowers (owner, Dec 17).
	 */
	static boolean itemPass;
	/** Set while a room's blocks are drawn without the frame and glass baked with them (its shape is not the blocks' now). */
	private static boolean leaveShell;

	static void submitBlocks(RoomMesh mesh, PoseStack pose, SubmitNodeCollector collector, boolean exact, boolean early, int only) {
		if (exact || itemPass || leaveShell && mesh.hasShell || !MiniatureGpu.submit(mesh, pose, collector, early, only)) {
			// the old way: every vertex written again this frame
			submitLayer(mesh, ChunkSectionLayer.SOLID, RenderTypes.solidMovingBlock(), pose, collector, only);
			submitLayer(mesh, ChunkSectionLayer.CUTOUT, RenderTypes.cutoutMovingBlock(), pose, collector, only);
			submitLayer(mesh, ChunkSectionLayer.TRANSLUCENT, RenderTypes.translucentMovingBlock(), pose, collector, only);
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

	private static void submitLayer(RoomMesh mesh, ChunkSectionLayer layer, RenderType type, PoseStack pose, SubmitNodeCollector collector, int only) {
		RoomMesh.Section[] sections = mesh.sections();
		for (int i = 0; i < sections.length; i++) {
			if (only >= 0 && i != only) {
				continue;
			}
			RoomMesh.Layer data = sections[i].layer(layer);
			if (data == null || data.vertices() == 0) {
				continue;
			}
			int shellFrom = mesh.hasShell ? data.bucketStart(RoomMesh.Layer.BUCKETS) * 4 : data.vertices();
			if (shellFrom > 0) {
				collector.submitCustomGeometry(pose, type, MiniatureSky.relit(mesh.room, (p, out) -> data.write(p, out, 0, shellFrom, -1)));
			}
			if (shellFrom < data.vertices() && !leaveShell) {
				// a joined room's frame and glass in the world's light where the globe stands, as on the graphics card's route
				// (owner, Dec 16: flying in and out of a joined room, its frame went dark in the room's own night)
				int light = MiniatureGpu.shellLight;
				collector.submitCustomGeometry(pose, type, (p, out) -> data.write(p, out, shellFrom, data.vertices(), light));
			}
		}
	}

	private static void submitEntities(int room, RoomSnapshot snapshot, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		submitEntities(room, snapshot, pose, collector, camera, -1, -1, -1);
	}

	/** As above, only those in one 16-block cube of a room's box ({@code cx < 0}: all); the pose maps room-local blocks. */
	private static void submitEntities(int room, RoomSnapshot snapshot, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera,
			int ccx, int ccy, int ccz) {
		if (SKIP.contains("entities")) {
			return;
		}
		long t0 = System.nanoTime();
		try {
			submitEntitiesTimed(room, snapshot, pose, collector, camera, ccx, ccy, ccz);
		} finally {
			creatureNanos += System.nanoTime() - t0;
		}
	}

	private static void submitEntitiesTimed(int room, RoomSnapshot snapshot, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera,
			int ccx, int ccy, int ccz) {
		Iterable<Entity> list = ClientRooms.entities(room);
		if (!list.iterator().hasNext()) {
			return;
		}
		// how many pixels one of the room's blocks is on screen here: a creature smaller than a pixel is left out before it is
		// got ready for drawing (owner, Dec 14); the room's blocks are at most a few apart against the camera's distance
		float blockPixels = pixels(pose);
		Minecraft mc = Minecraft.getInstance();
		EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();
		float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		int self = GlobeZoom.room() == room && mc.player != null ? mc.player.getId() : Integer.MIN_VALUE;
		for (Entity entity : list) {
			if (blockPixels * Math.max(entity.getBbHeight(), entity.getBbWidth()) < MIN_CREATURE_PIXELS) {
				creaturesSkipped++;
				continue;
			}
			if (entity.getId() == self) {
				continue;   // flying out of a room: its last list still has the player where the camera starts
			}
			double x = Mth.lerp(partial, entity.xOld, entity.getX());
			double y = Mth.lerp(partial, entity.yOld, entity.getY());
			double z = Mth.lerp(partial, entity.zOld, entity.getZ());
			int ex = Mth.floor(x) - snapshot.boxX(), ey = Mth.floor(y + 0.5) - snapshot.boxY(), ez = Mth.floor(z) - snapshot.boxZ();
			// each block of an assembly draws only the creatures in its own section: asked before anything costly (Dec 13:
			// every creature was got ready for drawing once for each section, 5.4 of 5.5 ms a frame at 64 sections)
			if (ccx >= 0 && (Math.floorDiv(ex, 16) != ccx || Math.floorDiv(Mth.floor(y) - snapshot.boxY(), 16) != ccy || Math.floorDiv(ez, 16) != ccz)) {
				continue;
			}
			PoseStack.Pose mark = pose.last();
			try {
				EntityRenderState state = dispatcher.extractEntity(entity, partial);
				int cx = Mth.clamp(ex, 0, snapshot.sx() - 1), cy = Mth.clamp(ey, 0, snapshot.sy() - 1), cz = Mth.clamp(ez, 0, snapshot.sz() - 1);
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
				creaturesDrawn++;
			} catch (Throwable ignored) {
				// an entity that cannot be drawn outside its level is left out
				restore(pose, mark);
			}
		}
	}

	private MiniatureRenderer() {
	}
}
