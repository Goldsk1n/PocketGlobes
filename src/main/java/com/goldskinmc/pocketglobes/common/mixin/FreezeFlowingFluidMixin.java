package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.swap.Freeze;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Swaps spread over ticks (Dec 14): no fluid flows into a frozen box (it would wash out a torch there with its drop first). */
@Mixin(FlowingFluid.class)
abstract class FreezeFlowingFluidMixin {
	@Inject(method = "spreadTo", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$frozenSpread(LevelAccessor level, BlockPos pos, BlockState state, Direction direction, FluidState target, CallbackInfo ci) {
		if (level instanceof Level l && Freeze.frozen(l, pos)) {
			ci.cancel();
		}
	}
}
