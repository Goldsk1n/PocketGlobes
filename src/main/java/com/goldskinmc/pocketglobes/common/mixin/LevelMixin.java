package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.env.RoomContext;
import com.goldskinmc.pocketglobes.common.env.RoomEnvs;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The pocket level's reads of daylight and weather, per room: darkness at a position (H2, H3: spawning, saplings, grass,
 * burning, the daylight detector), daylight with no position for the room being ticked (H4: beds, mob AI), rain and snow at
 * a position (H6), no vanilla weather in the pocket (H8), and the client's rain level from the room at the camera (H9).
 */
@Mixin(Level.class)
abstract class LevelMixin implements RoomContext {
	@Unique
	private int pocketglobes$room = -1;

	@Override
	public int pocketglobes$room() {
		return pocketglobes$room;
	}

	@Override
	public void pocketglobes$setRoom(int room) {
		pocketglobes$room = room;
	}

	// H2: an override of LevelReader's default, added to Level
	public int getMaxLocalRawBrightness(BlockPos pos) {
		Level self = (Level) (Object) this;
		int darken = RoomEnvs.darkenAt(self, pos);
		return self.getMaxLocalRawBrightness(pos, darken < 0 ? self.getSkyDarken() : darken);
	}

	// H3: the same for the effective sky light
	public int getEffectiveSkyBrightness(BlockPos pos) {
		Level self = (Level) (Object) this;
		int darken = RoomEnvs.darkenAt(self, pos);
		return Math.max(self.getBrightness(LightLayer.SKY, pos) - (darken < 0 ? self.getSkyDarken() : darken), 0);
	}

	@Inject(method = "isBrightOutside", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$roomDaylight(CallbackInfoReturnable<Boolean> cir) {
		Level self = (Level) (Object) this;
		int darken = RoomEnvs.contextDarken(self);
		if (darken >= 0) {
			cir.setReturnValue(!self.dimensionType().hasFixedTime() && darken < 4);
		}
	}

	@Inject(method = "precipitationAt", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$roomPrecipitation(BlockPos pos, CallbackInfoReturnable<Biome.Precipitation> cir) {
		Level self = (Level) (Object) this;
		RoomEnvs envs = RoomEnvs.of(self);
		if (envs != null) {
			cir.setReturnValue(envs.precipitationAt(self, pos));
		}
	}

	@Inject(method = "canHaveWeather", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$noPocketWeather(CallbackInfoReturnable<Boolean> cir) {
		if (((Level) (Object) this).dimension() == PocketGlobes.POCKET) {
			cir.setReturnValue(false);
		}
	}

	@Inject(method = "getRainLevel", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$roomRain(float partialTick, CallbackInfoReturnable<Float> cir) {
		Level self = (Level) (Object) this;
		if (self.isClientSide() && self.dimension() == PocketGlobes.POCKET) {
			cir.setReturnValue(RoomEnvs.clientRainLevel(partialTick));
		}
	}

	@Inject(method = "getThunderLevel", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$roomThunder(float partialTick, CallbackInfoReturnable<Float> cir) {
		Level self = (Level) (Object) this;
		if (self.isClientSide() && self.dimension() == PocketGlobes.POCKET) {
			cir.setReturnValue(RoomEnvs.clientThunderLevel(partialTick));
		}
	}
}
