package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.swap.Freeze;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Swaps spread over ticks (Dec 14): players neither use nor break a block in a frozen box (opening a chest there). */
@Mixin(ServerPlayerGameMode.class)
abstract class FreezeGameModeMixin {
	@Shadow
	@Final
	protected ServerPlayer player;

	@Inject(method = "useItemOn", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$frozenUse(ServerPlayer player, Level level, ItemStack stack, InteractionHand hand, BlockHitResult hit,
			CallbackInfoReturnable<InteractionResult> cir) {
		if (Freeze.frozen(level, hit.getBlockPos()) || Freeze.frozen(level, hit.getBlockPos().relative(hit.getDirection()))) {
			cir.setReturnValue(InteractionResult.FAIL);
		}
	}

	@Inject(method = "destroyBlock", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$frozenBreak(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
		if (Freeze.frozen(player.level(), pos)) {
			cir.setReturnValue(false);
		}
	}
}
