package com.goldskinmc.pocketglobes.common.holder;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;

/**
 * A placed block entity that shows a room and leads into it: today the globe, later any casing or display. Everything about
 * rooms (loading, syncing, nesting, entering and leaving) asks for this, never for a globe, so a new holder is a block, a
 * model and a {@link MiniatureFrame}. Holders register themselves in {@link HolderIndex} as they load and unload.
 */
public interface RoomHolder {
	/** The room shown, 0 while there is none. */
	int room();

	/** Implemented by {@code BlockEntity}. */
	BlockPos getBlockPos();

	/** Implemented by {@code BlockEntity}. */
	boolean isRemoved();

	/**
	 * The blocks the holder takes up: someone leaving its room is set down beside these, and someone going in comes from the
	 * side of their middle they stood on. One block unless the holder spans several (a display).
	 */
	default AABB bounds() {
		return new AABB(getBlockPos());
	}
}
