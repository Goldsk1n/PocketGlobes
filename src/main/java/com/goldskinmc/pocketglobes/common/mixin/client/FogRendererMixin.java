package com.goldskinmc.pocketglobes.common.mixin.client;

import com.goldskinmc.pocketglobes.common.client.GlobeZoom;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The fog closing in as the camera shrinks into a globe ({@link GlobeZoom}): at the end it is where the room's will be. */
@Mixin(FogRenderer.class)
abstract class FogRendererMixin {
	@Inject(method = "setupFog", at = @At("RETURN"))
	private void pocketglobes$zoom(CallbackInfoReturnable<FogData> cir) {
		float s = GlobeZoom.scale();
		if (s < 1) {
			FogData fog = cir.getReturnValue();
			fog.environmentalStart *= s;
			fog.environmentalEnd *= s;
			fog.renderDistanceStart *= s;
			fog.renderDistanceEnd *= s;
		}
	}
}
