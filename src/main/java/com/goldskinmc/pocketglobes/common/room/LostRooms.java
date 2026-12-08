package com.goldskinmc.pocketglobes.common.room;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.globe.GlobeBlockEntity;
import com.goldskinmc.pocketglobes.common.holder.HolderIndex;
import com.goldskinmc.pocketglobes.common.holder.RoomHolder;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;

/**
 * Operator commands for rooms whose globe is lost (owner, Dec 8):
 * <ul>
 * <li>{@code rooms lost}: the rooms whose globe is not where it was last seen, with who is inside;</li>
 * <li>{@code recover <room>}: a new globe of any room, lost or not, for the operator; every older globe of it then says "This
 * room moved to another globe" ({@link GlobeCopies});</li>
 * <li>{@code rooms delete <room>}: the room's blocks, creatures and data gone, once nobody is in it or in a room inside it and
 * it holds no other room's globe. Its globes become fresh globes.</li>
 * </ul>
 * Only what is loaded can be searched: a globe in a chest, an unloaded chunk or an offline player's inventory is not seen.
 */
public final class LostRooms {
	public static LiteralArgumentBuilder<CommandSourceStack> rooms() {
		return Commands.literal("rooms")
				.then(Commands.literal("lost").executes(LostRooms::lost))
				.then(Commands.literal("delete").then(Commands.argument("room", IntegerArgumentType.integer(1)).executes(LostRooms::delete)));
	}

	public static LiteralArgumentBuilder<CommandSourceStack> recover() {
		return Commands.literal("recover").then(Commands.argument("room", IntegerArgumentType.integer(1)).executes(LostRooms::recover));
	}

	// --- rooms lost ---

	private static int lost(CommandContext<CommandSourceStack> c) {
		MinecraftServer server = c.getSource().getServer();
		RoomData data = RoomData.get(server);
		Map<Integer, String> seen = loadedGlobes(server);
		int lost = 0, unchecked = 0;
		for (RoomData.Room room : data.rooms()) {
			if (room.id() == ParaboxRules.INFINITY_ROOM || seen.containsKey(room.id())) {
				continue;
			}
			Optional<String> why = whyLost(server, room);
			if (why.isEmpty()) {
				unchecked++;
				continue;
			}
			lost++;
			List<UUID> inside = data.inside(room.id());
			String line = String.format(Locale.ROOT, "room %d%s (%d³), owner %s: %s; inside: %s", room.id(),
					room.name().isEmpty() ? "" : " \"" + room.name() + "\"", room.size(), room.owner().map(id -> name(server, id)).orElse("none"),
					why.get(), inside.isEmpty() ? "nobody" : inside.stream().map(id -> name(server, id)).collect(Collectors.joining(", ")));
			c.getSource().sendSuccess(() -> Component.literal(line), false);
		}
		int lostCount = lost, uncheckedCount = unchecked;
		c.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
				"%d rooms: %d lost, %d not checked (their globe was last where nothing is loaded now). Get one back with /%s recover <room>.",
				data.roomCount(), lostCount, uncheckedCount, PocketGlobes.ID)), false);
		return lostCount;
	}

	/** Why the room's globe counts as lost, or empty when where it was last seen is not loaded (it may well be there). */
	private static Optional<String> whyLost(MinecraftServer server, RoomData.Room room) {
		if (room.home().isEmpty()) {
			return Optional.of("never set down, and not in anyone's hands or on the ground");
		}
		GlobeRef home = room.home().get();
		if (home.placed().isPresent()) {
			GlobalPos at = home.placed().get();
			ServerLevel level = server.getLevel(at.dimension());
			if (level == null) {
				return Optional.of("last placed in " + at.dimension().identifier() + ", which is gone");
			}
			if (!level.isLoaded(at.pos())) {
				return Optional.empty();
			}
			return Optional.of("last placed at " + at.dimension().identifier() + " " + at.pos().toShortString() + ", no globe there now");
		}
		UUID holder = home.holder().orElseThrow();
		for (ServerLevel level : server.getAllLevels()) {
			Entity entity = level.getEntity(holder);
			if (entity != null) {
				return Optional.of("last held by " + entity.getName().getString() + " (" + level.dimension().identifier() + " "
						+ entity.blockPosition().toShortString() + "), who no longer has it");
			}
		}
		return Optional.empty();   // the holder is not loaded: an offline player, or a mob in an unloaded chunk
	}

	/** Where each room's current globe is seen among loaded things: placed, carried, held, hung or lying about. */
	private static Map<Integer, String> loadedGlobes(MinecraftServer server) {
		Map<Integer, String> seen = new HashMap<>();
		for (ServerLevel level : server.getAllLevels()) {
			String dim = level.dimension().identifier().toString();
			for (RoomHolder holder : HolderIndex.loaded(level)) {
				if (holder.room() > 0 && (!(holder instanceof GlobeBlockEntity g) || g.check() > 0)) {
					seen.putIfAbsent(holder.room(), "placed at " + dim + " " + holder.getBlockPos().toShortString());
				}
			}
			for (Entity e : level.getAllEntities()) {
				for (ItemStack stack : carried(e)) {
					int room = GlobeCopies.check(server, stack.copy());
					if (room > 0) {
						seen.putIfAbsent(room, e.getName().getString() + " at " + dim + " " + e.blockPosition().toShortString());
					}
				}
			}
		}
		return seen;
	}

	/** The stacks an entity has that could be globes: a player's whole inventory, a mob's equipment, a frame's or dropped item. */
	private static List<ItemStack> carried(Entity e) {
		List<ItemStack> stacks = new ArrayList<>();
		if (e instanceof Player player) {
			for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
				stacks.add(player.getInventory().getItem(i));
			}
			stacks.add(player.containerMenu.getCarried());
		} else if (e instanceof LivingEntity living) {
			for (EquipmentSlot slot : EquipmentSlot.values()) {
				stacks.add(living.getItemBySlot(slot));
			}
		} else if (e instanceof ItemFrame frame) {
			stacks.add(frame.getItem());
		} else if (e instanceof ItemEntity item) {
			stacks.add(item.getItem());
		}
		stacks.removeIf(s -> !s.has(PocketGlobes.ROOM.get()));
		return stacks;
	}

	/**
	 * Brings every loaded globe of the room up to date at once (placed, carried, held, hung, lying about), so the old ones stop
	 * drawing it now; gives how many changed. The rest change when next seen.
	 */
	private static int updateLoaded(MinecraftServer server, int room) {
		int changed = 0;
		for (ServerLevel level : server.getAllLevels()) {
			for (RoomHolder holder : HolderIndex.loaded(level)) {
				if (holder instanceof GlobeBlockEntity g && g.room() == room && g.check() != room) {
					changed++;
				}
			}
			for (Entity e : level.getAllEntities()) {
				boolean has = carried(e).stream().anyMatch(s -> Integer.valueOf(room).equals(s.get(PocketGlobes.ROOM.get())));
				if (!has) {
					continue;
				}
				if (e instanceof Player player) {
					for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
						if (Integer.valueOf(room).equals(player.getInventory().getItem(i).get(PocketGlobes.ROOM.get()))
								&& GlobeCopies.check(server, player.getInventory().getItem(i)) != room) {
							changed++;
						}
					}
					player.getInventory().setChanged();
				} else {
					GlobeCopies.update(server, e);
					changed++;
				}
			}
		}
		return changed;
	}

	// --- recover ---

	private static int recover(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
		MinecraftServer server = c.getSource().getServer();
		ServerPlayer operator = c.getSource().getPlayerOrException();
		int id = IntegerArgumentType.getInteger(c, "room");
		RoomData data = RoomData.get(server);
		Optional<RoomData.Room> room = data.room(id);
		if (room.isEmpty()) {
			c.getSource().sendFailure(Component.literal("there is no room " + id));
			return 0;
		}
		int copy = data.nextCopy(id);
		int old = updateLoaded(server, id);   // before the new globe exists: it must not be counted
		ItemStack stack = new ItemStack(PocketGlobes.GLOBE_ITEM.get());
		stack.set(PocketGlobes.ROOM.get(), id);
		stack.set(PocketGlobes.COPY.get(), copy);
		if (!room.get().name().isEmpty()) {
			stack.set(DataComponents.ITEM_NAME, Component.translatable("item.pocketglobes.globe.named", room.get().name()));
		}
		GlobeRef held = GlobeRef.held(operator.getUUID());
		data.setHome(id, held);
		data.rehome(id, held);   // whoever is inside leaves through the new globe
		if (!operator.getInventory().add(stack)) {
			operator.spawnAtLocation(operator.level(), stack);
		}
		List<UUID> inside = data.inside(id);
		c.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
				"room %d%s is in your new globe now. Old globes changed at once: %d; any other old globe says it moved when used. Inside: %s",
				id, room.get().name().isEmpty() ? "" : " \"" + room.get().name() + "\"", old,
				inside.isEmpty() ? "nobody" : inside.stream().map(u -> name(server, u)).collect(Collectors.joining(", ")))), true);
		return id;
	}

	// --- rooms delete ---

	private static int delete(CommandContext<CommandSourceStack> c) {
		MinecraftServer server = c.getSource().getServer();
		int id = IntegerArgumentType.getInteger(c, "room");
		RoomData data = RoomData.get(server);
		Optional<RoomData.Room> room = data.room(id);
		if (room.isEmpty()) {
			c.getSource().sendFailure(Component.literal("there is no room " + id));
			return 0;
		}
		int size = room.get().size();
		ServerLevel pocket = Rooms.pocket(server);
		// nobody in it, or in a room whose globe is inside it, or on their way back to either
		TreeSet<String> people = new TreeSet<>();
		data.through(id).forEach(u -> people.add(name(server, u)));
		for (ServerPlayer player : pocket.players()) {
			if (RoomLayout.roomAt(player.getBlockX(), player.getBlockZ()) == id) {
				people.add(player.getName().getString());
			}
		}
		if (!people.isEmpty()) {
			c.getSource().sendFailure(Component.literal("room " + id + " is not empty: " + String.join(", ", people)
					+ " (in it or in a room inside it). They must leave first."));
			return 0;
		}
		BlockPos o = Rooms.origin(id);
		BlockPos min = o.offset(-1, -1, -1), max = o.offset(size, size, size);
		TreeSet<Integer> held = globesInside(server, pocket, min, max, id);
		if (!held.isEmpty()) {
			c.getSource().sendFailure(Component.literal("room " + id + " holds the globes of rooms " + held
					+ ": take them out, or recover or delete those rooms, first"));
			return 0;
		}
		// blocks without drops or spilled contents, then every creature and item left
		int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS;
		for (BlockPos p : BlockPos.betweenClosed(min, max)) {
			if (!pocket.getBlockState(p).isAir()) {
				pocket.setBlock(p, Blocks.AIR.defaultBlockState(), flags);
			}
		}
		AABB box = new AABB(min.getX(), min.getY(), min.getZ(), max.getX() + 1, max.getY() + 1, max.getZ() + 1);
		List<Entity> left = pocket.getEntities((Entity) null, box, e -> !(e instanceof Player));
		left.forEach(Entity::discard);
		String name = room.get().name();
		data.delete(id);
		int changed = updateLoaded(server, id);
		c.getSource().sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
				"room %d%s deleted (%d creatures and items with it). Its globes are fresh globes again: %d changed at once, the rest when next seen.",
				id, name.isEmpty() ? "" : " \"" + name + "\"", left.size(), changed)), true);
		return id;
	}

	/** The other rooms whose globes are inside the box: placed, in containers, held, hung or lying about. */
	private static TreeSet<Integer> globesInside(MinecraftServer server, ServerLevel pocket, BlockPos min, BlockPos max, int self) {
		TreeSet<Integer> rooms = new TreeSet<>();
		for (int cx = min.getX() >> 4; cx <= max.getX() >> 4; cx++) {
			for (int cz = min.getZ() >> 4; cz <= max.getZ() >> 4; cz++) {
				LevelChunk chunk = pocket.getChunk(cx, cz);
				for (BlockEntity be : chunk.getBlockEntities().values()) {
					BlockPos p = be.getBlockPos();
					if (p.getX() < min.getX() || p.getY() < min.getY() || p.getZ() < min.getZ() || p.getX() > max.getX() || p.getY() > max.getY()
							|| p.getZ() > max.getZ()) {
						continue;
					}
					if (be instanceof RoomHolder holder && holder.room() > 0) {
						rooms.add(holder.room());
					}
					if (be instanceof Container container) {
						for (int i = 0; i < container.getContainerSize(); i++) {
							int room = GlobeCopies.check(server, container.getItem(i).copy());
							if (room > 0) {
								rooms.add(room);
							}
						}
					}
				}
			}
		}
		AABB box = new AABB(min.getX(), min.getY(), min.getZ(), max.getX() + 1, max.getY() + 1, max.getZ() + 1);
		for (Entity e : pocket.getEntities((Entity) null, box, e -> true)) {
			for (ItemStack stack : carried(e)) {
				int room = GlobeCopies.check(server, stack.copy());
				if (room > 0) {
					rooms.add(room);
				}
			}
		}
		rooms.remove(self);   // its own globe inside it is a paradox's way in: it goes with the room
		return rooms;
	}

	private static String name(MinecraftServer server, UUID id) {
		ServerPlayer online = server.getPlayerList().getPlayer(id);
		if (online != null) {
			return online.getName().getString();
		}
		return server.services().nameToIdCache().get(id).map(n -> n.name()).orElse(id.toString());
	}

	private LostRooms() {
	}
}
