package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.sync.OutsideWatch;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A globe whose outside runs counts as a player standing there for despawning (owner, Dec 8): with the world round it
 * running, a player elsewhere in the dimension, farther than 128 blocks, would otherwise make its hostile creatures vanish
 * at their first tick. When such a globe is nearer than every player, the game's own despawn rule is run from the globe.
 */
@Mixin(Mob.class)
abstract class MobMixin {
	@Inject(method = "checkDespawn", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$globeAsPlayer(CallbackInfo ci) {
		Mob self = (Mob) (Object) this;
		if (!(self.level() instanceof ServerLevel level) || level.getDifficulty() == Difficulty.PEACEFUL) {
			return;
		}
		double globe = OutsideWatch.nearestRunningGlobe(level, self.position());
		if (globe == Double.POSITIVE_INFINITY) {
			return;
		}
		Player player = level.getNearestPlayer(self, -1.0);
		if (player != null && player.distanceToSqr(self) <= globe) {
			return;   // a real player decides, as always
		}
		ci.cancel();
		boolean persistent = self.isPersistenceRequired() || self.requiresCustomPersistence();
		int instant = self.getType().getCategory().getDespawnDistance();
		if (!persistent && globe > (double) instant * instant && self.removeWhenFarAway(globe)) {
			self.discard();
			return;
		}
		int keep = self.getType().getCategory().getNoDespawnDistance();
		if (!persistent && self.getNoActionTime() > 600 && self.getRandom().nextInt(800) == 0 && globe > (double) keep * keep && self.removeWhenFarAway(globe)) {
			self.discard();
		} else if (globe < (double) keep * keep) {
			self.setNoActionTime(0);
		}
	}
}
