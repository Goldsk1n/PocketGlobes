package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.swap.Freeze;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockEventData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.material.Fluid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Swaps spread over ticks (Dec 14): in a frozen box scheduled ticks wait a tick at a time, block events (pistons, note
 * blocks) are dropped, entities do not tick and nobody may interact ({@link Freeze}).
 */
@Mixin(ServerLevel.class)
abstract class FreezeServerLevelMixin {
	@Inject(method = "tickBlock", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$frozenBlockTick(BlockPos pos, Block type, CallbackInfo ci) {
		ServerLevel self = (ServerLevel) (Object) this;
		if (Freeze.frozen(self, pos)) {
			self.scheduleTick(pos, type, 1);
			ci.cancel();
		}
	}

	@Inject(method = "tickFluid", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$frozenFluidTick(BlockPos pos, Fluid type, CallbackInfo ci) {
		ServerLevel self = (ServerLevel) (Object) this;
		if (Freeze.frozen(self, pos)) {
			self.scheduleTick(pos, type, 1);
			ci.cancel();
		}
	}

	@Inject(method = "doBlockEvent", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$frozenBlockEvent(BlockEventData event, CallbackInfoReturnable<Boolean> cir) {
		if (Freeze.frozen((ServerLevel) (Object) this, event.pos())) {
			cir.setReturnValue(false);
		}
	}

	@Inject(method = "tickNonPassenger", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$frozenEntity(Entity entity, CallbackInfo ci) {
		if (Freeze.frozen(entity)) {
			ci.cancel();
		}
	}

	@Inject(method = "mayInteract", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$frozenInteract(Entity entity, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
		if (Freeze.frozen((ServerLevel) (Object) this, pos)) {
			cir.setReturnValue(false);   // buckets and the like
		}
	}
}
