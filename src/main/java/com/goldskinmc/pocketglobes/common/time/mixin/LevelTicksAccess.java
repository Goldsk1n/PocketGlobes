package com.goldskinmc.pocketglobes.common.time.mixin;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import java.util.Queue;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.ticks.LevelChunkTicks;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.ticks.ScheduledTick;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** H12: a room's scheduled ticks are drained from its own chunks' containers and run through the level's queue. */
@Mixin(LevelTicks.class)
public interface LevelTicksAccess<T> {
	@Accessor("allContainers")
	Long2ObjectMap<LevelChunkTicks<T>> pocketglobes$containers();

	@Accessor("toRunThisTick")
	Queue<ScheduledTick<T>> pocketglobes$toRunThisTick();

	@Invoker("runCollectedTicks")
	void pocketglobes$runCollectedTicks(BiConsumer<BlockPos, T> output);

	@Invoker("cleanupAfterTick")
	void pocketglobes$cleanupAfterTick();
}
