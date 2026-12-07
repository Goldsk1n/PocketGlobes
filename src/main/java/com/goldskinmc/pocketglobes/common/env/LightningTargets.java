package com.goldskinmc.pocketglobes.common.env;

import net.minecraft.core.BlockPos;

/** The pocket level's way to vanilla's lightning target search (a rod in reach, else a creature near the spot, else the spot). */
public interface LightningTargets {
	BlockPos pocketglobes$lightningTarget(BlockPos spot);
}
