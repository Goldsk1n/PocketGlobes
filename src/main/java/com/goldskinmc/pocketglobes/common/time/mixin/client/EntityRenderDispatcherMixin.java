package com.goldskinmc.pocketglobes.common.time.mixin.client;

import com.goldskinmc.pocketglobes.common.time.ClientRoomRates;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** C2: entities in frozen rooms are drawn at a fixed partial tick, so nothing between ticks moves either. */
@Mixin(EntityRenderDispatcher.class)
public abstract class EntityRenderDispatcherMixin {
	@ModifyVariable(method = "extractEntity", at = @At("HEAD"), argsOnly = true)
	private float pocketglobes$frozenPartialTick(float partialTicks, @Local(argsOnly = true) Entity entity) {
		return ClientRoomRates.frozen(entity) ? 1.0F : partialTicks;
	}
}
