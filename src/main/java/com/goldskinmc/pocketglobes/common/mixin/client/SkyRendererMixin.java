package com.goldskinmc.pocketglobes.common.mixin.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.env.RoomEnv;
import com.goldskinmc.pocketglobes.common.env.RoomEnvs;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SkyRenderer;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.dimension.DimensionType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import com.goldskinmc.pocketglobes.common.client.NestedBackdrop;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.renderpearl.api.commands.RenderPass;
import net.minecraft.world.level.MoonPhase;

/**
 * Inside a room with a fixed sky ({@link RoomEnv#fixed}): the sky dome of the world round its globe, so a
 * room in the Nether has none (its haze only) and one in the End the End's.
 */
@Mixin(SkyRenderer.class)
abstract class SkyRendererMixin {
	@WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/dimension/DimensionType;skybox()Lnet/minecraft/world/level/dimension/DimensionType$Skybox;"))
	private DimensionType.Skybox pocketglobes$roomSkybox(DimensionType type, Operation<DimensionType.Skybox> original, ClientLevel level,
			float partialTicks, Camera camera, SkyRenderState state) {
		if (level.dimension() == PocketGlobes.POCKET) {
			RoomEnv env = RoomEnvs.CLIENT.at(camera.position().x, camera.position().z);
			RoomEnv.FixedSky fixed = env == null || env.ownSky ? null : env.fixed;
			if (fixed != null) {
				var world = level.registryAccess().lookupOrThrow(Registries.DIMENSION_TYPE).get(fixed.dimension());
				if (world.isPresent()) {
					return world.get().value().skybox();
				}
			}
		}
		return original.call(type);
	}

	/** In a room whose globe stands in another room: that room's world beyond its glass, after the stars ({@link NestedBackdrop}). */
	@WrapOperation(method = "render", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/SkyRenderer;renderSunMoonAndStars(Lcom/mojang/renderpearl/api/commands/RenderPass;Lcom/mojang/blaze3d/vertex/PoseStack;FFFLnet/minecraft/world/level/MoonPhase;FF)V"))
	private void pocketglobes$backdrop(SkyRenderer self, RenderPass pass, PoseStack pose, float sun, float moon, float stars, MoonPhase phase, float rain,
			float starBrightness, Operation<Void> original) {
		original.call(self, pass, pose, sun, moon, stars, phase, rain, starBrightness);
		NestedBackdrop.draw(pass);
	}
}
