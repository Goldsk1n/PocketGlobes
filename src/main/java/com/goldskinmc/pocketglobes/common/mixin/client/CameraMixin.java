package com.goldskinmc.pocketglobes.common.mixin.client;

import com.goldskinmc.pocketglobes.common.client.GlobeZoom;
import net.minecraft.client.Camera;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The camera flying into a globe ({@link GlobeZoom}): its pose, and a near plane as small as it is. */
@Mixin(Camera.class)
abstract class CameraMixin {
	@Shadow
	protected abstract void setPosition(Vec3 position);

	@Shadow
	protected abstract void setRotation(float yRot, float xRot);

	@Inject(method = "alignWithEntity", at = @At("TAIL"))
	private void pocketglobes$zoom(float partialTicks, CallbackInfo ci) {
		GlobeZoom.Pose pose = GlobeZoom.pose();
		if (pose != null) {
			if (pose.scale() < 1) {
				GlobeZoom.flyFrames++;
			}
			if (!pose.ownTurn()) {
				setRotation(pose.yaw(), pose.pitch());
			}
			setPosition(pose.eye());
		}
	}

	@ModifyArg(method = "update", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Camera;setupPerspective(FFFFF)V"), index = 0)
	private float pocketglobes$near(float zNear) {
		return zNear * GlobeZoom.scale();
	}
}
