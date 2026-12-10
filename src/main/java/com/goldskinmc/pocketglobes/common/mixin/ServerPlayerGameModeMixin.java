package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.room.RoomShellBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayerGameMode;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A room's shell is not broken by players, creative ones too (owner, Dec 10; survival cannot, as with bedrock): a refused
 * break sends the block back to the client. Commands can still replace it.
 */
@Mixin(ServerPlayerGameMode.class)
abstract class ServerPlayerGameModeMixin {
	@Shadow
	protected ServerLevel level;

	@Inject(method = "destroyBlock", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$keepShell(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
		if (level.getBlockState(pos).getBlock() instanceof RoomShellBlock) {
			cir.setReturnValue(false);
		}
	}
}
