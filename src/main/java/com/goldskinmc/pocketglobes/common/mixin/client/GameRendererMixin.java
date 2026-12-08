package com.goldskinmc.pocketglobes.common.mixin.client;

import com.goldskinmc.pocketglobes.common.client.ScreenFade;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Each finished frame, HUD included, kept for a flight's crossfade ({@link ScreenFade}). */
@Mixin(GameRenderer.class)
abstract class GameRendererMixin {
	@Inject(method = "render", at = @At("TAIL"))
	private void pocketglobes$keepFrame(CallbackInfo ci) {
		ScreenFade.afterFrame();
	}
}
