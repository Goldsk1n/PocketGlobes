package com.goldskinmc.pocketglobes.common.sync;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.holder.HolderIndex;
import com.goldskinmc.pocketglobes.common.holder.MiniatureFrame;
import com.goldskinmc.pocketglobes.common.holder.RoomHolder;
import com.goldskinmc.pocketglobes.common.holder.RoomHolderBlock;
import com.goldskinmc.pocketglobes.common.room.GlobeRef;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.SectionPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.lighting.LayerLightEventListener;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The world round a room's globe, for the players inside the room, who see it giant beyond the room's walls (the client's
 * {@code OutsideView}): the blocks and light round the globe, as far as its players can see (see {@link #MAX_RADIUS}), as a cube snapshot centred on it, captured
 * every {@link #CAPTURE_TICKS} for rooms someone is in and sent when it changed. The chunks round the globe are kept loaded
 * (not ticking) by a ticket while someone is inside; chunks not loaded yet count as air. A globe standing in no block of
 * its own (in a hand, a minecart, a hopper, lying on the ground: "loose") may move: where it is goes to the players inside
 * every tick it moved ({@link Payloads.OutsideMove}), and the client draws the outside gliding after it. Its cube reaches
 * {@link #MARGIN} blocks further, and is moved on only once the globe leaves that margin, then put ahead of it; what the
 * player lacks then (the new slab, and any cells that changed) goes as an {@link AreaDiff}, not the whole cube (owner,
 * Dec 9). The creatures in that area (a holder among them) go when they changed ({@link Payloads.OutsideEntities}), to be
 * drawn giant too.
 */
public final class OutsideWatch {
	/**
	 * The fewest and most blocks round the globe. Between them the area reaches as far as the farthest-seeing player inside
	 * can see: their render distance over the room's scale, plus a block (seen from inside a 16³ room each block is about 23,
	 * so render distance 12 needs 10). Beyond that the world's own fog has hidden it.
	 */
	public static final int MIN_RADIUS = 4, MAX_RADIUS = 32;
	private static final int CAPTURE_TICKS = 20;
	/**
	 * How far round a loose globe's cube reaches past what its players see: it moves on only once the globe leaves this
	 * margin from its middle, and is then put the margin ahead of it, so it moves on every {@code 2 * MARGIN + 1} blocks.
	 */
	public static final int MARGIN = 4;
	/**
	 * For the tests' before-and-after: no margin, and the whole cube again whenever it changed or moved (as up to Dec 9,
	 * when a globe in a minecart sent the whole cube for every block it rolled).
	 */
	public static boolean wholeAreas;

	private record Captured(int tick, ResourceKey<Level> dimension, BlockPos centre, int radius, BlockPos min, RoomSnapshot area) {
	}

	/**
	 * Where a room's globe is: placed at {@code centre}; or loose, with {@code corner} the lowest corner of the block it would
	 * fill there, turned {@code yaw} (a holder's body's), its room's middle in {@code centre}. {@code holder}: a creature
	 * holding it in a hand.
	 */
	private record Spot(ServerLevel level, BlockPos centre, @Nullable LivingEntity holder, @Nullable Vec3 corner, float yaw) {
		boolean loose() {
			return corner != null;
		}
	}

	private static final Map<Integer, Captured> latest = new HashMap<>();

	/** The rooms of the globes in the area last taken round this player's way out of {@code room}, that room left out. */
	public static java.util.Set<Integer> areaHolderRooms(UUID player, int room) {
		Captured c = latest.get(viewOf.getOrDefault(player, room));
		java.util.Set<Integer> rooms = new java.util.HashSet<>();
		if (c != null) {
			for (int r : c.area().holderRooms()) {
				if (r > 0 && r != room) {
					rooms.add(r);
				}
			}
		}
		return rooms;
	}
	/**
	 * A view is the outside round one way out of a room. Players whose way out is the room's home share the room's own
	 * view (its id is the room's); a player whose way out is another globe of the room (they came in through a copy) gets
	 * a view of their own, numbered below zero, so its area, tickets and creatures are kept apart.
	 */
	private static final Map<String, Integer> viewIds = new HashMap<>();
	private static int nextView = -1;
	/** Each player's view this tick, and the one they were last sent. */
	private static final Map<UUID, Integer> viewOf = new HashMap<>();
	private static final Map<UUID, Integer> sentView = new HashMap<>();

	/** For tests: this player's view this tick (a room id, or below zero for a way out of their own). */
	public static int viewFor(UUID player) {
		return viewOf.getOrDefault(player, Integer.MIN_VALUE);
	}

	private static int viewId(int room, Spot spot, @Nullable Spot home) {
		if (home != null && home.level == spot.level && home.centre.equals(spot.centre) && home.holder == spot.holder) {
			return room;
		}
		String key = room + " " + spot.level.dimension().identifier() + " " + (spot.holder != null ? spot.holder.getUUID() : spot.centre.toShortString());
		return viewIds.computeIfAbsent(key, k -> nextView--);
	}

	/**
	 * Where this player comes out of {@code room}: beside the globe they came in through (their chain's last step, as
	 * leaving does), while that globe is still there and still opens this room; else the room's home.
	 */
	private static @Nullable Spot exitSpot(MinecraftServer server, RoomData data, ServerPlayer player, int room, @Nullable Spot home) {
		List<RoomData.Step> chain = data.chain(player.getUUID());
		if (chain.isEmpty() || chain.getLast().room() != room) {
			return home;
		}
		GlobeRef g = chain.getLast().globe();
		// followed by its id while they are inside (GlobeTrail); not there now: the last place stays shown, never another copy
		if (!com.goldskinmc.pocketglobes.common.room.GlobeTrail.stillThere(server, g)) {
			return g.id().isPresent() ? null : home;
		}
		if (g.placed().isPresent()) {
			GlobalPos at = g.placed().get();
			ServerLevel level = server.getLevel(at.dimension());
			if (level == null) {
				return g.id().isPresent() ? null : home;
			}
			return g.stored() ? onTop(level, at.pos()) : new Spot(level, at.pos(), null, null, 0);
		}
		Entity e = com.goldskinmc.pocketglobes.common.room.GlobeTrail.entity(server, g.holder().orElseThrow());
		Spot spot = e == null ? null : verify(server, new Found(GlobalPos.of(e.level().dimension(), e.blockPosition()), e.getUUID()), room);
		return spot != null ? spot : g.id().isPresent() ? null : home;
	}

	/** What each player was last sent: room and area. */
	private static final Map<UUID, Payloads.Outside> sent = new HashMap<>();
	/** Where each player was last told a held globe is, and how far it is turned (as a fourth number). */
	private static final Map<UUID, double[]> sentMove = new HashMap<>();
	/** Where each player's creature places are measured from, for as long as they are in the room, and how many were sent last. */
	private static final Map<UUID, BlockPos> entityOrigin = new HashMap<>();
	private static final Map<UUID, Integer> sentEntities = new HashMap<>();
	/** The most creatures sent round one globe, nearest first. */
	public static final int MAX_ENTITIES = 64;
	/** What each player was last sent of the creatures round the globe (view 0: the outside); only changes go out. */
	static final ViewTracker DATA = new ViewTracker();
	public static long captureNanos;
	/** Bytes and lists of creatures sent from outside, for tests. */
	public static long entityBytes, entityPackets;
	/** Outside areas sent whole and as diffs, and their bytes, for tests. */
	public static long areasSent, diffsSent, areaBytes;

	/** For tests: stops this watch, as a server that is not running yet (with {@link #forget} it stands for a restart). */
	public static boolean paused;

	/** For tests: lets go of every chunk kept and forgets all but what is saved, as a restart does. */
	public static void forget(MinecraftServer server) {
		updateTickets(server, Map.of());
		serverStopped();
	}

	public static void tick(MinecraftServer server) {
		if (paused) {
			return;
		}
		int now = server.getTickCount();
		boolean refresh = now % CAPTURE_TICKS == 0;
		RoomData data = RoomData.get(server);
		if (refresh) {
			latest.keySet().removeIf(room -> now - latest.get(room).tick > CAPTURE_TICKS * 4);
		}
		Map<Integer, Optional<Spot>> spots = new HashMap<>();
		Map<Integer, List<Entity>> creatures = new HashMap<>();
		Map<Integer, Keep> kept = new HashMap<>();
		// first the area each room needs: as far as the farthest-seeing player inside it sees
		Map<Integer, Integer> radii = new HashMap<>();
		boolean sim = com.goldskinmc.pocketglobes.common.settings.ServerConfig.outsideSimulation();
		// each player's way out: the globe they came in through while it is there, else the room's home (owner, Dec 10: the
		// glass showed the room's home, a copy placed inside the room, while leaving went out by the globe they came in through)
		Map<UUID, Spot> exits = new HashMap<>();
		Map<UUID, Integer> views = new HashMap<>();
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			int room = roomOf(player);
			RoomData.Room info = room > 0 ? data.room(room).orElse(null) : null;
			Spot home = info == null ? null : spots.computeIfAbsent(room, r -> Optional.ofNullable(where(server, info))).orElse(null);
			Spot spot = info == null ? null : exitSpot(server, data, player, room, home);
			if (spot != null) {
				int view = viewId(room, spot, home);
				exits.put(player.getUUID(), spot);
				views.put(player.getUUID(), view);
				radii.merge(view, radiusFor(server, player, info, spot), Math::max);
			}
		}
		if (refresh) {
			viewIds.values().removeIf(v -> !views.containsValue(v) && !sentView.containsValue(v));
			missingSince.keySet().removeIf(v -> v < 0 && !sentView.containsValue(v));
		}
		viewOf.clear();
		viewOf.putAll(views);
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			UUID id = player.getUUID();
			int room = roomOf(player);
			if (room < 0) {
				sent.remove(id);
				sentMove.remove(id);
				entityOrigin.remove(id);
				sentEntities.remove(id);
				sentBeyond.remove(id);
				sentView.remove(id);
				DATA.forget(id, 0);
				continue;
			}
			RoomData.Room info = room > 0 ? data.room(room).orElse(null) : null;
			if (info == null) {
				continue;
			}
			Spot spot = exits.get(id);
			int view = views.getOrDefault(id, room);
			if (spot == null) {
				// the globe just left its place (taken, put in a chest, dropped): its chunks stay a while, to be searched; when
				// none are kept (after a restart, or what held it was unloaded before it was found), the chunks where it was last
				// seen are loaded for that while, so what holds it loads and is searched
				// A player's own way out (the globe they came in through, not the home) keeps the view they were last sent, so
				// what took it is still loaded when GlobeTrail looks for it.
				int last = sentView.getOrDefault(id, room);
				Held held = tickets.get(last);
				int since = missingSince.computeIfAbsent(last, r -> now);
				if (now - since < MISSING_KEEP_TICKS) {
					GlobalPos near = last == room ? seenAt(data, info) : held == null ? null : held.keep.at();
					if (held != null && (near == null || near.dimension() == held.keep.at().dimension() && near.pos().closerThan(held.keep.at().pos(), SEARCH))) {
						kept.put(last, held.keep);
					} else if (near != null) {
						kept.put(last, new Keep(near, MIN_RADIUS, false));
					}
				}
				continue;
			}
			missingSince.remove(view);
			Captured c = latest.get(view);
			int seeing = radii.getOrDefault(view, MIN_RADIUS);
			int margin = spot.loose() && !wholeAreas ? MARGIN : 0;
			int radius = seeing + margin;
			// a loose globe's ticket moves only with its cube: its holder may be a creature nobody else keeps loaded
			BlockPos keep = spot.loose() && c != null && c.dimension == spot.level.dimension() ? c.centre : spot.centre;
			kept.put(view, new Keep(GlobalPos.of(spot.level.dimension(), keep), radius, sim));
			if (view == room) {
				lastSeen.put(room, GlobalPos.of(spot.level.dimension(), spot.centre));
				data.setSeen(room, lastSeen.get(room));
			}
			if (!spot.level.isLoaded(spot.centre)) {
				continue;   // loading: the ticket below was put on it last time, or is put on it now
			}
			BlockPos centre = c == null || c.tick != now ? centreFor(c, spot, radius, margin, refresh) : null;
			if (centre != null) {
				long t0 = System.nanoTime();
				BlockPos min = centre.offset(-radius, -radius, -radius);
				c = new Captured(now, spot.level.dimension(), centre, radius, min, capture(spot.level, min, room, 2 * radius + 1));
				latest.put(view, c);
				captureNanos = System.nanoTime() - t0;
			}
			boolean held = spot.loose();
			Payloads.Outside last = sent.get(id);
			boolean whole = last == null || last.room() != room || last.held() != held || last.area().size() != c.area.size()
					|| sentView.getOrDefault(id, room) != view;   // another way out: another place
			sentView.put(id, view);
			if (whole || c.tick == now && (!last.min().equals(c.min) || !last.area().sameContent(c.area))) {
				AreaDiff diff = whole || wholeAreas ? null : AreaDiff.between(last.area(), last.min(), c.area, c.min);
				Payloads.Outside payload = new Payloads.Outside(room, info.size(), c.min, c.area, held);
				sent.put(id, payload);
				if (diff != null) {
					Payloads.OutsideDiff small = new Payloads.OutsideDiff(room, diff);
					PocketGlobes.platform.send(player, small);
					diffsSent++;
					areaBytes += size(player, Payloads.OutsideDiff.CODEC, small);
				} else {
					PocketGlobes.platform.send(player, payload);
					areasSent++;
					areaBytes += size(player, Payloads.Outside.CODEC, payload);
					sentMove.remove(id);
				}
				if (whole) {
					entityOrigin.put(id, c.min);
					DATA.forget(id, 0);   // the client drops its stand-ins with a new room: the next list is whole
				}
			}
			sendBeyond(server, data, player, room, spot, spots, now, refresh);
			int reach = seeing;
			List<Entity> around = creatures.computeIfAbsent(view, r -> creaturesAround(spot, reach));
			if (!around.isEmpty() || sentEntities.getOrDefault(id, 0) > 0) {
				BlockPos origin = entityOrigin.computeIfAbsent(id, k -> sent.get(k).min());
				ViewTracker.Pass pass = DATA.pass(id, 0, room, origin, now);
				for (Entity e : around) {
					pass.add(e);
				}
				ViewTracker.Update u = pass.end();
				sentEntities.put(id, around.size());
				if (!u.empty()) {
					Payloads.OutsideEntities payload = new Payloads.OutsideEntities(room, origin, now, u.snaps(), u.gone(), u.full());
					PocketGlobes.platform.send(player, payload);
					entityPackets++;
					entityBytes += size(player, Payloads.OutsideEntities.CODEC, payload);
				}
			}
			if (held) {
				Vec3 at = spot.corner;
				float yaw = spot.yaw;
				double[] told = sentMove.get(id);
				if (told == null || at.distanceToSqr(told[0], told[1], told[2]) > 1.0E-6 || Math.abs(Mth.wrapDegrees(yaw - told[3])) > 0.01) {
					sentMove.put(id, new double[] {at.x, at.y, at.z, yaw});
					PocketGlobes.platform.send(player, new Payloads.OutsideMove(room, at.x, at.y, at.z, yaw));
				}
			}
		}
		if (refresh) {
			sent.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
			sentMove.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
			entityOrigin.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
			sentEntities.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
			sentBeyond.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
			sentView.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
			beyondLatest.keySet().removeIf(r -> now - beyondLatest.get(r).tick > CAPTURE_TICKS * 4);
			DATA.retainPlayers(new HashSet<>(server.getPlayerList().getPlayers().stream().map(p -> p.getUUID()).toList()));
		}
		if (sim) {
			chain(server, data, kept, spots);
		}
		updateTickets(server, kept);
	}

	/** How far round the globe of the room another room's globe stands in its world is sent for the backdrop: its look only. */
	private static final int BEYOND_RADIUS = 8;
	private static final Map<Integer, Captured> beyondLatest = new HashMap<>();
	/** What each player was last sent for beyond the room their room's globe stands in (room, then that room's outside). */
	private record Beyond(int room, Payloads.@Nullable Outside outside) {
	}

	private static final Map<UUID, Beyond> sentBeyond = new HashMap<>();

	/**
	 * A player in a room whose globe stands in another room sees that room giant round them, and beyond its glass the world
	 * round that room's globe (owner, Dec 10): the client paints it behind everything from a small area round that globe
	 * ({@code OutsideLook}), sent when it changed. Empty when the globe stands in no room (or that room's globe is not found).
	 */
	private static void sendBeyond(MinecraftServer server, RoomData data, ServerPlayer player, int room, Spot spot, Map<Integer, Optional<Spot>> spots,
			int now, boolean refresh) {
		int parent = spot.level.dimension() == PocketGlobes.POCKET ? RoomLayout.roomAt(spot.centre.getX(), spot.centre.getZ()) : 0;
		RoomData.Room info = parent > 0 && parent != room ? data.room(parent).orElse(null) : null;
		Spot at = info == null ? null : spots.computeIfAbsent(parent, r -> Optional.ofNullable(where(server, info))).orElse(null);
		Payloads.Outside area = null;
		if (at != null && at.level.isLoaded(at.centre)) {
			Captured b = beyondLatest.get(parent);
			if (b == null || b.dimension != at.level.dimension() || !b.centre.equals(at.centre) || refresh && b.tick != now) {
				BlockPos min = at.centre.offset(-BEYOND_RADIUS, -BEYOND_RADIUS, -BEYOND_RADIUS);
				b = new Captured(now, at.level.dimension(), at.centre, BEYOND_RADIUS, min, capture(at.level, min, parent, 2 * BEYOND_RADIUS + 1));
				beyondLatest.put(parent, b);
			}
			area = new Payloads.Outside(parent, info.size(), b.min, b.area, at.loose());
		}
		Beyond was = sentBeyond.get(player.getUUID());
		Payloads.Outside old = was == null ? null : was.outside;
		boolean same = was != null && was.room == room && (area == null ? old == null
				: old != null && old.room() == area.room() && old.held() == area.held() && old.min().equals(area.min()) && old.area().sameContent(area.area()));
		if (!same) {
			sentBeyond.put(player.getUUID(), new Beyond(room, area));
			PocketGlobes.platform.send(player, new Payloads.OutsideBeyond(room, Optional.ofNullable(area)));
		}
	}

	/** The room a room's globe was last seen standing in, or 0 when it stands in a real world (or was not seen). */
	public static int parentRoom(int room) {
		GlobalPos at = lastSeen.get(room);
		return at == null || at.dimension() != PocketGlobes.POCKET ? 0 : Math.max(0, RoomLayout.roomAt(at.pos().getX(), at.pos().getZ()));
	}

	/** How many rooms up a nested globe's chain runs (a cycle stops at a room already kept). */
	private static final int CHAIN_DEPTH = 8;

	/**
	 * Nested globes: a room someone is in whose globe stands in another room runs that room's outside too, and so on up to
	 * a real dimension, as if someone stood at each globe of the chain (the outer room itself then runs as any room whose
	 * globe stands in a running chunk). Each step costs what one occupied room's outside does.
	 */
	private static void chain(MinecraftServer server, RoomData data, Map<Integer, Keep> kept, Map<Integer, Optional<Spot>> spots) {
		chained.clear();
		for (Map.Entry<Integer, Keep> e : List.copyOf(kept.entrySet())) {
			Keep k = e.getValue();
			for (int depth = 0; depth < CHAIN_DEPTH && k.at().dimension() == PocketGlobes.POCKET; depth++) {
				int outer = RoomLayout.roomAt(k.at().pos().getX(), k.at().pos().getZ());
				RoomData.Room info = outer > 0 ? data.room(outer).orElse(null) : null;
				if (info == null || kept.containsKey(outer)) {
					break;
				}
				Spot spot = spots.computeIfAbsent(outer, r -> Optional.ofNullable(where(server, info))).orElse(null);
				if (spot == null) {
					break;
				}
				k = new Keep(GlobalPos.of(spot.level.dimension(), spot.centre), MIN_RADIUS, true);
				kept.put(outer, k);
				chained.add(outer);
				lastSeen.put(outer, k.at());
			}
		}
	}

	/** The rooms whose outside runs only because someone is in a room nested inside them (for tests). */
	private static final Set<Integer> chained = new HashSet<>();

	public static Set<Integer> chained() {
		return Set.copyOf(chained);
	}

	/**
	 * The squared distance from {@code pos} to the nearest globe whose outside runs in this level, or infinity: hostile
	 * creatures near it despawn as near a player ({@code MobMixin}), since a player inside stands there in effect.
	 */
	public static double nearestRunningGlobe(ServerLevel level, Vec3 pos) {
		double best = Double.POSITIVE_INFINITY;
		for (Held held : tickets.values()) {
			if (held.keep.sim() && held.keep.at().dimension() == level.dimension()) {
				best = Math.min(best, Vec3.atCenterOf(held.keep.at().pos()).distanceToSqr(pos));
			}
		}
		return best;
	}

	/** How many blocks round the globe this player can see from inside its room, at most {@link #MAX_RADIUS}. */
	/** The room whose outside a player needs: the one they are in, or the one they are flying into (sent ahead). */
	private static int roomOf(ServerPlayer player) {
		if (player.level().dimension() == PocketGlobes.POCKET) {
			return RoomLayout.roomAt(player.getBlockX(), player.getBlockZ());
		}
		return Rooms.flyingInto(player.getUUID());
	}

	private static int radiusFor(MinecraftServer server, ServerPlayer player, RoomData.Room info, Spot spot) {
		MiniatureFrame frame = spot.loose() ? MiniatureFrame.GLOBE : RoomHolderBlock.frameOf(spot.level.getBlockState(spot.centre));
		float scale = info.size() / (frame == null ? MiniatureFrame.GLOBE : frame).roomWidth();
		int chunks = Mth.clamp(player.requestedViewDistance(), 2, server.getPlayerList().getViewDistance());
		return Mth.clamp(Mth.ceil(chunks * 16 / scale) + 1, MIN_RADIUS, MAX_RADIUS);
	}

	/** The creatures within the area round a globe (its holder among them), nearest first, at most {@link #MAX_ENTITIES}. */
	private static List<Entity> creaturesAround(Spot spot, int radius) {
		AABB box = new AABB(spot.centre).inflate(radius);
		List<Entity> found = new ArrayList<>(spot.level.getEntities((Entity) null, box, e -> !e.isRemoved() && !e.isInvisible() && !e.isSpectator()));
		Vec3 c = Vec3.atCenterOf(spot.centre);
		found.sort(java.util.Comparator.comparingDouble(e -> e.distanceToSqr(c)));   // nearest first: their data go first too
		if (found.size() > MAX_ENTITIES) {
			found = found.subList(0, MAX_ENTITIES);
		}
		return found;
	}

	/**
	 * What a creature holds and wears, in {@link EntitySnap#SLOTS} order. The globe of the room the player is in is left out of
	 * its holder's hand: drawn giant it would stand round the room itself, and the hand's exact place is not the globe's.
	 */
	/**
	 * Where the room's cube is taken again this tick, or null for not now: round the globe when there is none yet, it grew or
	 * shrank, or the globe went to another dimension; once a second where it is (to see what changed); and, once the globe
	 * left the margin, the margin ahead of it along each way it left by (no margin: round it, whenever it moved a block).
	 */
	private static @Nullable BlockPos centreFor(@Nullable Captured c, Spot spot, int radius, int margin, boolean refresh) {
		if (c == null || c.radius != radius || c.dimension != spot.level.dimension()) {
			return spot.centre;
		}
		int dx = spot.centre.getX() - c.centre.getX(), dy = spot.centre.getY() - c.centre.getY(), dz = spot.centre.getZ() - c.centre.getZ();
		if (Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz))) > margin) {
			return new BlockPos(ahead(c.centre.getX(), spot.centre.getX(), dx, margin), ahead(c.centre.getY(), spot.centre.getY(), dy, margin),
					ahead(c.centre.getZ(), spot.centre.getZ(), dz, margin));
		}
		return refresh ? c.centre : null;
	}

	/** One coordinate of a moved-on cube's middle: as it was when the globe is still within the margin that way, else ahead of it. */
	private static int ahead(int was, int globe, int off, int margin) {
		return Math.abs(off) <= margin ? was : globe + Integer.signum(off) * margin;
	}

	/**
	 * Where a held globe is: the lowest corner of the block it would fill, placed so its room cube's middle is in the holder's
	 * hand (at their side, a little forward, at hand height).
	 */
	private static Vec3 anchor(LivingEntity holder) {
		MiniatureFrame f = MiniatureFrame.GLOBE;
		float yaw = holder.yBodyRot * Mth.DEG_TO_RAD;
		double fx = -Mth.sin(yaw), fz = Mth.cos(yaw);   // forward
		boolean main = holder.getMainHandItem().get(PocketGlobes.ROOM.get()) != null || holder.getOffhandItem().get(PocketGlobes.ROOM.get()) == null;
		HumanoidArm arm = main ? holder.getMainArm() : holder.getMainArm().getOpposite();
		double side = arm == HumanoidArm.RIGHT ? 1 : -1;   // the right of someone facing (fx, fz) is (-fz, fx)
		double half = f.roomWidth() / 2;
		Vec3 centre = holder.position().add(fx * 0.3 - fz * 0.35 * side, holder.getBbHeight() * 0.45, fz * 0.3 + fx * 0.35 * side);
		return centre.subtract(f.roomX() + half, f.roomY() + half, f.roomZ() + half);
	}

	/** Where a room's ticket goes, how far round it, and whether the chunks run or are only kept loaded. */
	private record Keep(GlobalPos at, int radius, boolean sim) {
	}

	/** The chunks a ticket keeps loaded round each globe someone is inside of, and where. */
	private record Held(Keep keep, List<ChunkPos> chunks) {
	}

	private static final Map<Integer, Held> tickets = new HashMap<>();
	private static final int SIM_RADIUS = 2;

	/** For tests: where the room's outside is kept now (null for nowhere), and whether it runs. */
	public static @Nullable GlobalPos keptAt(int room) {
		Held held = tickets.get(room);
		return held == null ? null : held.keep.at();
	}

	/** For tests: the outside area this player was last sent (a client applying diffs must hold the same), or null. */
	public static Payloads.@Nullable Outside sentTo(UUID player) {
		return sent.get(player);
	}

	public static boolean running(int room) {
		Held held = tickets.get(room);
		return held != null && held.keep.sim();
	}

	/** For tests: the chunks each room's outside keeps, and whether they run. */
	public static String describeTickets() {
		StringBuilder b = new StringBuilder();
		tickets.forEach((room, held) -> b.append(b.isEmpty() ? "" : "; ").append(room).append(' ').append(held.keep.at().dimension().identifier().getPath())
				.append(' ').append(held.keep.at().pos().toShortString()).append(held.keep.sim() ? " running " : " loaded ").append(held.chunks.size()).append(" chunks"));
		return b.isEmpty() ? "none" : b.toString();
	}

	/**
	 * Keeps the chunks round each seen globe running, as round a player standing there (with {@code outside_simulation}
	 * off: loaded but not ticking, the world there standing still), and lets go of the rest. A running chunk takes a ticket
	 * of radius 2, the least that ticks creatures in it: the ring of chunks round it ticks blocks only, the next ring is only
	 * loaded.
	 */
	private static void updateTickets(MinecraftServer server, Map<Integer, Keep> seen) {
		tickets.entrySet().removeIf(e -> {
			if (e.getValue().keep.equals(seen.get(e.getKey()))) {
				return false;
			}
			ServerLevel level = server.getLevel(e.getValue().keep.at().dimension());
			if (level != null) {
				for (ChunkPos chunk : e.getValue().chunks) {
					if (e.getValue().keep.sim()) {
						level.getChunkSource().removeTicketWithRadius(PocketGlobes.OUTSIDE_SIM_TICKET.get(), chunk, SIM_RADIUS);
					} else {
						level.getChunkSource().removeTicketWithRadius(PocketGlobes.OUTSIDE_TICKET.get(), chunk, 0);
					}
				}
			}
			return true;
		});
		for (Map.Entry<Integer, Keep> e : seen.entrySet()) {
			if (tickets.containsKey(e.getKey())) {
				continue;
			}
			ServerLevel level = server.getLevel(e.getValue().at().dimension());
			BlockPos p = e.getValue().at().pos();
			int radius = e.getValue().radius();
			List<ChunkPos> chunks = new ArrayList<>();
			for (int cx = (p.getX() - radius) >> 4; cx <= (p.getX() + radius) >> 4; cx++) {
				for (int cz = (p.getZ() - radius) >> 4; cz <= (p.getZ() + radius) >> 4; cz++) {
					ChunkPos chunk = new ChunkPos(cx, cz);
					if (e.getValue().sim()) {
						level.getChunkSource().addTicketWithRadius(PocketGlobes.OUTSIDE_SIM_TICKET.get(), chunk, SIM_RADIUS);
					} else {
						level.getChunkSource().addTicketWithRadius(PocketGlobes.OUTSIDE_TICKET.get(), chunk, 0);
					}
					chunks.add(chunk);
				}
			}
			tickets.put(e.getKey(), new Held(e.getValue(), chunks));
		}
	}

	/**
	 * Where the room's globe is: its home when placed there (or not loaded yet), else a creature holding it in a hand (its
	 * recorded holder first), else a loaded globe holding it (one placed by a command, or whose home is not recorded yet);
	 * null when it is nowhere to be found (in a chest, on the ground, its holder gone).
	 */
	private static @Nullable Spot where(MinecraftServer server, RoomData.Room room) {
		Spot spot = find(server, room);
		why.put(room.id(), new Why(spot == null ? "nowhere" : whyNow, spot == null ? null : spot.centre));
		return spot;
	}

	/** How a room's globe was last found (home, holder, hand, placed, elsewhere) and where, for tests. */
	private record Why(String how, @Nullable BlockPos at) {
	}

	private static final Map<Integer, Why> why = new HashMap<>();
	private static String whyNow = "";

	public static String why(int room) {
		Why w = why.get(room);
		return w == null ? "-" : w.at() == null ? w.how() : w.how() + " " + w.at().toShortString();
	}

	private static @Nullable Spot find(MinecraftServer server, RoomData.Room room) {
		GlobeRef home = room.home().orElse(null);
		if (home != null && home.placed().isPresent()) {
			GlobalPos at = home.placed().get();
			ServerLevel level = server.getLevel(at.dimension());
			GlobalPos seen = seenAt(RoomData.get(server), room);
			boolean seenThere = seen == null || seen.dimension() == at.dimension() && seen.pos().closerThan(at.pos(), SEARCH);
			// not loaded yet: taken as there only when it was last seen there (else it is looked for where it was seen)
			if (level != null && (!level.isLoaded(at.pos()) && seenThere
					|| level.getBlockEntity(at.pos()) instanceof RoomHolder holder && holder.room() == room.id())) {
				whyNow = "home";
				return new Spot(level, at.pos(), null, null, 0);
			}
		}
		if (home != null && home.holder().isPresent()) {
			for (ServerLevel level : server.getAllLevels()) {
				if (level.getEntity(home.holder().get()) instanceof LivingEntity living && Rooms.heldRooms(living).contains(room.id())) {
					whyNow = "holder";
					return held(living);
				}
			}
		}
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (Rooms.heldRooms(player).contains(room.id())) {
				whyNow = "hand";
				return held(player);
			}
		}
		for (ServerLevel level : server.getAllLevels()) {
			for (RoomHolder holder : HolderIndex.loaded(level)) {
				if (holder.room() == room.id()) {
					whyNow = "placed";
					return new Spot(level, holder.getBlockPos(), null, null, 0);
				}
			}
		}
		whyNow = "elsewhere";
		return elsewhere(server, room);
	}

	/** Where each room's globe was last found, for finding it again when it is no longer placed nor in a hand. */
	private static final Map<Integer, GlobalPos> lastSeen = new HashMap<>();
	/** A globe found elsewhere: in a container (at its block), lying on the ground, in a frame, or in a creature's hand. */
	private record Found(GlobalPos at, @Nullable UUID entity) {
	}

	private static final Map<Integer, Found> found = new HashMap<>();
	/** How far round where a globe was last seen it is looked for. */
	private static final int SEARCH = 16;
	/** How long the chunks round where a globe was stay kept once it is not found there, while it is looked for. */
	private static final int MISSING_KEEP_TICKS = 200;
	private static final Map<Integer, Integer> missingSince = new HashMap<>();

	/**
	 * A globe neither placed nor in a hand: in a chest or other container, dropped, hung in a frame, or held by a creature
	 * that is not its recorded holder (an armour stand it was given to). Looked for once a second round where it was last
	 * seen, and followed every tick once found. The outside shown and run is round that place.
	 */
	private static @Nullable Spot elsewhere(MinecraftServer server, RoomData.Room room) {
		Found f = found.get(room.id());
		if (f != null) {
			Spot spot = verify(server, f, room.id());
			if (spot != null) {
				return spot;
			}
			found.remove(room.id());
		}
		if (Math.floorMod(server.getTickCount() - room.id(), 5) != 0) {
			return null;
		}
		GlobalPos near = seenAt(RoomData.get(server), room);
		if (near == null && room.home().isPresent()) {
			GlobeRef home = room.home().get();
			if (home.placed().isPresent()) {
				near = home.placed().get();
			} else {
				for (ServerLevel level : server.getAllLevels()) {
					Entity holder = level.getEntity(home.holder().orElseThrow());
					if (holder != null) {
						near = GlobalPos.of(level.dimension(), holder.blockPosition());
					}
				}
			}
		}
		ServerLevel level = near == null ? null : server.getLevel(near.dimension());
		if (level == null) {
			return null;
		}
		AABB box = new AABB(near.pos()).inflate(SEARCH);
		for (Entity e : level.getEntities((Entity) null, box, e -> !e.isRemoved())) {
			if (holds(e, room.id())) {
				found.put(room.id(), new Found(GlobalPos.of(level.dimension(), e.blockPosition()), e.getUUID()));
				return verify(server, found.get(room.id()), room.id());
			}
		}
		BlockPos p = near.pos();
		for (int cx = (p.getX() - SEARCH) >> 4; cx <= (p.getX() + SEARCH) >> 4; cx++) {
			for (int cz = (p.getZ() - SEARCH) >> 4; cz <= (p.getZ() + SEARCH) >> 4; cz++) {
				if (!(level.getChunkSource().getChunkNow(cx, cz) instanceof LevelChunk chunk)) {
					continue;
				}
				for (var be : chunk.getBlockEntities().values()) {
					if (be instanceof net.minecraft.world.Container container && be.getBlockPos().closerThan(p, SEARCH + 1) && contains(container, room.id())) {
						found.put(room.id(), new Found(GlobalPos.of(level.dimension(), be.getBlockPos()), null));
						return onTop(level, be.getBlockPos());
					}
				}
			}
		}
		return null;
	}

	/** Where a room's globe was last seen: this run, else as saved with the room (after a restart), else null. */
	private static @Nullable GlobalPos seenAt(RoomData data, RoomData.Room room) {
		GlobalPos near = lastSeen.get(room.id());
		return near != null ? near : data.seen(room.id()).orElse(null);
	}

	/** The found globe still there: its place now, or null. */
	private static @Nullable Spot verify(MinecraftServer server, Found f, int room) {
		ServerLevel level = server.getLevel(f.at().dimension());
		if (level == null) {
			return null;
		}
		if (f.entity() != null) {
			Entity e = level.getEntity(f.entity());
			if (e == null || e.isRemoved() || !holds(e, room)) {
				return null;
			}
			return e instanceof LivingEntity living && (e instanceof ServerPlayer || Rooms.heldRooms(living).contains(room)) ? held(living) : carried(level, e);
		}
		if (!level.isLoaded(f.at().pos())) {
			return onTop(level, f.at().pos());   // its chunk loads again under the ticket put on it
		}
		return level.getBlockEntity(f.at().pos()) instanceof net.minecraft.world.Container container && contains(container, room)
				? onTop(level, f.at().pos()) : null;
	}

	/**
	 * A globe carried by a creature or thing that is not holding it in a hand: lying where an item lies, hung where a frame
	 * hangs, on top of a minecart or boat (drawn giant, the cart stands under the room, not round it).
	 */
	private static Spot carried(ServerLevel level, Entity e) {
		double up = e instanceof net.minecraft.world.entity.item.ItemEntity ? 0
				: e instanceof net.minecraft.world.entity.decoration.ItemFrame ? -0.5 : e.getBbHeight() + 0.3;
		return loose(level, new Vec3(e.getX() - 0.5, e.getY() + up, e.getZ() - 0.5), null, 0);
	}

	/** A globe in a chest, hopper or other container block: drawn standing on top of it (inside, the block would close it in). */
	private static Spot onTop(ServerLevel level, BlockPos container) {
		return loose(level, Vec3.atLowerCornerOf(container.above()), null, 0);
	}

	private static Spot loose(ServerLevel level, Vec3 corner, @Nullable LivingEntity holder, float yaw) {
		MiniatureFrame f = MiniatureFrame.GLOBE;
		double half = f.roomWidth() / 2;
		BlockPos centre = BlockPos.containing(corner.x + f.roomX() + half, corner.y + f.roomY() + half, corner.z + f.roomZ() + half);
		return new Spot(level, centre, holder, corner, yaw);
	}

	private static boolean holds(Entity e, int room) {
		if (e instanceof net.minecraft.world.entity.item.ItemEntity item) {
			return isGlobe(item.getItem(), room);
		}
		if (e instanceof net.minecraft.world.entity.decoration.ItemFrame frame) {
			return isGlobe(frame.getItem(), room);
		}
		if (e instanceof ServerPlayer player) {   // carried, not in a hand: in their inventory
			return contains(player.getInventory(), room);
		}
		if (e instanceof net.minecraft.world.Container container && !(e instanceof LivingEntity)) {
			return contains(container, room);   // a chest or hopper minecart, a chest boat (owner, Dec 9: one on a rail loop)
		}
		return e instanceof LivingEntity living && Rooms.heldRooms(living).contains(room);
	}

	private static boolean contains(net.minecraft.world.Container container, int room) {
		for (int i = 0; i < container.getContainerSize(); i++) {
			if (isGlobe(container.getItem(i), room)) {
				return true;
			}
		}
		return false;
	}

	private static boolean isGlobe(ItemStack stack, int room) {
		Integer id = stack.get(PocketGlobes.ROOM.get());
		return id != null && id == room;
	}

	/** A globe in a creature's hand (or a player's pack: drawn in their hand), turning with its body. */
	private static Spot held(LivingEntity holder) {
		return loose((ServerLevel) holder.level(), anchor(holder), holder, Mth.wrapDegrees(holder.yBodyRot));
	}

	/**
	 * The cube of {@code size} from {@code min}, read only from chunks already loaded, a chunk section at a time: blocks from the
	 * section's palette, light from its light arrays (a section with no sky array is lit as the cell above its top is).
	 * Unloaded chunks and places outside the build height count as open air.
	 */
	private static RoomSnapshot capture(ServerLevel level, BlockPos min, int room, int size) {
		int n = size * size * size;
		int[] cells = new int[n];
		byte[] light = new byte[n];
		java.util.Arrays.fill(light, (byte) 15);   // open sky, no block light, until read
		List<BlockState> palette = new ArrayList<>();
		Map<BlockState, Integer> ids = new HashMap<>();
		BlockState air = Blocks.AIR.defaultBlockState();
		palette.add(air);
		ids.put(air, 0);
		LayerLightEventListener skyLight = level.getLightEngine().getLayerListener(LightLayer.SKY);
		LayerLightEventListener blockLight = level.getLightEngine().getLayerListener(LightLayer.BLOCK);
		int maxX = min.getX() + size - 1, maxY = min.getY() + size - 1, maxZ = min.getZ() + size - 1;
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		for (int cx = min.getX() >> 4; cx <= maxX >> 4; cx++) {
			for (int cz = min.getZ() >> 4; cz <= maxZ >> 4; cz++) {
				LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
				if (chunk == null) {
					continue;
				}
				int x0 = Math.max(min.getX(), cx << 4), x1 = Math.min(maxX, (cx << 4) + 15);
				int z0 = Math.max(min.getZ(), cz << 4), z1 = Math.min(maxZ, (cz << 4) + 15);
				for (int sy = min.getY() >> 4; sy <= maxY >> 4; sy++) {
					int index = chunk.getSectionIndexFromSectionY(sy);
					if (index < 0 || index >= chunk.getSectionsCount()) {
						continue;
					}
					LevelChunkSection section = chunk.getSection(index);
					SectionPos at = SectionPos.of(cx, sy, cz);
					DataLayer sky = skyLight.getDataLayerData(at);
					DataLayer block = blockLight.getDataLayerData(at);
					boolean empty = section.hasOnlyAir();
					int y0 = Math.max(min.getY(), sy << 4), y1 = Math.min(maxY, (sy << 4) + 15);
					for (int z = z0; z <= z1; z++) {
						for (int x = x0; x <= x1; x++) {
							int columnSky = -1;   // read once a column when the section has no sky array
							for (int y = y0; y <= y1; y++) {
								int i = ((y - min.getY()) * size + (z - min.getZ())) * size + (x - min.getX());
								if (!empty) {
									BlockState state = section.getBlockState(x & 15, y & 15, z & 15);
									Integer id = ids.get(state);
									if (id == null) {
										id = palette.size();
										palette.add(state);
										ids.put(state, id);
									}
									cells[i] = id;
								}
								int s;
								if (sky != null) {
									s = sky.get(x & 15, y & 15, z & 15);
								} else {
									if (columnSky < 0) {
										columnSky = level.getBrightness(LightLayer.SKY, p.set(x, (sy << 4) + 15, z));
									}
									s = columnSky;
								}
								int b = block == null ? 0 : block.get(x & 15, y & 15, z & 15);
								light[i] = (byte) (b << 4 | s);
							}
						}
					}
				}
			}
		}
		// block entities (signs' text, chests, banners): the game draws them apart from the blocks, so they go apart too
		List<Integer> dataCells = new ArrayList<>();
		List<net.minecraft.nbt.CompoundTag> data = new ArrayList<>();
		List<Integer> holderCells = new ArrayList<>();
		List<Integer> holderRooms = new ArrayList<>();
		for (int cx = min.getX() >> 4; cx <= maxX >> 4; cx++) {
			for (int cz = min.getZ() >> 4; cz <= maxZ >> 4; cz++) {
				LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
				if (chunk == null) {
					continue;
				}
				for (var e : chunk.getBlockEntities().entrySet()) {
					BlockPos at = e.getKey();
					if (at.getX() < min.getX() || at.getY() < min.getY() || at.getZ() < min.getZ() || at.getX() > maxX || at.getY() > maxY || at.getZ() > maxZ) {
						continue;
					}
					if (data.size() >= RoomSnapshot.MAX_DATA && !(e.getValue() instanceof com.goldskinmc.pocketglobes.common.holder.RoomHolder)) {
						continue;
					}
					int cell = ((at.getY() - min.getY()) * size + (at.getZ() - min.getZ())) * size + (at.getX() - min.getX());
					if (e.getValue() instanceof com.goldskinmc.pocketglobes.common.holder.RoomHolder holder && holder.room() > 0) {
						// a globe: which room it shows, so the client draws that room in it (owner, Dec 10: empty glass)
						holderCells.add(cell);
						holderRooms.add(holder.room());
						continue;
					}
					net.minecraft.nbt.CompoundTag tag = RoomSnapshot.dataOf(e.getValue(), level.registryAccess());
					if (tag != null) {
						dataCells.add(cell);
						data.add(tag);
					}
				}
			}
		}
		return new RoomSnapshot(room, size, 0, palette, cells, light, holderCells.stream().mapToInt(Integer::intValue).toArray(),
				holderRooms.stream().mapToInt(Integer::intValue).toArray(), dataCells.stream().mapToInt(Integer::intValue).toArray(), data);
	}

	private static <T> long size(ServerPlayer player, net.minecraft.network.codec.StreamCodec<net.minecraft.network.RegistryFriendlyByteBuf, T> codec, T payload) {
		var buf = new net.minecraft.network.RegistryFriendlyByteBuf(io.netty.buffer.Unpooled.buffer(), player.level().registryAccess());
		try {
			codec.encode(buf, payload);
			return buf.readableBytes();
		} finally {
			buf.release();
		}
	}

	private static @Nullable LevelChunk chunk(ServerLevel level, BlockPos p) {
		return level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
	}

	public static void serverStopped() {
		tickets.clear();   // never saved: tickets go with the server
		latest.clear();
		sent.clear();
		sentMove.clear();
		entityOrigin.clear();
		sentEntities.clear();
		sentBeyond.clear();
		beyondLatest.clear();
		DATA.clear();
		entityBytes = entityPackets = areasSent = diffsSent = areaBytes = 0;
		lastSeen.clear();
		found.clear();
		why.clear();
		missingSince.clear();
		chained.clear();
	}

	private OutsideWatch() {
	}
}
