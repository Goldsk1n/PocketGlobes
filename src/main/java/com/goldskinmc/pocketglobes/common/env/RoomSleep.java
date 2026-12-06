package com.goldskinmc.pocketglobes.common.env;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.GlobeRef;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.time.RoomTimes;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.SleepStatus;
import net.minecraft.world.attribute.BedRule;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.level.gamerules.GameRules;
import org.jspecify.annotations.Nullable;

/**
 * Sleeping in a room that follows the world (owner, Dec 6): such a room is part of the world round its globe, so a bed in it
 * is a bed in that world. Its sleepers count in that world's vote as if they lay beside the globe, that world skipping the
 * night wakes them, and a world with no night (the Nether, the End) refuses them with a message instead of an explosion.
 * A globe inside another room is traced up until a real world or a room with its own time, which holds its own vote
 * ({@link RoomEnvServer}). The spawn point and the phantoms' clock go as for any bed, whether or not the night is skipped.
 */
public final class RoomSleep {
	private RoomSleep() {
	}

	/** Where a room's nights are decided: a real world (and where its globe is there, if known), or a room with its own time. */
	public record Base(@Nullable ServerLevel level, @Nullable BlockPos at, int room) {
	}

	/** Players told once a session that their room shares its nights with the world outside. */
	private static final Set<UUID> HINTED = new HashSet<>();

	/** A room has a time of its own when its player gave it one (time, weather) or its time runs at another rate. */
	public static boolean ownTime(MinecraftServer server, int room) {
		return RoomEnvData.get(server).ownSky(room) || RoomTimes.rate(server, room).factor() != 1;
	}

	public static Base base(MinecraftServer server, int room) {
		for (int depth = 0; depth < 64 && room > 0; depth++) {
			if (ownTime(server, room)) {
				return new Base(null, null, room);
			}
			GlobeRef home = RoomData.get(server).room(room).flatMap(RoomData.Room::home).orElse(null);
			ServerLevel level = null;
			BlockPos at = null;
			if (home != null && home.placed().isPresent()) {
				level = server.getLevel(home.placed().get().dimension());
				at = home.placed().get().pos();
			} else if (home != null && home.holder().isPresent()) {
				ServerPlayer holder = server.getPlayerList().getPlayer(home.holder().get());
				if (holder != null) {
					level = holder.level();
					at = holder.blockPosition();
				}
			}
			if (level == null || at == null) {
				break;
			}
			if (level.dimension() != PocketGlobes.POCKET) {
				return new Base(level, at, 0);
			}
			int parent = RoomLayout.roomAt(at.getX(), at.getZ());
			if (parent <= 0 || parent == room) {
				break;
			}
			room = parent;
		}
		return new Base(server.overworld(), null, 0);
	}

	/** The players in rooms whose nights {@code level} decides (none for the pocket itself). */
	public static List<ServerPlayer> followers(ServerLevel level) {
		ServerLevel pocket = level.getServer().getLevel(PocketGlobes.POCKET);
		if (pocket == null || level == pocket || pocket.players().isEmpty()) {
			return List.of();
		}
		List<ServerPlayer> out = new ArrayList<>();
		for (ServerPlayer p : pocket.players()) {
			int room = RoomLayout.roomAt(p.getBlockX(), p.getBlockZ());
			if (!p.isSpectator() && room > 0 && base(level.getServer(), room).level() == level) {
				out.add(p);
			}
		}
		return out;
	}

	/** The players whose nights a room with its own time decides: its own and those in following rooms nested in it. */
	public static List<ServerPlayer> sleepersOf(ServerLevel pocket, int room) {
		return pocket.getPlayers(p -> {
			int at = RoomLayout.roomAt(p.getBlockX(), p.getBlockZ());
			return !p.isSpectator() && at > 0 && base(pocket.getServer(), at).room() == room;
		});
	}

	/** {@code level}'s own players and its followers, for its sleep count. */
	public static List<ServerPlayer> voters(ServerLevel level, List<ServerPlayer> own) {
		List<ServerPlayer> followers = followers(level);
		if (followers.isEmpty()) {
			return own;
		}
		List<ServerPlayer> all = new ArrayList<>(own);
		all.addAll(followers);
		return all;
	}

	/** As vanilla's announcement (multiplayer only), to everyone in the vote, followers included. */
	public static void announce(ServerLevel level, SleepStatus status, List<ServerPlayer> voters) {
		if (!level.canSleepThroughNights() || level.getServer().isSingleplayer() && !level.getServer().isPublished()) {
			return;
		}
		int percentage = level.getGameRules().get(GameRules.PLAYERS_SLEEPING_PERCENTAGE);
		Component message = status.areEnoughSleeping(percentage) ? Component.translatable("sleep.skipping_night")
				: Component.translatable("sleep.players_sleeping", status.amountSleeping(), status.sleepersNeeded(percentage));
		for (ServerPlayer p : voters) {
			p.sendOverlayMessage(message);
		}
	}

	/** The world skipped its night: its followers wake too. */
	public static void wake(ServerLevel level) {
		for (ServerPlayer p : followers(level)) {
			if (p.isSleeping()) {
				p.stopSleepInBed(false, false);
			}
		}
	}

	/**
	 * The rule for a bed in a following room: the pocket's (sleep when its room is dark, which is when the world outside
	 * is), unless the world its nights come from has none; then no sleep, a message, and no explosion.
	 */
	public static BedRule rule(ServerPlayer player, BlockPos bed, BedRule rule) {
		Base base = baseOfBed(player, bed);
		if (base == null || base.level() == null) {
			return rule;
		}
		BedRule outside = bedRule(base.level(), base.at());
		if (outside.canSleep() != BedRule.Rule.NEVER) {
			return rule;
		}
		return new BedRule(BedRule.Rule.NEVER, rule.canSetSpawn(), false, false, Optional.of(Component.translatable("pocketglobes.sleep.no_night")));
	}

	/**
	 * A world's bed rule where a globe stands; for a globe whose place is not known, at the world's origin (the rule is
	 * positional: a biome may set it, so it cannot be asked of the dimension alone).
	 */
	public static BedRule bedRule(ServerLevel level, @Nullable BlockPos at) {
		return level.environmentAttributes().getValue(EnvironmentAttributes.BED_RULE, at == null ? BlockPos.ZERO : at);
	}

	/** After a player lay down in a following room: once a session, where its nights come from and how to have its own. */
	public static void hint(ServerPlayer player, BlockPos bed) {
		Base base = baseOfBed(player, bed);
		if (base != null && base.level() != null && player.isSleeping() && HINTED.add(player.getUUID())) {
			player.sendSystemMessage(Component.translatable("pocketglobes.sleep.follows").withStyle(ChatFormatting.GRAY));
		}
	}

	private static @Nullable Base baseOfBed(ServerPlayer player, BlockPos bed) {
		if (player.level().dimension() != PocketGlobes.POCKET) {
			return null;
		}
		int room = RoomLayout.roomAt(bed.getX(), bed.getZ());
		return room > 0 ? base(player.level().getServer(), room) : null;
	}
}
