package com.goldskinmc.pocketglobes.common.mixin.client;

import com.goldskinmc.pocketglobes.common.client.GhostOutline;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.ScrollWheelHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * While a folded room's ghost outline shows, the scroll wheel turns it a quarter at a time instead of changing the hotbar
 * slot (owner, Dec 14).
 */
@Mixin(MouseHandler.class)
abstract class MouseHandlerMixin {
	@WrapOperation(method = "onScroll", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/ScrollWheelHandler;getNextScrollWheelSelection(DII)I"))
	private int pocketglobes$turnOutline(double wheel, int selected, int size, Operation<Integer> original) {
		if (GhostOutline.scroll(wheel)) {
			return selected;
		}
		return original.call(wheel, selected, size);
	}
}
