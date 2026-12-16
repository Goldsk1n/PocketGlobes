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
 * its category, so the volume sliders apply. Note blocks and jukeboxes keep their own pitch (owner, Dec 9: lowered, every
 * note under the middle of a note block's range came out as the lowest the game plays, and a tune as one tone). Discs are
 * kept in step for each player ({@link #tick}): inside, from the way the jukebox lies, a few blocks off; outside, from the globe.
 * Only sounds the server sends (and blocks broken, discs): the game's music, rain and other sounds the client makes for
 * itself stay on their side. Server thread.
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
	/** Explosions offered to the glass since the server started, for tests. */
	public static int explosions;
	/** Discs stopped through the glass since the server started, for tests. */
	public static int discStops;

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
		if (type == LevelEvent.SOUND_PLAY_JUKEBOX_SONG || type == LevelEvent.SOUND_STOP_JUKEBOX_SONG) {
			return;   // discs are kept in step by {@link #tick}
		}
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

	/** How far from a globe a jukebox is heard inside (the game hears one 64 blocks off), and how far it is put from the room's middle. */
	public static final double JUKEBOX_RANGE = 32, JUKEBOX_SPREAD = 2, JUKEBOX_MOST = 12;
	/** How far from a globe set down a disc in its room is heard. */
	public static final double JUKEBOX_OUT_RANGE = 64;
	/** How often players' discs are brought in step. */
	private static final int JUKEBOX_TICKS = 10;
	/** What each player was told is playing through a globe: the place it plays from, and its song's id; and in which level. */
	private static final Map<java.util.UUID, Map<BlockPos, Integer>> told = new HashMap<>();
	private static final Map<java.util.UUID, net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level>> toldIn = new HashMap<>();

	/**
	 * Discs through the glass, kept in step every half second (owner, Dec 9: a disc put in before going in was never heard
	 * inside, since only its start was carried): each player is told the discs that should be playing for them and not yet
	 * told, and the end of those that stopped or are out of reach. Inside a room: every jukebox playing within 32 blocks of
	 * its globe, from the room's middle moved toward it twice its distance from the globe (at most 12 blocks; a held globe's
	 * from the middle, since it moves); outside: a room's disc from each globe of it set down, within 64 blocks. A place
	 * depends only on where the jukebox and globe are, so a disc is never started twice. The game plays a disc from its
	 * start, so one already halfway through is heard from its start and ends early.
	 */
	public static void tick(MinecraftServer server) {
		if (server.getTickCount() % JUKEBOX_TICKS != 0) {
			return;
		}
		try {
			Map<ServerPlayer, Map<BlockPos, Integer>> want = wanted(server);
			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				Map<BlockPos, Integer> now = want.getOrDefault(player, Map.of());
				Map<BlockPos, Integer> was = told.getOrDefault(player.getUUID(), Map.of());
				if (toldIn.get(player.getUUID()) != player.level().dimension()) {
					was = Map.of();   // the game stops every sound when the player changes level
				}
				for (var e : was.entrySet()) {
					if (!e.getValue().equals(now.get(e.getKey()))) {
						player.connection.send(new net.minecraft.network.protocol.game.ClientboundLevelEventPacket(LevelEvent.SOUND_STOP_JUKEBOX_SONG, e.getKey(), 0, false));
						discStops++;
					}
				}
				for (var e : now.entrySet()) {
					if (!e.getValue().equals(was.get(e.getKey()))) {
						player.connection.send(new net.minecraft.network.protocol.game.ClientboundLevelEventPacket(LevelEvent.SOUND_PLAY_JUKEBOX_SONG, e.getKey(), e.getValue(), false));
						if (player.level().dimension() == PocketGlobes.POCKET) {
							in++;
						} else {
							out++;
						}
					}
				}
				told.put(player.getUUID(), now);
				toldIn.put(player.getUUID(), player.level().dimension());
			}
			told.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
			toldIn.keySet().retainAll(told.keySet());
		} catch (RuntimeException e) {
			PocketGlobes.LOG.error("carrying discs through globes failed", e);
		}
	}

	/** The discs that should be playing through a globe for each player now. */
	private static Map<ServerPlayer, Map<BlockPos, Integer>> wanted(MinecraftServer server) {
		Map<ServerPlayer, Map<BlockPos, Integer>> want = new HashMap<>();
		ServerLevel pocket = server.getLevel(PocketGlobes.POCKET);
		if (pocket == null) {
			return want;
		}
		RoomData data = RoomData.get(server);
		// who is in which room
		Map<Integer, java.util.List<ServerPlayer>> inside = new HashMap<>();
		for (ServerPlayer player : pocket.players()) {
			int room = RoomLayout.roomAt(player.getBlockX(), player.getBlockZ());
			if (room > 0) {
				inside.computeIfAbsent(room, r -> new java.util.ArrayList<>()).add(player);
			}
		}
		for (ServerLevel level : server.getAllLevels()) {
			for (RoomHolder holder : HolderIndex.loaded(level)) {
				int room = holder.room();
				if (room <= 0) {
					continue;
				}
				Vec3 g = holder.bounds().getCenter();
				// in: jukeboxes round the globe, to the players in its room
				java.util.List<ServerPlayer> listeners = inside.get(room);
				if (listeners != null) {
					int here = level.dimension() == PocketGlobes.POCKET ? RoomLayout.roomAt((int) Math.floor(g.x), (int) Math.floor(g.z)) : -1;
					for (var song : playing(level, g, JUKEBOX_RANGE)) {
						if (here == room) {
							continue;
						}
						BlockPos at = inside(data, room, Vec3.atCenterOf(song.getKey()).subtract(g));
						if (at != null) {
							for (ServerPlayer p : listeners) {
								want.computeIfAbsent(p, k -> new HashMap<>()).put(at, song.getValue());
							}
						}
					}
				}
				// out: the room's discs, from this globe, to players near it outside the room
				java.util.List<ServerPlayer> near = level.players().stream()
						.filter(p -> p.distanceToSqr(g) <= JUKEBOX_OUT_RANGE * JUKEBOX_OUT_RANGE && !inRoom(p, room)).toList();
				if (!near.isEmpty()) {
					int size = data.room(room).map(RoomData.Room::size).orElse(0);
					Vec3 middle = new Vec3(RoomLayout.originX(room) + size / 2.0, RoomLayout.FLOOR_Y + size / 2.0, RoomLayout.originZ(room) + size / 2.0);
					for (var song : playing(pocket, middle, size * 0.87)) {
						if (RoomLayout.roomAt(song.getKey().getX(), song.getKey().getZ()) == room) {
							for (ServerPlayer p : near) {
								want.computeIfAbsent(p, k -> new HashMap<>()).put(BlockPos.containing(g), song.getValue());
							}
							break;   // one disc a globe: the client plays one a place
						}
					}
				}
			}
		}
		// held globes: jukeboxes round the holder, from the room's middle
		for (ServerPlayer holder : server.getPlayerList().getPlayers()) {
			for (int room : Rooms.heldRooms(holder)) {
				java.util.List<ServerPlayer> listeners = inside.get(room);
				if (listeners == null || inRoom(holder, room)) {
					continue;
				}
				for (var song : playing(holder.level(), holder.getEyePosition(), JUKEBOX_RANGE)) {
					BlockPos at = inside(data, room, Vec3.ZERO);
					if (at != null) {
						for (ServerPlayer p : listeners) {
							want.computeIfAbsent(p, k -> new HashMap<>()).putIfAbsent(at, song.getValue());
						}
					}
				}
			}
		}
		return want;
	}

	/** Where a disc {@code offset} from a room's globe plays inside the room, or null for an unknown room. */
	private static @Nullable BlockPos inside(RoomData data, int room, Vec3 offset) {
		int size = data.room(room).map(RoomData.Room::size).orElse(0);
		if (size == 0) {
			return null;
		}
		double d = offset.length();
		Vec3 dir = d < 0.5 ? Vec3.ZERO : offset.scale(1 / d);
		Vec3 middle = new Vec3(RoomLayout.originX(room) + size / 2.0, RoomLayout.FLOOR_Y + 1.5, RoomLayout.originZ(room) + size / 2.0);
		return BlockPos.containing(middle.add(dir.scale(Math.min(JUKEBOX_MOST, d * JUKEBOX_SPREAD))));
	}

	/** The jukeboxes playing within {@code range} of a place, loaded chunks only: their places and their songs' ids. */
	private static java.util.List<Map.Entry<BlockPos, Integer>> playing(ServerLevel level, Vec3 at, double range) {
		java.util.List<Map.Entry<BlockPos, Integer>> found = new java.util.ArrayList<>();
		var songs = level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.JUKEBOX_SONG);
		int x0 = (int) Math.floor(at.x - range) >> 4, x1 = (int) Math.floor(at.x + range) >> 4;
		int z0 = (int) Math.floor(at.z - range) >> 4, z1 = (int) Math.floor(at.z + range) >> 4;
		for (int cx = x0; cx <= x1; cx++) {
			for (int cz = z0; cz <= z1; cz++) {
				var chunk = level.getChunkSource().getChunkNow(cx, cz);
				if (chunk == null) {
					continue;
				}
				for (var be : chunk.getBlockEntities().values()) {
					if (be instanceof net.minecraft.world.level.block.entity.JukeboxBlockEntity box && box.getSongPlayer().isPlaying()
							&& Vec3.atCenterOf(be.getBlockPos()).distanceToSqr(at) <= range * range) {
						found.add(Map.entry(be.getBlockPos(), songs.getId(box.getSongPlayer().getSong())));
					}
				}
			}
		}
		return found;
	}

	/** Whether a sound keeps its pitch through the glass: music (note blocks, discs) keeps its tune. */
	private static boolean keepsPitch(SoundSource source) {
		return source == SoundSource.RECORDS || source == SoundSource.MUSIC;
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
				float high = keepsPitch(source) ? pitch : Math.min(2.0F, pitch * OUT_PITCH);
				player.connection.send(new ClientboundSoundPacket(sound, source, at.x, at.y, at.z, volume * OUT_VOLUME, high, seed));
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
			float low = keepsPitch(source) ? pitch : Math.max(0.5F, pitch * IN_PITCH);
			player.connection.send(new ClientboundSoundPacket(sound, source, p.x, p.y, p.z, loud, low, seed));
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
