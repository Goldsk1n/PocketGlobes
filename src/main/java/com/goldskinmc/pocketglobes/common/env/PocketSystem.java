package com.goldskinmc.pocketglobes.common.env;

import org.jspecify.annotations.Nullable;

/** Added to {@code EnvironmentAttributeSystem} by a mixin: set on the pocket level's system, whose reads go to rooms (H1). */
public interface PocketSystem {
	void pocketglobes$setRooms(@Nullable RoomEnvs rooms);
}
