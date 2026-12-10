package com.goldskinmc.pocketglobes.common.mixin.client;

import com.goldskinmc.pocketglobes.common.room.RoomShellBlock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A room's shell is not broken, not even in creative (owner, Dec 10): the client does not start or carry on breaking it, so
 * it never vanishes for a moment before the server puts it back ({@code ServerPlayerGameModeMixin} refuses it there).
 */
@Mixin(MultiPlayerGameMode.class)
abstract class MultiPlayerGameModeMixin {
	@Inject(method = {"startDestroyBlock", "continueDestroyBlock"}, at = @At("HEAD"), cancellable = true)
	private void pocketglobes$keepShell(BlockPos pos, Direction face, CallbackInfoReturnable<Boolean> cir) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level != null && mc.level.getBlockState(pos).getBlock() instanceof RoomShellBlock) {
			cir.setReturnValue(false);
		}
	}
}
