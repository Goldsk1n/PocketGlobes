package com.goldskinmc.pocketglobes.fabric;

import com.goldskinmc.pocketglobes.common.client.ClientRooms;
import com.goldskinmc.pocketglobes.common.client.MeshedMiniatures;
import com.goldskinmc.pocketglobes.common.client.RoomMesh;
import com.goldskinmc.pocketglobes.common.globe.GlobeBlockEntity;
import com.goldskinmc.pocketglobes.common.holder.MiniatureFrame;
import com.goldskinmc.pocketglobes.common.holder.RoomHolderBlock;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.model.loading.v1.wrapper.WrapperBlockStateModel;
import net.fabricmc.fabric.api.client.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.util.TriState;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/**
 * Spike (Dec 14): the globe's block model with its room's quads added when its chunk section is meshed. The room's own
 * light: the chunk mesher keeps the brighter of a quad's light and the world's light at the globe, so where the room is
 * darker the quad's colour is darkened by the ratio of the two (light levels through a fixed brightness curve; the world's
 * time of day still comes from the lightmap). Single-section rooms only.
 */
final class MeshedGlobeModel extends WrapperBlockStateModel {
	private static final ChunkSectionLayer[] LAYERS = {ChunkSectionLayer.SOLID, ChunkSectionLayer.CUTOUT, ChunkSectionLayer.TRANSLUCENT};
	/** Quads emitted in all (for tests). */
	static volatile long quads;

	MeshedGlobeModel(BlockStateModel wrapped) {
		super(wrapped);
	}

	@Override
	public void emitQuads(QuadEmitter emitter, BlockAndTintGetter view, BlockPos pos, BlockState state, RandomSource random,
			Predicate<@Nullable Direction> cullTest) {
		super.emitQuads(emitter, view, pos, state, random, cullTest);
		if (!(view.getBlockEntity(pos) instanceof GlobeBlockEntity globe) || globe.room() <= 0 || !globe.shape().single()) {
			return;
		}
		MiniatureFrame frame = RoomHolderBlock.frameOf(state);
		RoomMesh mesh = ClientRooms.meshNow(globe.room());
		if (frame == null || mesh == null) {
			MeshedMiniatures.meshed(pos, -1);
			return;
		}
		long t0 = System.nanoTime();
		int wb = view.getBrightness(LightLayer.BLOCK, pos), ws = view.getBrightness(LightLayer.SKY, pos);
		float scale = frame.roomWidth() / mesh.size;
		long n = 0;
		for (RoomMesh.Section section : mesh.sections()) {
			for (ChunkSectionLayer layer : LAYERS) {
				RoomMesh.Layer l = section.layer(layer);
				if (l == null) {
					continue;
				}
				float[] f = l.floats();
				int[] in = l.ints();
				for (int q = 0; q + 3 < l.vertices(); q += 4) {
					for (int k = 0; k < 4; k++) {
						int v = q + k;
						emitter.pos(k, frame.roomX() + scale * f[v * 5], frame.roomY() + scale * f[v * 5 + 1], frame.roomZ() + scale * f[v * 5 + 2]);
						emitter.uv(k, f[v * 5 + 3], f[v * 5 + 4]);
						int light = in[v * 3 + 1];
						int rb = light >> 4 & 15, rs = light >> 20 & 15;
						int b = Math.max(rb, wb), s = Math.max(rs, ws);
						float ratio = brightness(rb, rs) / brightness(b, s);
						emitter.color(k, scaled(in[v * 3], ratio));
						emitter.lightmap(k, b << 4 | s << 20);
					}
					emitter.chunkLayer(layer);
					emitter.ambientOcclusion(TriState.FALSE);
					emitter.shadeDirectionOverride(Direction.UP);   // the room's shading is in its colours already
					emitter.emissive(false);
					emitter.emit();
					n++;
				}
			}
		}
		quads += n;
		MeshedMiniatures.QUADS.addAndGet(n);
		MeshedMiniatures.GLOBES.incrementAndGet();
		MeshedMiniatures.NANOS.addAndGet(System.nanoTime() - t0);
		MeshedMiniatures.meshed(pos, mesh.version);
	}

	/** About how bright a block lit at these levels looks (vanilla's curve, no ambient, the brighter of the two). */
	private static float brightness(int block, int sky) {
		return Math.max(curve(block), curve(sky));
	}

	private static float curve(int level) {
		float l = level / 15F;
		return 0.04F + 0.96F * l / (4 - 3 * l);
	}

	private static int scaled(int argb, float k) {
		if (k >= 0.999F) {
			return argb;
		}
		int r = Math.round((argb >> 16 & 255) * k), g = Math.round((argb >> 8 & 255) * k), b = Math.round((argb & 255) * k);
		return argb & 0xFF000000 | r << 16 | g << 8 | b;
	}
}
