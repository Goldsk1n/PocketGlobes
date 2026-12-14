package com.goldskinmc.pocketglobes.common.holder;

import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/**
 * The block of a {@link RoomHolder}: where its miniature goes. Asked by block state, so the client finds the frame of a holder
 * placed inside a room from the room's snapshot alone, with no block entity there.
 */
public interface RoomHolderBlock {
	MiniatureFrame frame(BlockState state);

	/** The frame of a holder block, or null when the state is not one. */
	public static @Nullable MiniatureFrame frameOf(BlockState state) {
		return state.getBlock() instanceof RoomHolderBlock holder ? holder.frame(state) : null;
	}
}
