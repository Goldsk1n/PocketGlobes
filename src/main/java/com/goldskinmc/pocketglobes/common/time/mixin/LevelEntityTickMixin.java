package com.goldskinmc.pocketglobes.common.time.mixin;

import com.goldskinmc.pocketglobes.common.time.ClientRoomRates;
import java.util.function.Consumer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** C1: on the client, entities in frozen rooms do not tick (arrows and items stop flying on locally, idle animations stop). */
@Mixin(Level.class)
public abstract class LevelEntityTickMixin {
	@Inject(method = "guardEntityTick", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$frozenOnClient(Consumer<?> tick, Entity entity, CallbackInfo ci) {
		if (ClientRoomRates.frozen(entity)) {
			ci.cancel();
		}
	}
}
