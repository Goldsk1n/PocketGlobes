package com.goldskinmc.pocketglobes.common;

import com.goldskinmc.pocketglobes.common.env.RoomEnvCommands;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/** {@code /pocketglobes}: operator commands for making globes and moving between rooms by hand and in tests. */
public final class PocketGlobesCommands {
	public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
		dispatcher.register(Commands.literal(PocketGlobes.ID).requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
				.then(Commands.literal("give").then(Commands.argument("size", IntegerArgumentType.integer(8, 32)).executes(PocketGlobesCommands::give)))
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
				})));
	}

	private static int give(CommandContext<CommandSourceStack> c) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
		int size = IntegerArgumentType.getInteger(c, "size");
		if (!RoomLayout.validSize(size)) {
			c.getSource().sendFailure(Component.literal("sizes: 8, 16, 32"));
			return 0;
		}
		ServerPlayer player = c.getSource().getPlayerOrException();
		RoomData.Room room = Rooms.create(c.getSource().getServer(), size);
		ItemStack stack = new ItemStack(PocketGlobes.GLOBE_ITEM.get());
		stack.set(PocketGlobes.ROOM.get(), room.id());
		player.getInventory().add(stack);
		c.getSource().sendSuccess(() -> Component.literal("globe for room " + room.id() + " (" + size + "³)"), false);
		return room.id();
	}

	private PocketGlobesCommands() {
	}
}
