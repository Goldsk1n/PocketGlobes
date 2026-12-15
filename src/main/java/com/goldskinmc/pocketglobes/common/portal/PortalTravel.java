package com.goldskinmc.pocketglobes.common.portal;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import com.goldskinmc.pocketglobes.common.room.Transitions;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Going through a portal globe (Dec 11, first slice): the camera flies into the globe's miniature of the place round its
 * partner, as into a room ({@link Payloads.Zoom} with the partner's level and cube as its destination), and the player is
 * set down beside the partner as it ends: on the side of it matching the side of this globe they stood on, facing it, or
 * the nearest other side with room to stand, else on top. Refused when the partner is set down nowhere, or where the player
 * may not use blocks (claims, spawn protection: the same check as a right-click there).
 */
public final class PortalTravel {
	/** How far a player may wander while flying in before the flight is called off. */
	private static final double ZOOM_LEAVE = 3;

	/** {@code holder}: the carrier of a carried partner (the landing is worked out again in front of them as the flight ends). */
	private record Flight(GlobalPos from, PortalLink link, GlobalPos partner, @Nullable UUID holder, Vec3 arrival, float yaw, Vec3 start, int due) {
	}

	private static final Map<UUID, Flight> flights = new HashMap<>();
	private static int tickCount;
	/** For tests: why the last refused entry was refused, or empty. */
	public static volatile String lastRefusal = "";

	public static void zoomInto(ServerPlayer player, PortalGlobeBlockEntity end) {
		PortalLink link = end.link();
		MinecraftServer server = player.level().getServer();
		if (link == null || flights.containsKey(player.getUUID()) || !Rooms.settled(player)) {
			return;
		}
		if (!PortalData.get(server).current(link, end.stamp())) {
			refuse(player, "pocketglobes.portal.copy");   // another copy of this end was set down later
			return;
		}
		if (!Portals.mayAccess(server, link, player)) {
			// an empty glass to this player: it takes them nowhere
			refuse(player, "pocketglobes.portal.owner_only");
			return;
		}
		PortalFinder.Where where = PortalFinder.locate(server, link.partner());
		if (where.state() == PortalGlobeBlockEntity.AWAY) {
			refuse(player, "pocketglobes.portal.away");
			return;
		}
		boolean carried = where.state() == PortalGlobeBlockEntity.HELD && where.holder() != null;
		if (!carried && where.state() != PortalGlobeBlockEntity.PLACED || where.place() == null) {
			refuse(player, "pocketglobes.portal.no_partner");
			return;
		}
		ServerLevel there = server.getLevel(where.place().dimension());
		if (there == null) {
			refuse(player, "pocketglobes.portal.no_partner");
			return;
		}
		Vec3 arrival;
		float yaw;
		BlockPos centre;
		if (carried) {
			// in front of the carrier, facing them
			arrival = inFront(there, where.holder());
			yaw = where.holder().getYRot() + 180;
			GlobalPos c = com.goldskinmc.pocketglobes.common.sync.PortalWatch.centreOf(link.view());
			centre = c != null && c.dimension() == there.dimension() ? c.pos() : where.holder().blockPosition();
		} else {
			BlockPos b = where.place().pos();
			there.getChunk(b);   // the partner's place loaded, to find where to stand
			arrival = landing(there, b, sideOf(player, end.getBlockPos()));
			yaw = Direction.getApproximateNearest(b.getX() + 0.5 - arrival.x, 0, b.getZ() + 0.5 - arrival.z).toYRot();
			centre = b;
		}
		if (!mayUse(player, there, carried ? BlockPos.containing(arrival) : where.place().pos())) {
			refuse(player, "pocketglobes.portal.protected");
			return;
		}
		BlockPos o = Portals.origin(centre);
		int ticks = Transitions.of(player).inTicks;
		GlobalPos from = GlobalPos.of(player.level().dimension(), end.getBlockPos());
		flights.put(player.getUUID(), new Flight(from, link, where.place(), carried ? where.holder().getUUID() : null, arrival, yaw,
				player.position(), tickCount + ticks));
		PocketGlobes.platform.send(player, new Payloads.Zoom(link.view(), end.getBlockPos(), arrival.x - o.getX(), arrival.y - o.getY(),
				arrival.z - o.getZ(), yaw, ticks, Optional.of(new Payloads.Dest(there.dimension(), o))));
		lastRefusal = "";
	}

	private static void refuse(ServerPlayer player, String key) {
		lastRefusal = key;
		player.sendOverlayMessage(Component.translatable(key));
	}

	/** Whether the player may use blocks at {@code pos}: spawn protection, then the claim mods (as a right-click there). */
	public static boolean mayUse(ServerPlayer player, ServerLevel level, BlockPos pos) {
		return player.mayInteract(level, pos) && PocketGlobes.platform.mayUse(player, level, pos);
	}

	private static Direction sideOf(ServerPlayer player, BlockPos globe) {
		Direction from = Direction.getApproximateNearest(player.getX() - (globe.getX() + 0.5), 0, player.getZ() - (globe.getZ() + 0.5));
		return from.getAxis().isVertical() ? Direction.SOUTH : from;
	}

	/** Where to stand in front of a carrier: 1.5 blocks along their look, then beside them, a block up or down; else where they stand. */
	static Vec3 inFront(ServerLevel level, net.minecraft.world.entity.LivingEntity holder) {
		Vec3 look = holder.getLookAngle().multiply(1, 0, 1);
		Direction facing = Direction.fromYRot(holder.getYRot());
		if (look.lengthSqr() < 1.0E-4) {
			look = Vec3.atLowerCornerOf(facing.getUnitVec3i());
		}
		Vec3 spot = holder.position().add(look.normalize().scale(1.5));
		BlockPos first = BlockPos.containing(spot);
		BlockPos at = holder.blockPosition();
		for (BlockPos base : List.of(first, at.relative(facing), at.relative(facing.getClockWise()), at.relative(facing.getCounterClockWise()),
				at.relative(facing.getOpposite()))) {
			for (int dy : new int[] {0, -1, 1, -2, 2}) {
				BlockPos feet = base.above(dy);
				if (standable(level, feet)) {
					return base == first && dy == 0 ? new Vec3(spot.x, feet.getY(), spot.z) : Vec3.atBottomCenterOf(feet);
				}
			}
		}
		return holder.position();
	}

	/** Where to stand beside the partner: on {@code side} first, then the other sides, a block up or down; else on top. */
	static Vec3 landing(ServerLevel level, BlockPos partner, Direction side) {
		List<Direction> order = new java.util.ArrayList<>(List.of(side, side.getClockWise(), side.getCounterClockWise(), side.getOpposite()));
		for (Direction d : order) {
			BlockPos beside = partner.relative(d);
			for (int dy : new int[] {0, -1, 1, -2, 2}) {
				BlockPos feet = beside.above(dy);
				if (standable(level, feet)) {
					return Vec3.atBottomCenterOf(feet);
				}
			}
		}
		BlockPos top = partner.above();
		return Vec3.atBottomCenterOf(standable(level, top) ? top : partner.above());
	}

	private static boolean standable(ServerLevel level, BlockPos feet) {
		return level.getBlockState(feet).getCollisionShape(level, feet).isEmpty() && level.getFluidState(feet).isEmpty()
				&& level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty()
				&& !level.getBlockState(feet.below()).getCollisionShape(level, feet.below()).isEmpty();
	}

	/** Sets down the players whose flight ended; calls off the flights of those who left, died, or whose globe went. */
	public static void tick(MinecraftServer server) {
		tickCount++;
		for (Map.Entry<UUID, Flight> e : List.copyOf(flights.entrySet())) {
			Flight f = e.getValue();
			ServerPlayer player = server.getPlayerList().getPlayer(e.getKey());
			ServerLevel here = server.getLevel(f.from().dimension());
			boolean gone = player == null || !player.isAlive() || here == null || player.level() != here
					|| player.position().distanceTo(f.start()) > ZOOM_LEAVE
					|| !(here.getBlockEntity(f.from().pos()) instanceof PortalGlobeBlockEntity end) || !f.link().equals(end.link());
			if (!gone && tickCount < f.due()) {
				continue;
			}
			flights.remove(e.getKey());
			ServerLevel there = server.getLevel(f.partner().dimension());
			Vec3 arrival = f.arrival();
			float yaw = f.yaw();
			boolean still;
			if (f.holder() != null) {
				// a carried partner: still in its carrier's hand, and the landing in front of them as they are now
				PortalFinder.Where w = gone ? null : PortalFinder.locate(server, f.link().partner());
				still = w != null && w.state() == PortalGlobeBlockEntity.HELD && w.holder() != null && w.holder().getUUID().equals(f.holder());
				if (still) {
					there = (ServerLevel) w.holder().level();
					arrival = inFront(there, w.holder());
					yaw = w.holder().getYRot() + 180;
					still = mayUse(player, there, BlockPos.containing(arrival));
				}
			} else {
				still = !gone && there != null && PortalData.get(server).end(f.link().partner()).filter(f.partner()::equals).isPresent()
						&& mayUse(player, there, f.partner().pos());
			}
			if (still && player != null && !Portals.mayAccess(server, f.link(), player)) {
				still = false;   // the rule changed during the flight
			}
			if (!still) {
				if (player != null) {
					callOff(player, f);
				}
				continue;
			}
			Rooms.teleport(player, new TeleportTransition(there, arrival, Vec3.ZERO, yaw, 0, TeleportTransition.DO_NOTHING));
		}
	}

	private static void callOff(ServerPlayer player, Flight f) {
		PocketGlobes.platform.send(player, new Payloads.Zoom(f.link().view(), f.from().pos(), 0, 0, 0, 0, 0, Optional.empty()));
	}

	/** Whether anyone is flying through the pair now. */
	public static boolean pairInUse(int pair) {
		return flights.values().stream().anyMatch(f -> f.link().pair() == pair);
	}

	/** Whether a player is flying into a portal globe now. */
	public static boolean flying(UUID player) {
		return flights.containsKey(player);
	}

	public static @Nullable Vec3 arrivalOf(UUID player) {
		Flight f = flights.get(player);
		return f == null ? null : f.arrival();
	}

	public static void serverStopped() {
		flights.clear();
		tickCount = 0;
		lastRefusal = "";
	}

	private PortalTravel() {
	}
}
