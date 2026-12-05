package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.swap.Swap;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
import com.goldskinmc.pocketglobes.common.sync.RoomSnapshot;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;

/**
 * A swap seen ({@link Payloads.SwapEffect}): the box's old contents shrink onto their spot, spinning a quarter turn, and fly
 * into the globe in the swapping player's hand; the room's contents fly out of it and grow into the box, while the server keeps the
 * box empty until they are in place ({@link Swap#SETTLE_TICKS}). Both are drawn as miniatures are, from meshes baked from the
 * snapshots the server sent, under stand-in room ids of their own (lit by the world's light, as nothing is known of their
 * rooms' skies). The grown side stays drawn until the real blocks are there, so the box never stands empty for a frame.
 */
public final class SwapAnimations {
	/** Ticks the grown side waits at most for the server's blocks after it is in place. */
	private static final int HOLD_TICKS = 20;
	private static final int PROBES = 8;
	private static final int REMESH_TICKS = 3;
	/** A side's width in the hand, in blocks: a globe's at arm's length. */
	private static final float IN_HAND = 0.08F;
	private static int nextStandIn = -1_000_000;

	private static final class Anim {
		final int holder;
		final BlockPos min;
		final int size;
		final CompletableFuture<@Nullable RoomMesh> in, out;
		final BlockPos[] probes;
		int age;
		/** The tick the server's blocks were seen, or -1. */
		int arrivedAt = -1;

		Anim(Payloads.SwapEffect effect) {
			holder = effect.holder();
			min = effect.min();
			size = effect.in().size();
			in = bake(effect.in().withRoom(nextStandIn--));
			out = bake(effect.out().withRoom(nextStandIn--));
			probes = probes(effect.out(), min);
		}
	}

	private static final List<Anim> ACTIVE = new ArrayList<>();

	/** Swaps seen this session (for tests). */
	public static int received;

	public static void onEffect(Payloads.SwapEffect effect) {
		received++;
		ACTIVE.add(new Anim(effect));
	}

	private static CompletableFuture<@Nullable RoomMesh> bake(RoomSnapshot snapshot) {
		return CompletableFuture.supplyAsync(RoomMesh.prepare(snapshot, null), Util.backgroundExecutor()).exceptionally(e -> {
			PocketGlobes.LOG.error("baking a swap's side failed", e);
			return null;
		});
	}

	/** A few cells the room's side fills, to tell when the server's blocks have come: up to {@link #PROBES}, spread through it. */
	private static BlockPos[] probes(RoomSnapshot out, BlockPos min) {
		List<BlockPos> found = new ArrayList<>();
		int n = out.cells().length, s = out.size();
		for (int i = n - 1; i >= 0 && found.size() < 64; i--) {   // from the top: blocks there are what changes last, if anything
			if (!out.palette().get(out.cells()[i]).isAir()) {
				found.add(min.offset(i % s, i / (s * s), i / s % s));
			}
		}
		BlockPos[] pick = new BlockPos[Math.min(PROBES, found.size())];
		for (int k = 0; k < pick.length; k++) {
			pick[k] = found.get(k * found.size() / pick.length);
		}
		return pick;
	}

	/** Client tick. */
	public static void tick() {
		ClientLevel level = Minecraft.getInstance().level;
		for (Iterator<Anim> it = ACTIVE.iterator(); it.hasNext(); ) {
			Anim a = it.next();
			a.age++;
			if (a.age >= Swap.SETTLE_TICKS && a.arrivedAt < 0 && (level == null || arrived(level, a))) {
				a.arrivedAt = a.age;
			}
			// kept a few ticks past the blocks' arrival: the sections they are in are meshed again a frame or two later
			if (a.arrivedAt >= 0 && a.age > a.arrivedAt + REMESH_TICKS || a.age > Swap.SETTLE_TICKS + HOLD_TICKS) {
				it.remove();
			}
		}
	}

	private static boolean arrived(ClientLevel level, Anim a) {
		int there = 0;
		for (BlockPos p : a.probes) {
			if (!level.getBlockState(p).isAir()) {
				there++;
			}
		}
		return there * 2 >= a.probes.length;
	}

	public static void clear() {
		ACTIVE.clear();
	}

	/** Draws both sides where they are this frame. The pose stack is the world's (camera at the origin, unturned). */
	public static void submit(PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		if (ACTIVE.isEmpty()) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) {
			return;
		}
		float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
		Vec3 cam = camera.pos;
		for (Anim a : ACTIVE) {
			try {
				float t = a.age + partial;
				Vec3 ground = Vec3.atLowerCornerOf(a.min).add(a.size / 2.0, 0, a.size / 2.0);
				Vec3 hand = hand(mc, a.holder, partial, ground, a.size);
				// Going in: shrinks onto its spot on the ground, then flies to the hand. Flying straight at the eyes while
				// shrinking, it kept its size on screen and looked held still (sw6, first film).
				float p = t / Swap.SHRINK_TICKS;
				RoomMesh in = a.in.getNow(null);
				if (in != null && p < 1) {
					float shrink = ease(p / 0.6F);   // eased in size seen as a power, so each tick takes off a like share
					float fly = ease((p - 0.35F) / 0.65F);
					draw(in, a.size, along(ground, hand, fly, a.size), (float) Math.pow(IN_HAND / a.size, shrink), 90 * ease(p), pose, collector, cam);
				}
				// Coming out: flies from the hand to its spot, small, then grows into the box
				float q = Math.min(1, (t - Swap.GROW_START) / Swap.GROW_TICKS);
				RoomMesh out = a.out.getNow(null);
				if (out != null && q > 0) {
					float fly = ease(q / 0.6F);
					draw(out, a.size, along(hand, ground, fly, a.size), (float) Math.pow(IN_HAND / a.size, 1 - ease((q - 0.4F) / 0.6F)), -90 * (1 - ease(q)), pose, collector, cam);
				}
			} catch (Throwable e) {
				PocketGlobes.LOG.error("drawing a swap failed; dropped", e);
				a.age = Integer.MAX_VALUE / 2;
			}
		}
	}

	/** From {@code from} to {@code to}, over an arc rising a tenth of the box's size halfway. */
	private static Vec3 along(Vec3 from, Vec3 to, float e, int size) {
		return from.lerp(to, e).add(0, Mth.sin(e * Mth.PI) * size * 0.1, 0);
	}

	/** The mesh scaled and turned about the middle of its bottom face, which is put at {@code ground}. */
	private static void draw(RoomMesh mesh, int size, Vec3 ground, float scale, float spinDegrees, PoseStack pose, SubmitNodeCollector collector,
			Vec3 cam) {
		pose.pushPose();
		pose.translate(ground.x - cam.x, ground.y - cam.y, ground.z - cam.z);
		pose.mulPose(new Matrix4f().rotationY(spinDegrees * Mth.DEG_TO_RAD));
		pose.scale(scale, scale, scale);
		pose.translate(-size / 2.0F, 0, -size / 2.0F);
		MiniatureRenderer.submitBlocks(mesh, pose, collector);
		pose.popPose();
	}

	/** Slow at both ends. */
	private static float ease(float x) {
		x = Mth.clamp(x, 0, 1);
		return x < 0.5F ? 4 * x * x * x : 1 - (float) Math.pow(-2 * x + 2, 3) / 2;
	}

	/**
	 * Where the swapping player holds the globe: before and to the right of their eyes, a little low (as the item is drawn in
	 * first person); above the box when they are not here.
	 */
	private static Vec3 hand(Minecraft mc, int holder, float partial, Vec3 ground, int size) {
		Entity e = mc.level.getEntity(holder);
		if (e == null) {
			return ground.add(0, size + 1, 0);
		}
		Vec3 eye = e.getEyePosition(partial);
		Vec3 look = e.getViewVector(partial);
		Vec3 right = look.cross(new Vec3(0, 1, 0));
		right = right.lengthSqr() < 1.0E-4 ? Vec3.directionFromRotation(0, e.getViewYRot(partial) + 90) : right.normalize();
		Vec3 up = right.cross(look).normalize();
		boolean firstPerson = e == mc.getCameraEntity() && mc.options.getCameraType() == CameraType.FIRST_PERSON;
		return firstPerson ? eye.add(look.scale(0.7)).add(right.scale(0.35)).add(up.scale(-0.3))
				: eye.add(look.scale(0.4)).add(right.scale(0.35)).add(up.scale(-0.55));
	}

	private SwapAnimations() {
	}
}
