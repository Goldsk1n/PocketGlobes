package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.holder.MiniatureFrame;
import com.goldskinmc.pocketglobes.common.holder.RoomHolderBlock;
import com.goldskinmc.pocketglobes.common.sync.RoomSnapshot;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.special.SpecialModelRenderer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

/**
 * A held room holder's live room, the item's half of {@link RoomHolderRenderer}: the item definition draws the block's own
 * model for the casing and this for the room inside, in the same block space and the block's {@link MiniatureFrame}, so it
 * sits where it does when placed. The room keeps its own baked light, as a placed one does; the item's light is not used.
 */
public final class RoomHolderItemRenderer implements SpecialModelRenderer<RoomHolderItemRenderer.Room> {
	private final MiniatureFrame frame;
	/** Set for inventory icons: the viewer's sky behind a room that has none of its own ({@link MiniatureSky#submitViewerSky}). */
	private final boolean backdrop;
	/** For comparisons: {@code -Dpocketglobes.iconBackdrop=false} leaves the backdrop out. */
	private static final boolean BACKDROP_ON = !"false".equals(System.getProperty("pocketglobes.iconBackdrop"));

	RoomHolderItemRenderer(MiniatureFrame frame, boolean backdrop) {
		this.frame = frame;
		this.backdrop = backdrop;
	}

	public static final Identifier ID = PocketGlobes.id("globe");

	/**
	 * The room to draw, and its snapshot's version, so the inventory's cached icon is drawn again when the room changes; for
	 * an icon with a backdrop also whether the room keeps its own sky and the viewer's sky colour, coarsely.
	 */
	public record Room(int id, int version, int sky) {
	}

	@Override
	public @Nullable Room extractArgument(ItemStack stack) {
		Integer room = stack.get(PocketGlobes.ROOM.get());
		if (room == null) {
			// a portal globe: the view of the place round its partner (owner, Dec 11: held, it showed clear glass)
			var link = stack.get(PocketGlobes.PORTAL.get());
			room = link == null ? null : link.view();
		}
		if (room == null || room == 0) {
			return null;
		}
		RoomSnapshot snapshot = ClientRooms.snapshot(room);
		int sky = !backdrop ? 0 : MiniatureSky.ownSkyNow(room) ? -1 : MiniatureSky.viewerSkyKey();
		return new Room(room, snapshot == null ? -1 : snapshot.version(), sky);
	}

	@Override
	public void submit(@Nullable Room room, PoseStack pose, SubmitNodeCollector collector, int lightCoords, int overlayCoords,
			boolean hasFoil, int outlineColor) {
		if (room != null) {
			var camera = Minecraft.getInstance().gameRenderer.gameRenderState().levelRenderState.cameraRenderState;
			if (backdrop && BACKDROP_ON && !MiniatureSky.ownSkyNow(room.id())) {
				MiniatureSky.submitViewerSky(frame, pose, collector, 1);
			}
			MiniatureRenderer.itemPass = true;
			try {
				MiniatureRenderer.submit(room.id(), frame, pose, collector, camera);
			} finally {
				MiniatureRenderer.itemPass = false;
			}
		}
	}

	@Override
	public void getExtents(Consumer<Vector3fc> output) {
		// The room's box in the casing
		float w = frame.roomWidth();
		for (float x : new float[] {frame.roomX(), frame.roomX() + w}) {
			for (float y : new float[] {frame.roomY(), frame.roomY() + w}) {
				for (float z : new float[] {frame.roomZ(), frame.roomZ() + w}) {
					output.accept(new Vector3f(x, y, z));
				}
			}
		}
	}

	/**
	 * The renderer's type in item definitions: {@code "type": "pocketglobes:globe"}, with {@code "block"} naming the holder
	 * block whose frame it draws in (the globe when left out).
	 */
	public record Unbaked(Block block, boolean backdrop) implements SpecialModelRenderer.Unbaked<Room> {
		public static final MapCodec<Unbaked> MAP_CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
				BuiltInRegistries.BLOCK.byNameCodec().optionalFieldOf("block").forGetter(u -> java.util.Optional.of(u.block)),
				com.mojang.serialization.Codec.BOOL.optionalFieldOf("backdrop", false).forGetter(Unbaked::backdrop))
				.apply(i, (block, backdrop) -> new Unbaked(block.orElseGet(PocketGlobes.GLOBE::get), backdrop)));

		@Override
		public SpecialModelRenderer<Room> bake(SpecialModelRenderer.BakingContext context) {
			MiniatureFrame frame = RoomHolderBlock.frameOf(block.defaultBlockState());
			return new RoomHolderItemRenderer(frame != null ? frame : MiniatureFrame.GLOBE, backdrop);
		}

		@Override
		public MapCodec<Unbaked> type() {
			return MAP_CODEC;
		}
	}
}
