package com.goldskinmc.pocketglobes.common.mixin.client;

import com.goldskinmc.pocketglobes.common.client.GlobeZoom;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Going into a globe ({@link GlobeZoom}): the frame the game forces when the loading screen opens is skipped, so the
 * flight's last frame stays on screen while the new level is set up.
 */
@Mixin(Minecraft.class)
abstract class MinecraftMixin {
	@Redirect(method = "setScreenAndShow", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;renderFrame(Z)V"))
	private void pocketglobes$keepFrame(Minecraft mc, boolean advanceGameTime) {
		if (!GlobeZoom.active()) {
			mc.renderFrame(advanceGameTime);
		}
	}
}
