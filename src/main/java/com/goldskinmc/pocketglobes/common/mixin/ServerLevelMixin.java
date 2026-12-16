package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.env.LightningTargets;
import com.goldskinmc.pocketglobes.common.sound.GlobeSounds;
import net.minecraft.core.Holder;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import com.goldskinmc.pocketglobes.common.env.RoomEnvServer;
import com.goldskinmc.pocketglobes.common.env.RoomEnvs;
import com.goldskinmc.pocketglobes.common.env.RoomSleep;
import java.util.List;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.players.SleepStatus;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The pocket's server level: its attribute system answers per room (H1's tag), room clocks and weather step at the start of
 * its tick (H12), vanilla's level-wide sleep skip is off (H11, rooms sleep on their own), rain and snow settle per room (H7),
 * and entity, passenger and chunk ticks run with their room as context (H5).
 */
@Mixin(ServerLevel.class)
abstract class ServerLevelMixin implements LightningTargets {
	@Shadow
	protected abstract BlockPos findLightningTargetAround(BlockPos pos);

	@Override
	public BlockPos pocketglobes$lightningTarget(BlockPos spot) {
		return findLightningTargetAround(spot);
	}

	/** Lightning in a room: its miniature's viewers are told (Dec 16). */
	@Inject(method = "addFreshEntity", at = @At("HEAD"))
	private void pocketglobes$strike(net.minecraft.world.entity.Entity entity, org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable<Boolean> cir) {
		ServerLevel self = (ServerLevel) (Object) this;
		if (entity instanceof net.minecraft.world.entity.LightningBolt && self.dimension() == PocketGlobes.POCKET) {
			com.goldskinmc.pocketglobes.common.sync.RoomWatch.struck(self, entity.blockPosition());
		}
	}

	@Inject(method = "<init>", at = @At("TAIL"))
	private void pocketglobes$tagSystem(CallbackInfo ci) {
		ServerLevel self = (ServerLevel) (Object) this;
		if (self.dimension() == PocketGlobes.POCKET) {
			RoomEnvServer.pocketCreated(self);
		}
	}

	@Inject(method = "tick", at = @At("HEAD"))
	private void pocketglobes$tickRooms(BooleanSupplier haveTime, CallbackInfo ci) {
		ServerLevel self = (ServerLevel) (Object) this;
		if (self.dimension() == PocketGlobes.POCKET) {
			RoomEnvServer.tick(self);
		}
	}

	@WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/SleepStatus;areEnoughSleeping(I)Z"))
	private boolean pocketglobes$noLevelSleep(SleepStatus status, int percentage, Operation<Boolean> original) {
		return ((ServerLevel) (Object) this).dimension() != PocketGlobes.POCKET && original.call(status, percentage);
	}

	@Shadow
	@Final
	private SleepStatus sleepStatus;
	@Shadow
	@Final
	private List<ServerPlayer> players;

	/**
	 * Players in rooms that follow this world count in its sleep vote (RoomSleep). The pocket's own count is not used (its
	 * rooms vote apart), so a change there is passed on to the other levels.
	 */
	@WrapMethod(method = "updateSleepingPlayerList")
	private void pocketglobes$followersVote(Operation<Void> original) {
		ServerLevel self = (ServerLevel) (Object) this;
		if (self.dimension() == PocketGlobes.POCKET) {
			for (ServerLevel level : self.getServer().getAllLevels()) {
				if (level != self) {
					level.updateSleepingPlayerList();
				}
			}
			return;
		}
		List<ServerPlayer> voters = RoomSleep.voters(self, players);
		if (voters == players) {
			original.call();
		} else if (sleepStatus.update(voters)) {
			RoomSleep.announce(self, sleepStatus, voters);
		}
	}

	/** Each tick, before the vote is read: followers move between rooms without this level hearing of it. */
	@Inject(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/SleepStatus;areEnoughSleeping(I)Z"))
	private void pocketglobes$recount(BooleanSupplier haveTime, CallbackInfo ci) {
		ServerLevel self = (ServerLevel) (Object) this;
		if (self.dimension() != PocketGlobes.POCKET && !RoomSleep.followers(self).isEmpty()) {
			self.updateSleepingPlayerList();
		}
	}

	@WrapOperation(method = "tick", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/server/players/SleepStatus;areEnoughDeepSleeping(ILjava/util/List;)Z"))
	private boolean pocketglobes$followersDeepSleep(SleepStatus status, int percentage, List<ServerPlayer> list, Operation<Boolean> original) {
		ServerLevel self = (ServerLevel) (Object) this;
		return original.call(status, percentage, self.dimension() == PocketGlobes.POCKET ? list : RoomSleep.voters(self, list));
	}

	@Inject(method = "wakeUpAllPlayers", at = @At("TAIL"))
	private void pocketglobes$wakeFollowers(CallbackInfo ci) {
		RoomSleep.wake((ServerLevel) (Object) this);
	}

	/** Sounds through a globe's glass ({@link GlobeSounds}): positional sounds, sounds following an entity, blocks broken. */
	@Inject(method = "playSeededSound(Lnet/minecraft/world/entity/Entity;DDDLnet/minecraft/core/Holder;Lnet/minecraft/sounds/SoundSource;FFJ)V", at = @At("TAIL"))
	private void pocketglobes$soundAt(Entity except, double x, double y, double z, Holder<SoundEvent> sound, SoundSource source, float volume,
			float pitch, long seed, CallbackInfo ci) {
		GlobeSounds.played((ServerLevel) (Object) this, except, x, y, z, sound, source, volume, pitch, seed);
	}

	/**
	 * Explosions: the game sends their sound inside the explosion's own message, past {@code playSeededSound}, so they are
	 * carried here, as loud and low as the client plays them (owner, Dec 16: TNT went unheard through the glass).
	 */
	@Inject(method = "explode(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/damagesource/DamageSource;Lnet/minecraft/world/level/ExplosionDamageCalculator;DDDFZLnet/minecraft/world/level/Level$ExplosionInteraction;Lnet/minecraft/core/particles/ParticleOptions;Lnet/minecraft/core/particles/ParticleOptions;Lnet/minecraft/util/random/WeightedList;Lnet/minecraft/core/Holder;)V",
			at = @At("TAIL"), require = 0)
	private void pocketglobes$explosionSound(Entity source, net.minecraft.world.damagesource.DamageSource damage,
			net.minecraft.world.level.ExplosionDamageCalculator calculator, double x, double y, double z, float r, boolean fire,
			net.minecraft.world.level.Level.ExplosionInteraction interaction, net.minecraft.core.particles.ParticleOptions small,
			net.minecraft.core.particles.ParticleOptions large, net.minecraft.util.random.WeightedList<?> particles, Holder<SoundEvent> sound,
			CallbackInfo ci) {
		if (source == null || !source.isSilent()) {
			ServerLevel self = (ServerLevel) (Object) this;
			GlobeSounds.explosions++;
			GlobeSounds.played(self, null, x, y, z, sound, SoundSource.BLOCKS, 4.0F, 0.7F, self.getRandom().nextLong());
		}
	}

	@Inject(method = "playSeededSound(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/core/Holder;Lnet/minecraft/sounds/SoundSource;FFJ)V",
			at = @At("TAIL"))
	private void pocketglobes$soundOf(Entity except, Entity from, Holder<SoundEvent> sound, SoundSource source, float volume, float pitch, long seed,
			CallbackInfo ci) {
		GlobeSounds.played((ServerLevel) (Object) this, except, from.getX(), from.getY(), from.getZ(), sound, source, volume, pitch, seed);
	}

	@Inject(method = "levelEvent", at = @At("TAIL"))
	private void pocketglobes$levelEvent(Entity source, int type, BlockPos pos, int data, CallbackInfo ci) {
		GlobeSounds.levelEvent((ServerLevel) (Object) this, source, type, pos, data);
	}

	@Inject(method = "tickPrecipitation", at = @At("HEAD"), cancellable = true)
	private void pocketglobes$roomPrecipitation(BlockPos pos, CallbackInfo ci) {
		ServerLevel self = (ServerLevel) (Object) this;
		if (self.dimension() == PocketGlobes.POCKET) {
			RoomEnvServer.precipitate(self, pos);
			ci.cancel();
		}
	}

	@WrapMethod(method = "tickNonPassenger")
	private void pocketglobes$entityRoom(Entity entity, Operation<Void> original) {
		RoomEnvs.inRoom((ServerLevel) (Object) this, entity.getX(), entity.getZ(), () -> original.call(entity));
	}

	@WrapMethod(method = "tickPassenger")
	private void pocketglobes$passengerRoom(Entity vehicle, Entity entity, Operation<Void> original) {
		RoomEnvs.inRoom((ServerLevel) (Object) this, entity.getX(), entity.getZ(), () -> original.call(vehicle, entity));
	}

	@WrapMethod(method = "tickChunk")
	private void pocketglobes$chunkRoom(LevelChunk chunk, int tickSpeed, Operation<Void> original) {
		RoomEnvs.inRoom((ServerLevel) (Object) this, chunk.getPos().getMinBlockX(), chunk.getPos().getMinBlockZ(), () -> original.call(chunk, tickSpeed));
	}
}
