package com.goldskinmc.pocketglobes.common.mixin.client;

import com.goldskinmc.pocketglobes.common.room.RoomShellBlock;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** No outline box round the room's glass under the crosshair: the glass is drawn by {@code RoomGlass}, the box would be a wire cube in the air. */
@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
	@Inject(method = "submitBlockOutline", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$noGlassOutline(PoseStack pose, SubmitNodeCollector collector, LevelRenderState state, CallbackInfo ci) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level != null && mc.hitResult instanceof BlockHitResult hit
				&& mc.level.getBlockState(hit.getBlockPos()).getBlock() instanceof RoomShellBlock shell && !shell.isFloor()) {
			ci.cancel();
		}
	}
}
