package com.goldskinmc.pocketglobes.common.time.mixin;

import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * H16: a brain reads its schedule (villagers' day, rest and work) when 20 ticks of game time passed since its last read. In a
 * room, game time is the room's own clock (H11), which is behind the server's when the room was unloaded for a while or runs
 * slow, and ahead when it runs fast. A mob whose last read was stamped in the other time (made by a command or spawn egg
 * outside a pass, or carried in or out of a room) then waited until that clock caught up: a villager made at night in a
 * room that lagged stayed asleep through the room's day. When the time is behind the stamp, the brain reads it now.
 */
@Mixin(Brain.class)
public abstract class BrainScheduleMixin {
	@Shadow
	private long lastScheduleUpdate;

	@Inject(method = "updateActivityFromSchedule", at = @At("HEAD"))
	private void pocketglobes$timeWentBack(EnvironmentAttributeSystem attributes, long gameTime, Vec3 pos, CallbackInfo ci) {
		if (gameTime < lastScheduleUpdate) {
			lastScheduleUpdate = gameTime - 21;
		}
	}
}
