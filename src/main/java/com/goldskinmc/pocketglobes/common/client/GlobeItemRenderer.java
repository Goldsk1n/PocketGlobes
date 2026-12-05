package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.sync.RoomSnapshot;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.serialization.MapCodec;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.special.SpecialModelRenderer;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

/**
 * A held globe's live room, the item's half of {@link GlobeRenderer}: the item definition draws the block's own model for
 * the glass and base and this for the room inside, in the same block space, so it sits where it does in a placed globe.
 * The room keeps its own baked light, as a placed one does; the item's light is not used.
 */
public final class GlobeItemRenderer implements SpecialModelRenderer<GlobeItemRenderer.Room> {
	public static final Identifier ID = PocketGlobes.id("globe");

	/** The room to draw, and its snapshot's version, so the inventory's cached icon is drawn again when the room changes. */
	public record Room(int id, int version) {
	}

	@Override
	public @Nullable Room extractArgument(ItemStack stack) {
		Integer room = stack.get(PocketGlobes.ROOM.get());
		if (room == null || room <= 0) {
			return null;
		}
		RoomSnapshot snapshot = ClientRooms.snapshot(room);
		return new Room(room, snapshot == null ? -1 : snapshot.version());
	}

	@Override
	public void submit(@Nullable Room room, PoseStack pose, SubmitNodeCollector collector, int lightCoords, int overlayCoords,
			boolean hasFoil, int outlineColor) {
		if (room != null) {
			var camera = Minecraft.getInstance().gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
			MiniatureRenderer.submitGlobe(room.id(), pose, collector, camera);
		}
	}

	@Override
	public void getExtents(Consumer<Vector3fc> output) {
		// The room's box inside the glass
		float lo = 0.5f - MiniatureRenderer.FIT / 2, hi = 0.5f + MiniatureRenderer.FIT / 2;
		float bottom = MiniatureRenderer.FLOOR, top = MiniatureRenderer.FLOOR + MiniatureRenderer.FIT;
		for (float x : new float[] {lo, hi}) {
			for (float y : new float[] {bottom, top}) {
				for (float z : new float[] {lo, hi}) {
					output.accept(new Vector3f(x, y, z));
				}
			}
		}
	}

	/** The renderer's type in item definitions: {@code "type": "pocketglobes:globe"}, no fields. */
	public record Unbaked() implements SpecialModelRenderer.Unbaked<Room> {
		public static final Unbaked INSTANCE = new Unbaked();
		public static final MapCodec<Unbaked> MAP_CODEC = MapCodec.unit(INSTANCE);

		@Override
		public SpecialModelRenderer<Room> bake(SpecialModelRenderer.BakingContext context) {
			return new GlobeItemRenderer();
		}

		@Override
		public MapCodec<Unbaked> type() {
			return MAP_CODEC;
		}
	}
}
