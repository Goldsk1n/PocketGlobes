package com.goldskinmc.pocketglobes.common.mixin.client;

import com.goldskinmc.pocketglobes.common.client.GlobeZoom;
import com.goldskinmc.pocketglobes.common.client.LeaveHold;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Going into a globe ({@link GlobeZoom}): the frame the game forces when the loading screen opens is skipped, so the
 * flight's last frame stays on screen while the new level is set up. Leaving one ({@link LeaveHold}): use on a room's glass
 * close by is the hold to leave, so the item's own use is left out there (no food eaten, nothing thrown).
 */
@Mixin(Minecraft.class)
abstract class MinecraftMixin {
	@Redirect(method = "setScreenAndShow", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;renderFrame(Z)V"))
	private void pocketglobes$keepFrame(Minecraft mc, boolean advanceGameTime) {
		if (!GlobeZoom.active()) {
			mc.renderFrame(advanceGameTime);
		}
	}

	@Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$holdOnGlass(CallbackInfo ci) {
		if (LeaveHold.blocksUse()) {
			ci.cancel();
		}
	}
}
