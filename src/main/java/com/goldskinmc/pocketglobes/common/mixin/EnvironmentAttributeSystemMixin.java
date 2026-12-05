package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.env.PocketSystem;
import com.goldskinmc.pocketglobes.common.env.RoomEnvs;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.attribute.SpatialAttributeInterpolator;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * H1: every positional attribute read on the pocket level's system (server and client: sky, fog, light, burning, beds,
 * villager schedules, the daylight detector's sun) goes to the system of the room at that position, when it has one.
 */
@Mixin(EnvironmentAttributeSystem.class)
abstract class EnvironmentAttributeSystemMixin implements PocketSystem {
	@Unique
	private @Nullable RoomEnvs pocketglobes$rooms;

	@Override
	public void pocketglobes$setRooms(@Nullable RoomEnvs rooms) {
		pocketglobes$rooms = rooms;
	}

	@Inject(method = "getValue", at = @At("HEAD"), cancellable = true)
	private <V> void pocketglobes$roomValue(EnvironmentAttribute<V> attribute, Vec3 pos, @Nullable SpatialAttributeInterpolator interpolator,
			CallbackInfoReturnable<V> cir) {
		RoomEnvs rooms = pocketglobes$rooms;
		if (rooms != null) {
			EnvironmentAttributeSystem room = rooms.systemAt(pos);
			if (room != null) {
				cir.setReturnValue(room.getValue(attribute, pos, interpolator));
			}
		}
	}
}
