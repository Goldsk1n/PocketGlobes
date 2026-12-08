package com.goldskinmc.pocketglobes.common.mixin.client;

import com.goldskinmc.pocketglobes.common.client.ScreenFade;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A flight's crossfade ({@link ScreenFade}) over everything the GUI draws, the HUD hidden or not. */
@Mixin(Gui.class)
abstract class GuiMixin {
	@Shadow
	@Final
	private GuiRenderState guiRenderState;

	@Inject(method = "extractRenderState", at = @At("TAIL"))
	private void pocketglobes$fade(DeltaTracker deltaTracker, boolean shouldRenderLevel, boolean resourcesLoaded, CallbackInfo ci) {
		ScreenFade.extract(guiRenderState);
	}
}
