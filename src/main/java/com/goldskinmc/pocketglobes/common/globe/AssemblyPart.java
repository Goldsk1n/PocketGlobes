package com.goldskinmc.pocketglobes.common.globe;

import com.goldskinmc.pocketglobes.common.room.RoomShape;
import net.minecraft.core.BlockPos;

/**
 * A block of a room's assembly (Dec 12: rooms of any shape from sections): its globe, or a Globe Extension joined to it.
 * Each keeps its room, its own section and the room's whole shape, synced to clients, so it draws its own part of the room
 * (its section's miniature, and the frame and glass round it) without asking for anything.
 */
public interface AssemblyPart {
	int room();

	/** Its section, packed ({@link RoomShape#pack}): {@link RoomShape#CORE} for the globe. */
	int section();

	/** The room's sections, as the server last told it. */
	RoomShape shape();

	BlockPos getBlockPos();

	/** Where the room's globe stands: this block less its section's offset. */
	default BlockPos corePos() {
		int s = section();
		return getBlockPos().offset(-RoomShape.x(s), -RoomShape.y(s), -RoomShape.z(s));
	}
}
