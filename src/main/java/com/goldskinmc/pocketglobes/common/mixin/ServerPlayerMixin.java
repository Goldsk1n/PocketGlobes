package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.env.RoomEnvs;
import com.goldskinmc.pocketglobes.common.env.RoomSleep;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.datafixers.util.Either;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Unit;
import net.minecraft.world.attribute.BedRule;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;

/**
 * H5 for players: their own tick (from the network handler, not the level's entity loop: the bed's "still dark?" check) and
 * getting into a bed (from a packet) run with the room they are in, or the bed's, as the pocket's context.
 */
@Mixin(ServerPlayer.class)
abstract class ServerPlayerMixin {
	@WrapMethod(method = "doTick")
	private void pocketglobes$playerRoom(Operation<Void> original) {
		ServerPlayer self = (ServerPlayer) (Object) this;
		RoomEnvs.inRoom(self.level(), self.getX(), self.getZ(), () -> original.call());
	}

	@WrapMethod(method = "startSleepInBed")
	private Either<Player.BedSleepingProblem, Unit> pocketglobes$bedRoom(AbstractBedBlock bed, BlockState state, BedRule rule, BlockPos pos,
			Operation<Either<Player.BedSleepingProblem, Unit>> original) {
		ServerPlayer self = (ServerPlayer) (Object) this;
		// a room following the world sleeps as that world does: no sleep where it has no night (RoomSleep)
		BedRule roomRule = RoomSleep.rule(self, pos, rule);
		Either<Player.BedSleepingProblem, Unit> result = RoomEnvs.inRoom(self.level(), pos.getX() + 0.5, pos.getZ() + 0.5,
				() -> original.call(bed, state, roomRule, pos));
		if (result.right().isPresent()) {
			RoomSleep.hint(self, pos);
		}
		return result;
	}
}
