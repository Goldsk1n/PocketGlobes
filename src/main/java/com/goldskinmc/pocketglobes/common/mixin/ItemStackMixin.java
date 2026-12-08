package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.globe.GlobeSafety;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Rule 1: a globe holding a room, lying about, stands fire, lava, cactus, lightning and blasts ({@link GlobeSafety}). */
@Mixin(ItemStack.class)
abstract class ItemStackMixin {
	@Inject(method = "canBeHurtBy", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$globeResists(DamageSource source, CallbackInfoReturnable<Boolean> cir) {
		if (GlobeSafety.resists((ItemStack) (Object) this, source)) {
			cir.setReturnValue(false);
		}
	}
}
