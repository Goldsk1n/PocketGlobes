package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.globe.GlobeSafety;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Rule 1: a globe holding a room that falls out of the world is put back ({@link GlobeSafety#belowWorld}), not removed. */
@Mixin(Entity.class)
abstract class EntityMixin {
	@Inject(method = "onBelowWorld", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$globeReturns(CallbackInfo ci) {
		if (GlobeSafety.belowWorld((Entity) (Object) this)) {
			ci.cancel();
		}
	}
}
