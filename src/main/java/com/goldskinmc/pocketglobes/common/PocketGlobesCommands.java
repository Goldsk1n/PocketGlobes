package com.goldskinmc.pocketglobes.common;

import com.goldskinmc.pocketglobes.common.env.RoomEnvCommands;
import com.goldskinmc.pocketglobes.common.holder.RoomHolder;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import com.goldskinmc.pocketglobes.common.swap.Swap;
import com.goldskinmc.pocketglobes.common.swap.SwapSettings;
import com.goldskinmc.pocketglobes.common.time.PassStats;
import com.goldskinmc.pocketglobes.common.time.Rate;
import com.goldskinmc.pocketglobes.common.time.RateReport;
import com.goldskinmc.pocketglobes.common.time.RoomTimes;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import java.util.Locale;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * {@code /pocketglobes}: operator commands for making globes, moving between rooms, setting rooms' time rates and getting lost
 * rooms back ({@code rooms lost}, {@code recover}, {@code rooms delete}), by hand and in tests.
 */
public final class PocketGlobesCommands {
	/** Globe Extensions for the player (no recipe yet, Dec 12). */
	private static int extensions(com.mojang.brigadier.context.CommandContext<CommandSourceStack> c, int count)
			throws com.mojang.brigadier.exceptions.CommandSyntaxException {
		ServerPlayer player = c.getSource().getPlayerOrException();
		net.minecraft.world.item.ItemStack stack = new net.minecraft.world.item.ItemStack(PocketGlobes.GLOBE_EXTENSION_ITEM.get(), count);
		if (!player.getInventory().add(stack)) {
			player.spawnAtLocation(c.getSource().getLevel(), stack);
		}
		c.getSource().sendSuccess(() -> Component.literal("gave " + count + " Globe Extension" + (count == 1 ? "" : "s")), false);
		return count;
	}

	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal(PocketGlobes.ID).requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
				.then(Commands.literal("give").then(Commands.argument("size", IntegerArgumentType.integer(1, 64)).executes(PocketGlobesCommands::give))
						.executes(c -> give(c, RoomLayout.SIZE)))
				.then(Commands.literal("portal").executes(PocketGlobesCommands::portal))
				.then(Commands.literal("extension").then(Commands.argument("count", IntegerArgumentType.integer(1, 64)).executes(c -> extensions(c,
						IntegerArgumentType.getInteger(c, "count")))).executes(c -> extensions(c, 1)))
				.then(RoomEnvCommands.room()).then(RoomEnvCommands.shake())
				.then(Commands.literal("leave").executes(c -> {
					ServerPlayer player = c.getSource().getPlayerOrException();
					Rooms.leave(player, Direction.UP);
					return 1;
				}))
				.then(Commands.literal("info").executes(c -> {
					ServerPlayer player = c.getSource().getPlayerOrException();
					RoomData data = RoomData.get(c.getSource().getServer());
					c.getSource().sendSuccess(() -> Component.literal("rooms " + data.roomCount() + ", chain " + data.chain(player.getUUID())
							+ ", loaded " + Rooms.ticketedRooms()), false);
					return 1;
				}))
				.then(room())
				.then(com.goldskinmc.pocketglobes.common.room.LostRooms.rooms()).then(com.goldskinmc.pocketglobes.common.room.LostRooms.recover())
				.then(Commands.literal("swap").then(Commands.argument("room", IntegerArgumentType.integer(1)).then(Commands.argument("pos", BlockPosArgument.blockPos())
						.then(Commands.argument("facing", StringArgumentType.word()).executes(PocketGlobesCommands::swap)))))
				.then(swaps())
				.then(Commands.literal("walkout")
						.then(Commands.literal("on").executes(c -> walkOut(c, true)))
						.then(Commands.literal("off").executes(c -> walkOut(c, false)))));
	}

	/**
	 * {@code walkout on|off}: whether players leave a room by walking through its glass (the first way, before Dec 7) or, by
	 * default, by holding use on it.
	 */
	private static int walkOut(CommandContext<CommandSourceStack> c, boolean on) {
		SwapSettings.get(c.getSource().getServer()).setWalkOut(on);
		c.getSource().sendSuccess(() -> Component.literal(on ? "walkout: on (players walk through a room's glass to leave)"
				: "walkout: off (players hold use on a room's glass to leave)"), true);
		return 1;
	}

	/** {@code swap <room> <pos> <facing>}: the swap a player facing that way would make sneak-using the block at pos. */
	private static int swap(CommandContext<CommandSourceStack> c) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
		ServerPlayer player = c.getSource().getPlayerOrException();
		int room = IntegerArgumentType.getInteger(c, "room");
		Direction facing = Direction.byName(StringArgumentType.getString(c, "facing"));
		if (facing == null || facing.getAxis().isVertical()) {
			c.getSource().sendFailure(Component.literal("facing: north, east, south or west"));
			return 0;
		}
		int size = RoomData.get(c.getSource().getServer()).room(room).map(RoomData.Room::size).orElse(0);
		var shape = RoomData.get(c.getSource().getServer()).room(room).map(RoomData.Room::shape).orElse(com.goldskinmc.pocketglobes.common.room.RoomShape.SINGLE);
		Swap.Plan plan = Swap.Plan.of(room, size, shape, player.level().dimension(), BlockPosArgument.getLoadedBlockPos(c, "pos"), facing);
		Component refused = Swap.check(player, plan);
		if (refused != null) {
			c.getSource().sendFailure(refused);
			return 0;
		}
		if (!Swap.run(c.getSource().getServer(), plan)) {
			c.getSource().sendFailure(Component.translatable("pocketglobes.swap.failed"));
			return 0;
		}
		c.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT, "swapped room %d with %s (%.1f ms)", room,
				plan.min().toShortString(), Swap.lastNanos / 1e6)), true);
		return 1;
	}

	/** {@code swaps on|off|operators}: who may swap in this world. */
	private static LiteralArgumentBuilder<CommandSourceStack> swaps() {
		LiteralArgumentBuilder<CommandSourceStack> swaps = Commands.literal("swaps");
		for (SwapSettings.Mode mode : SwapSettings.Mode.values()) {
			swaps.then(Commands.literal(mode.name().toLowerCase(Locale.ROOT)).executes(c -> {
				SwapSettings.get(c.getSource().getServer()).setMode(mode);
				c.getSource().sendSuccess(() -> Component.literal("swaps: " + mode.name().toLowerCase(Locale.ROOT)), true);
				return 1;
			}));
		}
		return swaps;
	}

	/** {@code room rate <rate>} and {@code room stats [room]}: for the globe looked at, else the room stood in. */
	private static LiteralArgumentBuilder<CommandSourceStack> room() {
		LiteralArgumentBuilder<CommandSourceStack> rate = Commands.literal("rate");
		for (Rate r : Rate.values()) {
			rate.then(Commands.literal(r.id()).executes(c -> setRate(c, r)));
		}
		return Commands.literal("room").then(rate)
				.then(Commands.literal("stats").executes(c -> stats(c, targetRoom(c.getSource())))
						.then(Commands.argument("room", IntegerArgumentType.integer(0)).executes(c -> stats(c, IntegerArgumentType.getInteger(c, "room")))));
	}

	/** The room of the globe the player looks at, else the room they stand in, else -1. */
	private static int targetRoom(CommandSourceStack source) {
		if (!(source.getEntity() instanceof ServerPlayer player)) {
			return -1;
		}
		HitResult hit = player.pick(player.blockInteractionRange(), 0, false);
		if (hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK
				&& player.level().getBlockEntity(block.getBlockPos()) instanceof RoomHolder globe && globe.room() > 0) {
			return globe.room();
		}
		if (player.level().dimension() == PocketGlobes.POCKET) {
			return RoomLayout.roomAt(player.getBlockX(), player.getBlockZ());
		}
		return -1;
	}

	private static int setRate(CommandContext<CommandSourceStack> c, Rate rate) {
		int room = targetRoom(c.getSource());
		if (room < 0) {
			c.getSource().sendFailure(Component.literal("look at a globe or stand in a room"));
			return 0;
		}
		Component before = RateReport.line(c.getSource().getServer(), room);
		RoomTimes.setRate(c.getSource().getServer(), room, rate);
		c.getSource().sendSuccess(() -> Component.literal("room " + room + " now runs at " + rate.id() + " (" + RateReport.factor(rate.factor())
				+ "). Before: ").append(before), true);
		return 1;
	}

	private static int stats(CommandContext<CommandSourceStack> c, int room) {
		if (room < 0) {
			PassStats all = RoomTimes.serverStats();
			c.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
					"all rooms, last %d ticks: passes planned %d, run %d, dropped %d; pass 1 %.2f ms/tick, extras %.2f ms/tick (max %.2f, budget %.1f); rooms %s",
					all.filled(), all.recentPlanned(), all.recentRun(), all.recentDropped(), ms(all.recentFirstNs(), all.filled()),
					ms(all.recentExtraNs(), all.filled()), all.recentMaxExtraNs() / 1e6, RoomTimes.SERVER_EXTRA_BUDGET_NS / 1e6, RoomTimes.knownRooms())), false);
			return 1;
		}
		Rate rate = RoomTimes.rate(c.getSource().getServer(), room);
		long time = RoomTimes.roomTime(c.getSource().getServer(), room);
		String line = RoomTimes.stats(room).map(s -> String.format(Locale.ROOT,
				"room %d at %s, time %d; last %d ticks: planned %d, run %d, dropped %d (achieved %.2fx); pass 1 %.3f ms/tick, extras %.3f ms/tick (max %.3f, budget %.1f)",
				room, rate.id(), time, s.filled(), s.recentPlanned(), s.recentRun(), s.recentDropped(), s.filled() == 0 ? 0.0 : (double) s.recentRun() / s.filled(),
				ms(s.recentFirstNs(), s.filled()), ms(s.recentExtraNs(), s.filled()), s.recentMaxExtraNs() / 1e6,
				RoomTimes.ROOM_EXTRA_BUDGET_NS / 1e6))
				.orElse(String.format(Locale.ROOT, "room %d at %s, time %d; not ticked since the server started", room, rate.id(), time));
		c.getSource().sendSuccess(() -> Component.literal(line), false);
		c.getSource().sendSuccess(() -> RateReport.line(c.getSource().getServer(), room), false);
		return 1;
	}

	private static double ms(long ns, int ticks) {
		return ticks == 0 ? 0 : ns / 1e6 / ticks;
	}

	private static int give(CommandContext<CommandSourceStack> c) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
		return give(c, IntegerArgumentType.getInteger(c, "size"));
	}

	private static int give(CommandContext<CommandSourceStack> c, int size) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
		if (!RoomLayout.validSize(size)) {
			c.getSource().sendFailure(Component.literal("sizes: " + java.util.Arrays.toString(RoomLayout.SIZES) + " (whole chunk sections, less the shell)"));
			return 0;
		}
		ServerPlayer player = c.getSource().getPlayerOrException();
		RoomData.Room room = Rooms.create(c.getSource().getServer(), size);
		com.goldskinmc.pocketglobes.common.env.RoomEnvData.get(c.getSource().getServer()).markUnsettled(room.id());   // biome where first set down
		ItemStack stack = new ItemStack(PocketGlobes.GLOBE_ITEM.get());
		stack.set(PocketGlobes.ROOM.get(), room.id());
		player.getInventory().add(stack);
		c.getSource().sendSuccess(() -> Component.literal("globe for room " + room.id() + " (" + size + "³)"), false);
		return room.id();
	}

	/** A linked pair of portal globes (no recipe yet, Dec 11): each shows the place round the other once both are set down. */
	private static int portal(CommandContext<CommandSourceStack> c) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
		ServerPlayer player = c.getSource().getPlayerOrException();
		int pair = com.goldskinmc.pocketglobes.common.portal.PortalData.get(c.getSource().getServer()).create(player.getUUID());
		for (int side = 0; side < 2; side++) {
			ItemStack stack = new ItemStack(PocketGlobes.PORTAL_GLOBE_ITEM.get());
			stack.set(PocketGlobes.PORTAL.get(), new com.goldskinmc.pocketglobes.common.portal.PortalLink(pair, side));
			stack.set(net.minecraft.core.component.DataComponents.ITEM_NAME,
					Component.translatable("item.pocketglobes.portal_globe.end", pair, side == 0 ? "A" : "B"));
			if (!player.getInventory().add(stack)) {
				player.spawnAtLocation(c.getSource().getLevel(), stack);
			}
		}
		c.getSource().sendSuccess(() -> Component.literal("portal pair " + pair), false);
		return pair;
	}

	private PocketGlobesCommands() {
	}
}
