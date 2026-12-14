package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.swap.Freeze;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Swaps spread over ticks (Dec 14): no block entity in a frozen box ticks (hoppers, furnaces, moving pistons). */
@Mixin(targets = "net.minecraft.world.level.chunk.LevelChunk$BoundTickingBlockEntity")
abstract class FreezeTickingBlockEntityMixin {
	@Shadow
	@Final
	private BlockEntity blockEntity;

	@Inject(method = "tick", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$frozenBlockEntity(CallbackInfo ci) {
		if (blockEntity.getLevel() != null && Freeze.frozen(blockEntity.getLevel(), blockEntity.getBlockPos())) {
			ci.cancel();
		}
	}
}
