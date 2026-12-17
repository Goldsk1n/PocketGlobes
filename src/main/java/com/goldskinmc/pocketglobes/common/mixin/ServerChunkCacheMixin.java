package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.sync.PocketChanges;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Marks the pocket's changed chunk sections, so a watched room is read again only where it changed ({@link PocketChanges}). */
@Mixin(ServerChunkCache.class)
abstract class ServerChunkCacheMixin {
	@Shadow
	@Final
	public ServerLevel level;

	@Inject(method = "blockChanged", at = @At("HEAD"))
	private void pocketglobes$blockChanged(BlockPos pos, CallbackInfo ci) {
		if (level.dimension() == PocketGlobes.POCKET) {
			PocketChanges.mark(SectionPos.asLong(pos));
			PocketChanges.blockChanged(SectionPos.asLong(pos));
		}
	}

	@Inject(method = "onLightUpdate", at = @At("HEAD"))
	private void pocketglobes$lightChanged(LightLayer layer, SectionPos pos, CallbackInfo ci) {
		if (level.dimension() == PocketGlobes.POCKET) {
			PocketChanges.mark(pos.asLong());
		}
	}
}
