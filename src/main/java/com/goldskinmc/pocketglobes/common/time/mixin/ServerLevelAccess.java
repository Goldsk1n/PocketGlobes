package com.goldskinmc.pocketglobes.common.time.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.material.Fluid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** H12: what a room pass needs of the level that vanilla keeps private. */
@Mixin(ServerLevel.class)
public interface ServerLevelAccess {
	@Invoker("tickBlock")
	void pocketglobes$tickBlock(BlockPos pos, Block type);

	@Invoker("tickFluid")
	void pocketglobes$tickFluid(BlockPos pos, Fluid type);

	@Invoker("runBlockEvents")
	void pocketglobes$runBlockEvents();

	@Accessor("handlingTick")
	void pocketglobes$setHandlingTick(boolean handlingTick);
}
