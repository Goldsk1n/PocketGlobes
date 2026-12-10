package com.goldskinmc.pocketglobes.common.mixin.client;

import com.goldskinmc.pocketglobes.common.client.GlobeZoom;
import net.minecraft.client.multiplayer.LevelLoadTracker;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A flight into or out of a globe has landed and the player's own chunk is loaded: the level counts as ready, so the hidden
 * loading screen closes and the player may move now, not once the chunk section at the camera is built (owner, Dec 10:
 * leaving on real ground held the player half a second past the flight). The flight's cover hides what is still building.
 */
@Mixin(LevelLoadTracker.class)
abstract class LevelLoadTrackerMixin {
	@Inject(method = "isLevelReady", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$landed(CallbackInfoReturnable<Boolean> cir) {
		if (GlobeZoom.landed()) {
			cir.setReturnValue(true);
		}
	}
}
