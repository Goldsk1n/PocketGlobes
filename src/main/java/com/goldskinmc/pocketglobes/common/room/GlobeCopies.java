package com.goldskinmc.pocketglobes.common.room;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import java.util.Optional;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;

/**
 * Which globe opens a room. An operator's {@code recover} makes a new copy of a room's globe ({@link RoomData#nextCopy}); every
 * globe made before it then holds the room's id as a negative number, which nothing opens or draws, and says "This room moved
 * to another globe" when used. A globe of a deleted room holds no room: it is a fresh globe again. Globes are brought up to
 * date when seen: used, carried, lying about, loaded with their chunk, or loaded when the operator gave the command.
 */
public final class GlobeCopies {
	/**
	 * What a globe made for {@code room} as copy {@code copy} opens now: the room while it is the latest copy, {@code -room} once
	 * the room moved to another globe, 0 once the room is gone. Rooms of 0 and below are given back as they are.
	 */
	public static int current(MinecraftServer server, int room, int copy) {
		if (room <= 0) {
			return room;
		}
		Optional<RoomData.Room> data = RoomData.get(server).room(room);
		if (data.isEmpty()) {
			return 0;
		}
		return data.get().copy() == copy ? room : -room;
	}

	/** Brings a globe item up to date ({@link #current}) and gives what it opens now. */
	public static int check(MinecraftServer server, ItemStack stack) {
		Integer room = stack.get(PocketGlobes.ROOM.get());
		if (room == null || room <= 0) {
			return room == null ? 0 : room;
		}
		int now = current(server, room, stack.getOrDefault(PocketGlobes.COPY.get(), 0));
		if (now == 0) {
			stack.remove(PocketGlobes.ROOM.get());
			stack.remove(PocketGlobes.COPY.get());
			stack.remove(DataComponents.ITEM_NAME);
		} else if (now != room) {
			stack.set(PocketGlobes.ROOM.get(), now);
		}
		return now;
	}

	/**
	 * Brings the globes an entity has up to date: an item frame's, a dropped globe, a mob's or armour stand's equipment. Set
	 * back through the entity, so its watchers see the change.
	 */
	public static void update(MinecraftServer server, net.minecraft.world.entity.Entity entity) {
		unlinked(server, entity);
		if (entity instanceof net.minecraft.world.entity.decoration.ItemFrame frame) {
			ItemStack stack = frame.getItem().copy();
			if (changes(server, stack)) {
				frame.setItem(stack, false);
			}
		} else if (entity instanceof net.minecraft.world.entity.item.ItemEntity item) {
			ItemStack stack = item.getItem().copy();
			if (changes(server, stack)) {
				item.setItem(stack);
			}
		} else if (entity instanceof net.minecraft.world.entity.LivingEntity living) {
			for (net.minecraft.world.entity.EquipmentSlot slot : net.minecraft.world.entity.EquipmentSlot.values()) {
				ItemStack stack = living.getItemBySlot(slot).copy();
				if (changes(server, stack)) {
					living.setItemSlot(slot, stack);
				}
			}
		}
	}

	/** Portal globe ends of unlinked pairs the entity has, as fresh globes (Dec 15). */
	private static void unlinked(MinecraftServer server, net.minecraft.world.entity.Entity entity) {
		if (entity instanceof net.minecraft.world.entity.decoration.ItemFrame frame) {
			ItemStack p = com.goldskinmc.pocketglobes.common.portal.Unlinking.plain(server, frame.getItem());
			if (p != null) {
				frame.setItem(p, false);
			}
		} else if (entity instanceof net.minecraft.world.entity.item.ItemEntity item) {
			ItemStack p = com.goldskinmc.pocketglobes.common.portal.Unlinking.plain(server, item.getItem());
			if (p != null) {
				item.setItem(p);
			}
		} else if (entity instanceof net.minecraft.world.entity.LivingEntity living && !(entity instanceof net.minecraft.world.entity.player.Player)) {
			for (net.minecraft.world.entity.EquipmentSlot slot : net.minecraft.world.entity.EquipmentSlot.values()) {
				ItemStack p = com.goldskinmc.pocketglobes.common.portal.Unlinking.plain(server, living.getItemBySlot(slot));
				if (p != null) {
					living.setItemSlot(slot, p);
				}
			}
		}
	}

	private static boolean changes(MinecraftServer server, ItemStack stack) {
		Integer before = stack.get(PocketGlobes.ROOM.get());
		if (before == null || before <= 0) {
			return false;
		}
		return check(server, stack) != before;
	}

	/** What a player who used a globe holding no room it opens is told, or null for a fresh globe. */
	public static Component refusal(int room) {
		return room < 0 ? Component.translatable("pocketglobes.globe.moved") : null;
	}

	private GlobeCopies() {
	}
}
