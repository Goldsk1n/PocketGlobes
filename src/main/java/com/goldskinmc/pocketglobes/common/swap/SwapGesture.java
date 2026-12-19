package com.goldskinmc.pocketglobes.common.swap;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.globe.GlobeBlock;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.RoomShape;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Sneak + use a block with a globe in hand: the first time shows the box the swap would take (an outline of particles, only to
 * that player: blue when it can go ahead, red with the reason on the action bar), the second time on the same block within
 * {@link #CONFIRM_TICKS} does it. The outline stays up while the player waits.
 */
public final class SwapGesture {
	static final int CONFIRM_TICKS = 100;
	private static final int OUTLINE_EVERY = 10;
	private static final int OK = 0x4FA8FF, REFUSED = 0xFF4A3D;

	private record Pending(BlockPos clicked, Direction facing, int room, int size, RoomShape shape, boolean ok, long since) {
	}

	private static final Map<UUID, Pending> PENDING = new HashMap<>();

	/** The server's half of a sneak-use on a block with a globe. */
	public static void use(ServerPlayer player, InteractionHand hand, BlockPos clicked) {
		if (!Swap.ENABLED) {
			return;
		}
		ItemStack stack = player.getItemInHand(hand);
		int room = com.goldskinmc.pocketglobes.common.room.GlobeCopies.check(player.level().getServer(), stack);
		if (room < 0) {
			player.sendOverlayMessage(com.goldskinmc.pocketglobes.common.room.GlobeCopies.refusal(room));
			return;
		}
		int size = room > 0 ? RoomData.get(player.level().getServer()).room(room).map(RoomData.Room::size).orElse(0) : GlobeBlock.DEFAULT_SIZE;
		if (size == 0) {
			return;
		}
		RoomShape shape = room > 0 ? RoomData.get(player.level().getServer()).room(room).map(RoomData.Room::shape).orElse(RoomShape.SINGLE) : RoomShape.SINGLE;
		Direction facing = player.getDirection();
		long now = player.level().getGameTime();
		Pending pending = PENDING.get(player.getUUID());
		Swap.Plan plan = Swap.Plan.of(room, size, shape, player.level().dimension(), clicked, facing);
		Component refused = room > 0 ? Swap.check(player, plan) : checkFresh(player, plan);
		if (pending != null && pending.ok && refused == null && pending.clicked.equals(clicked) && pending.facing == facing
				&& pending.room == room && now - pending.since <= CONFIRM_TICKS) {
			PENDING.remove(player.getUUID());
			if (room <= 0) {
				room = Rooms.create(player.level().getServer(), size).id();
				stack.set(PocketGlobes.ROOM.get(), room);
				// the room takes the box it swaps in, and the biome that box stood in
				com.goldskinmc.pocketglobes.common.env.RoomEnvServer.biomeFrom(player.level().getServer(), room, player.level(), clicked.above());
				com.goldskinmc.pocketglobes.common.room.RoomData.get(player.level().getServer()).claim(room, player.getUUID());
				plan = Swap.Plan.of(room, size, player.level().dimension(), clicked, facing);
			}
			if (Swap.run(player.level().getServer(), plan, player)) {
				effect(player, plan);
				player.sendOverlayMessage(Component.translatable("pocketglobes.swap.done"));
			} else {
				player.sendOverlayMessage(Component.translatable("pocketglobes.swap.failed").withStyle(ChatFormatting.RED));
			}
			return;
		}
		PENDING.put(player.getUUID(), new Pending(clicked, facing, room, size, shape, refused == null, now));
		player.sendOverlayMessage(refused == null ? Component.translatable("pocketglobes.swap.confirm")
				: refused.copy().withStyle(ChatFormatting.RED));
		outline(player, plan, refused == null);
	}

	/** A globe with no room yet gets an empty one on the swap: only the world's side is checked. */
	private static @Nullable Component checkFresh(ServerPlayer player, Swap.Plan plan) {
		// Checked against a stand-in room of the same size: room 0 has none, so check everything but the room's own side
		return Swap.checkWorld(player, plan);
	}

	public static void tick(MinecraftServer server) {
		for (Iterator<Map.Entry<UUID, Pending>> it = PENDING.entrySet().iterator(); it.hasNext(); ) {
			Map.Entry<UUID, Pending> e = it.next();
			ServerPlayer player = server.getPlayerList().getPlayer(e.getKey());
			Pending p = e.getValue();
			long age = player == null ? Long.MAX_VALUE : player.level().getGameTime() - p.since;
			if (player == null || age > CONFIRM_TICKS) {
				it.remove();
			} else if (age % OUTLINE_EVERY == 0 && age > 0) {
				outline(player, Swap.Plan.of(p.room, p.size, p.shape, player.level().dimension(), p.clicked, p.facing), p.ok);
			}
		}
	}

	public static void serverStopped() {
		PENDING.clear();
	}

	/**
	 * The box's twelve edges in particles, seen only by the player; for a room with Globe Extensions one box a section, each
	 * reaching across the join to the next, so together they show the shape that moves.
	 */
	private static void outline(ServerPlayer player, Swap.Plan plan, boolean ok) {
		ServerLevel level = player.level();
		DustParticleOptions dust = new DustParticleOptions(ok ? OK : REFUSED, 1.2F);
		if (plan.shape().single()) {
			edges(level, player, dust, plan.min().getX(), plan.min().getY(), plan.min().getZ(), plan.size(), plan.size(), plan.size(), plan.size() > 16 ? 1.0 : 0.5);
			return;
		}
		RoomShape shape = plan.shape();
		BlockPos rm = plan.roomMin();
		int n = plan.size(), gap = RoomShape.SECTION - n;
		for (int packed : shape.sections()) {
			int sx = RoomShape.x(packed), sy = RoomShape.y(packed), sz = RoomShape.z(packed);
			// the section's interior, reaching to the middle of the shell towards each joined neighbour
			int[] lo = {RoomShape.SECTION * sx, RoomShape.SECTION * sy, RoomShape.SECTION * sz};
			int[] hi = {lo[0] + n, lo[1] + n, lo[2] + n};
			int[][] steps = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}};
			for (int a = 0; a < 3; a++) {
				int[] d = steps[a];
				if (shape.has(sx + d[0], sy + d[1], sz + d[2])) {
					hi[a] += gap / 2;
				}
				if (shape.has(sx - d[0], sy - d[1], sz - d[2])) {
					lo[a] -= gap / 2;
				}
			}
			// its corners in the world, through the plan's turn
			BlockPos a = plan.worldOf(new BlockPos(lo[0], lo[1], lo[2]).subtract(rm));
			BlockPos b = plan.worldOf(new BlockPos(hi[0] - 1, hi[1] - 1, hi[2] - 1).subtract(rm));
			int x0 = Math.min(a.getX(), b.getX()), y0 = Math.min(a.getY(), b.getY()), z0 = Math.min(a.getZ(), b.getZ());
			edges(level, player, dust, plan.min().getX() + x0, plan.min().getY() + y0, plan.min().getZ() + z0, Math.abs(a.getX() - b.getX()) + 1,
					Math.abs(a.getY() - b.getY()) + 1, Math.abs(a.getZ() - b.getZ()) + 1, 1.0);
		}
	}

	private static void edges(ServerLevel level, ServerPlayer player, DustParticleOptions dust, double x0, double y0, double z0, double sx, double sy,
			double sz, double step) {
		for (double t = 0; t <= sx; t += step) {
			for (double[] e : new double[][] {{t, 0, 0}, {t, sy, 0}, {t, 0, sz}, {t, sy, sz}}) {
				level.sendParticles(player, dust, true, false, x0 + e[0], y0 + e[1], z0 + e[2], 1, 0, 0, 0, 0);
			}
		}
		for (double t = 0; t <= sy; t += step) {
			for (double[] e : new double[][] {{0, t, 0}, {sx, t, 0}, {0, t, sz}, {sx, t, sz}}) {
				level.sendParticles(player, dust, true, false, x0 + e[0], y0 + e[1], z0 + e[2], 1, 0, 0, 0, 0);
			}
		}
		for (double t = 0; t <= sz; t += step) {
			for (double[] e : new double[][] {{0, 0, t}, {sx, 0, t}, {0, sy, t}, {sx, sy, t}}) {
				level.sendParticles(player, dust, true, false, x0 + e[0], y0 + e[1], z0 + e[2], 1, 0, 0, 0, 0);
			}
		}
	}

	/** The swap seen and heard: a burst through the box and a stream into the globe, a chime. */
	private static void effect(ServerPlayer player, Swap.Plan plan) {
		ServerLevel level = player.level();
		Vec3 centre = plan.box().getCenter();
		double half = Math.max(plan.worldSize().getX(), plan.worldSize().getZ()) / 2.0;
		level.sendParticles(ParticleTypes.REVERSE_PORTAL, centre.x, centre.y, centre.z, plan.size() * 12, half * 0.6, half * 0.6, half * 0.6, 0.05);
		level.sendParticles(ParticleTypes.END_ROD, centre.x, centre.y, centre.z, plan.size() * 3, half * 0.5, half * 0.5, half * 0.5, 0.02);
		level.playSound(null, centre.x, centre.y, centre.z, SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.BLOCKS, 2.0F, 0.8F);
		level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.PLAYER_TELEPORT, SoundSource.PLAYERS, 0.8F, 1.3F);
	}

	private SwapGesture() {
	}
}
