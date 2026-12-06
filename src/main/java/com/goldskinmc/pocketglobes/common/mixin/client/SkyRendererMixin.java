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

/**
 * Inside a room with a fixed sky in the world's look ({@link RoomEnv#fixed}): the sky dome of the world round its globe, so a
 * room in the Nether has none (its haze only) and one in the End the End's.
 */
@Mixin(SkyRenderer.class)
abstract class SkyRendererMixin {
	@WrapOperation(method = "extractRenderState", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/dimension/DimensionType;skybox()Lnet/minecraft/world/level/dimension/DimensionType$Skybox;"))
	private DimensionType.Skybox pocketglobes$roomSkybox(DimensionType type, Operation<DimensionType.Skybox> original, ClientLevel level,
			float partialTicks, Camera camera, SkyRenderState state) {
		if (level.dimension() == PocketGlobes.POCKET && RoomEnv.look != RoomEnv.Look.NOON) {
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
}
