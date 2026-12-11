package com.goldskinmc.pocketglobes.common.sync;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.env.RoomEnvServer;
import com.goldskinmc.pocketglobes.common.portal.PortalData;
import com.goldskinmc.pocketglobes.common.portal.PortalFinder;
import com.goldskinmc.pocketglobes.common.settings.ServerConfig;
import net.minecraft.core.Direction;
import com.goldskinmc.pocketglobes.common.portal.PortalGlobeBlockEntity;
import com.goldskinmc.pocketglobes.common.portal.PortalLink;
import com.goldskinmc.pocketglobes.common.portal.Portals;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;

/**
 * Portal globes' views (Dec 11, first slice): each end shows the 14-block cube round its partner ({@link Portals#origin}),
 * sent as a room's snapshot under the end's view id ({@link PortalLink#view}) to players within {@link RoomWatch#RANGE} of
 * the end, with the partner's sky and light ({@link RoomEnvServer#placeState}).
 *
 * <p>Live while a player stands within {@link Portals#LIVE_RANGE} of the end: the partner's chunks are kept loaded and ticking,
 * the cube read again every half second and its creatures sent every tick. At most {@link Portals#PER_PLAYER} live views a
 * player (the nearest ends) and {@link Portals#PER_SERVER} on the server (the nearest of those). Otherwise the end shows a
 * frozen snapshot: the last one taken live, saved with the world ({@link PortalData#frozen}), without creatures.
 */
public final class PortalWatch {
	private static final int CAPTURE_TICKS = 10;
	private static final int SAVE_TICKS = 200;
	private static final int TICKET_RADIUS = 2;

	private static final Map<Integer, RoomSnapshot> latest = new HashMap<>();
	private static final Set<Integer> unsaved = new HashSet<>();
	private static final Map<UUID, Map<Integer, Integer>> sentVersions = new HashMap<>();
	private static final Map<UUID, Set<Integer>> watching = new HashMap<>();
	/** Live views and where their cube is. */
	private static Map<Integer, GlobalPos> live = new LinkedHashMap<>();
	private static final Map<Integer, List<ChunkPos>> tickets = new HashMap<>();
	private static final Map<Integer, GlobalPos> ticketAt = new HashMap<>();
	private static final ViewTracker DATA = new ViewTracker();
	/** For tests: views live last pass, and snapshots sent. */
	public static int liveCount;
	public static long snapshotsSent;

	public static void tick(MinecraftServer server) {
		int now = server.getTickCount();
		if (now % CAPTURE_TICKS == 0) {
			watch(server, now);
		}
		if (now % SAVE_TICKS == 0 && !unsaved.isEmpty()) {
			PortalData data = PortalData.get(server);
			for (int view : unsaved) {
				RoomSnapshot s = latest.get(view);
				if (s != null) {
					data.setFrozen(view, s);
				}
			}
			unsaved.clear();
		}
		// creatures every tick, for live views someone watches
		Map<Integer, List<Entity>> found = new HashMap<>();
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			for (int view : watching.getOrDefault(player.getUUID(), Set.of())) {
				GlobalPos at = live.get(view);
				if (at == null) {
					continue;
				}
				List<Entity> list = found.computeIfAbsent(view, v -> creatures(server, at));
				if (list == null) {
					continue;
				}
				ViewTracker.Pass pass = DATA.pass(player.getUUID(), view, view, Portals.origin(at.pos()), now);
				list.forEach(pass::add);
				ViewTracker.Update u = pass.end();
				if (!u.empty()) {
					PocketGlobes.platform.send(player, new Payloads.Entities(view, now, u.snaps(), u.gone(), u.full()));
				}
			}
		}
	}

	/** The portal ends carried within sight of the player, by their nearest distance: hands, armour stands, item frames. */
	private static Map<PortalLink, Double> carried(ServerPlayer player) {
		Map<PortalLink, Double> out = new HashMap<>();
		var box = player.getBoundingBox().inflate(RoomWatch.RANGE);
		for (Entity e : player.level().getEntities((Entity) null, box,
				e -> e instanceof net.minecraft.world.entity.LivingEntity || e instanceof net.minecraft.world.entity.decoration.ItemFrame)) {
			double d = e.distanceTo(player);
			if (d > RoomWatch.RANGE) {
				continue;
			}
			List<net.minecraft.world.item.ItemStack> stacks = e instanceof net.minecraft.world.entity.decoration.ItemFrame frame ? List.of(frame.getItem())
					: List.of(((net.minecraft.world.entity.LivingEntity) e).getMainHandItem(), ((net.minecraft.world.entity.LivingEntity) e).getOffhandItem());
			for (var stack : stacks) {
				PortalLink link = stack.get(PocketGlobes.PORTAL.get());
				if (link != null) {
					out.merge(link, d, Math::min);
				}
			}
		}
		return out;
	}

	private static void watch(MinecraftServer server, int now) {
		PortalData data = PortalData.get(server);
		// where every loaded end stands, and where its partner is: set down, carried, put away or not found
		Map<Integer, GlobalPos> cubeOf = new HashMap<>();
		Map<Integer, PortalFinder.Where> partnerOf = new HashMap<>();
		for (PortalGlobeBlockEntity end : PortalGlobeBlockEntity.LOADED) {
			PortalLink link = end.link();
			if (end.isRemoved() || link == null || !(end.getLevel() instanceof ServerLevel level)) {
				continue;
			}
			data.setEnd(link, GlobalPos.of(level.dimension(), end.getBlockPos()));
			PortalFinder.Where w = resolve(server, link.view(), cubeOf, partnerOf);
			end.setPartner(w.state(), w.holder() == null ? 0 : Direction.fromYRot(w.holder().getYRot()).get2DDataValue());
		}
		// what each player sees (with the owner's rule), the views inside those as deep as miniatures draw, and the ends near
		// enough to be live
		Map<Integer, Double> wanted = new HashMap<>();
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			Set<Integer> sees = new HashSet<>();
			List<Map.Entry<Integer, Double>> near = new ArrayList<>();
			for (PortalGlobeBlockEntity end : PortalGlobeBlockEntity.LOADED) {
				PortalLink link = end.link();
				if (end.isRemoved() || link == null || end.getLevel() != player.level() || !cubeOf.containsKey(link.view())
						|| !Portals.mayAccess(server, link, player)) {
					continue;
				}
				double d = Math.sqrt(end.getBlockPos().distToCenterSqr(player.position()));
				if (d > RoomWatch.RANGE) {
					continue;
				}
				sees.add(link.view());
				if (d <= Portals.LIVE_RANGE) {
					near.add(Map.entry(link.view(), d));
				}
			}
			// ends carried near the player (in a hand, a creature's or an armour stand's, or hung in an item frame), drawn by
			// the item as a placed end draws its view (owner, Dec 11: the held 2B showed clear glass)
			for (var e : carried(player).entrySet()) {
				PortalLink link = e.getKey();
				if (sees.contains(link.view()) || !Portals.mayAccess(server, link, player)) {
					continue;
				}
				resolve(server, link.view(), cubeOf, partnerOf);
				if (!cubeOf.containsKey(link.view())) {
					continue;
				}
				sees.add(link.view());
				if (e.getValue() <= Portals.LIVE_RANGE) {
					near.add(Map.entry(link.view(), e.getValue()));
				}
			}
			java.util.ArrayDeque<int[]> queue = new java.util.ArrayDeque<>();
			sees.forEach(v -> queue.add(new int[] {v, 1}));
			while (!queue.isEmpty()) {
				int[] next = queue.poll();
				RoomSnapshot snap = latest.get(next[0]);
				if (snap == null || next[1] >= NESTED_DEPTH) {
					continue;
				}
				for (int inner : snap.holderRooms()) {
					if (!PortalLink.isView(inner) || sees.contains(inner) || !Portals.mayAccess(server, PortalLink.ofView(inner), player)) {
						continue;
					}
					if (resolve(server, inner, cubeOf, partnerOf).place() != null && cubeOf.containsKey(inner)) {
						sees.add(inner);
						queue.add(new int[] {inner, next[1] + 1});
					}
				}
			}
			near.sort(Map.Entry.comparingByValue());
			near.stream().limit(Portals.PER_PLAYER).forEach(e -> wanted.merge(e.getKey(), e.getValue(), Math::min));
			watching.put(player.getUUID(), sees);
		}
		glint(server, now, wanted.keySet(), partnerOf);
		watching.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
		sentVersions.keySet().removeIf(id -> !watching.containsKey(id));
		DATA.retainPlayers(watching.keySet());
		watching.forEach(DATA::retainViews);
		Map<Integer, GlobalPos> nowLive = new LinkedHashMap<>();
		wanted.entrySet().stream().sorted(Map.Entry.comparingByValue()).limit(Portals.PER_SERVER)
				.forEach(e -> nowLive.put(e.getKey(), cubeOf.get(e.getKey())));
		// views that stopped being live: their creatures go (the frozen view has none)
		for (int view : live.keySet()) {
			if (!nowLive.containsKey(view)) {
				for (ServerPlayer player : server.getPlayerList().getPlayers()) {
					if (watching.getOrDefault(player.getUUID(), Set.of()).contains(view)) {
						PocketGlobes.platform.send(player, new Payloads.Entities(view, now, List.of(), List.of(), true));
					}
					DATA.forget(player.getUUID(), view);
				}
			}
		}
		live = nowLive;
		liveCount = live.size();
		updateTickets(server);
		// read the live cubes; the rest show what was saved
		for (Map.Entry<Integer, GlobalPos> e : live.entrySet()) {
			capture(server, e.getKey(), e.getValue());
		}
		Set<Integer> seen = new HashSet<>();
		watching.values().forEach(seen::addAll);
		for (int view : seen) {
			if (!latest.containsKey(view)) {
				RoomSnapshot frozen = data.frozen(view);
				if (frozen != null) {
					latest.put(view, frozen);
				}
			}
		}
		// a view never read (nobody stood near it while live): read once, its chunks loaded for it, one view a pass
		for (int view : seen) {
			GlobalPos at = cubeOf.get(view);
			ServerLevel level = at == null ? null : server.getLevel(at.dimension());
			if (!latest.containsKey(view) && level != null) {
				BlockPos o = Portals.origin(at.pos());
				for (int cx = o.getX() >> 4; cx <= (o.getX() + Portals.SIZE - 1) >> 4; cx++) {
					for (int cz = o.getZ() >> 4; cz <= (o.getZ() + Portals.SIZE - 1) >> 4; cz++) {
						level.getChunk(cx, cz);
					}
				}
				capture(server, view, at);
				break;
			}
		}
		latest.keySet().removeIf(v -> !seen.contains(v) && !live.containsKey(v) && !unsaved.contains(v));
		// send what changed, and the place's sky every second
		boolean sky = now % 20 == 0;
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			Map<Integer, Integer> sent = sentVersions.computeIfAbsent(player.getUUID(), p -> new HashMap<>());
			sent.keySet().retainAll(watching.getOrDefault(player.getUUID(), Set.of()));
			for (int view : watching.getOrDefault(player.getUUID(), Set.of())) {
				RoomSnapshot s = latest.get(view);
				boolean first = !sent.containsKey(view);
				if (s != null && sent.getOrDefault(view, -1) != s.version()) {
					sent.put(view, s.version());
					PocketGlobes.platform.send(player, new Payloads.Snapshot(s));
					snapshotsSent++;
				}
				GlobalPos at = cubeOf.get(view);
				ServerLevel level = at == null ? null : server.getLevel(at.dimension());
				if ((sky || first) && level != null) {
					PocketGlobes.platform.send(player, RoomEnvServer.placeState(server, view, Portals.SIZE, level, at.pos()));
				}
			}
		}
	}

	/** How deep views inside views are sent: as deep as miniatures draw nested globes. */
	private static final int NESTED_DEPTH = 4;
	/** A carried partner's cube moves to follow its carrier once they are more than this many blocks from its middle. */
	private static final int FOLLOW_SLACK = 2;
	/** The middle of the cube each view shows while its partner is carried. */
	private static final Map<Integer, GlobalPos> centres = new HashMap<>();
	/** For tests: the partners glinting last second (someone stands near the globe showing their place), and how often. */
	public static Set<PortalLink> glinting = Set.of();
	public static long glints;

	/** Where the partner of the end whose view this is stands, and the middle of the cube the view shows (if any) into {@code cubeOf}. */
	private static PortalFinder.Where resolve(MinecraftServer server, int view, Map<Integer, GlobalPos> cubeOf, Map<Integer, PortalFinder.Where> partnerOf) {
		PortalFinder.Where known = partnerOf.get(view);
		if (known != null) {
			return known;
		}
		PortalFinder.Where w = PortalFinder.locate(server, PortalLink.ofView(view).partner());
		partnerOf.put(view, w);
		if (w.state() == PortalGlobeBlockEntity.PLACED) {
			cubeOf.put(view, w.place());
			centres.remove(view);
		} else if (w.state() == PortalGlobeBlockEntity.HELD && w.holder() != null) {
			GlobalPos here = GlobalPos.of(w.holder().level().dimension(), w.holder().blockPosition());
			GlobalPos was = centres.get(view);
			if (was == null || was.dimension() != here.dimension() || Math.abs(was.pos().getX() - here.pos().getX()) > FOLLOW_SLACK
					|| Math.abs(was.pos().getY() - here.pos().getY()) > FOLLOW_SLACK || Math.abs(was.pos().getZ() - here.pos().getZ()) > FOLLOW_SLACK) {
				centres.put(view, here);
			}
			cubeOf.put(view, centres.get(view));
		} else {
			centres.remove(view);
		}
		return w;
	}

	/**
	 * The "watched" glint (Dec 11): the partner of an end someone stands near (within 16 blocks, the owner's rule applied)
	 * gives off a few faint sparks once a second, where it stands or in its carrier's hand, seen by anyone there.
	 */
	private static void glint(MinecraftServer server, int now, Set<Integer> watched, Map<Integer, PortalFinder.Where> partnerOf) {
		if (now % 20 != 0) {
			return;
		}
		Set<PortalLink> shown = new HashSet<>();
		for (int view : watched) {
			PortalFinder.Where w = partnerOf.get(view);
			if (w == null) {
				continue;
			}
			ServerLevel level;
			net.minecraft.world.phys.Vec3 at;
			if (w.state() == PortalGlobeBlockEntity.PLACED && w.place() != null) {
				level = server.getLevel(w.place().dimension());
				at = net.minecraft.world.phys.Vec3.atCenterOf(w.place().pos()).add(0, 0.25, 0);
			} else if (w.state() == PortalGlobeBlockEntity.HELD && w.holder() != null) {
				level = (ServerLevel) w.holder().level();
				net.minecraft.world.phys.Vec3 look = w.holder().getLookAngle();
				at = w.holder().getEyePosition().add(look.scale(0.5)).add(0, -0.45, 0);
			} else {
				continue;
			}
			if (level == null) {
				continue;
			}
			level.sendParticles(net.minecraft.core.particles.ParticleTypes.END_ROD, at.x, at.y, at.z, 2, 0.3, 0.25, 0.3, 0.0);
			shown.add(PortalLink.ofView(view).partner());
			glints++;
		}
		glinting = shown;
	}

	private static void capture(MinecraftServer server, int view, GlobalPos at) {
		ServerLevel level = server.getLevel(at.dimension());
		BlockPos o = Portals.origin(at.pos());
		int s = Portals.SIZE;
		if (level == null || !loaded(level, o)) {
			return;
		}
		RoomSnapshot fresh = RoomSnapshot.capture(level, o, view, s);
		RoomSnapshot old = latest.get(view);
		if (old == null || !fresh.sameContent(old)) {
			latest.put(view, fresh.withVersion(old == null ? 1 : old.version() + 1));
			unsaved.add(view);
		}
	}

	private static List<Entity> creatures(MinecraftServer server, GlobalPos at) {
		ServerLevel level = server.getLevel(at.dimension());
		BlockPos o = Portals.origin(at.pos());
		int s = Portals.SIZE;
		if (level == null || !loaded(level, o)) {
			return null;
		}
		AABB box = new AABB(o.getX(), o.getY(), o.getZ(), o.getX() + s, o.getY() + s, o.getZ() + s);
		List<Entity> out = new ArrayList<>(level.getEntities((Entity) null, box, e -> !e.isRemoved() && !e.isInvisible() && !e.isSpectator()));
		out.sort(Comparator.comparingDouble(e -> e.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(at.pos()))));
		return out.size() > RoomWatch.MAX_ENTITIES ? out.subList(0, RoomWatch.MAX_ENTITIES) : out;
	}

	/** Whether every chunk of the cube at {@code o} is loaded (by chunk: the cube may reach under the world's floor). */
	private static boolean loaded(ServerLevel level, BlockPos o) {
		int s = Portals.SIZE;
		for (int cx = o.getX() >> 4; cx <= (o.getX() + s - 1) >> 4; cx++) {
			for (int cz = o.getZ() >> 4; cz <= (o.getZ() + s - 1) >> 4; cz++) {
				if (!level.getChunkSource().hasChunk(cx, cz)) {
					return false;
				}
			}
		}
		return true;
	}

	/** The live views' partners keep their chunks loaded and ticking, as a player standing there would (nothing spawns). */
	private static void updateTickets(MinecraftServer server) {
		// with portal_views_run=false nothing is kept loaded: a view shows its place only while someone else has it loaded
		Map<Integer, GlobalPos> keep = ServerConfig.portalViewsRun() ? live : Map.of();
		for (Map.Entry<Integer, List<ChunkPos>> e : List.copyOf(tickets.entrySet())) {
			GlobalPos was = ticketAt.get(e.getKey());
			if (was.equals(keep.get(e.getKey()))) {
				continue;
			}
			ServerLevel level = server.getLevel(was.dimension());
			if (level != null) {
				for (ChunkPos chunk : e.getValue()) {
					level.getChunkSource().removeTicketWithRadius(PocketGlobes.PORTAL_TICKET.get(), chunk, TICKET_RADIUS);
				}
			}
			tickets.remove(e.getKey());
			ticketAt.remove(e.getKey());
		}
		for (Map.Entry<Integer, GlobalPos> e : keep.entrySet()) {
			if (tickets.containsKey(e.getKey())) {
				continue;
			}
			ServerLevel level = server.getLevel(e.getValue().dimension());
			if (level == null) {
				continue;
			}
			BlockPos o = Portals.origin(e.getValue().pos());
			int s = Portals.SIZE;
			List<ChunkPos> chunks = new ArrayList<>();
			for (int cx = o.getX() >> 4; cx <= (o.getX() + s - 1) >> 4; cx++) {
				for (int cz = o.getZ() >> 4; cz <= (o.getZ() + s - 1) >> 4; cz++) {
					ChunkPos chunk = new ChunkPos(cx, cz);
					level.getChunkSource().addTicketWithRadius(PocketGlobes.PORTAL_TICKET.get(), chunk, TICKET_RADIUS);
					chunks.add(chunk);
				}
			}
			tickets.put(e.getKey(), chunks);
			ticketAt.put(e.getKey(), e.getValue());
		}
	}

	/** For tests: how many views hold tickets on their partner's chunks now. */
	public static int ticketCount() {
		return tickets.size();
	}

	/** The middle of the cube a view shows while its partner is carried, or null. */
	public static GlobalPos centreOf(int view) {
		return centres.get(view);
	}

	/** Whether a view is live now (for tests and the cap's checks). */
	public static boolean isLive(int view) {
		return live.containsKey(view);
	}

	public static Set<Integer> liveViews() {
		return Set.copyOf(live.keySet());
	}

	/** The latest snapshot of a view on the server, or null. */
	public static RoomSnapshot latest(int view) {
		return latest.get(view);
	}

	/** Before the worlds are saved: every view's latest goes into the saved data. */
	public static void stopping(MinecraftServer server) {
		PortalData data = PortalData.get(server);
		for (int view : unsaved) {
			RoomSnapshot s = latest.get(view);
			if (s != null) {
				data.setFrozen(view, s);
			}
		}
		unsaved.clear();
	}

	public static void serverStopped() {
		latest.clear();
		unsaved.clear();
		sentVersions.clear();
		watching.clear();
		live = new LinkedHashMap<>();
		tickets.clear();
		ticketAt.clear();
		DATA.clear();
		PortalGlobeBlockEntity.LOADED.clear();
		centres.clear();
		glinting = Set.of();
		glints = 0;
		com.goldskinmc.pocketglobes.common.portal.PortalFinder.serverStopped();
		liveCount = 0;
		snapshotsSent = 0;
	}

	private PortalWatch() {
	}
}
