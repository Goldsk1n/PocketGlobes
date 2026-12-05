package com.goldskinmc.pocketglobes.common.client;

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
import net.minecraft.client.renderer.block.ModelBlockRenderer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

/**
 * A room baked once into vertices per render layer, in room-local blocks, with its own light baked in. Uploaded to the
 * graphics card ({@link GpuRoomMeshes}) and drawn from there with vanilla's block pipelines under each globe's transform;
 * with that off ({@link MiniatureGpu}), the renderer replays it each frame through a vanilla moving-block render type.
 * Shader packs treat both as they treat moving pistons. Baked again only when the room's snapshot changes or resources
 * reload.
 */
public final class RoomMesh {
	/** One layer's vertices: 5 floats (x, y, z, u, v) and 3 ints (colour, light, packed normal) each. */
	public static final class Layer {
		float[] floats = new float[5 * 256];
		int[] ints = new int[3 * 256];
		int vertices;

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

		/** Writes the layer under a pose (camera-relative, scaled), as the custom geometry callback asks. */
		public void write(PoseStack.Pose pose, VertexConsumer out) {
			Matrix4f m = pose.pose();
			Matrix3f n = pose.normal();
			float m00 = m.m00(), m01 = m.m01(), m02 = m.m02(), m10 = m.m10(), m11 = m.m11(), m12 = m.m12();
			float m20 = m.m20(), m21 = m.m21(), m22 = m.m22(), m30 = m.m30(), m31 = m.m31(), m32 = m.m32();
			int overlay = OverlayTexture.NO_OVERLAY;
			for (int v = 0; v < vertices; v++) {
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
				out.addVertex(px, py, pz, ints[i], floats[f + 3], floats[f + 4], overlay, ints[i + 1], tx, ty, tz);
			}
		}

		/**
		 * Writes the layer in room-local blocks for an upload to the graphics card, with the room's light table baked into the
		 * colours at full light (as {@link MiniatureSky#relit} does per frame), or with its raw light when the table is null.
		 */
		void replay(VertexConsumer out, float @Nullable [] table) {
			int overlay = OverlayTexture.NO_OVERLAY;
			for (int v = 0; v < vertices; v++) {
				int f = v * 5;
				int i = v * 3;
				int color = ints[i], light = ints[i + 1], packed = ints[i + 2];
				if (table != null) {
					color = MiniatureSky.relitColour(table, color, light);
					light = LightCoordsUtil.FULL_BRIGHT;
				}
				out.addVertex(floats[f], floats[f + 1], floats[f + 2], color, floats[f + 3], floats[f + 4], overlay, light, (byte) packed / 127f,
						(byte) (packed >> 8) / 127f, (byte) (packed >> 16) / 127f);
			}
		}
	}

	public final int room;
	public final int version;
	public final int size;
	public final long bakeNanos;
	/** The block models it was baked from: a resource reload makes new ones, and the room is baked again. */
	final BlockStateModelSet models;
	private final Map<ChunkSectionLayer, Layer> layers;

	private RoomMesh(int room, int version, int size, BlockStateModelSet models, Map<ChunkSectionLayer, Layer> layers, long bakeNanos) {
		this.room = room;
		this.version = version;
		this.size = size;
		this.models = models;
		this.layers = layers;
		this.bakeNanos = bakeNanos;
	}

	public Layer layer(ChunkSectionLayer layer) {
		return layers.get(layer);
	}

	public int quads() {
		return layers.values().stream().mapToInt(l -> l.vertices / 4).sum();
	}

	/**
	 * Gathers what a bake needs from the game on the render thread, and gives the bake itself, which may run on any thread
	 * (it reads only the snapshot, baked models and colours, as vanilla's section compiler does). Fluids are not drawn yet.
	 */
	public static java.util.function.Supplier<RoomMesh> prepare(RoomSnapshot snapshot) {
		Minecraft mc = Minecraft.getInstance();
		Biome biome = mc.level == null ? null
				: mc.level.registryAccess().lookupOrThrow(Registries.BIOME).get(Biomes.PLAINS).map(h -> h.value()).orElse(null);
		var models = mc.getModelManager().getBlockStateModelSet();
		boolean ao = mc.options.ambientOcclusion().get();
		boolean cutoutLeaves = mc.options.cutoutLeaves().get();
		var colors = mc.getBlockColors();
		return () -> bake(snapshot, biome, models, ao, cutoutLeaves, colors);
	}

	private static RoomMesh bake(RoomSnapshot snapshot, Biome biome, BlockStateModelSet models, boolean ao,
			boolean cutoutLeaves, net.minecraft.client.color.block.BlockColors colors) {
		long t0 = System.nanoTime();
		SnapshotGetter getter = new SnapshotGetter(snapshot, biome);
		ModelBlockRenderer renderer = new ModelBlockRenderer(ao, true, colors);
		Map<ChunkSectionLayer, Layer> layers = new EnumMap<>(ChunkSectionLayer.class);
		BlockQuadOutput out = (x, y, z, quad, instance) -> put(layers, quad.materialInfo().layer(), x, y, z, quad, instance);
		BlockQuadOutput solid = (x, y, z, quad, instance) -> put(layers, ChunkSectionLayer.SOLID, x, y, z, quad, instance);
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		int s = snapshot.size();
		for (int y = 0; y < s; y++) {
			for (int z = 0; z < s; z++) {
				for (int x = 0; x < s; x++) {
					BlockState state = snapshot.state(x, y, z);
					if (state.isAir() || state.getRenderShape() != RenderShape.MODEL) {
						continue;
					}
					pos.set(x, y, z);
					renderer.tesselateBlock(ModelBlockRenderer.forceOpaque(cutoutLeaves, state) ? solid : out, x, y, z, getter, pos, state,
							models.get(state), state.getSeed(pos));
				}
			}
		}
		return new RoomMesh(snapshot.room(), snapshot.version(), s, models, layers, System.nanoTime() - t0);
	}

	private static void put(Map<ChunkSectionLayer, Layer> layers, ChunkSectionLayer layer, float x, float y, float z, BakedQuad quad,
			QuadInstance instance) {
		Layer target = layers.computeIfAbsent(layer, l -> new Layer());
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
