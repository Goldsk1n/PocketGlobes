package com.goldskinmc.pocketglobes.common.time.mixin;

import com.goldskinmc.pocketglobes.common.time.RoomTimes;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** H7: block entities in rooms tick in their rooms' passes, not in the level's walk. */
@Mixin(Level.class)
public abstract class LevelBlockEntityMixin {
	@WrapOperation(method = "tickBlockEntities", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/entity/TickingBlockEntity;tick()V"))
	private void pocketglobes$holdForRoom(TickingBlockEntity ticker, Operation<Void> original) {
		if (!RoomTimes.holdTicker((Level) (Object) this, ticker)) {
			original.call(ticker);
		}
	}
}
