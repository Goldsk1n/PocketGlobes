package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.swap.Freeze;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockBehaviour;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Swaps spread over ticks (Dec 14): no random tick in a frozen box (leaves decaying would drop items there). */
@Mixin(BlockBehaviour.BlockStateBase.class)
abstract class FreezeBlockStateMixin {
	@Inject(method = "randomTick", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$frozenRandomTick(ServerLevel level, BlockPos pos, RandomSource random, CallbackInfo ci) {
		if (Freeze.frozen(level, pos)) {
			ci.cancel();
		}
	}
}
