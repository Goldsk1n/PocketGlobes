package com.goldskinmc.pocketglobes.common.sound;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.holder.HolderIndex;
import com.goldskinmc.pocketglobes.common.holder.RoomHolder;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Sound through a globe's glass, one layer each way (owner, Dec 7). A sound in a room is heard, small, by players near
 * its globes (set down or held): from the globe, quieter, pitched up. A sound near a globe is heard, giant, by players in
 * its room: from the way it lies outside, its loudness falling with its distance from the globe, pitched down. Copies are
 * sent straight to the listeners, so they never travel on (nothing echoes back or down a chain of globes); each sound keeps
 * its category, so the volume sliders apply. Only sounds the server sends (and blocks broken): music, rain and other
 * sounds the client makes for itself stay on their side. Server thread.
 */
public final class GlobeSounds {
	/** How far from a globe a room's sound is heard, and how loud and high. */
	public static final double OUT_RANGE = 10;
	public static final float OUT_VOLUME = 0.35F, OUT_PITCH = 1.6F;
	/** How far from a globe the world is heard inside, and how loud and low. */
	public static final double IN_RANGE = 16;
	public static final float IN_VOLUME = 0.9F, IN_PITCH = 0.6F;
	/** Where a giant sound is put for a listener: this far away along its direction (the client fades it over 16). */
	private static final double IN_DISTANCE = 4;
	/** Sounds carried per room and way each tick, so a busy farm cannot flood the other side. */
	public static final int PER_TICK = 6;

	private static final Map<Long, Integer> carried = new HashMap<>();
	private static int carriedTick = -1;
	/** Sounds carried since the server started, each way, for tests. */
	public static int out, in;

	/** A sound the server sent from (x, y, z) in this level (vanilla's {@code playSeededSound}, either form). */
	public static void played(ServerLevel level, @Nullable Entity except, double x, double y, double z, Holder<SoundEvent> sound, SoundSource source,
			float volume, float pitch, long seed) {
		try {
			outward(level, x, y, z, sound, source, volume, pitch, seed);
			inward(level, except, x, y, z, sound, source, volume, pitch, seed);
		} catch (RuntimeException e) {
			PocketGlobes.LOG.error("carrying a sound through a globe failed", e);
		}
	}

	/** A level event: a block broken (2001) is carried as its break sound, as the client plays it. */
	public static void levelEvent(ServerLevel level, @Nullable Entity except, int type, BlockPos pos, int data) {
		if (type != LevelEvent.PARTICLES_AND_SOUND_DESTROY_BLOCK) {
			return;
		}
		BlockState state = Block.stateById(data);
		if (state.isAir()) {
			return;
		}
		SoundType st = state.getSoundType();
		played(level, except, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.wrapAsHolder(st.getBreakSound()), SoundSource.BLOCKS,
				(st.getVolume() + 1.0F) / 2.0F, st.getPitch() * 0.8F, level.getRandom().nextLong());
	}

	/** Thunder from lightning in a room (the client makes it itself, so the server tells the globe's side). */
	public static void thunder(ServerLevel pocket, Vec3 at) {
		played(pocket, null, at.x, at.y, at.z, net.minecraft.core.registries.BuiltInRegistries.SOUND_EVENT.wrapAsHolder(
				net.minecraft.sounds.SoundEvents.LIGHTNING_BOLT_THUNDER), SoundSource.WEATHER, 1.0F, 0.9F, pocket.getRandom().nextLong());
	}

	/** A sound in a room, out to the globes that hold it. */
	private static void outward(ServerLevel level, double x, double y, double z, Holder<SoundEvent> sound, SoundSource source, float volume,
			float pitch, long seed) {
		if (level.dimension() != PocketGlobes.POCKET) {
			return;
		}
		int room = RoomLayout.roomAt((int) Math.floor(x), (int) Math.floor(z));
		MinecraftServer server = level.getServer();
		int size = room > 0 ? RoomData.get(server).room(room).map(RoomData.Room::size).orElse(0) : 0;
		if (size == 0 || !within(room, size, x, y, z, 1) || !take(server, room, 0)) {
			return;
		}
		java.util.function.BiConsumer<ServerLevel, Vec3> from = (where, at) -> {
			for (ServerPlayer player : where.players()) {
				if (player.distanceToSqr(at) > OUT_RANGE * OUT_RANGE || inRoom(player, room)) {
					continue;
				}
				player.connection.send(new ClientboundSoundPacket(sound, source, at.x, at.y, at.z, volume * OUT_VOLUME, Math.min(2.0F, pitch * OUT_PITCH), seed));
				out++;
			}
		};
		for (ServerLevel l : server.getAllLevels()) {
			for (RoomHolder holder : HolderIndex.loaded(l)) {
				if (holder.room() == room) {
					from.accept(l, holder.bounds().getCenter());
				}
			}
		}
		for (ServerPlayer holder : server.getPlayerList().getPlayers()) {
			if (Rooms.heldRooms(holder).contains(room) && !inRoom(holder, room)) {
				from.accept(holder.level(), holder.getEyePosition());
			}
		}
	}

	/** A sound near globes in this level (the world, or a room round globes set down in it), into their rooms. */
	private static void inward(ServerLevel level, @Nullable Entity except, double x, double y, double z, Holder<SoundEvent> sound,
			SoundSource source, float volume, float pitch, long seed) {
		Vec3 at = new Vec3(x, y, z);
		int here = level.dimension() == PocketGlobes.POCKET ? RoomLayout.roomAt((int) Math.floor(x), (int) Math.floor(z)) : -1;
		for (RoomHolder holder : HolderIndex.loaded(level)) {
			Vec3 g = holder.bounds().getCenter();
			if (holder.room() > 0 && holder.room() != here && g.distanceToSqr(at) <= IN_RANGE * IN_RANGE) {
				into(level.getServer(), holder.room(), at.subtract(g), sound, source, volume, pitch, seed);
			}
		}
		for (ServerPlayer holder : level.players()) {
			if (holder.distanceToSqr(at) > IN_RANGE * IN_RANGE) {
				continue;
			}
			for (int room : Rooms.heldRooms(holder)) {
				if (room != here) {
					into(level.getServer(), room, at.subtract(holder.getEyePosition()), sound, source, volume, pitch, seed);
				}
			}
		}
	}

	/** To each player in the room: from {@link #IN_DISTANCE} along the sound's way from the globe, as loud as its distance allows. */
	private static void into(MinecraftServer server, int room, Vec3 offset, Holder<SoundEvent> sound, SoundSource source, float volume, float pitch, long seed) {
		double dist = offset.length();
		float loud = (float) (volume * IN_VOLUME * Math.max(0, 1 - dist / IN_RANGE));
		ServerLevel pocket = server.getLevel(PocketGlobes.POCKET);
		if (loud <= 0.01F || pocket == null || !take(server, room, 1)) {
			return;
		}
		Vec3 dir = dist < 0.5 ? new Vec3(0, 1, 0) : offset.scale(1 / dist);
		for (ServerPlayer player : pocket.players()) {
			if (!inRoom(player, room)) {
				continue;
			}
			Vec3 p = player.getEyePosition().add(dir.scale(IN_DISTANCE));
			player.connection.send(new ClientboundSoundPacket(sound, source, p.x, p.y, p.z, loud, Math.max(0.5F, pitch * IN_PITCH), seed));
			in++;
		}
	}

	private static boolean inRoom(ServerPlayer player, int room) {
		return player.level().dimension() == PocketGlobes.POCKET && RoomLayout.roomAt(player.getBlockX(), player.getBlockZ()) == room;
	}

	private static boolean within(int room, int size, double x, double y, double z, int margin) {
		double lx = x - RoomLayout.originX(room), ly = y - RoomLayout.FLOOR_Y, lz = z - RoomLayout.originZ(room);
		return lx >= -margin && lz >= -margin && ly >= -margin && lx < size + margin && lz < size + margin && ly < size + margin;
	}

	/** Counts a carried sound for the room and way this tick; false once {@link #PER_TICK} have gone. */
	private static boolean take(MinecraftServer server, int room, int way) {
		if (server.getTickCount() != carriedTick) {
			carriedTick = server.getTickCount();
			carried.clear();
		}
		return carried.merge((long) room * 2 + way, 1, Integer::sum) <= PER_TICK;
	}

	private GlobeSounds() {
	}
}
