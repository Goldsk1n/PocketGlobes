package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.swap.Freeze;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ServerExplosion;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** Swaps spread over ticks (Dec 14): an explosion breaks nothing in a frozen box (with drops, before the block refuses). */
@Mixin(ServerExplosion.class)
abstract class FreezeExplosionMixin {
	@Shadow
	@Final
	private ServerLevel level;

	@ModifyReturnValue(method = "calculateExplodedPositions", at = @At("RETURN"))
	private List<BlockPos> pocketglobes$frozenBlocks(List<BlockPos> blown) {
		List<BlockPos> kept = new ArrayList<>(blown.size());
		for (BlockPos p : blown) {
			if (!Freeze.frozen(level, p)) {
				kept.add(p);
			}
		}
		return kept;
	}
}
