package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

/**
 * The switch between the two ways of drawing a room's blocks: from vertex buffers kept on the graphics card
 * ({@link MiniatureFeatureRenderer}, {@link GpuRoomMeshes}), or the old way, every vertex written again each frame through
 * a moving-block render type. The GPU way is the default; {@code -Dpocketglobes.gpuMeshes=false} turns it off, and it
 * turns itself off for the session the first time it throws (for shader packs that misbehave with it).
 */
public final class MiniatureGpu {
	/** Hands a node to the frame's collector in the solid or translucent phase; set by the loader layer. */
	public interface Submitter {
		void submit(SubmitNodeCollector collector, MiniatureFeatureRenderer.Submit node, int phase);
	}

	public static @Nullable Submitter submitter;
	private static final boolean ENABLED = !"false".equalsIgnoreCase(System.getProperty("pocketglobes.gpuMeshes"));
	private static volatile boolean failed;
	/** Set when the frame dispatcher made our renderer: nodes submitted before that would have nothing to draw them. */
	static volatile boolean rendererMade;

	public static boolean active() {
		return ENABLED && !failed && rendererMade && submitter != null;
	}

	/** Turns the GPU way off for the session, logging once. */
	public static void fail(String what, Throwable error) {
		if (!failed) {
			failed = true;
			PocketGlobes.LOG.error("{} miniatures on the GPU failed; drawing them the old way for the rest of the session", what, error);
		}
	}

	/** Submits the room's blocks under the pose (room-local blocks); false when the old way must draw them. */
	static boolean submit(RoomMesh mesh, PoseStack pose, SubmitNodeCollector collector) {
		return submit(mesh, pose, collector, false);
	}

	/**
	 * As {@link #submit(RoomMesh, PoseStack, SubmitNodeCollector)}; with {@code early} the translucent layer goes with the
	 * solid ones, drawn before the level's own translucent blocks: the world round a globe seen from inside its room is all
	 * behind the room's glass walls, which write depth as translucent blocks do, and drawn after them its glass, panes and
	 * water were cut away (owner, Dec 11). Every solid and cutout layer is submitted before any translucent one.
	 */
	static boolean submit(RoomMesh mesh, PoseStack pose, SubmitNodeCollector collector, boolean early) {
		return submit(mesh, pose, collector, early, -1);
	}

	/** As above, only the mesh's cube {@code only} ({@code -1}: all): one block of a room's assembly draws its own. */
	static boolean submit(RoomMesh mesh, PoseStack pose, SubmitNodeCollector collector, boolean early, int only) {
		Submitter out = submitter;
		if (!active() || out == null) {
			return false;
		}
		try {
			Matrix4f matrix = new Matrix4f(pose.last().pose());
			RoomMesh.Section[] sections = mesh.sections();
			for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
				for (int i = 0; i < sections.length; i++) {
					if (only >= 0 && i != only) {
						continue;
					}
					RoomMesh.Layer data = sections[i].layer(layer);
					if (data != null && data.vertices() > 0) {
						var node = new MiniatureFeatureRenderer.Submit(matrix, mesh, i, layer, shellLight);
						if (deferred != null && layer == ChunkSectionLayer.TRANSLUCENT) {
							deferred.add(node);
						} else if (layer != ChunkSectionLayer.TRANSLUCENT || early) {
							out.submit(collector, node, SOLID);
						} else {
							// a shaped room's glass is in its mesh, not in the world's terrain as a lone globe's is: drawn with the
							// level's translucent features it came before the world's ice and water and hid them where they stood
							// behind it, showing the ground under them (owner, Dec 15: dirt in a stacked globe on ice)
							out.submit(collector, node, mesh.hasShell ? AFTER_TERRAIN : TRANSLUCENT);
						}
					}
				}
			}
			return true;
		} catch (Throwable e) {
			fail("Submitting", e);
			return false;
		}
	}

	/** The world's light where the globe being drawn stands, for a shaped room's frame and glass (set round its submit). */
	static int shellLight = net.minecraft.util.LightCoordsUtil.FULL_BRIGHT;

	/** Where a node is drawn: with the solid features, the translucent ones, or after the world's translucent blocks. */
	static final int SOLID = 0, TRANSLUCENT = 1, AFTER_TERRAIN = 2;
	/**
	 * After everything solid, before every translucent feature (the room's glass walls among them), in the order submitted:
	 * the game's shadow phase. Drawn with the solid ones, the outside's glass came before the sky boxes of the globes standing
	 * there and hid them (owner, Dec 15: a joined room's thunderstorm beside a small room's globe never showed).
	 */
	static final int BEFORE_TRANSLUCENT = 3;

	/** While the outside view is submitted: the translucent layers held back, in the order they came. */
	private static java.util.@Nullable List<MiniatureFeatureRenderer.Submit> deferred;

	/**
	 * Holds back every translucent layer submitted from now on (the world round a globe seen from inside its room, and the
	 * rooms in the globes standing in it) until {@link #flushDeferred}: drawn with the solid ones as they came, a giant globe's
	 * glass, written before the room drawn inside it, hid that room (owner, Dec 11: other globes showed empty glass).
	 */
	static void deferTranslucent() {
		deferred = new java.util.ArrayList<>();
	}

	/**
	 * Submits the held-back translucent layers after everything solid ({@link #BEFORE_TRANSLUCENT}), before the level's own
	 * translucent blocks (the room's glass walls, which would cut them away), innermost first: a room's water before the glass
	 * of the globe it is in.
	 */
	static void flushDeferred(SubmitNodeCollector collector) {
		var held = deferred;
		deferred = null;
		Submitter out = submitter;
		if (held == null || out == null) {
			return;
		}
		// rooms innermost first; one mesh's cubes farthest first, since they write depth (owner, Dec 15: seen from a joined
		// room, a globe's glass cube came before the ice cube behind it and cut the ice away, the ground under it showing)
		int end = held.size();
		while (end > 0) {
			int start = end - 1;
			RoomMesh mesh = held.get(start).mesh();
			while (start > 0 && held.get(start - 1).mesh() == mesh) {
				start--;
			}
			var group = new java.util.ArrayList<>(held.subList(start, end));
			group.sort(java.util.Comparator.comparingDouble((MiniatureFeatureRenderer.Submit n) -> n.distanceToCameraSq()).reversed());
			for (var node : group) {
				out.submit(collector, node, BEFORE_TRANSLUCENT);
			}
			end = start;
		}
	}

	private MiniatureGpu() {
	}
}
