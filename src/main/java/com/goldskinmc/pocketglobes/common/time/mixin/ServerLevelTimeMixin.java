package com.goldskinmc.pocketglobes.common.time.mixin;

import com.goldskinmc.pocketglobes.common.time.RoomTimes;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.ticks.LevelTicks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The pocket level's hooks for room time (see {@link RoomTimes}): H1 and H2 start and end a tick, H3, H4, H5 and H6 hold
 * rooms' work back for their passes, H10 loads a room chunk's ticks in room time, H11 gives room time during a pass, H13
 * and H14 keep frozen and idle rooms still.
 */
@Mixin(ServerLevel.class)
public abstract class ServerLevelTimeMixin {
	private ServerLevel pocketglobes$self() {
		return (ServerLevel) (Object) this;
	}

	@Inject(method = "<init>", at = @At("TAIL"))
	private void pocketglobes$made(CallbackInfo ci) {
		RoomTimes.levelMade(pocketglobes$self());
	}

	/** H1 */
	@Inject(method = "tick", at = @At("HEAD"))
	private void pocketglobes$tickStart(BooleanSupplier haveTime, CallbackInfo ci) {
		RoomTimes.levelTickStart(pocketglobes$self());
	}

	/** H2 */
	@Inject(method = "tick", at = @At("TAIL"))
	private void pocketglobes$tickEnd(BooleanSupplier haveTime, CallbackInfo ci) {
		RoomTimes.levelTickEnd(pocketglobes$self());
	}

	/** H3: the pocket level's scheduled ticks are drained per room, in room time, by the passes. */
	@WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/ticks/LevelTicks;tick(JILjava/util/function/BiConsumer;)V"))
	private void pocketglobes$skipLevelDrain(LevelTicks<?> ticks, long time, int max, BiConsumer<?, ?> output, Operation<Void> original) {
		if (!RoomTimes.isPocket(pocketglobes$self())) {
			original.call(ticks, time, max, output);
		}
	}

	/** H6 */
	@ModifyArg(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/entity/EntityTickList;forEach(Ljava/util/function/Consumer;)V"))
	private Consumer<Entity> pocketglobes$holdEntities(Consumer<Entity> vanilla) {
		return RoomTimes.wrapEntityTick(pocketglobes$self(), vanilla);
	}

	/** H4 */
	@Inject(method = "tickChunk", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$holdRandomTicks(LevelChunk chunk, int tickSpeed, CallbackInfo ci) {
		if (RoomTimes.holdChunk(pocketglobes$self(), chunk)) {
			ci.cancel();
		}
	}

	/** H5 */
	@WrapOperation(method = "runBlockEvents", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;shouldTickBlocksAt(Lnet/minecraft/core/BlockPos;)Z"))
	private boolean pocketglobes$holdBlockEvents(ServerLevel level, BlockPos pos, Operation<Boolean> original) {
		return RoomTimes.blockEventMayRun(level, pos, original.call(level, pos));
	}

	/** H10 */
	@WrapOperation(method = "startTickingChunk", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/chunk/LevelChunk;unpackTicks(J)V"))
	private void pocketglobes$unpackInRoomTime(LevelChunk chunk, long time, Operation<Void> original) {
		original.call(chunk, RoomTimes.chunkTime(pocketglobes$self(), chunk, time));
	}

	/** H13 */
	@Inject(method = "isPositionEntityTicking", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$frozenRooms(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
		if (RoomTimes.frozenAt(pocketglobes$self(), pos)) {
			cir.setReturnValue(false);
		}
	}

	/** H14 */
	@Inject(method = "canSpawnEntitiesInChunk", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$noSpawningWithoutPasses(ChunkPos pos, CallbackInfoReturnable<Boolean> cir) {
		if (RoomTimes.spawningHeld(pocketglobes$self(), pos)) {
			cir.setReturnValue(false);
		}
	}

	/**
	 * H11: neither Level nor ServerLevel declares this ({@code LevelAccessor}'s default does); added here, it gives the room's
	 * time during that room's pass, and the level data's time (the default's answer) otherwise.
	 */
	public long getGameTime() {
		long room = RoomTimes.timeDuringPass(pocketglobes$self());
		return room != Long.MIN_VALUE ? room : pocketglobes$self().getLevelData().getGameTime();
	}
}
