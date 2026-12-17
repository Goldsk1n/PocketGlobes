package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.sync.RoomSnapshot;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.QuadInstance;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.BlockQuadOutput;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.FluidRenderer;
import net.minecraft.client.renderer.block.FluidStateModelSet;
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

/**
 * A room baked into vertices per render layer, in room-local blocks, with its own light baked in, in cubes of
 * {@link #SECTION} blocks ({@link Section}): a change bakes again only the cubes it touches. Uploaded to the
 * graphics card ({@link GpuRoomMeshes}) and drawn from there with vanilla's block pipelines under each globe's transform;
 * with that off ({@link MiniatureGpu}), the renderer replays it each frame through a vanilla moving-block render type.
 * Shader packs treat both as they treat moving pistons. Baked again only when the room's snapshot changes or resources
 * reload.
 */
public final class RoomMesh {
	/** One layer's vertices: 5 floats (x, y, z, u, v) and 3 ints (colour, light, packed normal) each. */
	public static final class Layer {
		/**
		 * Quads are grouped by the way they face: {@link #BUCKETS} groups, the six axis directions in {@code Direction} order
		 * (down, up, north, south, west, east), then quads facing no axis exactly (plants' crosses, rotated parts), which
		 * always draw. A globe draws only the groups that can face its camera (GPU way).
		 */
		public static final int BUCKETS = 7;
		float[] floats = new float[5 * 256];
		int[] ints = new int[3 * 256];
		int vertices;
		/**
		 * The first quad of each group, and the end of the room's own quads: {@code BUCKETS + 1} entries. A shaped room's
		 * frame and glass follow them, to the layer's end: they are drawn in the light where the globe stands, not the room's
		 * (owner, Dec 16: a joined room's frame drew dark and blue at night beside a lone globe's).
		 */
		final int[] bucketStart = new int[BUCKETS + 1];

		void add(float x, float y, float z, float u, float v, int color, int light, int normal) {
			if (vertices * 5 + 5 > floats.length) {
				floats = Arrays.copyOf(floats, floats.length * 2);
				ints = Arrays.copyOf(ints, ints.length * 2);
			}
			int f = vertices * 5;
			floats[f] = x;
			floats[f + 1] = y;
			floats[f + 2] = z;
			floats[f + 3] = u;
			floats[f + 4] = v;
			int i = vertices * 3;
			ints[i] = color;
			ints[i + 1] = light;
			ints[i + 2] = normal;
			vertices++;
		}

		public int vertices() {
			return vertices;
		}

		/** Positions and texture corners, 5 floats a vertex (for the chunk-mesh spike). */
		public float[] floats() {
			return floats;
		}

		/** Colour, light and packed normal, 3 ints a vertex. */
		public int[] ints() {
			return ints;
		}

		/** The first quad of group {@code bucket}; {@code bucketStart(BUCKETS)} is the quad count. */
		public int bucketStart(int bucket) {
			return bucketStart[bucket];
		}

		/** Appends every vertex of {@code other} (one group's quads). */
		void append(Layer other) {
			int need = vertices + other.vertices;
			if (need * 5 > floats.length) {
				int cap = Math.max(need, floats.length / 5 * 2);
				floats = Arrays.copyOf(floats, cap * 5);
				ints = Arrays.copyOf(ints, cap * 3);
			}
			System.arraycopy(other.floats, 0, floats, vertices * 5, other.vertices * 5);
			System.arraycopy(other.ints, 0, ints, vertices * 3, other.vertices * 3);
			vertices = need;
		}

		/** Writes the layer under a pose (camera-relative, scaled), as the custom geometry callback asks. */
		public void write(PoseStack.Pose pose, VertexConsumer out) {
			write(pose, out, 0, vertices, -1);
		}

		/** The vertices {@code from} to {@code to}; {@code light} at or above 0 in place of each vertex's own. */
		public void write(PoseStack.Pose pose, VertexConsumer out, int from, int to, int light) {
			Matrix4f m = pose.pose();
			Matrix3f n = pose.normal();
			float m00 = m.m00(), m01 = m.m01(), m02 = m.m02(), m10 = m.m10(), m11 = m.m11(), m12 = m.m12();
			float m20 = m.m20(), m21 = m.m21(), m22 = m.m22(), m30 = m.m30(), m31 = m.m31(), m32 = m.m32();
			int overlay = OverlayTexture.NO_OVERLAY;
			for (int v = from; v < to; v++) {
				int f = v * 5;
				int i = v * 3;
				float x = floats[f], y = floats[f + 1], z = floats[f + 2];
				float px = m00 * x + m10 * y + m20 * z + m30;
				float py = m01 * x + m11 * y + m21 * z + m31;
				float pz = m02 * x + m12 * y + m22 * z + m32;
				int packed = ints[i + 2];
				float nx = (byte) packed / 127f, ny = (byte) (packed >> 8) / 127f, nz = (byte) (packed >> 16) / 127f;
				float tx = n.m00() * nx + n.m10() * ny + n.m20() * nz;
				float ty = n.m01() * nx + n.m11() * ny + n.m21() * nz;
				float tz = n.m02() * nx + n.m12() * ny + n.m22() * nz;
				float len = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
				if (len > 0) {
					tx /= len;
					ty /= len;
					tz /= len;
				}
				out.addVertex(px, py, pz, ints[i], floats[f + 3], floats[f + 4], overlay, light >= 0 ? light : ints[i + 1], tx, ty, tz);
			}
		}

		/**
		 * Writes the layer in room-local blocks for an upload to the graphics card, with the room's light table baked into the
		 * colours at full light (as {@link MiniatureSky#relit} does per frame), or with its raw light when the table is null.
		 */
		void replay(VertexConsumer out, float @Nullable [] table, float scale) {
			int overlay = OverlayTexture.NO_OVERLAY;
			int shellFrom = bucketStart[BUCKETS] * 4;
			for (int v = 0; v < vertices; v++) {
				int f = v * 5;
				int i = v * 3;
				int color = ints[i], light = ints[i + 1], packed = ints[i + 2];
				if (v >= shellFrom) {
					light = LightCoordsUtil.FULL_BRIGHT;   // the shell: lit per globe at draw time (MiniatureFeatureRenderer)
				} else if (table != null) {
					color = MiniatureSky.relitColour(table, color, light);
					light = LightCoordsUtil.FULL_BRIGHT;
				}
				out.addVertex(floats[f] * scale, floats[f + 1] * scale, floats[f + 2] * scale, color, floats[f + 3], floats[f + 4], overlay, light,
						(byte) packed / 127f,
						(byte) (packed >> 8) / 127f, (byte) (packed >> 16) / 127f);
			}
		}
	}

	/** Rooms are baked in cubes of this many blocks, as vanilla compiles chunk sections: a change re-bakes only its cubes. */
	public static final int SECTION = 16;

	/**
	 * One cube of the room ({@link #SECTION} blocks a side, or the whole room when smaller), its layers in room-local
	 * blocks. Never changed once baked: a bake that leaves a cube alone hands the same object on, and its buffers on the
	 * graphics card with it ({@link GpuRoomMeshes}).
	 */
	public static final class Section {
		public final int x0, y0, z0, span;
		private final Map<ChunkSectionLayer, Layer> layers;

		Section(int x0, int y0, int z0, int span, Map<ChunkSectionLayer, Layer> layers) {
			this.x0 = x0;
			this.y0 = y0;
			this.z0 = z0;
			this.span = span;
			this.layers = layers;
		}

		public @Nullable Layer layer(ChunkSectionLayer layer) {
			return layers.get(layer);
		}
	}

	public final int room;
	/**
	 * 0 for a miniature; otherwise the scale this mesh is drawn at as part of the world round the camera (the outside seen
	 * from inside a room), which the graphics card's copy bakes into its corners so the world's own fog measures real
	 * distances. Set before it is first drawn, and never changed.
	 */
	public volatile float worldScale;
	public final int version;
	public final int size;
	/** Cubes along each axis (one for a room of one section), and the room-local block of the snapshot's cell 0. */
	public final int perX, perY, perZ, boxX, boxY, boxZ;
	/** The time the last bake took: the changed cubes only. */
	public final long bakeNanos;
	/** How many cubes that bake made again (the rest came from the mesh before). */
	public final int sectionsBaked;
	/** The block models it was baked from: a resource reload makes new ones, and the room is baked again. */
	final BlockStateModelSet models;
	/** The snapshot it was baked from, to find the cubes the next snapshot changes. */
	final RoomSnapshot snapshot;
	private final Section[] sections;

	private RoomMesh(RoomSnapshot snapshot, BlockStateModelSet models, Section[] sections, long bakeNanos, int sectionsBaked) {
		this.room = snapshot.room();
		this.version = snapshot.version();
		this.size = snapshot.size();
		this.perX = perSide(snapshot.sx());
		this.perY = perSide(snapshot.sy());
		this.perZ = perSide(snapshot.sz());
		this.boxX = snapshot.boxX();
		this.boxY = snapshot.boxY();
		this.boxZ = snapshot.boxZ();
		this.snapshot = snapshot;
		this.models = models;
		this.sections = sections;
		this.bakeNanos = bakeNanos;
		this.sectionsBaked = sectionsBaked;
	}

	public Section[] sections() {
		return sections;
	}

	/** The index of cube (cx, cy, cz) in {@link #sections}, or -1 outside the mesh. */
	public int sectionIndex(int cx, int cy, int cz) {
		return cx < 0 || cy < 0 || cz < 0 || cx >= perX || cy >= perY || cz >= perZ ? -1 : (cy * perZ + cz) * perX + cx;
	}

	public int quads() {
		int n = 0;
		for (Section section : sections) {
			for (Layer layer : section.layers.values()) {
				n += layer.vertices / 4;
			}
		}
		return n;
	}

	/** Cubes along one side. */
	private static int perSide(int size) {
		return Math.max(1, (size + SECTION - 1) / SECTION);
	}

	/**
	 * The cubes a change from {@code before} to {@code after} touches: those holding a changed cell (block or light) or one
	 * of its neighbours, since a block's faces and smooth light depend on the blocks round it. Null when everything must be
	 * baked (no mesh before, another size).
	 */
	static boolean @Nullable [] changedSections(@Nullable RoomSnapshot before, RoomSnapshot after) {
		if (before == null || before.size() != after.size() || !java.util.Arrays.equals(before.shape(), after.shape())) {
			return null;
		}
		int sx = after.sx(), sy = after.sy(), sz = after.sz(), px = perSide(sx), py = perSide(sy), pz = perSide(sz);
		boolean[] dirty = new boolean[px * py * pz];
		int[] cb = before.cells(), ca = after.cells();
		byte[] lb = before.light(), la = after.light();
		var pb = before.palette();
		var pa = after.palette();
		for (int i = 0; i < ca.length; i++) {
			if (la[i] == lb[i] && pa.get(ca[i]) == pb.get(cb[i])) {
				continue;
			}
			int x = after.cellX(i), z = after.cellZ(i), y = after.cellY(i);
			for (int dy = -1; dy <= 1; dy++) {
				for (int dz = -1; dz <= 1; dz++) {
					for (int dx = -1; dx <= 1; dx++) {
						int nx = x + dx, ny = y + dy, nz = z + dz;
						if (nx >= 0 && ny >= 0 && nz >= 0 && nx < sx && ny < sy && nz < sz) {
							dirty[(ny / SECTION * pz + nz / SECTION) * px + nx / SECTION] = true;
						}
					}
				}
			}
		}
		return dirty;
	}

	/**
	 * Gathers what a bake needs from the game on the render thread, and gives the bake itself, which may run on any thread
	 * (it reads only the snapshot, baked models and colours, as vanilla's section compiler does), fluids included.
	 */
	public static java.util.function.Supplier<RoomMesh> prepare(RoomSnapshot snapshot, @Nullable RoomMesh before) {
		int room = snapshot.room();
		return prepare(snapshot, before, room > 0 ? new BlockPos(RoomLayout.originX(room) + snapshot.boxX(), RoomLayout.FLOOR_Y + snapshot.boxY(),
				RoomLayout.originZ(room) + snapshot.boxZ()) : BlockPos.ZERO, roomBiome(room));
	}

	/** The biome a room's miniature is coloured for: the room's own (plains until its environment came). */
	public static ResourceKey<Biome> roomBiome(int room) {
		var env = room > 0 ? com.goldskinmc.pocketglobes.common.env.RoomEnvs.CLIENT.get(room) : null;
		return env == null ? Biomes.PLAINS : env.biome;
	}

	/**
	 * As {@link #prepare(RoomSnapshot, RoomMesh)}, with the world place of the snapshot's corner: blocks pick their model's
	 * random variant (grass's turned tops) by where they really are, so a room's miniature and the world round a globe look
	 * block for block as the real ones do (flying into a globe, the room's blocks stand in for its chunks).
	 */
	public static java.util.function.Supplier<RoomMesh> prepare(RoomSnapshot snapshot, @Nullable RoomMesh before, BlockPos seedOrigin) {
		return prepare(snapshot, before, seedOrigin, Biomes.PLAINS);
	}

	public static java.util.function.Supplier<RoomMesh> prepare(RoomSnapshot snapshot, @Nullable RoomMesh before, BlockPos seedOrigin,
			ResourceKey<Biome> biomeKey) {
		return prepare(snapshot, before, seedOrigin, biomeKey, null);
	}

	/**
	 * As above; the blocks at {@code unshifted} (snapshot indices) leave out their model's random offset: the giant world's
	 * plants next to a globe, which shifted up to a quarter block, 4 blocks at the giant scale, reached through the room's
	 * glass (owner, Dec 17: a snowy taiga's fern inside the room).
	 */
	public static java.util.function.Supplier<RoomMesh> prepare(RoomSnapshot snapshot, @Nullable RoomMesh before, BlockPos seedOrigin,
			ResourceKey<Biome> biomeKey, java.util.@Nullable BitSet unshifted) {
		Minecraft mc = Minecraft.getInstance();
		Biome biome = mc.level == null ? null : mc.level.registryAccess().lookupOrThrow(Registries.BIOME).get(biomeKey)
				.or(() -> mc.level.registryAccess().lookupOrThrow(Registries.BIOME).get(Biomes.PLAINS)).map(h -> h.value()).orElse(null);
		var models = mc.getModelManager().getBlockStateModelSet();
		var fluids = mc.getModelManager().getFluidStateModelSet();
		boolean ao = mc.options.ambientOcclusion().get();
		boolean cutoutLeaves = mc.options.cutoutLeaves().get();
		var colors = mc.getBlockColors();
		// cubes of the mesh before are kept only when it was baked with the same models and settings' look (a reload or
		// another smooth-light setting bakes everything)
		RoomMesh keep = before != null && before.models == models && before.ao == ao && before.cutoutLeaves == cutoutLeaves
				&& before.seedOrigin.equals(seedOrigin) && before.biomeKey.equals(biomeKey) ? before : null;
		BlockPos origin = seedOrigin.immutable();
		net.minecraft.client.renderer.texture.TextureAtlasSprite shell = !snapshot.shaped() || NO_SHELL ? null
				: mc.getAtlasManager().getAtlasOrThrow(net.minecraft.data.AtlasIds.BLOCKS).getSprite(AssemblyShell.SPRITE);
		LONE_FLOOR = mc.getAtlasManager().getAtlasOrThrow(net.minecraft.data.AtlasIds.BLOCKS).getSprite(com.goldskinmc.pocketglobes.common.PocketGlobes.id("block/room_floor_top"));
		return () -> {
			RoomMesh mesh = bake(snapshot, keep, biome, models, fluids, ao, cutoutLeaves, colors, origin, shell, unshifted);
			mesh.biomeKey = biomeKey;
			return mesh;
		};
	}

	/** The look settings it was baked with. */
	private boolean ao, cutoutLeaves;
	/** The biome its grass, leaves and water were coloured for: the room's, and baked again when it changes. */
	ResourceKey<Biome> biomeKey = Biomes.PLAINS;
	/** Where the snapshot's corner is in the world, for the blocks' random variants. */
	private BlockPos seedOrigin = BlockPos.ZERO;

	/** For comparisons: {@code -Dpocketglobes.shellEachFrame=true} writes a shaped room's frame and glass every frame, as before. */
	static final boolean NO_SHELL = Boolean.getBoolean("pocketglobes.shellEachFrame");

	/** Whether this mesh holds its room's frame and glass (a shaped room's, baked with the blocks). */
	public boolean hasShell;

	private static RoomMesh bake(RoomSnapshot snapshot, @Nullable RoomMesh before, Biome biome, BlockStateModelSet models, FluidStateModelSet fluids,
			boolean ao, boolean cutoutLeaves, net.minecraft.client.color.block.BlockColors colors, BlockPos seedOrigin,
			net.minecraft.client.renderer.texture.@Nullable TextureAtlasSprite shell, java.util.@Nullable BitSet unshifted) {
		long t0 = System.nanoTime();
		SnapshotGetter getter = new SnapshotGetter(snapshot, biome, seedOrigin);
		ModelBlockRenderer renderer = new ModelBlockRenderer(ao, true, colors);
		FluidRenderer fluidRenderer = new FluidRenderer(fluids);
		int px = perSide(snapshot.sx()), py = perSide(snapshot.sy()), pz = perSide(snapshot.sz());
		int span = Math.min(SECTION, Math.max(snapshot.sx(), Math.max(snapshot.sy(), snapshot.sz())));
		boolean[] dirty = changedSections(before == null ? null : before.snapshot, snapshot);
		Section[] sections = new Section[px * py * pz];
		int baked = 0;
		for (int sy = 0; sy < py; sy++) {
			for (int sz = 0; sz < pz; sz++) {
				for (int sx = 0; sx < px; sx++) {
					int index = (sy * pz + sz) * px + sx;
					if (dirty != null && !dirty[index]) {
						sections[index] = before.sections[index];
						continue;
					}
					if (!snapshot.hasCube(sx, sy, sz)) {
						// a shaped room's box cube no section is in: nothing to bake (Dec 13: rooms cost by their sections)
						sections[index] = new Section(sx * span, sy * span, sz * span, span, new EnumMap<>(ChunkSectionLayer.class));
						continue;
					}
					sections[index] = bakeSection(snapshot, getter, renderer, fluidRenderer, models, cutoutLeaves, sx * span, sy * span, sz * span, span,
							seedOrigin, shell, unshifted);
					baked++;
				}
			}
		}
		RoomMesh mesh = new RoomMesh(snapshot, models, sections, System.nanoTime() - t0, baked);
		mesh.ao = ao;
		mesh.cutoutLeaves = cutoutLeaves;
		mesh.seedOrigin = seedOrigin;
		mesh.hasShell = shell != null;
		return mesh;
	}

	private static Section bakeSection(RoomSnapshot snapshot, SnapshotGetter getter, ModelBlockRenderer renderer, FluidRenderer fluidRenderer,
			BlockStateModelSet models, boolean cutoutLeaves, int x0, int y0, int z0, int span, BlockPos seedOrigin,
			net.minecraft.client.renderer.texture.@Nullable TextureAtlasSprite shell, java.util.@Nullable BitSet unshifted) {
		BlockPos.MutableBlockPos world = new BlockPos.MutableBlockPos();
		Map<ChunkSectionLayer, Layer[]> parts = new EnumMap<>(ChunkSectionLayer.class);
		BlockQuadOutput out = (x, y, z, quad, instance) -> put(parts, quad.materialInfo().layer(), x, y, z, quad, instance);
		BlockQuadOutput solid = (x, y, z, quad, instance) -> put(parts, ChunkSectionLayer.SOLID, x, y, z, quad, instance);
		// the fluid renderer writes vertices within a 16-block chunk section (block position & 15), as the cubes here are
		FluidRenderer.Output fluidOut = layer -> new FluidSink(parts, layer, x0 & ~15, y0 & ~15, z0 & ~15);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		int x1 = Math.min(x0 + span, snapshot.sx()), y1 = Math.min(y0 + span, snapshot.sy()), z1 = Math.min(z0 + span, snapshot.sz());
		for (int y = y0; y < y1; y++) {
			for (int z = z0; z < z1; z++) {
				for (int x = x0; x < x1; x++) {
					BlockState state = snapshot.state(x, y, z);
					if (state.isAir()) {
						continue;
					}
					pos.set(x, y, z);
					FluidState fluid = state.getFluidState();
					if (!fluid.isEmpty()) {
						fluidRenderer.tesselate(getter, pos, fluidOut, state, fluid);
					}
					if (state.getRenderShape() != RenderShape.MODEL) {
						continue;
					}
					BlockQuadOutput to = ModelBlockRenderer.forceOpaque(cutoutLeaves, state) ? solid : out;
					if (unshifted != null && unshifted.get(snapshot.index(x, y, z))) {
						BlockQuadOutput shifted = to;
						int bx = x, by = y, bz = z;
						to = (fx, fy, fz, quad, instance) -> shifted.put(bx, by, bz, quad, instance);
					}
					renderer.tesselateBlock(to, x, y, z, getter, pos, state, models.get(state), state.getSeed(world.setWithOffset(seedOrigin, x, y, z)));
				}
			}
		}
		Map<ChunkSectionLayer, Layer> shellParts = new EnumMap<>(ChunkSectionLayer.class);
		if (shell != null) {
			addShell(shellParts, snapshot, x0, y0, z0, shell);
		}
		if (!snapshot.shaped() && y0 == 0 && LONE_FLOOR != null && !BASE_FLOOR) {
			addLoneFloor(parts, snapshot, x0, z0, span);
		}
		Map<ChunkSectionLayer, Layer> layers = new EnumMap<>(ChunkSectionLayer.class);
		for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
			Layer[] buckets = parts.get(layer);
			Layer shellPart = shellParts.get(layer);
			if (buckets == null && shellPart == null) {
				continue;
			}
			Layer joined = new Layer();
			for (int b = 0; b < Layer.BUCKETS; b++) {
				joined.bucketStart[b] = joined.vertices / 4;
				if (buckets != null && buckets[b] != null) {
					joined.append(buckets[b]);
				}
			}
			joined.bucketStart[Layer.BUCKETS] = joined.vertices / 4;
			if (shellPart != null) {
				joined.append(shellPart);
			}
			layers.put(layer, joined);
		}
		return new Section(x0, y0, z0, span, layers);
	}

	/** The floor block's top, for a lone room's floor in its miniature (looked up on the render thread). */
	static volatile net.minecraft.client.renderer.texture.@Nullable TextureAtlasSprite LONE_FLOOR;
	/** The globe's painted base as a lone room's floor, as before Dec 16 (for comparisons). */
	static final boolean BASE_FLOOR = Boolean.getBoolean("pocketglobes.loneBaseFloor");
	/** How far above the globe's base the floor is laid, in room blocks: clear of it, under anything standing on it. */
	private static final float LONE_FLOOR_LIFT = 0.004F;

	/**
	 * A lone room's floor, as a joined room's is drawn: the room's own floor blocks' tops (tinted as in the room) in the
	 * room's light, laid just over the globe's painted base, which the world lights (owner, Dec 16: at night a lone globe's
	 * floor was lit by a lantern beside it, a joined room's dark). The base's rim under the walls stays the model's.
	 */
	private static void addLoneFloor(Map<ChunkSectionLayer, Layer[]> parts, RoomSnapshot snapshot, int x0, int z0, int span) {
		net.minecraft.client.renderer.texture.TextureAtlasSprite sprite = LONE_FLOOR;
		Layer[] buckets = parts.computeIfAbsent(ChunkSectionLayer.SOLID, l -> new Layer[Layer.BUCKETS]);
		Layer target = buckets[1] == null ? (buckets[1] = new Layer()) : buckets[1];
		int up = 127 << 8;
		float y = LONE_FLOOR_LIFT;
		for (int z = z0; z < Math.min(z0 + span, snapshot.sz()); z++) {
			for (int x = x0; x < Math.min(x0 + span, snapshot.sx()); x++) {
				int light = snapshot.blockLight(x, 0, z) << 4 | snapshot.skyLight(x, 0, z) << 20;
				int colour = 0xFF000000 | ShellTint.loneFloor(x, z);
				target.add(x, y, z, sprite.getU0(), sprite.getV0(), colour, light, up);
				target.add(x, y, z + 1, sprite.getU0(), sprite.getV1(), colour, light, up);
				target.add(x + 1, y, z + 1, sprite.getU1(), sprite.getV1(), colour, light, up);
				target.add(x + 1, y, z, sprite.getU1(), sprite.getV0(), colour, light, up);
			}
		}
	}

	/**
	 * A shaped room's frame and glass round the cube at box (x0, y0, z0): frame and floor in the cutout layer, glass in the
	 * translucent one, shaded by direction as the game shades blocks, lit by the room's light in the shell's own cell.
	 */
	private static void addShell(Map<ChunkSectionLayer, Layer> parts, RoomSnapshot snapshot, int x0, int y0, int z0,
			net.minecraft.client.renderer.texture.TextureAtlasSprite sprite) {
		int bx = snapshot.boxX(), by = snapshot.boxY(), bz = snapshot.boxZ();
		int section = com.goldskinmc.pocketglobes.common.room.RoomShape.pack((x0 + bx + 1) >> 4, (y0 + by + 1) >> 4, (z0 + bz + 1) >> 4);
		float[][] quads = AssemblyShell.quads(com.goldskinmc.pocketglobes.common.room.RoomShape.of(snapshot.shape()), section);
		// the whole shell of a section lit by the brightest light in it: the floor's edge and the posts' ends have no room
		// beside them and the ground layer holds no light of its own (they drew black); a search round each face doubled the
		// first bake of a big room
		int bl = 0, sl = 0;
		for (int y = y0; y < Math.min(y0 + 16, snapshot.sy()); y++) {
			for (int z = z0; z < Math.min(z0 + 16, snapshot.sz()); z++) {
				for (int x = x0; x < Math.min(x0 + 16, snapshot.sx()); x++) {
					bl = Math.max(bl, snapshot.blockLight(x, y, z));
					sl = Math.max(sl, snapshot.skyLight(x, y, z));
				}
			}
		}
		int light = bl << 4 | sl << 20;
		for (int part = 0; part < 2; part++) {
			float[] v = quads[part];
			ChunkSectionLayer layer = part == 0 ? ChunkSectionLayer.CUTOUT : ChunkSectionLayer.TRANSLUCENT;
			for (int q = 0; q + 32 <= v.length; q += 32) {
				float nx = v[q + 5], ny = v[q + 6], nz = v[q + 7];
				int b = Math.abs(nx) > 0.99F ? (nx > 0 ? 5 : 4) : Math.abs(ny) > 0.99F ? (ny > 0 ? 1 : 0) : Math.abs(nz) > 0.99F ? (nz > 0 ? 3 : 2) : Layer.BUCKETS - 1;
				float shade = b == 1 ? 1F : b == 0 ? 0.5F : b == 2 || b == 3 ? 0.8F : b == 4 || b == 5 ? 0.6F : 1F;
				int c = Math.round(255 * shade);
				int colour = 0xFF000000 | c << 16 | c << 8 | c;

				int packedNormal = ((byte) Math.round(nx * 127) & 0xFF) | ((byte) Math.round(ny * 127) & 0xFF) << 8 | ((byte) Math.round(nz * 127) & 0xFF) << 16;
				Layer target = parts.computeIfAbsent(layer, l -> new Layer());
				for (int k = 0; k < 4; k++) {
					int i = q + 8 * k;
					target.add(v[i] - bx, v[i + 1] - by, v[i + 2] - bz, sprite.getU(v[i + 3] / 16), sprite.getV(v[i + 4] / 16), colour, light, packedNormal);
				}
			}
		}
	}

	/** The group of a quad: its direction's index when all four corners lie in one plane square to that axis, else the last. */
	private static int bucket(BakedQuad quad) {
		var direction = quad.direction();
		if (direction == null) {
			return Layer.BUCKETS - 1;
		}
		int axis = direction.getAxis().ordinal();   // X, Y, Z
		float first = component(quad.position(0), axis);
		for (int v = 1; v < 4; v++) {
			if (Math.abs(component(quad.position(v), axis) - first) > 1e-4F) {
				return Layer.BUCKETS - 1;
			}
		}
		return direction.ordinal();
	}

	private static float component(Vector3fc p, int axis) {
		return axis == 0 ? p.x() : axis == 1 ? p.y() : p.z();
	}

	/**
	 * Takes the fluid renderer's vertices into a cube's layer, in the group drawn from every side (a fluid's faces are not
	 * all square to an axis), moved from the chunk section's corner it writes against to the room's.
	 */
	private record FluidSink(Map<ChunkSectionLayer, Layer[]> parts, ChunkSectionLayer layer, int ox, int oy, int oz) implements VertexConsumer {
		@Override
		public void addVertex(float x, float y, float z, int color, float u, float v, int overlay, int light, float nx, float ny, float nz) {
			Layer[] buckets = parts.computeIfAbsent(layer, l -> new Layer[Layer.BUCKETS]);
			int b = Layer.BUCKETS - 1;
			Layer target = buckets[b] == null ? (buckets[b] = new Layer()) : buckets[b];
			int packedNormal = ((byte) Math.round(nx * 127) & 0xFF) | ((byte) Math.round(ny * 127) & 0xFF) << 8 | ((byte) Math.round(nz * 127) & 0xFF) << 16;
			target.add(x + ox, y + oy, z + oz, u, v, color, light, packedNormal);
		}

		@Override
		public VertexConsumer addVertex(float x, float y, float z) {
			throw new UnsupportedOperationException("fluids write whole vertices");
		}

		@Override
		public VertexConsumer setColor(int r, int g, int b, int a) {
			throw new UnsupportedOperationException();
		}

		@Override
		public VertexConsumer setColor(int color) {
			throw new UnsupportedOperationException();
		}

		@Override
		public VertexConsumer setUv(float u, float v) {
			throw new UnsupportedOperationException();
		}

		@Override
		public VertexConsumer setUv1(int u, int v) {
			throw new UnsupportedOperationException();
		}

		@Override
		public VertexConsumer setUv2(int u, int v) {
			throw new UnsupportedOperationException();
		}

		@Override
		public VertexConsumer setUv3(float u, float v) {
			throw new UnsupportedOperationException();
		}

		@Override
		public VertexConsumer setNormal(float x, float y, float z) {
			throw new UnsupportedOperationException();
		}

		@Override
		public VertexConsumer setLineWidth(float width) {
			throw new UnsupportedOperationException();
		}
	}

	private static void put(Map<ChunkSectionLayer, Layer[]> parts, ChunkSectionLayer layer, float x, float y, float z, BakedQuad quad,
			QuadInstance instance) {
		Layer[] buckets = parts.computeIfAbsent(layer, l -> new Layer[Layer.BUCKETS]);
		int b = bucket(quad);
		Layer target = buckets[b] == null ? (buckets[b] = new Layer()) : buckets[b];
		Vector3fc normal = quad.direction().getUnitVec3f();
		int packedNormal = ((byte) Math.round(normal.x() * 127) & 0xFF) | ((byte) Math.round(normal.y() * 127) & 0xFF) << 8
				| ((byte) Math.round(normal.z() * 127) & 0xFF) << 16;
		int emission = quad.materialInfo().lightEmission();
		for (int v = 0; v < 4; v++) {
			Vector3fc p = quad.position(v);
			long uv = quad.packedUV(v);
			target.add(p.x() + x, p.y() + y, p.z() + z, net.minecraft.client.model.geom.builders.UVPair.unpackU(uv),
					net.minecraft.client.model.geom.builders.UVPair.unpackV(uv), instance.getColor(v), instance.getLightCoordsWithEmission(v, emission),
					packedNormal);
		}
	}
}
