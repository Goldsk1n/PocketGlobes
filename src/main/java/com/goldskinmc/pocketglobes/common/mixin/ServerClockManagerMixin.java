package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.world.clock.ClockState;
import net.minecraft.world.clock.PackedClockStates;
import net.minecraft.world.clock.ServerClockManager;
import net.minecraft.world.clock.WorldClock;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Keeps our pocket's world clock out of vanilla's {@code world_clocks} save. Nothing needs its count kept: each room has
 * its own clock in our own data, and the pocket clock only stops {@code /time} there from moving the overworld's. Saved
 * there, a world opened without the mod logged a parse error for the whole save (G14).
 */
@Mixin(ServerClockManager.class)
abstract class ServerClockManagerMixin {
	@Inject(method = "packState", at = @At("RETURN"), cancellable = true)
	private void pocketglobes$leaveOutOurClocks(CallbackInfoReturnable<PackedClockStates> cir) {
		Map<Holder<WorldClock>, ClockState> clocks = cir.getReturnValue().clocks();
		if (clocks.keySet().stream().noneMatch(ServerClockManagerMixin::ours)) {
			return;
		}
		Map<Holder<WorldClock>, ClockState> kept = new LinkedHashMap<>();
		clocks.forEach((clock, state) -> {
			if (!ours(clock)) {
				kept.put(clock, state);
			}
		});
		cir.setReturnValue(new PackedClockStates(kept));
	}

	private static boolean ours(Holder<WorldClock> clock) {
		return clock.unwrapKey().map(key -> key.identifier().getNamespace().equals(PocketGlobes.ID)).orElse(false);
	}
}
