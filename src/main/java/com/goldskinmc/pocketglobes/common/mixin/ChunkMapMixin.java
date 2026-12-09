package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import java.util.function.Consumer;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheCenterPacket;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * In the rooms' dimension a player is sent only the chunks of the room they are in (its cell of the rooms' grid): rooms lie
 * 256 blocks apart, and at a render distance of 16 chunks or more another room's blocks and creatures showed beyond the
 * glass (owner, Dec 9: another globe's wheat seen far off from inside a room). Creatures are tracked only in sent chunks,
 * so theirs go too.
 *
 * <p>The game compares two views of its own kind chunk by chunk, but any other two by dropping every chunk of the old and
 * sending every chunk of the new: with this view each step into another 16-block section (a jump was enough) sent the
 * whole room again, and between the drop and the new chunks creatures, held items and the globe's frame went dark (owner,
 * Dec 9: they blinked). So this view is a value (the same room and square compare equal, and then nothing is sent), and
 * comparisons with it are made chunk by chunk.
 */
@Mixin(ChunkMap.class)
abstract class ChunkMapMixin {
	/** The game's square, cut to a room's cell. */
	private record RoomView(ChunkTrackingView inner, ChunkPos centre, int x0, int z0, int x1, int z1) implements ChunkTrackingView {
		@Override
		public boolean contains(int x, int z, boolean includeNeighbors) {
			return x >= x0 && x <= x1 && z >= z0 && z <= z1 && inner.contains(x, z, includeNeighbors);
		}

		@Override
		public void forEach(Consumer<ChunkPos> action) {
			inner.forEach(pos -> {
				if (pos.x() >= x0 && pos.x() <= x1 && pos.z() >= z0 && pos.z() <= z1) {
					action.accept(pos);
				}
			});
		}
	}

	@WrapOperation(method = "updateChunkTracking", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ChunkTrackingView;of(Lnet/minecraft/world/level/ChunkPos;I)Lnet/minecraft/server/level/ChunkTrackingView;"))
	private ChunkTrackingView pocketglobes$ownRoomOnly(ChunkPos centre, int distance, Operation<ChunkTrackingView> original,
			@Local(argsOnly = true) ServerPlayer player) {
		ChunkTrackingView view = original.call(centre, distance);
		if (player.level().dimension() != PocketGlobes.POCKET) {
			return view;
		}
		int room = RoomLayout.roomAt(player.getBlockX(), player.getBlockZ());
		if (room < 0) {
			return view;
		}
		// the cell's chunks: from half a spacing before the room's origin to half a spacing after
		int x0 = (RoomLayout.originX(room) - RoomLayout.SPACING / 2) >> 4, z0 = (RoomLayout.originZ(room) - RoomLayout.SPACING / 2) >> 4;
		RoomView next = new RoomView(view, centre, x0, z0, x0 + RoomLayout.SPACING / 16 - 1, z0 + RoomLayout.SPACING / 16 - 1);
		ChunkTrackingView now = player.getChunkTrackingView();
		if (next.equals(now)) {
			return now;   // the same: the game then compares it with itself and sends nothing
		}
		ChunkPos was = now instanceof RoomView r ? r.centre() : now instanceof ChunkTrackingView.Positioned p ? p.center() : null;
		if (!centre.equals(was)) {
			// the game tells the client where its chunk cache is centred only for its own views: without it the client kept
			// the old centre and threw the room's chunks away (sent before the chunks, which go out later)
			player.connection.send(new ClientboundSetChunkCacheCenterPacket(centre.x(), centre.z()));
		}
		return next;
	}

	/** A view of a room's cell against another: chunk by chunk, so the chunks both hold are neither dropped nor sent again. */
	@WrapOperation(method = "applyChunkTrackingView", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ChunkTrackingView;difference(Lnet/minecraft/server/level/ChunkTrackingView;Lnet/minecraft/server/level/ChunkTrackingView;Ljava/util/function/Consumer;Ljava/util/function/Consumer;)V"))
	private void pocketglobes$roomDifference(ChunkTrackingView old, ChunkTrackingView now, Consumer<ChunkPos> added, Consumer<ChunkPos> removed,
			Operation<Void> original) {
		if (!(old instanceof RoomView) && !(now instanceof RoomView) || old.equals(now) || Boolean.getBoolean("pocketglobes.test.wholeDifference")) {
			original.call(old, now, added, removed);
			return;
		}
		old.forEach(pos -> {
			if (!now.contains(pos)) {
				removed.accept(pos);
			}
		});
		now.forEach(pos -> {
			if (!old.contains(pos)) {
				added.accept(pos);
			}
		});
	}
}
