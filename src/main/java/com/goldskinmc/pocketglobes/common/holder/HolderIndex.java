package com.goldskinmc.pocketglobes.common.holder;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;

/**
 * The room holders placed in loaded chunks, per level, server side: kept by the holders' block entities as they load
 * ({@code setLevel}, {@code clearRemoved}) and unload ({@code setRemoved}).
 */
public final class HolderIndex {
	private static final Map<Level, Set<RoomHolder>> LOADED = new IdentityHashMap<>();

	public static void add(RoomHolder holder, Level level) {
		if (level instanceof ServerLevel) {
			LOADED.computeIfAbsent(level, l -> Collections.newSetFromMap(new IdentityHashMap<>())).add(holder);
		}
	}

	public static void remove(RoomHolder holder, Level level) {
		if (level != null) {
			Set<RoomHolder> set = LOADED.get(level);
			if (set != null) {
				set.remove(holder);
			}
		}
	}

	public static List<RoomHolder> loaded(ServerLevel level) {
		Set<RoomHolder> set = LOADED.get(level);
		if (set == null) {
			return List.of();
		}
		set.removeIf(RoomHolder::isRemoved);
		return List.copyOf(set);
	}

	public static void clear() {
		LOADED.clear();
	}

	private HolderIndex() {
	}
}
