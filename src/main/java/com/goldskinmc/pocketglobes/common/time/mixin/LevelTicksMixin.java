package com.goldskinmc.pocketglobes.common.time.mixin;

import com.goldskinmc.pocketglobes.common.time.RoomTimes;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.ticks.ScheduledTick;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** H8: ticks scheduled in a room are kept in the room's time, whichever clock made them. */
@Mixin(LevelTicks.class)
public abstract class LevelTicksMixin<T> {
	@ModifyVariable(method = "schedule", at = @At("HEAD"), argsOnly = true)
	private ScheduledTick<T> pocketglobes$inRoomTime(ScheduledTick<T> tick) {
		return RoomTimes.rebase((LevelTicks<?>) (Object) this, tick);
	}
}
