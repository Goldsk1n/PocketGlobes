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
	@Shadow
	@org.spongepowered.asm.mixin.Final
	protected net.minecraft.server.level.ServerPlayer player;

	@Inject(method = "destroyBlock", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$keepShell(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
		if (level.getBlockState(pos).getBlock() instanceof RoomShellBlock) {
			cir.setReturnValue(false);
			return;
		}
		// a Globe Extension goes only with its section empty, and a globe not while extensions are joined (Dec 12)
		net.minecraft.network.chat.Component why = com.goldskinmc.pocketglobes.common.globe.Assemblies.refusal(level, pos);
		if (why != null) {
			player.sendOverlayMessage(why);
			cir.setReturnValue(false);
		}
	}
}
