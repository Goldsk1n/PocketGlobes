package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.mixin.client.ParticleAccessor;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Flames, smoke and the like in the giant outside view (owner, Dec 16: a torch by the globe burned without a flame). Each
 * tick a few of the view's blocks run their own animation, as the game does for blocks near the player; the particles they
 * make and the sounds they play are moved into the giant view and made as large as it is (a torch's flame two blocks
 * across). Particles there do not collide (the blocks they would meet are only drawn).
 */
public final class OutsideParticles {
	/** Blocks tried a tick for each cell of the area: about the rate the game animates the blocks round a player. */
	private static final double RATE = 0.025;
	/** No particles further than this from the camera. */
	private static final double MAX_DISTANCE = 128;

	/** The giant view's placing, kept from its last drawing: area cell to pocket place. */
	record Placing(int room, BlockPos min, double baseX, double baseY, double baseZ, double offX, double offY, double offZ, float k, float turn) {
		Vec3 place(double x, double y, double z) {
			double lx = x - min.getX() - offX, ly = y - min.getY() - offY, lz = z - min.getZ() - offZ;
			if (turn != 0) {
				double c = Math.cos(Math.toRadians(-turn)), s = Math.sin(Math.toRadians(-turn));
				double rx = lx * c - lz * s, rz = lx * s + lz * c;
				lx = rx;
				lz = rz;
			}
			return new Vec3(baseX + k * lx, baseY + k * ly, baseZ + k * lz);
		}

		/** The world place matching a pocket place (undoing {@link #place}; only for an unturned view). */
		Vec3 back(double x, double y, double z) {
			return new Vec3(min.getX() + offX + (x - baseX) / k, min.getY() + offY + (y - baseY) / k, min.getZ() + offZ + (z - baseZ) / k);
		}

		Vec3 turnMotion(double x, double y, double z) {
			if (turn == 0) {
				return new Vec3(x * k, y * k, z * k);
			}
			double c = Math.cos(Math.toRadians(-turn)), s = Math.sin(Math.toRadians(-turn));
			return new Vec3((x * c - z * s) * k, y * k, (x * s + z * c) * k);
		}
	}

	static volatile @Nullable Placing placing;
	/** Set while a block of the view animates: its particles and sounds go into the giant view. */
	private static @Nullable Placing redirect;
	private static final RandomSource RANDOM = RandomSource.create();
	/** The view's lit campfires (their smoke comes from their block entity, not their block's animation), found once a view. */
	private static @Nullable Object campfiresFor;
	private static final java.util.List<BlockPos> CAMPFIRES = new java.util.ArrayList<>();
	/** At most this many campfires smoke in the view. */
	private static final int MAX_CAMPFIRES = 32;

	private OutsideParticles() {
	}

	/** For tests: particles made in the giant view, by type, since asked last. */
	private static final java.util.Map<String, Integer> MADE = new java.util.TreeMap<>();

	public static String takeMade() {
		String s = MADE.toString() + " campfires " + CAMPFIRES.size();
		MADE.clear();
		return s;
	}

	/** Whether a particle or sound being made now belongs to the giant view. */
	public static boolean redirecting() {
		return redirect != null;
	}

	/** Each client tick of the pocket level: animate some of the giant view's blocks. */
	public static void tick(ClientLevel level) {
		Placing p = placing;
		Minecraft mc = Minecraft.getInstance();
		if (p == null || mc.player == null || mc.isPaused() || level.dimension() != PocketGlobes.POCKET
				|| RoomLayout.roomAt(mc.player.getBlockX(), mc.player.getBlockZ()) != p.room()) {
			return;
		}
		Payloads.Outside v = OutsideView.drawnFor(p.room());
		if (v == null || !v.min().equals(p.min())) {
			return;
		}
		var area = v.area();
		int n = area.size();
		int tries = Math.max(1, (int) Math.round(n * n * n * RATE));
		BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
		if (campfiresFor != area) {   // a new view, or the world round the globe changed (each change sends a new area)
			campfiresFor = area;
			CAMPFIRES.clear();
			for (int x = 0; x < n && CAMPFIRES.size() < MAX_CAMPFIRES; x++) {
				for (int y = 0; y < n && CAMPFIRES.size() < MAX_CAMPFIRES; y++) {
					for (int z = 0; z < n && CAMPFIRES.size() < MAX_CAMPFIRES; z++) {
						if (CampfireBlock.isLitCampfire(area.state(x, y, z))) {
							CAMPFIRES.add(p.min().offset(x, y, z));
						}
					}
				}
			}
		}
		redirect = p;
		try {
			// a lit campfire's smoke, as its block entity makes it each tick
			for (BlockPos c : CAMPFIRES) {
				BlockState state = area.state(c.getX() - p.min().getX(), c.getY() - p.min().getY(), c.getZ() - p.min().getZ());
				if (CampfireBlock.isLitCampfire(state) && RANDOM.nextFloat() < 0.11F) {
					for (int i = 0; i < RANDOM.nextInt(2) + 2; i++) {
						CampfireBlock.makeParticles(level, c, state.getValue(CampfireBlock.SIGNAL_FIRE), false);
					}
				}
			}
			for (int i = 0; i < tries; i++) {
				int x = RANDOM.nextInt(n), y = RANDOM.nextInt(n), z = RANDOM.nextInt(n);
				BlockState state = area.state(x, y, z);
				if (state.isAir()) {
					continue;
				}
				at.set(p.min().getX() + x, p.min().getY() + y, p.min().getZ() + z);
				try {
					state.getBlock().animateTick(state, level, at.immutable(), RANDOM);
				} catch (RuntimeException e) {
					// a block whose animation needs its real world round it makes nothing here
				}
			}
		} finally {
			redirect = null;
		}
	}

	/** A particle a block of the view made, at its place in the world: made in the giant view, as large as it is. */
	public static void particle(ParticleOptions options, boolean alwaysShow, double x, double y, double z, double xd, double yd, double zd) {
		Placing p = redirect;
		Minecraft mc = Minecraft.getInstance();
		if (p == null) {
			return;
		}
		ParticleStatus status = mc.options.particles().get();
		if (status == ParticleStatus.MINIMAL && !(alwaysShow && RANDOM.nextInt(10) == 0) || status == ParticleStatus.DECREASED && RANDOM.nextInt(3) == 0) {
			return;
		}
		Vec3 g = p.place(x, y, z);
		if (mc.gameRenderer.mainCamera().position().distanceToSqr(g) > MAX_DISTANCE * MAX_DISTANCE) {
			return;
		}
		Particle particle = mc.particleEngine.createParticle(options, g.x, g.y, g.z, xd, yd, zd);
		if (particle == null) {
			return;
		}
		MADE.merge(String.valueOf(net.minecraft.core.registries.BuiltInRegistries.PARTICLE_TYPE.getKey(options.getType())), 1, Integer::sum);
		ParticleAccessor a = (ParticleAccessor) particle;
		Vec3 m = p.turnMotion(a.pocketglobes$xd(), a.pocketglobes$yd(), a.pocketglobes$zd());
		a.pocketglobes$setXd(m.x);
		a.pocketglobes$setYd(m.y);
		a.pocketglobes$setZd(m.z);
		a.pocketglobes$setGravity(a.pocketglobes$gravity() * p.k());
		a.pocketglobes$setHasPhysics(false);
		particle.scale(p.k());
	}

	/** A sound a block of the view played, at its place in the world: played at its place in the giant view. */
	public static void sound(ClientLevel level, double x, double y, double z, SoundEvent sound, SoundSource source, float volume, float pitch, boolean delay) {
		Placing p = redirect;
		if (p == null) {
			return;
		}
		Vec3 g = p.place(x, y, z);
		redirect = null;
		try {
			level.playLocalSound(g.x, g.y, g.z, sound, source, volume, pitch, delay);
		} finally {
			redirect = p;
		}
	}
}
