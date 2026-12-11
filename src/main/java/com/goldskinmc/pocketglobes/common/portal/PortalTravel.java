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

	private record Flight(GlobalPos from, PortalLink link, GlobalPos partner, Vec3 arrival, float yaw, Vec3 start, int due) {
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
		Optional<GlobalPos> partner = PortalData.get(server).end(link.partner());
		ServerLevel there = partner.map(p -> server.getLevel(p.dimension())).orElse(null);
		if (partner.isEmpty() || there == null) {
			refuse(player, "pocketglobes.portal.no_partner");
			return;
		}
		BlockPos b = partner.get().pos();
		if (!mayUse(player, there, b)) {
			refuse(player, "pocketglobes.portal.protected");
			return;
		}
		there.getChunk(b);   // the partner's place loaded, to find where to stand
		Direction side = sideOf(player, end.getBlockPos());
		Vec3 arrival = landing(there, b, side);
		float yaw = Direction.getApproximateNearest(b.getX() + 0.5 - arrival.x, 0, b.getZ() + 0.5 - arrival.z).toYRot();
		BlockPos o = Portals.origin(b);
		int ticks = Transitions.of(player).inTicks;
		GlobalPos from = GlobalPos.of(player.level().dimension(), end.getBlockPos());
		flights.put(player.getUUID(), new Flight(from, link, partner.get(), arrival, yaw, player.position(), tickCount + ticks));
		PocketGlobes.platform.send(player, new Payloads.Zoom(link.view(), end.getBlockPos(), arrival.x - o.getX(), arrival.y - o.getY(),
				arrival.z - o.getZ(), yaw, ticks, Optional.of(new Payloads.Dest(partner.get().dimension(), o))));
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
			boolean still = !gone && there != null && PortalData.get(server).end(f.link().partner()).filter(f.partner()::equals).isPresent()
					&& mayUse(player, there, f.partner().pos());
			if (!still) {
				if (player != null) {
					callOff(player, f);
				}
				continue;
			}
			Rooms.teleport(player, new TeleportTransition(there, f.arrival(), Vec3.ZERO, f.yaw(), 0, TeleportTransition.DO_NOTHING));
		}
	}

	private static void callOff(ServerPlayer player, Flight f) {
		PocketGlobes.platform.send(player, new Payloads.Zoom(f.link().view(), f.from().pos(), 0, 0, 0, 0, 0, Optional.empty()));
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
