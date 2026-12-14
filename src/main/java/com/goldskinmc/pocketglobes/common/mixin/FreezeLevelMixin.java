package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.swap.Freeze;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Swaps spread over ticks (Dec 14): no block in a frozen box is set or destroyed but by the swap ({@link Freeze}). */
@Mixin(Level.class)
abstract class FreezeLevelMixin {
	@Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$frozenSet(BlockPos pos, BlockState state, int flags, int limit, CallbackInfoReturnable<Boolean> cir) {
		if (Freeze.frozen((Level) (Object) this, pos)) {
			cir.setReturnValue(false);
		}
	}

	@Inject(method = "destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;I)Z", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$frozenDestroy(BlockPos pos, boolean drop, Entity breaker, int limit, CallbackInfoReturnable<Boolean> cir) {
		if (Freeze.frozen((Level) (Object) this, pos)) {
			cir.setReturnValue(false);   // before its drops, which would come out of a box already copied
		}
	}
}
