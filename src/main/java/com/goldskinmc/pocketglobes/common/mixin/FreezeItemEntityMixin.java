package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.swap.Freeze;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Swaps spread over ticks (Dec 14): an item lying in a frozen box is picked up by no player and no mob. */
@Mixin(ItemEntity.class)
abstract class FreezeItemEntityMixin {
	@Inject(method = "playerTouch", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$frozenTouch(Player player, CallbackInfo ci) {
		if (Freeze.frozen((ItemEntity) (Object) this)) {
			ci.cancel();
		}
	}

	@Inject(method = "hasPickUpDelay", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$frozenPickUp(CallbackInfoReturnable<Boolean> cir) {
		if (Freeze.frozen((ItemEntity) (Object) this)) {
			cir.setReturnValue(true);   // what mobs ask before picking one up
		}
	}
}
