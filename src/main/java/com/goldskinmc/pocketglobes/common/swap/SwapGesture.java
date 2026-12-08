package com.goldskinmc.pocketglobes.common.swap;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.globe.GlobeBlock;
import com.goldskinmc.pocketglobes.common.room.RoomData;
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

	private record Pending(BlockPos clicked, Direction facing, int room, int size, boolean ok, long since) {
	}

	private static final Map<UUID, Pending> PENDING = new HashMap<>();

	/** The server's half of a sneak-use on a block with a globe. */
	public static void use(ServerPlayer player, InteractionHand hand, BlockPos clicked) {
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
		Direction facing = player.getDirection();
		long now = player.level().getGameTime();
		Pending pending = PENDING.get(player.getUUID());
		Swap.Plan plan = Swap.Plan.of(room, size, player.level().dimension(), clicked, facing);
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
		PENDING.put(player.getUUID(), new Pending(clicked, facing, room, size, refused == null, now));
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
				outline(player, Swap.Plan.of(p.room, p.size, player.level().dimension(), p.clicked, p.facing), p.ok);
			}
		}
	}

	public static void serverStopped() {
		PENDING.clear();
	}

	/** The box's twelve edges in particles, seen only by the player. */
	private static void outline(ServerPlayer player, Swap.Plan plan, boolean ok) {
		ServerLevel level = player.level();
		DustParticleOptions dust = new DustParticleOptions(ok ? OK : REFUSED, 1.2F);
		double x0 = plan.min().getX(), y0 = plan.min().getY(), z0 = plan.min().getZ();
		double s = plan.size();
		double step = plan.size() > 16 ? 1.0 : 0.5;
		for (double t = 0; t <= s; t += step) {
			for (double[] e : new double[][] {
					{t, 0, 0}, {t, s, 0}, {t, 0, s}, {t, s, s},
					{0, t, 0}, {s, t, 0}, {0, t, s}, {s, t, s},
					{0, 0, t}, {s, 0, t}, {0, s, t}, {s, s, t}}) {
				level.sendParticles(player, dust, true, false, x0 + e[0], y0 + e[1], z0 + e[2], 1, 0, 0, 0, 0);
			}
		}
	}

	/** The swap seen and heard: a burst through the box and a stream into the globe, a chime. */
	private static void effect(ServerPlayer player, Swap.Plan plan) {
		ServerLevel level = player.level();
		Vec3 centre = plan.box().getCenter();
		double half = plan.size() / 2.0;
		level.sendParticles(ParticleTypes.REVERSE_PORTAL, centre.x, centre.y, centre.z, plan.size() * 12, half * 0.6, half * 0.6, half * 0.6, 0.05);
		level.sendParticles(ParticleTypes.END_ROD, centre.x, centre.y, centre.z, plan.size() * 3, half * 0.5, half * 0.5, half * 0.5, 0.02);
		level.playSound(null, centre.x, centre.y, centre.z, SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.BLOCKS, 2.0F, 0.8F);
		level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.PLAYER_TELEPORT, SoundSource.PLAYERS, 0.8F, 1.3F);
	}

	private SwapGesture() {
	}
}
