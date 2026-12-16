package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.RoomShape;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;

/**
 * The frame, floor and glass of one block of a room's assembly (Dec 12: rooms of any shape from sections): the room's shell
 * at 1/16, as the globe's model is for a room of one section, but worked out from the room's shape ({@link RoomShape#kind}),
 * so joined sections show one room: no glass or posts between them, the walls and roof running on across the join, and the
 * post kept at an inner corner. Drawn in room-local blocks (the pose maps them); built once per shape and section.
 */
final class AssemblyShell {
	private static final Identifier SHEET = PocketGlobes.id("textures/block/globe.png");
	/** The globe model's faces on its 64-texel sheet, in the model's 16ths of the sheet (as its JSON has them). */
	private static final float[] POST = {2.5F, 3.5F, 2.75F, 6.0F}, RAIL = {6.25F, 3.5F, 9.25F, 3.75F}, END = {11.75F, 3.5F, 12.0F, 3.75F};
	private static final float[] FLOOR_TOP = {3.5F, 0, 7, 3.5F}, FLOOR_BOTTOM = {0, 0, 3.5F, 3.5F}, FLOOR_SIDE = {2.75F, 3.5F, 6.25F, 3.75F};
	/** The floor drawn from the base's art, as before Dec 13 (for comparisons: {@code -Dpocketglobes.assemblyBaseFloor=true}). */
	private static final boolean DRAW_FLOOR = Boolean.getBoolean("pocketglobes.assemblyBaseFloor");
	private static final float[] GLASS_OUT = {7, 0, 9.5F, 2.5F}, GLASS_IN = {9.5F, 0, 12, 2.5F}, ROOF_OUT = {12, 0, 14.5F, 2.5F}, ROOF_IN = {0, 3.5F, 2.5F, 6};

	/** Dev only, for measuring: {@code -Dpocketglobes.debug.skip=shell} leaves the shell out. */
	private static final boolean SKIP_SHELL = java.util.Arrays.asList(System.getProperty("pocketglobes.debug.skip", "").split(",")).contains("shell");

	/** One block's shell: solid quads (frame and floor) and see-through ones (glass), 9 floats a corner: x y z u v nx ny nz. */
	private record Shell(float[] solid, float[] glass) {
	}

	private static final Map<Object, Shell> CACHE = new LinkedHashMap<>(64, 0.75F, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<Object, Shell> eldest) {
			return size() > 256;
		}
	};

	/** Draws the shell of section {@code section} of {@code shape}; the pose maps room-local blocks, {@code light} lights it. */
	static void submit(RoomShape shape, int section, PoseStack pose, SubmitNodeCollector collector, int light) {
		if (SKIP_SHELL) {
			return;
		}
		Shell shell;
		synchronized (CACHE) {
			shell = CACHE.computeIfAbsent(java.util.List.of(shape, section), k -> build(shape, section));
		}
		if (shell.solid.length > 0) {
			collector.submitCustomGeometry(pose, RenderTypes.entityCutout(SHEET), (p, out) -> write(p, out, shell.solid, light));
		}
		if (shell.glass.length > 0) {
			collector.submitCustomGeometry(pose, glass(), (p, out) -> write(p, out, shell.glass, light));
		}
	}

	/**
	 * A section's shell as quads for the room's mesh (Dec 13: written each frame it cost a 64-section room 8 ms a frame;
	 * baked into the mesh it draws from the graphics card, as the rooms' blocks do): {solid, glass}, 8 floats a corner, x y z
	 * room-local, u v in pixels of the globe's sheet, the normal.
	 */
	static float[][] quads(RoomShape shape, int section) {
		Shell shell;
		synchronized (CACHE) {
			shell = CACHE.computeIfAbsent(java.util.List.of(shape, section), k -> build(shape, section));
		}
		return new float[][] {shell.solid, shell.glass};
	}

	/** The sheet's place on the block atlas, as the mesh's quads point at it. */
	static final Identifier SPRITE = PocketGlobes.id("block/globe");

	private static void write(PoseStack.Pose p, VertexConsumer out, float[] v, int light) {
		for (int i = 0; i < v.length; i += 8) {
			out.addVertex(p, v[i], v[i + 1], v[i + 2]).setColor(0xFFFFFFFF).setUv(v[i + 3] / 16, v[i + 4] / 16).setOverlay(OverlayTexture.NO_OVERLAY)
					.setLight(light).setNormal(p, v[i + 5], v[i + 6], v[i + 7]);
		}
	}

	private static Shell build(RoomShape shape, int section) {
		int x0 = 16 * RoomShape.x(section) - 1, y0 = 16 * RoomShape.y(section) - 1, z0 = 16 * RoomShape.z(section) - 1;
		RoomShape.Kind[] kinds = new RoomShape.Kind[16 * 16 * 16];
		for (int y = 0; y < 16; y++) {
			for (int z = 0; z < 16; z++) {
				for (int x = 0; x < 16; x++) {
					kinds[(y * 16 + z) * 16 + x] = shape.kind(x0 + x, y0 + y, z0 + z);
				}
			}
		}
		List<Float> solid = new ArrayList<>(), glass = new ArrayList<>();
		// the frame: runs of frame blocks, upright first (posts), then along x and z (rails)
		boolean[] used = new boolean[kinds.length];
		for (int y = 0; y < 16; y++) {
			for (int z = 0; z < 16; z++) {
				for (int x = 0; x < 16; x++) {
					int i = (y * 16 + z) * 16 + x;
					if (kinds[i] != RoomShape.Kind.FRAME || used[i]) {
						continue;
					}
					int[] step = {0, 1, 0};
					int n = run(kinds, used, x, y, z, step, RoomShape.Kind.FRAME);
					if (n == 1) {
						step = new int[] {1, 0, 0};
						n = run(kinds, used, x, y, z, step, RoomShape.Kind.FRAME);
					}
					if (n == 1) {
						step = new int[] {0, 0, 1};
						n = run(kinds, used, x, y, z, step, RoomShape.Kind.FRAME);
					}
					for (int k = 0; k < n; k++) {
						used[((y + step[1] * k) * 16 + z + step[2] * k) * 16 + x + step[0] * k] = true;
					}
					float bx = x0 + x, by = y0 + y, bz = z0 + z;
					box(solid, bx, by, bz, bx + 1 + step[0] * (n - 1), by + 1 + step[1] * (n - 1), bz + 1 + step[2] * (n - 1), step[1] == 1 ? POST : RAIL);
				}
			}
		}
		// the floor under the room is its own floor blocks, in the miniature's snapshot (Dec 13: the base's art showed there,
		// unlike the room inside); the floor's edge under the walls is drawn here, as the globe's base is
		for (int y = 0; y < 16; y++) {
			for (int z = 0; z < 16; z++) {
				for (int x = 0; x < 16; x++) {
					int i = (y * 16 + z) * 16 + x;
					if (kinds[i] != RoomShape.Kind.FLOOR || used[i] || !DRAW_FLOOR && shape.room(x0 + x, y0 + y + 1, z0 + z)) {
						continue;
					}
					if (DRAW_FLOOR) {
						int n = run(kinds, used, x, y, z, new int[] {1, 0, 0}, RoomShape.Kind.FLOOR);
						for (int k = 0; k < n; k++) {
							used[i + k] = true;
						}
						floor(solid, x0, z0, x, y0 + y, z, n);
						continue;
					}
					// an edge row: along x, or else along z
					int n = edgeRun(kinds, used, shape, x0, y0, z0, x, y, z, 1, 0);
					boolean alongX = n > 1;
					if (!alongX) {
						n = edgeRun(kinds, used, shape, x0, y0, z0, x, y, z, 0, 1);
					}
					for (int k = 0; k < n; k++) {
						used[(y * 16 + z + (alongX ? 0 : k)) * 16 + x + (alongX ? k : 0)] = true;
					}
					baseEdge(solid, x0, y0 + y, z0, x, z, alongX ? n : 1, alongX ? 1 : n);
				}
			}
		}
		// the glass: a pane through the middle of every glass block, facing the way the room is not
		for (int y = 0; y < 16; y++) {
			for (int z = 0; z < 16; z++) {
				for (int x = 0; x < 16; x++) {
					if (kinds[(y * 16 + z) * 16 + x] != RoomShape.Kind.GLASS) {
						continue;
					}
					int lx = x0 + x, ly = y0 + y, lz = z0 + z;
					// which axis the room is on one side of: the neighbour that way is room
					// goesOn: the wall carries on past this section's low edge along a, and past its top along b (the glass art's
					// lit edge, left and top, kept only where the section's own frame is: Dec 13, owner)
					if (shape.room(lx, ly - 1, lz) || shape.room(lx, ly + 1, lz)) {
						pane(glass, lx, ly, lz, 1, shape.room(lx, ly - 1, lz) ? 1 : -1, x, z, false, false, false);
					} else if (shape.room(lx, ly, lz - 1) || shape.room(lx, ly, lz + 1)) {
						pane(glass, lx, ly, lz, 2, shape.room(lx, ly, lz - 1) ? 1 : -1, x, y, glassAt(kinds, 0, y, z), glassAt(kinds, x, 15, z), glassAt(kinds, 15, y, z));
					} else if (shape.room(lx - 1, ly, lz) || shape.room(lx + 1, ly, lz)) {
						pane(glass, lx, ly, lz, 0, shape.room(lx - 1, ly, lz) ? 1 : -1, z, y, glassAt(kinds, x, y, 0), glassAt(kinds, x, 15, z), glassAt(kinds, x, y, 15));
					}
				}
			}
		}
		return new Shell(toArray(solid), toArray(glass));
	}

	/** How many blocks of {@code kind}, not used yet, run from (x, y, z) along {@code step} within the cube. */
	private static int run(RoomShape.Kind[] kinds, boolean[] used, int x, int y, int z, int[] step, RoomShape.Kind kind) {
		int n = 0;
		while (true) {
			int ax = x + step[0] * n, ay = y + step[1] * n, az = z + step[2] * n;
			if (ax >= 16 || ay >= 16 || az >= 16) {
				return n;
			}
			int i = (ay * 16 + az) * 16 + ax;
			if (kinds[i] != kind || used[i]) {
				return n;
			}
			n++;
		}
	}

	/** A box with every face the same strip of the sheet, stretched along its longest side. */
	private static void box(List<Float> out, float x0, float y0, float z0, float x1, float y1, float z1, float[] uv) {
		boolean upright = uv == POST;
		quad(out, new float[] {x0, y0, z0, x1, y0, z0, x1, y1, z0, x0, y1, z0}, upright ? POST : x1 - x0 > 1.5F ? RAIL : END, 0, 0, -1);
		quad(out, new float[] {x1, y0, z1, x0, y0, z1, x0, y1, z1, x1, y1, z1}, upright ? POST : x1 - x0 > 1.5F ? RAIL : END, 0, 0, 1);
		quad(out, new float[] {x0, y0, z1, x0, y0, z0, x0, y1, z0, x0, y1, z1}, upright ? POST : z1 - z0 > 1.5F ? RAIL : END, -1, 0, 0);
		quad(out, new float[] {x1, y0, z0, x1, y0, z1, x1, y1, z1, x1, y1, z0}, upright ? POST : z1 - z0 > 1.5F ? RAIL : END, 1, 0, 0);
		float[] cap = upright ? END : RAIL;
		quad(out, new float[] {x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1}, cap, 0, 1, 0);
		quad(out, new float[] {x0, y0, z1, x1, y0, z1, x1, y0, z0, x0, y0, z0}, cap, 0, -1, 0);
	}

	/** How many floor blocks under a wall (not under the room) run from cube block (x, y, z) along (dx, 0, dz). */
	private static int edgeRun(RoomShape.Kind[] kinds, boolean[] used, RoomShape shape, int x0, int y0, int z0, int x, int y, int z, int dx, int dz) {
		int n = 0;
		while (x + dx * n < 16 && z + dz * n < 16) {
			int ax = x + dx * n, az = z + dz * n;
			int i = (y * 16 + az) * 16 + ax;
			if (kinds[i] != RoomShape.Kind.FLOOR || used[i] || shape.room(x0 + ax, y0 + y + 1, z0 + az)) {
				return n;
			}
			n++;
		}
		return n;
	}

	/**
	 * Part of the globe's base under the walls: cube blocks (x, z) to (x + nx, z + nz) at room-local height {@code ly}, its
	 * top, bottom and sides from the base's art as the globe's model has it (the art spans the 16 cube blocks).
	 */
	private static void baseEdge(List<Float> out, int x0, int ly, int z0, int x, int z, int nx, int nz) {
		float lx0 = x0 + x, lx1 = lx0 + nx, lz0 = z0 + z, lz1 = lz0 + nz, y0 = ly, y1 = ly + 1;
		float[] top = part(FLOOR_TOP, x / 16F, (x + nx) / 16F, z / 16F, (z + nz) / 16F);
		float[] bottom = part(FLOOR_BOTTOM, x / 16F, (x + nx) / 16F, z / 16F, (z + nz) / 16F);
		float[] sideX = part(FLOOR_SIDE, x / 16F, (x + nx) / 16F, 0, 1), sideZ = part(FLOOR_SIDE, z / 16F, (z + nz) / 16F, 0, 1);
		quad(out, new float[] {lx0, y1, lz0, lx0, y1, lz1, lx1, y1, lz1, lx1, y1, lz0}, top, 0, 1, 0);
		quad(out, new float[] {lx0, y0, lz1, lx0, y0, lz0, lx1, y0, lz0, lx1, y0, lz1}, bottom, 0, -1, 0);
		quad(out, new float[] {lx0, y0, lz0, lx1, y0, lz0, lx1, y1, lz0, lx0, y1, lz0}, sideX, 0, 0, -1);
		quad(out, new float[] {lx1, y0, lz1, lx0, y0, lz1, lx0, y1, lz1, lx1, y1, lz1}, sideX, 0, 0, 1);
		quad(out, new float[] {lx0, y0, lz1, lx0, y0, lz0, lx0, y1, lz0, lx0, y1, lz1}, sideZ, -1, 0, 0);
		quad(out, new float[] {lx1, y0, lz0, lx1, y0, lz1, lx1, y1, lz1, lx1, y1, lz0}, sideZ, 1, 0, 0);
	}

	/** A row of floor from cube block (x, z), {@code n} long along x, at room-local height {@code ly}: the base's texture, per section. */
	private static void floor(List<Float> out, int x0, int z0, int x, int ly, int z, int n) {
		float lx0 = x0 + x, lx1 = lx0 + n, lz0 = z0 + z, lz1 = lz0 + 1, y0 = ly, y1 = ly + 1;
		// the base's top spans the whole block (16 cube blocks): each row takes its part of it
		float[] top = part(FLOOR_TOP, x / 16F, (x + n) / 16F, z / 16F, (z + 1) / 16F);
		float[] bottom = part(FLOOR_BOTTOM, x / 16F, (x + n) / 16F, z / 16F, (z + 1) / 16F);
		quad(out, new float[] {lx0, y1, lz0, lx0, y1, lz1, lx1, y1, lz1, lx1, y1, lz0}, top, 0, 1, 0);
		quad(out, new float[] {lx0, y0, lz1, lx0, y0, lz0, lx1, y0, lz0, lx1, y0, lz1}, bottom, 0, -1, 0);
		quad(out, new float[] {lx0, y0, lz0, lx1, y0, lz0, lx1, y1, lz0, lx0, y1, lz0}, FLOOR_SIDE, 0, 0, -1);
		quad(out, new float[] {lx1, y0, lz1, lx0, y0, lz1, lx0, y1, lz1, lx1, y1, lz1}, FLOOR_SIDE, 0, 0, 1);
		quad(out, new float[] {lx0, y0, lz1, lx0, y0, lz0, lx0, y1, lz0, lx0, y1, lz1}, END, -1, 0, 0);
		quad(out, new float[] {lx1, y0, lz0, lx1, y0, lz1, lx1, y1, lz1, lx1, y1, lz0}, END, 1, 0, 0);
	}

	/**
	 * One glass block's pane, through its middle across {@code axis} (0 x, 1 y, 2 z), both faces: the outer one's texture
	 * on the side away from the room ({@code toward} -1 or 1 along the axis is where the room is not... the sign of the room
	 * side), the inner one's on the room's side. {@code a, b}: the block's place in its cube along the pane's two axes, which
	 * picks its part of the globe's glass (14 blocks of the 16 show the texture; the shell's own blocks its edge).
	 */
	private static void pane(List<Float> out, int lx, int ly, int lz, int axis, int roomSide, int a, int b, boolean goesOnLow, boolean goesOnTop,
			boolean goesOnHigh) {
		// the cell's share of the pane's 14 blocks along its two axes; a join's own blocks take one block's width of
		// plain glass (Dec 13, owner: a fifth of the art there squashed its streaks), from texels with no streak:
		// the art's columns 4-5, and on walls its rows 6-7 (counted from the top)
		float a0 = (a - 1) / 14F, a1 = a / 14F, b0 = (b - 1) / 14F, b1 = b / 14F;
		if (a == 0 || a == 15) {
			a0 = PLAIN_U;
			a1 = PLAIN_U + 1 / 14F;
		}
		if (b == 0 || b == 15) {
			b0 = axis == 1 ? PLAIN_U : PLAIN_B;
			b1 = b0 + 1 / 14F;
		}
		float m;
		switch (axis) {
			case 1 -> {   // roof: up faces u along x, v along z; down faces v the other way (as a model's faces are)
				m = ly + 0.5F;
				float[] v = {lx, m, lz, lx + 1, m, lz, lx + 1, m, lz + 1, lx, m, lz + 1};
				float[] up = part(roomSide > 0 ? ROOF_OUT : ROOF_IN, a0, a1, b1, b0);
				float[] down = part(roomSide > 0 ? ROOF_IN : ROOF_OUT, a0, a1, 1 - b1, 1 - b0);
				quad(out, v, up, 0, 1, 0);
				quad(out, v, down, 0, -1, 0);
			}
			case 2 -> {   // a wall across z: a south face's u runs along x, a north face's back along it
				m = lz + 0.5F;
				float[] v = {lx, ly, m, lx + 1, ly, m, lx + 1, ly + 1, m, lx, ly + 1, m};
				float[] south = wallPart(roomSide > 0 ? GLASS_OUT : GLASS_IN, a0, a1, b0, b1, false, roomSide > 0, goesOnLow, goesOnHigh, goesOnTop);
				float[] north = wallPart(roomSide > 0 ? GLASS_IN : GLASS_OUT, a0, a1, b0, b1, true, roomSide < 0, goesOnLow, goesOnHigh, goesOnTop);
				quad(out, v, south, 0, 0, 1);
				quad(out, v, north, 0, 0, -1);
			}
			default -> {   // a wall across x: a west face's u runs along z, an east face's back along it
				m = lx + 0.5F;
				float[] v = {m, ly, lz, m, ly, lz + 1, m, ly + 1, lz + 1, m, ly + 1, lz};
				float[] east = wallPart(roomSide > 0 ? GLASS_OUT : GLASS_IN, a0, a1, b0, b1, true, roomSide > 0, goesOnLow, goesOnHigh, goesOnTop);
				float[] west = wallPart(roomSide > 0 ? GLASS_IN : GLASS_OUT, a0, a1, b0, b1, false, roomSide < 0, goesOnLow, goesOnHigh, goesOnTop);
				quad(out, v, east, 1, 0, 0);
				quad(out, v, west, -1, 0, 0);
			}
		}
	}

	/**
	 * A wall cell's part of the glass art, as the globe model's face has it: {@code back}, the face's u runs against the
	 * axis; the art's top along the top. On the outer face, its lit left and top edges are left out where the wall runs on
	 * past them into another section (Dec 13, owner).
	 */
	private static float[] wallPart(float[] art, float a0, float a1, float b0, float b1, boolean back, boolean outer, boolean goesOnLow,
			boolean goesOnHigh, boolean goesOnTop) {
		float u0 = back ? 1 - a0 : a0, u1 = back ? 1 - a1 : a1;
		float v0 = 1 - b0, v1 = 1 - b1;   // v0: the cell's bottom edge
		if (outer) {
			boolean leftGoesOn = back ? goesOnHigh : goesOnLow;   // where u is 0
			if (leftGoesOn) {
				u0 = EDGE + u0 * (1 - EDGE);
				u1 = EDGE + u1 * (1 - EDGE);
			}
			if (goesOnTop) {
				v0 = EDGE + v0 * (1 - EDGE);
				v1 = EDGE + v1 * (1 - EDGE);
			}
		}
		// part takes (u at the low end, v at the top, u at the high end, v at the bottom): quad puts uv[3] at the first corner
		return part(art, u0, u1, v1, v0);
	}

	/** One texel of the glass art's 10: its lit edge. */
	private static final float EDGE = 0.1F;
	/** Where a join cell takes its plain glass: across, the art's columns 4-5; up a wall, its rows 6-7 from the top. */
	private static final float PLAIN_U = 0.45F, PLAIN_B = 0.28F;

	/** Whether the cube's block at (x, y, z) is glass (the wall runs on through the shell there). */
	private static boolean glassAt(RoomShape.Kind[] kinds, int x, int y, int z) {
		return kinds[(y * 16 + z) * 16 + x] == RoomShape.Kind.GLASS;
	}

	/** The part {@code (a0..a1, b0..b1)} (fractions) of a sheet rectangle. */
	private static float[] part(float[] uv, float a0, float a1, float b0, float b1) {
		return new float[] {uv[0] + (uv[2] - uv[0]) * a0, uv[1] + (uv[3] - uv[1]) * b0, uv[0] + (uv[2] - uv[0]) * a1, uv[1] + (uv[3] - uv[1]) * b1};
	}

	/**
	 * A quad (corners in order) facing along the normal, its winding turned to match; the texture's u along the first edge,
	 * v along the last.
	 */
	private static void quad(List<Float> out, float[] v, float[] uv, float nx, float ny, float nz) {
		float ax = v[3] - v[0], ay = v[4] - v[1], az = v[5] - v[2];
		float bx = v[9] - v[0], by = v[10] - v[1], bz = v[11] - v[2];
		float cx = ay * bz - az * by, cy = az * bx - ax * bz, cz = ax * by - ay * bx;
		boolean flip = cx * nx + cy * ny + cz * nz < 0;
		float[][] tex = {{uv[0], uv[3]}, {uv[2], uv[3]}, {uv[2], uv[1]}, {uv[0], uv[1]}};
		for (int k = 0; k < 4; k++) {
			int i = flip ? 3 - k : k;
			out.add(v[i * 3]);
			out.add(v[i * 3 + 1]);
			out.add(v[i * 3 + 2]);
			out.add(tex[i][0]);
			out.add(tex[i][1]);
			out.add(nx);
			out.add(ny);
			out.add(nz);
		}
	}

	private static float[] toArray(List<Float> list) {
		float[] a = new float[list.size()];
		for (int i = 0; i < a.length; i++) {
			a[i] = list.get(i);
		}
		return a;
	}

	/**
	 * The shell's glass: as {@code entityTranslucent}, but writing no depth. Glass is drawn with the other custom geometry,
	 * before the rooms' translucent blocks, and writing depth it hid the water and glass of the section behind it (Dec 13).
	 * A room's own glass too (Dec 16): see-through particles are drawn after it, and the giant view's campfire smoke behind
	 * the glass was hidden.
	 */
	private static net.minecraft.client.renderer.rendertype.@org.jspecify.annotations.Nullable RenderType glassType;

	static net.minecraft.client.renderer.rendertype.RenderType glass() {
		if (glassType == null) {
			var pipeline = com.mojang.renderpearl.api.pipeline.RenderPipeline.builder(net.minecraft.client.renderer.RenderPipelines.ENTITY_SNIPPET)
					.withLocation(PocketGlobes.id("pipeline/assembly_glass")).withShaderDefine("ALPHA_CUTOUT", 0.1F).withShaderDefine("PER_FACE_LIGHTING")
					.withBindGroupLayout(net.minecraft.client.renderer.BindGroupLayouts.SAMPLER1)
					.withColorTargetState(new com.mojang.renderpearl.api.pipeline.ColorTargetState(com.mojang.renderpearl.api.pipeline.BlendFunction.TRANSLUCENT))
					.withCull(false).withDepthStencilState(new com.mojang.renderpearl.api.pipeline.DepthStencilState(
							com.mojang.renderpearl.api.pipeline.DepthStencilState.DEFAULT.depthTest(), false))
					.build();
			glassType = net.minecraft.client.renderer.rendertype.RenderType.create("pocketglobes_assembly_glass",
					net.minecraft.client.renderer.rendertype.RenderSetup.builder(pipeline).withTexture("Sampler0", SHEET).useLightmap().useOverlay()
							.sortOnUpload().createRenderSetup());
		}
		return glassType;
	}

	private AssemblyShell() {
	}
}
