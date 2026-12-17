package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.RoomShape;
import com.goldskinmc.pocketglobes.common.holder.MiniatureFrame;
import com.goldskinmc.pocketglobes.common.holder.RoomHolderBlock;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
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
	/**
	 * The globe's own block alone, in the area's blocks, or null (a held globe): {@link #mesh} leaves it out, since from inside
	 * the room its model drawn giant falls exactly on the room's own frame and glass and fought them (owner, Dec 11); flying
	 * out, it stands in for the globe until its chunk is drawn.
	 */
	private static @Nullable RoomMesh globeMesh;
	private record Baked(RoomMesh world, @Nullable RoomMesh globe) {
	}
	private static @Nullable CompletableFuture<@Nullable Baked> baking;
	private static Payloads.@Nullable Outside bakingFor;
	/** A held globe's corner: where it was drawn when the latest move came, that move, and when it came; its turn likewise. */
	private static @Nullable Vec3 moveFrom, moveTo;
	private static float yawFrom, yawTo;
	private static long moveNanos;
	/** Where the creatures' places are measured from (the server keeps it while the player stays in the room). */
	private static @Nullable BlockPos entityOrigin;
	/** A move takes a tick to glide to, so the outside follows the holder smoothly a tick behind. */
	private static final long GLIDE_NANOS = 50_000_000L;

	/** For the room the player is in, when its globe stands in another room: the world round that room's globe, or null. */
	private static Payloads.@Nullable Outside beyond;
	private static int beyondFor = -1;

	public static void onBeyond(Payloads.OutsideBeyond payload) {
		beyond = payload.outside().orElse(null);
		beyondFor = payload.room();
	}

	/** The world round the globe of the room the camera's room's globe stands in, or null (it stands in a real world). */
	/**
	 * The other globes in the giant world round the room, each with its room inside, giant like the rest (owner, Dec 10: the
	 * globe beside the hall's on the plaza showed empty glass). The pose is the area's, in its cells; the room's own globe,
	 * the one the player is in, is left out.
	 */
	private static void submitGlobes(Payloads.Outside v, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		com.goldskinmc.pocketglobes.common.sync.RoomSnapshot area = v.area();
		int s = area.size();
		int[] cells = area.holderCells();
		int[] rooms = area.holderRooms();
		if (java.util.Set.of(System.getProperty("pocketglobes.debug.skip", "").split(",")).contains("outsideglobes")) {
			return;
		}
		for (int i = 0; i < cells.length; i++) {
			if (rooms[i] <= 0 || rooms[i] == v.room()) {
				continue;
			}
			MiniatureFrame inner = RoomHolderBlock.frameOf(area.palette().get(area.cells()[cells[i]]));
			if (inner == null) {
				continue;
			}
			int x = cells[i] % s, z = cells[i] / s % s, y = cells[i] / (s * s);
			pose.pushPose();
			pose.translate(x, y, z);
			MiniatureRenderer.submitPlaced(rooms[i], inner, pose, collector, camera);
			pose.popPose();
		}
	}

	/** For tests: where the last outer shell was drawn. */
	public static String shellInfo = "none";

	public static Payloads.@Nullable Outside beyond(int room) {
		return beyondFor == room ? beyond : null;
	}

	/** The area held round the globe of {@code room}: the one the player is in, or the one their room's globe stands in. */
	public static Payloads.@Nullable Outside outsideOf(int room) {
		Payloads.Outside v = view;
		if (v != null && v.room() == room) {
			return v;
		}
		Payloads.Outside b = beyond;
		return b != null && b.room() == room ? b : null;
	}

	/** How far the drawn outside is turned now (a held globe turns with its holder), 0 when it is not. */
	public static float turnNow() {
		Payloads.Outside v = drawn;
		return v != null && v.held() && corner() != null ? yaw() : 0;
	}

	/** The blocks round the globe of the room the player is in, as last sent, or null. */
	public static Payloads.@Nullable Outside current() {
		return view;
	}

	/** The room and its section count the latest bake left out its own blocks for (its snapshot may come after its outside). */
	private static int ownFor, ownSections;

	public static void onOutside(Payloads.Outside payload) {
		Payloads.Outside before = view;
		view = payload;
		if (before != null && before.room() != payload.room()) {
			mesh = null;
			globeMesh = null;
			drawn = null;
			moveFrom = moveTo = null;
			ClientRooms.dropEntities(standIn(before.room()));
			entityOrigin = null;
		}
		boolean same = drawn != null && drawn.min().equals(payload.min());
		var area = payload.area().withRoom(standIn(payload.room()));
		int c = area.size() / 2;
		boolean placed = !payload.held() && RoomHolderBlock.frameOf(area.state(c, c, c)) != null;
		// the globe's block and, for a joined room, its extensions: drawn giant they fall exactly on the room's own shell (owner,
		// Dec 15: a joined room's extensions drawn giant over its own walls, the ground under them showing through)
		RoomShape shape = LeaveHold.shapeOf(payload.room());
		int[] own = new int[shape.sections().length];
		java.util.List<int[]> ownAt = new java.util.ArrayList<>();
		for (int i = 0; i < own.length; i++) {
			int s = shape.sections()[i];
			int x = c + RoomShape.x(s), y = c + RoomShape.y(s), z = c + RoomShape.z(s);
			own[i] = x < 0 || y < 0 || z < 0 || x >= area.size() || y >= area.size() || z >= area.size() ? -1 : area.index(x, y, z);
			ownAt.add(new int[] {x, y, z});
		}
		if (own.length == 0) {
			own = new int[] {area.index(c, c, c)};
			ownAt.add(new int[] {c, c, c});
		}
		ownFor = payload.room();
		ownSections = shape.sections().length;
		// coloured for the biome where the globe stands, not plains (owner, Dec 17: a snowy taiga's fern bright green)
		var outside = OutsideLook.env(payload.room());
		var biome = outside != null ? outside.biome : net.minecraft.world.level.biome.Biomes.PLAINS;
		// the blocks round the globe's own: drawn without their random offset, or giant plants beside it reach into the room
		java.util.BitSet unshifted = new java.util.BitSet();
		int n = area.size();
		for (int[] o : ownAt) {
			int ox = o[0], oy = o[1], oz = o[2];
			for (int dx = -1; dx <= 1; dx++) {
				for (int dy = -1; dy <= 1; dy++) {
					for (int dz = -1; dz <= 1; dz++) {
						int x = ox + dx, y = oy + dy, z = oz + dz;
						if (x >= 0 && y >= 0 && z >= 0 && x < n && y < n && z < n && area.index(x, y, z) >= 0) {
							unshifted.set(area.index(x, y, z));
						}
					}
				}
			}
		}
		var world = RoomMesh.prepare(placed ? area.split(own, false) : area, same ? mesh : null, payload.min(), biome, Boolean.getBoolean("pocketglobes.outsideShifted") ? null : unshifted);
		var globe = placed ? RoomMesh.prepare(area.split(own, true), same ? globeMesh : null, payload.min(), biome) : null;
		bakingFor = payload;
		baking = CompletableFuture.supplyAsync(() -> new Baked(world.get(), globe == null ? null : globe.get()), Util.backgroundExecutor()).exceptionally(e -> {
			PocketGlobes.LOG.error("baking the outside of room {} failed", payload.room(), e);
			return null;
		});
	}

	/**
	 * The area moved on with its globe, or changed: applied to the one last sent (the server diffs against exactly that), then
	 * baked as a whole one is. A diff for another area than this one is dropped (the server sends a whole area after any gap:
	 * leaving the room, another room, another size).
	 */
	public static void onDiff(Payloads.OutsideDiff payload) {
		Payloads.Outside v = view;
		var diff = payload.diff();
		if (v == null || v.room() != payload.room() || !v.min().equals(diff.base()) || !diff.fits(v.area().size())) {
			PocketGlobes.LOG.warn("dropped an outside diff for room {}: it is for {} and this client has {}", payload.room(), diff.base().toShortString(),
					v == null ? "none" : v.room() + " at " + v.min().toShortString());
			return;
		}
		onOutside(new Payloads.Outside(v.room(), v.size(), diff.min(), diff.apply(v.area()), v.held()));
	}

	/** The creatures round the globe: kept as stand-ins under the outside's own id, ticked with the rooms' ones. */
	public static void onEntities(Payloads.OutsideEntities payload) {
		Payloads.Outside v = view;
		if (v == null || v.room() != payload.room()) {
			return;
		}
		if (!payload.origin().equals(entityOrigin)) {
			ClientRooms.dropEntities(standIn(payload.room()));
			entityOrigin = payload.origin();
		}
		ClientRooms.onEntities(new Payloads.Entities(standIn(payload.room()), payload.tick(), payload.entities(), payload.gone(), payload.full()));
	}

	public static void onMove(Payloads.OutsideMove move) {
		Payloads.Outside v = view;
		if (v == null || v.room() != move.room()) {
			return;
		}
		Vec3 to = new Vec3(move.x(), move.y(), move.z());
		Vec3 now = corner();
		yawFrom = now == null ? move.yaw() : yaw();
		yawTo = move.yaw();
		moveFrom = now == null ? to : now;
		moveTo = to;
		moveNanos = System.nanoTime();
	}

	/** How far a held globe is turned now, gliding to the latest move's turn the short way round. */
	private static float yaw() {
		float t = (float) Math.min(1.0, (System.nanoTime() - moveNanos) / (double) GLIDE_NANOS);
		return Mth.rotLerp(t, yawFrom, yawTo);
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

	/** The room whose outside a stand-in id stands for, or -1 for any other id. */
	public static int roomOfStandIn(int id) {
		return id <= -3_000_000 ? -3_000_000 - id : -1;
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
		StringBuilder layers = new StringBuilder();
		if (m != null) {
			for (var layer : net.minecraft.client.renderer.chunk.ChunkSectionLayer.values()) {
				int q = 0;
				for (RoomMesh.Section section : m.sections()) {
					RoomMesh.Layer data = section.layer(layer);
					q += data == null ? 0 : data.vertices() / 4;
				}
				layers.append(' ').append(layer.name().toLowerCase(java.util.Locale.ROOT)).append('=').append(q);
			}
		}
		return "room " + v.room() + " size " + area.size() + " layers" + layers + " quads " + (m == null ? -1 : m.quads()) + " cells " + n + (v.held() ? " held "
				+ (c == null ? "-" : String.format(java.util.Locale.ROOT, "%.2f,%.2f,%.2f", c.x, c.y, c.z)) + " min " + v.min().toShortString()
				+ String.format(java.util.Locale.ROOT, " yaw %.1f to %.1f", c == null ? 0 : yaw(), yawTo) : "");
	}

	public static void clear() {
		if (view != null) {
			ClientRooms.dropEntities(standIn(view.room()));
		}
		entityOrigin = null;
		view = null;
		beyond = null;
		beyondFor = -1;
		drawn = null;
		mesh = null;
		globeMesh = null;
		baking = null;
		bakingFor = null;
		moveFrom = moveTo = null;
		yawFrom = yawTo = 0;
	}

	/** The outside last drawn for a room (its area's place and blocks), or null: stands in for the world flying out. */
	static Payloads.@Nullable Outside drawnFor(int room) {
		Payloads.Outside v = drawn;
		return v != null && v.room() == room && mesh != null ? v : null;
	}

	/** Its baked blocks, in the area's own blocks (the giant scale is only how it is drawn from inside). */
	static @Nullable RoomMesh meshFor(int room) {
		return drawnFor(room) == null ? null : mesh;
	}

	/** The globe's own block alone, baked as {@link #meshFor} is (it leaves it out), or null. */
	static @Nullable RoomMesh globeMeshFor(int room) {
		return drawnFor(room) == null ? null : globeMesh;
	}

	/** Draws the outside while the camera is in the room it belongs to. The pose stack is the world's. */
	/** For tests: the outside left undrawn. */
	public static boolean off;

	/** Dev only, for finding what draws what: {@code -Dpocketglobes.debug.skip=outside} leaves this out. */
	private static final boolean SKIP_OUTSIDE = java.util.Set.of(System.getProperty("pocketglobes.debug.skip", "").split(",")).contains("outside");

	public static void submit(PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		if (SKIP_OUTSIDE) {
			return;
		}
		// the biome where the globe stands may come after its blocks: baked again for it once known
		Payloads.Outside v0 = view;
		RoomMesh m0 = mesh;
		if (v0 != null && m0 != null && baking == null) {
			var outside = OutsideLook.env(v0.room());
			if (outside != null && !outside.biome.equals(m0.biomeKey)) {
				onOutside(v0);
			}
		}
		Minecraft mc = Minecraft.getInstance();
		if (off || view == null || mc.level == null || mc.level.dimension() != PocketGlobes.POCKET) {
			return;
		}
		if (baking != null && baking.isDone()) {
			Baked baked = baking.getNow(null);
			if (baked != null && bakingFor != null && view != null && bakingFor.room() == view.room()) {
				int c = bakingFor.area().size() / 2;
				MiniatureFrame f = bakingFor.held() ? MiniatureFrame.GLOBE : RoomHolderBlock.frameOf(bakingFor.area().state(c, c, c));
				baked.world().worldScale = bakingFor.size() / (f == null ? MiniatureFrame.GLOBE : f).roomWidth();   // drawn giant, fogged as the world
				mesh = baked.world();
				globeMesh = baked.globe();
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
		if (view == v && !v.held() && ownFor == v.room() && baking == null && LeaveHold.shapeOf(v.room()).sections().length != ownSections) {
			onOutside(v);   // the room's shape came after its outside: bake again without its extensions
		}
		int r = v.area().size() / 2;   // the area is centred on the globe
		MiniatureFrame frame = v.held() ? MiniatureFrame.GLOBE : RoomHolderBlock.frameOf(v.area().state(r, r, r));
		if (frame == null) {
			return;
		}
		// the globe's corner, relative to the cube's lowest corner: the cube's middle cell when placed, its holder's hand when held
		Vec3 at = v.held() ? corner() : null;
		double ax = at == null ? r : at.x - v.min().getX();
		double ay = at == null ? r : at.y - v.min().getY();
		double az = at == null ? r : at.z - v.min().getZ();
		// a held globe turns with its holder: the world outside turns the other way about the room's middle
		float turn = at == null ? 0 : yaw();
		PoseStack.Pose mark = pose.last();
		try {
			float k = v.size() / frame.roomWidth();
			double half = v.size() / 2.0;
			float w = frame.roomWidth() / 2;
			pose.pushPose();
			pose.translate(RoomLayout.originX(v.room()) + half - cam.x, RoomLayout.FLOOR_Y + half - cam.y, RoomLayout.originZ(v.room()) + half - cam.z);
			pose.scale(k, k, k);
			if (turn != 0) {
				pose.rotateDegrees(Axis.YP, turn);
			}
			pose.translate(-(frame.roomX() + w + ax), -(frame.roomY() + w + ay), -(frame.roomZ() + w + az));
			OutsideParticles.placing = new OutsideParticles.Placing(v.room(), v.min(), RoomLayout.originX(v.room()) + half, RoomLayout.FLOOR_Y + half,
					RoomLayout.originZ(v.room()) + half, frame.roomX() + w + ax, frame.roomY() + w + ay, frame.roomZ() + w + az, k, turn);
			MiniatureGpu.deferTranslucent();
			if (!java.util.Set.of(System.getProperty("pocketglobes.debug.skip", "").split(",")).contains("outsidemesh")) {
				MiniatureRenderer.submitBlocks(mesh, pose, collector, false, true);
			}
			submitGlobes(v, pose, collector, camera);
			Payloads.Outside outer = beyond(v.room());
			if (outer != null) {
				// the globe stands in another room: that room's glass and frame round it, giant like its blocks
				pose.pushPose();
				pose.translate(RoomLayout.originX(outer.room()) - v.min().getX(), RoomLayout.FLOOR_Y - v.min().getY(),
						RoomLayout.originZ(outer.room()) - v.min().getZ());
				RoomGlass.submitShell(outer.size(), pose, collector);
				shellInfo = String.format(java.util.Locale.ROOT, "room %d min %s outer %d size %d origin %d,%d k %.3f frame %.4f,%.4f,%.4f w %.4f at %.2f,%.2f,%.2f",
						v.room(), v.min().toShortString(), outer.room(), outer.size(), RoomLayout.originX(outer.room()), RoomLayout.originZ(outer.room()), k,
						frame.roomX(), frame.roomY(), frame.roomZ(), frame.roomWidth(), ax, ay, az);
				pose.popPose();
			}
			submitEntities(v, pose, collector, camera);
			SnapshotBlockEntities.submitOutside(v.area(), standIn(v.room()), pose, collector, camera, v.room());
			pose.popPose();
			MiniatureGpu.flushDeferred(collector);
		} catch (Throwable e) {
			MiniatureGpu.flushDeferred(collector);
			PocketGlobes.LOG.error("drawing the outside of room {} failed; dropped", v.room(), e);
			clear();
			MiniatureRenderer.restore(pose, mark);
		}
	}

	/** The creatures round the globe, in the area's blocks under the pose; lit by the area's light where they stand. */
	private static void submitEntities(Payloads.Outside v, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		BlockPos origin = entityOrigin;
		if (origin == null) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		EntityRenderDispatcher dispatcher = mc.getEntityRenderDispatcher();
		float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		int ox = origin.getX() - v.min().getX(), oy = origin.getY() - v.min().getY(), oz = origin.getZ() - v.min().getZ();
		var area = v.area();
		int n = area.size();
		int id = standIn(v.room());
		for (Entity entity : ClientRooms.entities(id)) {
			try {
				EntityRenderState state = dispatcher.extractEntity(entity, partial);
				double x = Mth.lerp(partial, entity.xOld, entity.getX()) + ox;
				double y = Mth.lerp(partial, entity.yOld, entity.getY()) + oy;
				double z = Mth.lerp(partial, entity.zOld, entity.getZ()) + oz;
				int cx = Mth.clamp(Mth.floor(x), 0, n - 1), cy = Mth.clamp(Mth.floor(y + 0.5), 0, n - 1), cz = Mth.clamp(Mth.floor(z), 0, n - 1);
				state.lightCoords = MiniatureSky.entityLight(id, area.blockLight(cx, cy, cz), area.skyLight(cx, cy, cz));
				state.shadowPieces.clear();
				state.shadowRadius = 0;
				state.nameTag = null;
				dispatcher.submit(state, camera, x, y, z, pose, collector);
			} catch (Throwable ignored) {
				// a creature that cannot be drawn outside its level is left out
			}
		}
	}

	/** For tests: how many creature stand-ins the outside has, and their types. */
	public static String describeEntities() {
		Payloads.Outside v = view;
		if (v == null) {
			return "none";
		}
		StringBuilder out = new StringBuilder();
		int n = 0;
		for (Entity entity : ClientRooms.entities(standIn(v.room()))) {
			n++;
			out.append(' ').append(ClientRooms.describe(entity, false).replace(' ', ':'));   // its gear in its own form below
			if (entity instanceof net.minecraft.world.entity.LivingEntity living) {
				StringBuilder worn = new StringBuilder();
				for (var slot : com.goldskinmc.pocketglobes.common.sync.EntitySnap.SLOTS) {
					var stack = living.getItemBySlot(slot);
					if (!stack.isEmpty()) {
						worn.append(worn.isEmpty() ? "" : " ").append(slot.getName()).append('=')
								.append(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath());
					}
				}
				if (!worn.isEmpty()) {
					out.append('(').append(worn).append(')');
				}
			}
		}
		return "creatures " + n + out;
	}

	private OutsideView() {
	}
}
