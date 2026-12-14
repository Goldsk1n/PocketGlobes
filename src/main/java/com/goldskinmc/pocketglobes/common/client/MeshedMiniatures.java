package com.goldskinmc.pocketglobes.common.client;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;

/**
 * Spike (Dec 14): a placed globe's room baked into the chunk mesh of the section it stands in, instead of drawn by our
 * renderer each frame. On with {@code -Dpocketglobes.meshMiniatures=true} (Fabric only); the renderer then leaves out the
 * blocks of placed globes' rooms and still draws their sky, creatures, signs and chests, and the loader's block model adds
 * the room's quads when the section is meshed ({@code MeshedGlobeModel}). A section is meshed again when the room's mesh
 * it was built from is no longer the one installed.
 */
public final class MeshedMiniatures {
	public static final boolean ENABLED = Boolean.getBoolean("pocketglobes.meshMiniatures");
	/** The mesh version each globe's section was last meshed with, by globe position; -1 while meshed without one. */
	private static final Map<BlockPos, Integer> MESHED = new ConcurrentHashMap<>();
	/** Sections asked to mesh again (for tests). */
	public static volatile int remeshes;
	/** Quads of rooms put into chunk meshes, and globes meshed with a room (for tests). */
	public static final java.util.concurrent.atomic.AtomicLong QUADS = new java.util.concurrent.atomic.AtomicLong(), GLOBES = new java.util.concurrent.atomic.AtomicLong(),
			NANOS = new java.util.concurrent.atomic.AtomicLong();

	/** Called by the chunk mesher's thread when it baked a globe's room (or found no mesh yet: -1). */
	public static void meshed(BlockPos pos, int version) {
		MESHED.put(pos.immutable(), version);
	}

	/** Render thread, each frame a placed globe is drawn: its section meshed again when its room's mesh changed. */
	public static void check(BlockPos pos, int room) {
		RoomMesh mesh = ClientRooms.mesh(room);
		int want = mesh == null ? -1 : mesh.version;
		Integer had = MESHED.get(pos);
		if (had != null && had == want) {
			return;
		}
		MESHED.put(pos.immutable(), want);   // asked once; the mesher sets it again when it runs
		Minecraft.getInstance().levelExtractor.setSectionDirty(SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getY()),
				SectionPos.blockToSectionCoord(pos.getZ()));
		remeshes++;
	}

	private MeshedMiniatures() {
	}
}
