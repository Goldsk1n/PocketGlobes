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
 */
@Mixin(ChunkMap.class)
abstract class ChunkMapMixin {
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
		int x1 = x0 + RoomLayout.SPACING / 16 - 1, z1 = z0 + RoomLayout.SPACING / 16 - 1;
		// vanilla tells the client where its chunk cache is centred only for its own square views: without it the client
		// kept the old centre and threw every chunk of the room away (sent before the chunks, which go out later)
		player.connection.send(new ClientboundSetChunkCacheCenterPacket(centre.x(), centre.z()));
		return new ChunkTrackingView() {
			@Override
			public boolean contains(int x, int z, boolean includeNeighbors) {
				return x >= x0 && x <= x1 && z >= z0 && z <= z1 && view.contains(x, z, includeNeighbors);
			}

			@Override
			public void forEach(Consumer<ChunkPos> action) {
				view.forEach(pos -> {
					if (pos.x() >= x0 && pos.x() <= x1 && pos.z() >= z0 && pos.z() <= z1) {
						action.accept(pos);
					}
				});
			}
		};
	}
}
