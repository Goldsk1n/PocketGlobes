package com.goldskinmc.pocketglobes.common.mixin.client;

import com.goldskinmc.pocketglobes.common.client.GlobeZoom;
import net.minecraft.client.player.ClientInput;
import net.minecraft.client.player.KeyboardInput;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** While the camera flies into or out of a globe the player stands still: control comes back as the flight ends (owner, Dec 10). */
@Mixin(KeyboardInput.class)
abstract class KeyboardInputMixin extends ClientInput {
	@Inject(method = "tick", at = @At("TAIL"))
	private void pocketglobes$holdInFlight(CallbackInfo ci) {
		if (GlobeZoom.holdsMovement()) {
			keyPresses = Input.EMPTY;
			moveVector = Vec2.ZERO;
		}
	}
}
