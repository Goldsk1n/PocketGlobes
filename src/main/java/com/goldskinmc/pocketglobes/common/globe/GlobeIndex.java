package com.goldskinmc.pocketglobes.common.globe;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/** The globes placed in loaded chunks, per level, server side: kept by the block entities as they load and unload. */
public final class GlobeIndex {
	private static final Map<Level, Set<GlobeBlockEntity>> LOADED = new IdentityHashMap<>();

	static void add(GlobeBlockEntity globe) {
		if (globe.getLevel() instanceof ServerLevel level) {
			LOADED.computeIfAbsent(level, l -> Collections.newSetFromMap(new IdentityHashMap<>())).add(globe);
		}
	}

	static void remove(GlobeBlockEntity globe) {
		if (globe.getLevel() != null) {
			Set<GlobeBlockEntity> set = LOADED.get(globe.getLevel());
			if (set != null) {
				set.remove(globe);
			}
		}
	}

	public static List<GlobeBlockEntity> loaded(ServerLevel level) {
		Set<GlobeBlockEntity> set = LOADED.get(level);
		if (set == null) {
			return List.of();
		}
		set.removeIf(GlobeBlockEntity::isRemoved);
		return List.copyOf(set);
	}

	public static void clear() {
		LOADED.clear();
	}

	private GlobeIndex() {
	}
}
