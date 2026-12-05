package com.goldskinmc.pocketglobes.common.time.mixin;

import com.goldskinmc.pocketglobes.common.time.RoomTimes;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** H9: a room chunk's scheduled ticks are saved as delays from the room's time (so saves stay valid without the mod). */
@Mixin(SerializableChunkData.class)
public abstract class SerializableChunkDataMixin {
	@WrapOperation(method = "copyOf", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/world/level/chunk/ChunkAccess;getTicksForSerialization(J)Lnet/minecraft/world/level/chunk/ChunkAccess$PackedTicks;"))
	private static ChunkAccess.PackedTicks pocketglobes$packInRoomTime(ChunkAccess chunk, long time, Operation<ChunkAccess.PackedTicks> original) {
		long t = chunk instanceof LevelChunk levelChunk ? RoomTimes.chunkTime(levelChunk.getLevel(), levelChunk, time) : time;
		return original.call(chunk, t);
	}
}
