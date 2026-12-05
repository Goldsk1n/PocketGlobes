package com.goldskinmc.pocketglobes.common.mixin.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.client.ClientRoomEnvs;
import com.goldskinmc.pocketglobes.common.env.RoomEnvs;
import java.util.function.BooleanSupplier;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The client's pocket level: its attribute system answers per room (H1's tag), room clocks step with its tick, and rain or
 * snow is drawn per column from the room's weather (H10).
 */
@Mixin(ClientLevel.class)
abstract class ClientLevelMixin {
	@Inject(method = "<init>", at = @At("TAIL"))
	private void pocketglobes$init(CallbackInfo ci) {
		ClientRoomEnvs.onLevel((ClientLevel) (Object) this);
	}

	@Inject(method = "tick", at = @At("HEAD"))
	private void pocketglobes$tickRooms(BooleanSupplier haveTime, CallbackInfo ci) {
		ClientRoomEnvs.tick((ClientLevel) (Object) this);
	}

	@Inject(method = "getPrecipitationAt", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$roomPrecipitation(BlockPos pos, CallbackInfoReturnable<Biome.Precipitation> cir) {
		if (((ClientLevel) (Object) this).dimension() == PocketGlobes.POCKET) {
			cir.setReturnValue(RoomEnvs.clientPrecipitationAt(pos));
		}
	}
}
