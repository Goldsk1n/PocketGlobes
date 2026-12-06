package com.goldskinmc.pocketglobes.common.env;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.Holder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.clock.WorldClock;
import org.jspecify.annotations.Nullable;

/**
 * Where {@code /time} and {@code /weather} act when run in a room (owner, Dec 6). The pocket's default clock is the
 * overworld's (its dimension type), so anything that changes the pocket's time (these commands, {@code execute in}, command
 * blocks, other mods) changes the world's, which rooms that follow the world take each tick; vanilla weather is the server's,
 * so it already reaches them. Only a room with a time of its own needs the command sent to it instead, found by where the
 * command runs, through globes in rooms as {@link RoomSleep#base} traces them. The world's tick counter is never touched.
 */
public final class RoomTime {
	private RoomTime() {
	}

	/** The room a command runs in, or -1. */
	private static int roomAt(CommandSourceStack source) {
		if (source.getLevel().dimension() != PocketGlobes.POCKET) {
			return -1;
		}
		return RoomLayout.roomAt(Mth.floor(source.getPosition().x), Mth.floor(source.getPosition().z));
	}

	/** The room with a time of its own whose time a command run here sets, or null when it is the world's. */
	public static @Nullable RoomEnv ownRoomAt(CommandSourceStack source) {
		int here = roomAt(source);
		if (here <= 0) {
			return null;
		}
		int own = RoomSleep.base(source.getServer(), here).room();
		return own > 0 ? RoomEnvServer.env(source.getServer(), own) : null;
	}

	/** True when a command runs in a room that follows the world: what it changes is that world's. */
	public static boolean followsAt(CommandSourceStack source) {
		int here = roomAt(source);
		return here > 0 && RoomSleep.base(source.getServer(), here).level() != null;
	}

	/** A world's clock: its dimension's own (the overworld's, the End's), or the overworld's for one without (the Nether). */
	public static Holder<WorldClock> clockOf(ServerLevel level) {
		return level.dimensionType().defaultClock().or(() -> level.getServer().overworld().dimensionType().defaultClock()).orElseThrow();
	}

	/**
	 * The clock {@code /time} without a named clock acts on, run in a room that follows the world: the clock of the world
	 * round its globe (the pocket's own default is the overworld's), or null outside such a room.
	 */
	public static @Nullable Holder<WorldClock> followedClockAt(CommandSourceStack source) {
		int here = roomAt(source);
		if (here <= 0) {
			return null;
		}
		ServerLevel base = RoomSleep.base(source.getServer(), here).level();
		return base == null ? null : clockOf(base);
	}

	/** As vanilla's time commands return a time. */
	public static int wrap(long ticks) {
		return Math.toIntExact(ticks % Integer.MAX_VALUE);
	}
}
