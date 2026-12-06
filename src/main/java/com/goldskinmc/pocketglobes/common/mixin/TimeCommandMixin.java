package com.goldskinmc.pocketglobes.common.mixin;

import com.goldskinmc.pocketglobes.common.env.RoomEnv;
import com.goldskinmc.pocketglobes.common.env.RoomEnvData;
import com.goldskinmc.pocketglobes.common.env.RoomEnvServer;
import com.goldskinmc.pocketglobes.common.env.RoomTime;
import com.goldskinmc.pocketglobes.common.time.RateReport;
import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.commands.TimeCommand;
import net.minecraft.world.clock.ClockManager;
import net.minecraft.world.clock.ClockTimeMarker;
import net.minecraft.world.clock.WorldClock;
import net.minecraft.world.timeline.Timeline;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/**
 * {@code /time} in a room ({@link RoomTime}): in a room with a time of its own, the forms that use the dimension's clock
 * ({@code time set|add|pause|resume|query}, not {@code time of <clock>} or {@code query gametime}) act on the room's clock
 * and say so; in a room that follows the world they act on the world's clock, as they would beside the globe, and add a
 * line saying the world's time changed.
 */
@Mixin(TimeCommand.class)
abstract class TimeCommandMixin {
	/** The source that just asked for its dimension's clock: the command did not name a clock. */
	@Unique
	private static final ThreadLocal<CommandSourceStack> pocketglobes$byDefault = new ThreadLocal<>();

	@WrapMethod(method = "getDefaultClock")
	private static Holder<WorldClock> pocketglobes$markDefault(CommandSourceStack source, Operation<Holder<WorldClock>> original) {
		// in a room that follows the world: the clock of the world round its globe (the End's, say), not the pocket's default
		Holder<WorldClock> followed = RoomTime.followedClockAt(source);
		Holder<WorldClock> clock = followed != null ? followed : original.call(source);
		pocketglobes$byDefault.set(source);
		return clock;
	}

	/** The room with its own time this command acts on, or null for vanilla (named clock, or the world's time). */
	@Unique
	private static @Nullable RoomEnv pocketglobes$own(CommandSourceStack source) {
		boolean byDefault = pocketglobes$byDefault.get() == source;
		pocketglobes$byDefault.remove();
		return byDefault ? RoomTime.ownRoomAt(source) : null;
	}

	@Unique
	private static void pocketglobes$worldNote(CommandSourceStack source, String key) {
		if (RoomTime.followsAt(source)) {
			source.sendSuccess(() -> Component.translatable(key), false);
		}
	}

	@Unique
	private static ClockManager pocketglobes$clocks(RoomEnv env) {
		return definition -> env.clock;
	}

	@WrapMethod(method = "setTotalTicks")
	private static int pocketglobes$set(CommandSourceStack source, Holder<WorldClock> clock, int totalTicks, Operation<Integer> original)
			throws CommandSyntaxException {
		RoomEnv env = pocketglobes$own(source);
		if (env == null) {
			int r = original.call(source, clock, totalTicks);
			pocketglobes$worldNote(source, "pocketglobes.time.world");
			return r;
		}
		RoomEnvServer.setTotalTicks(source.getServer(), env, totalTicks);
		source.sendSuccess(() -> Component.translatable("pocketglobes.time.room.set", totalTicks), true);
		return totalTicks;
	}

	@WrapMethod(method = "addTime")
	private static int pocketglobes$add(CommandSourceStack source, Holder<WorldClock> clock, int time, Operation<Integer> original) {
		RoomEnv env = pocketglobes$own(source);
		if (env == null) {
			int r = original.call(source, clock, time);
			pocketglobes$worldNote(source, "pocketglobes.time.world");
			return r;
		}
		RoomEnvServer.setTotalTicks(source.getServer(), env, env.clock.totalTicks() + time);
		long total = env.clock.totalTicks();
		source.sendSuccess(() -> Component.translatable("pocketglobes.time.room.set", total), true);
		return RoomTime.wrap(total);
	}

	@WrapMethod(method = "setTimeToTimeMarker")
	private static int pocketglobes$marker(CommandSourceStack source, Holder<WorldClock> clock, ResourceKey<ClockTimeMarker> id,
			Operation<Integer> original) throws CommandSyntaxException {
		RoomEnv env = pocketglobes$own(source);
		if (env == null) {
			int r = original.call(source, clock, id);
			pocketglobes$worldNote(source, "pocketglobes.time.world");
			return r;
		}
		ClockTimeMarker[] found = new ClockTimeMarker[1];
		source.registryAccess().lookupOrThrow(Registries.TIMELINE).listElements().forEach(timeline -> timeline.value().registerTimeMarkers((key, marker) -> {
			if (key.equals(id) && marker.clock().equals(clock)) {
				found[0] = marker;
			}
		}));
		String clockName = clock.getRegisteredName(), markerName = id.identifier().toString();
		if (found[0] == null) {
			throw new SimpleCommandExceptionType(Component.translatableEscape("commands.time.no_time_marker_found", markerName, clockName)).create();
		}
		long total = env.clock.totalTicks();
		if (found[0].occursAt(total)) {
			throw new SimpleCommandExceptionType(Component.translatableEscape("commands.time.set.already_at_time_marker", clockName, markerName)).create();
		}
		RoomEnvServer.setTotalTicks(source.getServer(), env, found[0].resolveTimeToMoveTo(total));
		source.sendSuccess(() -> Component.translatable("pocketglobes.time.room.set", markerName), true);
		return RoomTime.wrap(env.clock.totalTicks());
	}

	@WrapMethod(method = "setPaused")
	private static int pocketglobes$pause(CommandSourceStack source, Holder<WorldClock> clock, boolean paused, Operation<Integer> original)
			throws CommandSyntaxException {
		RoomEnv env = pocketglobes$own(source);
		if (env == null) {
			int r = original.call(source, clock, paused);
			pocketglobes$worldNote(source, "pocketglobes.time.world");
			pocketglobes$pauseRule(source, paused);
			return r;
		}
		if (env.clock.isPaused() == paused) {
			throw new SimpleCommandExceptionType(Component.translatableEscape(paused ? "commands.time.pause.already_paused"
					: "commands.time.pause.already_running", "this room")).create();
		}
		RoomEnvServer.setPaused(source.getServer(), env, paused);
		source.sendSuccess(() -> Component.translatable(paused ? "pocketglobes.time.room.pause" : "pocketglobes.time.room.resume"), true);
		pocketglobes$pauseRule(source, paused);
		return 1;
	}

	/** After a pause, where there are rooms: what it stopped and what would stop them all. */
	@Unique
	private static void pocketglobes$pauseRule(CommandSourceStack source, boolean paused) {
		if (paused && !RoomEnvData.get(source.getServer()).all().isEmpty()) {
			source.sendSuccess(() -> Component.translatable("pocketglobes.time.pause_rule"), false);
		}
	}

	@WrapMethod(method = "setRate")
	private static int pocketglobes$rate(CommandSourceStack source, Holder<WorldClock> clock, float rate, Operation<Integer> original)
			throws CommandSyntaxException {
		RoomEnv env = pocketglobes$own(source);
		if (env == null) {
			int r = original.call(source, clock, rate);
			pocketglobes$worldNote(source, "pocketglobes.time.world");
			return r;
		}
		// the room's rate drives its machines as well as its sun: one setting, its own command
		throw new SimpleCommandExceptionType(Component.translatable("pocketglobes.time.room.rate").append(". ")
				.append(RateReport.line(source.getServer(), env.room))).create();
	}

	@WrapMethod(method = "queryTime")
	private static int pocketglobes$query(CommandSourceStack source, Holder<WorldClock> clock, Operation<Integer> original) {
		RoomEnv env = pocketglobes$own(source);
		if (env == null) {
			int r = original.call(source, clock);
			pocketglobes$worldNote(source, "pocketglobes.time.world_query");
			return r;
		}
		long total = env.clock.totalTicks();
		source.sendSuccess(() -> Component.translatable("pocketglobes.time.room.query", total), false);
		source.sendSuccess(() -> RateReport.line(source.getServer(), env.room), false);
		return RoomTime.wrap(total);
	}

	@WrapMethod(method = "queryTimelineTicks")
	private static int pocketglobes$timeline(CommandSourceStack source, Holder<WorldClock> clock, Holder<Timeline> timeline,
			Operation<Integer> original) throws CommandSyntaxException {
		RoomEnv env = pocketglobes$own(source);
		if (env == null || !clock.equals(timeline.value().clock())) {
			int r = original.call(source, clock, timeline);
			pocketglobes$worldNote(source, "pocketglobes.time.world_query");
			return r;
		}
		long ticks = timeline.value().getCurrentTicks(pocketglobes$clocks(env));
		source.sendSuccess(() -> Component.translatable("pocketglobes.time.room.timeline", timeline.getRegisteredName(), ticks), false);
		return RoomTime.wrap(ticks);
	}

	@WrapMethod(method = "queryTimelineRepetitions")
	private static int pocketglobes$repetitions(CommandSourceStack source, Holder<WorldClock> clock, Holder<Timeline> timeline,
			Operation<Integer> original) throws CommandSyntaxException {
		RoomEnv env = pocketglobes$own(source);
		if (env == null || !clock.equals(timeline.value().clock())) {
			int r = original.call(source, clock, timeline);
			pocketglobes$worldNote(source, "pocketglobes.time.world_query");
			return r;
		}
		long count = timeline.value().getPeriodCount(pocketglobes$clocks(env));
		source.sendSuccess(() -> Component.translatable("pocketglobes.time.room.repetitions", timeline.getRegisteredName(), count), false);
		return RoomTime.wrap(count);
	}
}
