package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.swap.Freeze;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Swaps spread over ticks (Dec 14): no fluid random tick (lava starting fires) in a frozen box. */
@Mixin(FluidState.class)
abstract class FreezeFluidStateMixin {
	@Inject(method = "randomTick", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$frozenRandomTick(ServerLevel level, BlockPos pos, RandomSource random, CallbackInfo ci) {
		if (Freeze.frozen(level, pos)) {
			ci.cancel();
		}
	}
}
