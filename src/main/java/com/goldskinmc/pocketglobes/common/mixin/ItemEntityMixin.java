package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.globe.GlobeSafety;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Rule 1: a globe holding a room never despawns, and remembers where it last lay, for when it falls out of the world. */
@Mixin(ItemEntity.class)
abstract class ItemEntityMixin implements GlobeSafety.Grounded {
	@Unique
	private @Nullable Vec3 pocketglobes$lastGround;

	@Inject(method = "tick", at = @At("HEAD"))
	private void pocketglobes$neverDespawns(CallbackInfo ci) {
		ItemEntity self = (ItemEntity) (Object) this;
		if (!self.level().isClientSide() && GlobeSafety.holdsRoom(self.getItem())) {
			self.setUnlimitedLifetime();
			if (self.tickCount % 20 == 0) {
				com.goldskinmc.pocketglobes.common.room.GlobeCopies.update(self.level().getServer(), self);
			}
			// on the ground: the game's flag alone stays set after a teleport, so the block under it must hold it up
			BlockPos under = BlockPos.containing(self.getX(), self.getY() - 0.05, self.getZ());
			if (self.onGround() && self.getY() >= self.level().getMinY()
					&& !self.level().getBlockState(under).getCollisionShape(self.level(), under).isEmpty()) {
				pocketglobes$lastGround = self.position();
			}
		}
	}

	@Override
	public @Nullable Vec3 pocketglobes$lastGround() {
		return pocketglobes$lastGround;
	}
}
