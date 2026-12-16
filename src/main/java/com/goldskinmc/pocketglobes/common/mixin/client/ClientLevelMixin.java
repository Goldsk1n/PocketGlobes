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
		com.goldskinmc.pocketglobes.common.client.OutsideParticles.tick((ClientLevel) (Object) this);
	}

	/** A block of the giant outside view animating: its particles go into the view, as large as it is. */
	@Inject(method = "doAddParticle", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$outsideParticle(net.minecraft.core.particles.ParticleOptions particle, boolean overrideLimiter, boolean alwaysShow, double x, double y,
			double z, double xd, double yd, double zd, CallbackInfo ci) {
		if (com.goldskinmc.pocketglobes.common.client.OutsideParticles.redirecting()) {
			com.goldskinmc.pocketglobes.common.client.OutsideParticles.particle(particle, alwaysShow, x, y, z, xd, yd, zd);
			ci.cancel();
		}
	}

	/** ... and its sounds play at its place in the view. */
	@Inject(method = "playLocalSound(DDDLnet/minecraft/sounds/SoundEvent;Lnet/minecraft/sounds/SoundSource;FFZ)V", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$outsideSound(double x, double y, double z, net.minecraft.sounds.SoundEvent sound, net.minecraft.sounds.SoundSource source, float volume,
			float pitch, boolean delay, CallbackInfo ci) {
		if (com.goldskinmc.pocketglobes.common.client.OutsideParticles.redirecting()) {
			com.goldskinmc.pocketglobes.common.client.OutsideParticles.sound((ClientLevel) (Object) this, x, y, z, sound, source, volume, pitch, delay);
			ci.cancel();
		}
	}

	@Inject(method = "getPrecipitationAt", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$roomPrecipitation(BlockPos pos, CallbackInfoReturnable<Biome.Precipitation> cir) {
		if (((ClientLevel) (Object) this).dimension() == PocketGlobes.POCKET) {
			cir.setReturnValue(RoomEnvs.clientPrecipitationAt(pos));
		}
	}
}
