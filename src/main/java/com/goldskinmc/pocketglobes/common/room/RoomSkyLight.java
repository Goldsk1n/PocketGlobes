package com.goldskinmc.pocketglobes.common.room;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Mends a room left darker than its sky (owner, Dec 16: a globe just set down showed its floor lit as the world's, then
 * darker). Now and then the game's light engine leaves a room it was built in with sky light 7 under its open glass roof,
 * lit only sideways through the walls (one new room in three, in tests, where the same room got 15 the next run); the room
 * and everything in it then drew darker than the world round its globe. While a room is watched, the cell under the middle
 * of each section's roof is looked at every {@link #EVERY} ticks; air there under glass gets the full sky, so less means
 * the column's light was left wrong, and the section's columns are checked again.
 */
public final class RoomSkyLight {
	private RoomSkyLight() {
	}

	private static final int EVERY = 200;
	private static final Map<Integer, Integer> checkedAt = new HashMap<>();
	/** Sections mended since the server started, for tests. */
	public static int mended;

	public static void check(ServerLevel pocket, int room, RoomShape shape, int now) {
		Integer at = checkedAt.get(room);
		if (at != null && now - at < EVERY) {
			return;
		}
		checkedAt.put(room, now);
		BlockPos o = Rooms.origin(room);
		for (int packed : shape.sections()) {
			int lx = 16 * RoomShape.x(packed), ly = 16 * RoomShape.y(packed), lz = 16 * RoomShape.z(packed);
			if (shape.kind(lx + 7, ly + 14, lz + 7) != RoomShape.Kind.GLASS) {
				continue;   // joined above: no roof over this section
			}
			BlockPos under = o.offset(lx + 7, ly + 13, lz + 7);
			if (!pocket.isLoaded(under) || !pocket.getBlockState(under).isAir() || pocket.getBrightness(LightLayer.SKY, under) >= 15) {
				continue;
			}
			mend(pocket, o.offset(lx, ly, lz));
			mended++;
			PocketGlobes.LOG.info("room {}: sky light under its roof was {}, light checked again", room, pocket.getBrightness(LightLayer.SKY, under));
		}
	}

	/** The section's columns: their sky sources worked out again, and the roof and the row under it checked. */
	private static void mend(ServerLevel pocket, BlockPos origin) {
		var engine = pocket.getChunkSource().getLightEngine();
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		for (int x = -1; x <= 14; x++) {
			for (int z = -1; z <= 14; z++) {
				p.set(origin.getX() + x, origin.getY() + 14, origin.getZ() + z);
				LevelChunk chunk = pocket.getChunkAt(p);
				chunk.getSkyLightSources().update(pocket, p.getX() & 15, p.getY(), p.getZ() & 15);
				engine.checkBlock(p.immutable());
				engine.checkBlock(p.below().immutable());
			}
		}
	}

	public static void forget() {
		checkedAt.clear();
	}
}
