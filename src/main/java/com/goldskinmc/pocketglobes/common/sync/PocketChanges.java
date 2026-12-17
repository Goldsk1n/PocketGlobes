package com.goldskinmc.pocketglobes.common.sync;

import com.goldskinmc.pocketglobes.common.room.RoomShape;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;

/**
 * The pocket's chunk sections whose blocks, block entities or light changed since a room's reader last asked (Dec 13: rooms
 * read again only where they changed, owner). Each room section is exactly one chunk section, so a mark is one section of
 * one room. Marked from the server's own change paths ({@code ServerChunkCacheMixin}: every block change sent to clients,
 * every light update), from the light thread too, so the set is concurrent.
 */
public final class PocketChanges {
	private static final Set<Long> DIRTY = ConcurrentHashMap.newKeySet();
	/** For comparisons: {@code -Dpocketglobes.fullReads=true} reads every watched room whole each time, as before. */
	public static final boolean FULL_READS = Boolean.getBoolean("pocketglobes.fullReads");

	public static void mark(long section) {
		DIRTY.add(section);
	}

	/** Block changes per section since the server started: whether a room changed while its read waited for the light. */
	private static final java.util.Map<Long, Integer> BLOCK_CHANGES = new java.util.concurrent.ConcurrentHashMap<>();

	public static void blockChanged(long section) {
		BLOCK_CHANGES.merge(section, 1, Integer::sum);
	}

	public static int blockChanges(long section) {
		return BLOCK_CHANGES.getOrDefault(section, 0);
	}

	/** Whether this chunk section changed since last asked; forgets it. */
	public static boolean take(long section) {
		return DIRTY.remove(section);
	}

	/** The chunk section a room's section is. */
	public static long sectionOf(int room, int packed) {
		BlockPos o = Rooms.origin(room);
		return SectionPos.asLong(SectionPos.blockToSectionCoord(o.getX() + 16 * RoomShape.x(packed) - 1),
				SectionPos.blockToSectionCoord(o.getY() + 16 * RoomShape.y(packed) - 1),
				SectionPos.blockToSectionCoord(o.getZ() + 16 * RoomShape.z(packed) - 1));
	}

	public static void clear() {
		DIRTY.clear();
		BLOCK_CHANGES.clear();
	}

	private PocketChanges() {
	}
}
