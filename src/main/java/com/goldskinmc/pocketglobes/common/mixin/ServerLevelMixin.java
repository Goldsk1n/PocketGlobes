package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.env.RoomEnvServer;
import com.goldskinmc.pocketglobes.common.env.RoomEnvs;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.players.SleepStatus;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The pocket's server level: its attribute system answers per room (H1's tag), room clocks and weather step at the start of
 * its tick (H12), vanilla's level-wide sleep skip is off (H11, rooms sleep on their own), rain and snow settle per room (H7),
 * and entity, passenger and chunk ticks run with their room as context (H5).
 */
@Mixin(ServerLevel.class)
abstract class ServerLevelMixin {
	@Inject(method = "<init>", at = @At("TAIL"))
	private void pocketglobes$tagSystem(CallbackInfo ci) {
		ServerLevel self = (ServerLevel) (Object) this;
		if (self.dimension() == PocketGlobes.POCKET) {
			RoomEnvServer.pocketCreated(self);
		}
	}

	@Inject(method = "tick", at = @At("HEAD"))
	private void pocketglobes$tickRooms(BooleanSupplier haveTime, CallbackInfo ci) {
		ServerLevel self = (ServerLevel) (Object) this;
		if (self.dimension() == PocketGlobes.POCKET) {
			RoomEnvServer.tick(self);
		}
	}

	@WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/SleepStatus;areEnoughSleeping(I)Z"))
	private boolean pocketglobes$noLevelSleep(SleepStatus status, int percentage, Operation<Boolean> original) {
		return ((ServerLevel) (Object) this).dimension() != PocketGlobes.POCKET && original.call(status, percentage);
	}

	@Inject(method = "tickPrecipitation", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$roomPrecipitation(BlockPos pos, CallbackInfo ci) {
		ServerLevel self = (ServerLevel) (Object) this;
		if (self.dimension() == PocketGlobes.POCKET) {
			RoomEnvServer.precipitate(self, pos);
			ci.cancel();
		}
	}

	@WrapMethod(method = "tickNonPassenger")
	private void pocketglobes$entityRoom(Entity entity, Operation<Void> original) {
		RoomEnvs.inRoom((ServerLevel) (Object) this, entity.getX(), entity.getZ(), () -> original.call(entity));
	}

	@WrapMethod(method = "tickPassenger")
	private void pocketglobes$passengerRoom(Entity vehicle, Entity entity, Operation<Void> original) {
		RoomEnvs.inRoom((ServerLevel) (Object) this, entity.getX(), entity.getZ(), () -> original.call(vehicle, entity));
	}

	@WrapMethod(method = "tickChunk")
	private void pocketglobes$chunkRoom(LevelChunk chunk, int tickSpeed, Operation<Void> original) {
		RoomEnvs.inRoom((ServerLevel) (Object) this, chunk.getPos().getMinBlockX(), chunk.getPos().getMinBlockZ(), () -> original.call(chunk, tickSpeed));
	}
}
