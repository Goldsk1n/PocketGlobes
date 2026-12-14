package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.swap.Freeze;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Swaps spread over ticks (Dec 14): players neither use nor hit an entity in a frozen box (a chest minecart, a cow). */
@Mixin(Player.class)
abstract class FreezePlayerMixin {
	@Inject(method = "interactOn", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$frozenUse(Entity entity, InteractionHand hand, Vec3 location, CallbackInfoReturnable<InteractionResult> cir) {
		if (Freeze.frozen(entity)) {
			cir.setReturnValue(InteractionResult.PASS);
		}
	}

	@Inject(method = "attack", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$frozenHit(Entity entity, CallbackInfo ci) {
		if (Freeze.frozen(entity)) {
			ci.cancel();
		}
	}
}
