package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.swap.Freeze;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Swaps spread over ticks (Dec 14): an entity in a frozen box takes no damage (a creature killed there would drop loot twice). */
@Mixin(Entity.class)
abstract class FreezeEntityMixin {
	@Inject(method = "isInvulnerableToBase", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$frozenInvulnerable(DamageSource source, CallbackInfoReturnable<Boolean> cir) {
		if (Freeze.frozen((Entity) (Object) this)) {
			cir.setReturnValue(true);
		}
	}
}
