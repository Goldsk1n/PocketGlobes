package com.goldskinmc.pocketglobes.common.mixin.client;

import com.goldskinmc.pocketglobes.common.client.ClientOptions;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import java.util.Arrays;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.gui.screens.options.AccessibilityOptionsScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The transitions option among the game's motion options (Accessibility Settings). */
@Mixin(AccessibilityOptionsScreen.class)
abstract class AccessibilityOptionsScreenMixin {
	@ModifyReturnValue(method = "options", at = @At("RETURN"))
	private static OptionInstance<?>[] pocketglobes$transitions(OptionInstance<?>[] options) {
		OptionInstance<?>[] more = Arrays.copyOf(options, options.length + 1);
		more[options.length] = ClientOptions.option();
		return more;
	}
}
