package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.swap.Freeze;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Swaps spread over ticks (Dec 14): a piston moves nothing into, out of or within a frozen box. */
@Mixin(PistonStructureResolver.class)
abstract class FreezePistonMixin {
	@Shadow
	@Final
	private Level level;
	@Shadow
	@Final
	private Direction pushDirection;
	@Shadow
	@Final
	private List<BlockPos> toPush;
	@Shadow
	@Final
	private List<BlockPos> toDestroy;

	@Inject(method = "resolve", at = @At("RETURN"), cancellable = true)
	private void pocketglobes$frozenPush(CallbackInfoReturnable<Boolean> cir) {
		if (!cir.getReturnValueZ()) {
			return;
		}
		for (BlockPos p : toPush) {
			if (Freeze.frozen(level, p) || Freeze.frozen(level, p.relative(pushDirection))) {
				cir.setReturnValue(false);
				return;
			}
		}
		for (BlockPos p : toDestroy) {
			if (Freeze.frozen(level, p)) {
				cir.setReturnValue(false);
				return;
			}
		}
	}
}
