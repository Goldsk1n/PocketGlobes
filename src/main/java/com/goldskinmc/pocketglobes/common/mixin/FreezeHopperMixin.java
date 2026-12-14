package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.swap.Freeze;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Swaps spread over ticks (Dec 14): hoppers, droppers and hopper minecarts round a frozen box find no container in it to take
 * from or fill, and pick up no item lying in it.
 */
@Mixin(HopperBlockEntity.class)
abstract class FreezeHopperMixin {
	@Inject(method = "getContainerAt(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;DDD)Lnet/minecraft/world/Container;",
			at = @At("HEAD"), cancellable = true)
	private static void pocketglobes$frozenContainer(Level level, BlockPos pos, BlockState state, double x, double y, double z,
			CallbackInfoReturnable<Container> cir) {
		if (Freeze.frozen(level, pos)) {
			cir.setReturnValue(null);
		}
	}

	@Inject(method = "addItem(Lnet/minecraft/world/Container;Lnet/minecraft/world/entity/item/ItemEntity;)Z", at = @At("HEAD"), cancellable = true)
	private static void pocketglobes$frozenItem(Container container, ItemEntity item, CallbackInfoReturnable<Boolean> cir) {
		if (Freeze.frozen(item)) {
			cir.setReturnValue(false);
		}
	}
}
