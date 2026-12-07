package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.holder.MiniatureFrame;
import com.goldskinmc.pocketglobes.common.holder.RoomHolder;
import com.goldskinmc.pocketglobes.common.holder.RoomHolderBlock;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
import com.goldskinmc.pocketglobes.common.sync.RoomSnapshot;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Going into a globe and out of it without a cut. In: the camera flies into the globe's miniature, shrinking as it goes
 * (the near plane and the fog shrink with it, and the room's miniature sky fades, so the world round the globe looks from
 * inside the glass as the room's outside will), until the miniature room fills the view at the size the real one will
 * have; then the server moves the player in. Out: the server moves the player out first, and the camera starts in the
 * miniature where they stood in the room and grows back out to their eyes. The change of dimension is covered both ways:
 * the frame the game forces with its loading screen is skipped and the screen draws nothing, so the last frame stays up;
 * then what the client already holds stands in until the new level's chunks are drawn (going in, the room's miniature
 * blocks at full size; going out, the world round the globe as the room's outside last showed it, and the miniature).
 * Render and client threads only.
 */
public final class GlobeZoom {
	/** The camera's pose this frame while it is ours, how small it is (1 = life size), and whether it turns as the player does. */
	public record Pose(Vec3 eye, float yaw, float pitch, float scale, boolean ownTurn) {
	}

	private enum Phase {
		/** Leaving by the glass: the camera glides out through the opening ({@link LeaveHold}), then waits there for the move. */
		THROUGH,
		/** Flying in (or holding the end) in the globe's level. */
		FLY,
		/** In the room's level, until the player stands where they should; the camera is held at their arrival. */
		ARRIVE,
		/** The player is in: the room's blocks are drawn at full size until its chunks are. */
		COVER,
		/** Leaving: told, still in the room until the move comes. */
		OUT_WAIT,
		/** Flying out of the miniature in the globe's level. */
		OUT,
		/** Flown out: the stand-ins stay until the chunks round the globe are drawn. */
		OUT_COVER
	}

	/** How long the glide through the opening lasts, and how far past the glass it ends. */
	public static final long THROUGH_NANOS = 350_000_000L;
	private static final double THROUGH_PAST = 0.45;
	/** Longest wait for the move after the flight ends, for the player to be placed, and for the chunks. */
	private static final long HOLD_NANOS = 3_000_000_000L;
	private static final long ARRIVE_NANOS = 3_000_000_000L;
	private static final long COVER_NANOS = 3_000_000_000L;
	/** The camera shrinks from this to the room's scale while the miniature's sky fades out (log scale). */
	private static final double SKY_SOLID = 0.3, SKY_GONE = 0.08;

	private static @Nullable Phase phase;
	private static int room = -1;
	private static BlockPos globe = BlockPos.ZERO;
	private static @Nullable MiniatureFrame frame;
	/** In: where the flight starts (the player's eyes) and ends (in the miniature). Out: the other way round. */
	private static Vec3 bigEye = Vec3.ZERO;
	private static Vec3 smallEye = Vec3.ZERO;
	/** In: the player's eyes once in the room, in the pocket level. */
	private static Vec3 arrivalEye = Vec3.ZERO;
	private static float startYaw;
	private static float startPitch;
	private static float endYaw;
	private static float miniScale = 1;
	private static long startNanos;
	/** The flight's own clock: real time between its frames, a stall counting as one frame (so it never skips ahead). */
	private static long flownNanos;
	private static long lastFrameNanos;
	private static final long LONGEST_STEP = 50_000_000L;
	private static long durationNanos;
	private static long phaseNanos;
	private static long readyNanos;
	/** Out: whether the chunks round the globe are drawn, and the globe itself is back (each ends its stand-in). */
	private static boolean worldDrawn;
	private static boolean globeBack;
	private static boolean hidGui;
	/** Through: the opening left by, where the glide starts and ends (in the room's level), and its look. */
	private static LeaveHold.@Nullable Aim throughAim;
	private static Vec3 throughFrom = Vec3.ZERO;
	private static Vec3 throughTo = Vec3.ZERO;
	private static float throughYaw;
	private static float throughPitch;
	/** Out after a glide: the camera held where the glide ended until the move comes. */
	private static @Nullable Pose heldOut;
	/** Through: the move was announced ({@link #onZoomOut}); once it comes the rest of the glide is flown in the miniature. */
	private static boolean outPending;
	/** For tests: the phases this flight went through, and how long the stand-in was drawn. */
	public static volatile String lastFlight = "";
	public static volatile long coverMillis;
	/** For tests: frames drawn in flight, and the furthest along one got (0..1). */
	public static volatile int flyFrames;
	public static volatile double flyFurthest;

	public static void onZoom(Payloads.Zoom z) {
		Minecraft mc = Minecraft.getInstance();
		if (z.ticks() <= 0) {
			if (phase == Phase.FLY && room == z.room()) {
				lastFlight += " called off";
				stop();
			}
			return;
		}
		LocalPlayer player = mc.player;
		RoomSnapshot snapshot = ClientRooms.snapshot(z.room());
		MiniatureFrame f = mc.level == null ? null : RoomHolderBlock.frameOf(mc.level.getBlockState(z.globe()));
		if (player == null || snapshot == null || f == null) {
			return;   // nothing to fly into: the move comes as a plain cut
		}
		float m = f.roomWidth() / snapshot.size();
		double eye = player.getEyeHeight();
		Camera camera = mc.gameRenderer.mainCamera();
		begin(Phase.FLY, z.room(), z.globe(), f, m, z.ticks());
		smallEye = miniature(new Vec3(z.ax(), z.ay() + eye, z.az()));
		arrivalEye = new Vec3(RoomLayout.originX(z.room()) + z.ax(), RoomLayout.FLOOR_Y + z.ay() + eye, RoomLayout.originZ(z.room()) + z.az());
		bigEye = camera.position();
		startYaw = camera.yRot();
		startPitch = camera.xRot();
		endYaw = z.yaw();
		lastFlight = "fly";
	}

	/**
	 * Leaving by the glass: the camera glides from the eyes out through the opening the hold made, along the look, and stops
	 * a little past the glass; {@code done} (the leave asked of the server) runs as it sets off, so the move comes while it
	 * glides. Once the player is out the rest of the glide is flown in the globe's miniature, at the room's scale, and the
	 * flight out of the miniature starts where it ends: the view runs on without a cut or a wait.
	 */
	public static void flyThrough(LeaveHold.Aim aim, Vec3 eye, Vec3 glass, float yaw, float pitch, Runnable done) {
		Minecraft mc = Minecraft.getInstance();
		if (phase != null) {
			stop();
		}
		phase = Phase.THROUGH;
		room = aim.room();
		throughAim = aim;
		throughFrom = eye;
		Vec3 along = glass.subtract(eye);
		throughTo = glass.add(along.lengthSqr() < 1e-6 ? Vec3.ZERO : along.normalize().scale(THROUGH_PAST));
		throughYaw = yaw;
		throughPitch = pitch;
		heldOut = null;
		outPending = false;
		startNanos = phaseNanos = System.nanoTime();
		hidGui = mc.gui.hud.isHidden();
		if (!hidGui) {
			mc.gui.hud.toggle();
		}
		lastFlight = "through";
		done.run();   // the leave asked of the server now: the round trip and the new level overlap the glide
	}

	/** The opening being left by while the camera glides through it and waits for the move, or null. */
	public static LeaveHold.@Nullable Aim leavingBy() {
		Phase p = phase;
		return p == Phase.THROUGH || p == Phase.OUT_WAIT && heldOut != null ? throughAim : null;
	}

	public static void onZoomOut(Payloads.ZoomOut z) {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer player = mc.player;
		RoomSnapshot snapshot = ClientRooms.snapshot(z.room());
		MiniatureFrame f = RoomHolderBlock.frameOf(z.holder());
		if (player == null || snapshot == null || f == null) {
			return;   // nothing to fly out of: the move comes as a plain cut
		}
		float m = f.roomWidth() / snapshot.size();
		double eye = player.getEyeHeight();
		if (phase == Phase.THROUGH && room == z.room()) {
			// gliding through the glass: the glide goes on (in the miniature once the player is out), the flight from its end
			globe = z.globe();
			frame = f;
			miniScale = m;
			durationNanos = z.ticks() * 50_000_000L;
			flownNanos = 0;
			lastFrameNanos = 0;
			readyNanos = 0;
			coverMillis = 0;
			flyFrames = 0;
			flyFurthest = 0;
			startYaw = throughYaw;
			startPitch = throughPitch;
			smallEye = miniature(inRoom(throughTo));
			bigEye = z.to().add(0, eye, 0);
			worldDrawn = globeBack = false;
			outPending = true;
			lastFlight += " told";
			return;
		}
		begin(Phase.OUT_WAIT, z.room(), z.globe(), f, m, z.ticks());
		Camera camera = mc.gameRenderer.mainCamera();
		startYaw = camera.yRot();   // the turn they had in the room, eased into the one they have outside
		startPitch = camera.xRot();
		smallEye = miniature(z.from().add(0, eye, 0));
		bigEye = z.to().add(0, eye, 0);
		worldDrawn = globeBack = false;
		lastFlight = "out-wait";
	}

	private static void begin(Phase p, int r, BlockPos g, MiniatureFrame f, float m, int ticks) {
		Minecraft mc = Minecraft.getInstance();
		if (phase != null) {
			stop();
		}
		phase = p;
		room = r;
		globe = g;
		frame = f;
		miniScale = m;
		startNanos = phaseNanos = System.nanoTime();
		flownNanos = 0;
		lastFrameNanos = 0;
		durationNanos = ticks * 50_000_000L;
		readyNanos = 0;
		hidGui = mc.gui.hud.isHidden();
		if (!hidGui) {
			mc.gui.hud.toggle();   // no hand, crosshair or hotbar in the flight
		}
		coverMillis = 0;
		flyFrames = 0;
		flyFurthest = 0;
	}

	/** A point in the pocket level as the room's own (its blocks from its corner). */
	private static Vec3 inRoom(Vec3 pocket) {
		return pocket.subtract(RoomLayout.originX(room), RoomLayout.FLOOR_Y, RoomLayout.originZ(room));
	}

	/** Whether the glide through the glass goes on in the globe's level, the player already out. */
	private static boolean glidingOut() {
		Minecraft mc = Minecraft.getInstance();
		return phase == Phase.THROUGH && outPending && mc.level != null && mc.level.dimension() != PocketGlobes.POCKET;
	}

	/** A point in the room (its blocks from its corner) in the world, inside the globe's miniature. */
	private static Vec3 miniature(Vec3 local) {
		MiniatureFrame f = frame;
		return new Vec3(globe.getX() + f.roomX() + local.x * miniScale, globe.getY() + f.roomY() + local.y * miniScale,
				globe.getZ() + f.roomZ() + local.z * miniScale);
	}

	/** The room being flown into or out of (its miniature is drawn exactly, its sky fading), or -1. */
	public static int room() {
		Phase p = phase;
		return p == Phase.FLY || p == Phase.OUT || p == Phase.OUT_COVER || glidingOut() ? room : -1;
	}

	/** How solid a room's miniature sky is: fading out as the camera shrinks into it, back as it grows out of it. */
	public static float skyFade(int r) {
		if (room() != r) {
			return 1;
		}
		float s = scale();
		return (float) Mth.clamp(Math.log(s / SKY_GONE) / Math.log(SKY_SOLID / SKY_GONE), 0, 1);
	}

	/** Whether a flight is on: the loading screen is left out and its forced frame skipped. */
	public static boolean active() {
		return phase != null;
	}

	/** The camera's pose this frame, or null when it is the player's own. */
	public static @Nullable Pose pose() {
		Phase p = phase;
		if (p == null) {
			return null;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) {
			stop();
			return null;
		}
		boolean inRoom = mc.level.dimension() == PocketGlobes.POCKET;
		long now = System.nanoTime();
		if (p == Phase.FLY && inRoom) {
			next(Phase.ARRIVE);
			p = Phase.ARRIVE;
		}
		if (p == Phase.THROUGH) {
			double t = Math.min(1, (now - startNanos) / (double) THROUGH_NANOS);
			if (t >= 1 && outPending) {
				// the glide is over: fly out of the miniature from where it ended, or wait there for the move
				if (inRoom) {
					next(Phase.OUT_WAIT);
					heldOut = new Pose(throughTo, throughYaw, throughPitch, 1, false);
					return heldOut;
				}
				next(Phase.OUT);
				startNanos = now;
				flownNanos = 0;
				lastFrameNanos = 0;
				p = Phase.OUT;
			} else {
				if (!inRoom && !outPending || now - startNanos > THROUGH_NANOS + HOLD_NANOS) {
					lastFlight += inRoom ? " no move" : " moved without a flight";
					stop();
					return null;
				}
				double e = t * t * (3 - 2 * t);
				Vec3 at = throughFrom.add(throughTo.subtract(throughFrom).scale(e));
				if (!inRoom) {
					flyFrames++;
					return new Pose(miniature(inRoom(at)), throughYaw, throughPitch, miniScale, false);   // out: the same glide, in the miniature
				}
				return new Pose(at, throughYaw, throughPitch, 1, false);
			}
		}
		if (p == Phase.OUT_WAIT) {
			if (inRoom) {
				if (now - phaseNanos > HOLD_NANOS) {
					lastFlight += " no move";
					stop();
				}
				return heldOut;
			}
			next(Phase.OUT);
			startNanos = now;
			flownNanos = 0;
			lastFrameNanos = 0;
			p = Phase.OUT;
		}
		if (p == Phase.FLY || p == Phase.OUT) {
			if (lastFrameNanos != 0) {
				flownNanos += Math.min(now - lastFrameNanos, LONGEST_STEP);
			}
			lastFrameNanos = now;
			double t = Math.min(1, flownNanos / (double) durationNanos);
			if (p == Phase.FLY && t >= 1 && now - startNanos > durationNanos + HOLD_NANOS) {
				lastFlight += " no move";
				stop();
				return null;
			}
			if (p == Phase.OUT && t >= 1) {
				next(Phase.OUT_COVER);
				return null;
			}
			flyFurthest = Math.max(flyFurthest, t);
			double e = t * t * (3 - 2 * t);
			double in = p == Phase.FLY ? e : 1 - e;   // 0 life size, 1 the room's size
			// shrinking or growing at a steady rate (the scale goes as a power), the camera nearing its end as the scale does
			double s = Math.pow(miniScale, in);
			double f = (s - miniScale) / (1 - miniScale);
			Vec3 big = bigEye;
			if (p == Phase.OUT && mc.player != null && mc.player.getEyePosition().distanceTo(bigEye) < 3) {
				big = mc.player.getEyePosition(mc.getDeltaTracker().getGameTimeDeltaPartialTick(false));   // they may walk off as it flies
			}
			Vec3 eye = smallEye.add(big.subtract(smallEye).scale(f));
			if (p == Phase.OUT) {
				// from the turn they had in the room to theirs now (the server turns them away from the globe; they may look about)
				LocalPlayer player = mc.player;
				if (player == null) {
					return new Pose(eye, 0, 0, (float) s, true);
				}
				float partial = mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
				float yaw = startYaw + Mth.wrapDegrees(player.getViewYRot(partial) - startYaw) * (float) e;
				float pitch = Mth.lerp((float) e, startPitch, player.getViewXRot(partial));
				return new Pose(eye, yaw, pitch, (float) s, false);
			}
			float yaw = startYaw + Mth.wrapDegrees(endYaw - startYaw) * (float) e;
			float pitch = startPitch * (float) (1 - e);
			return new Pose(eye, yaw, pitch, (float) s, false);
		}
		if (p == Phase.ARRIVE) {
			LocalPlayer player = mc.player;
			boolean placed = player != null && player.getEyePosition().distanceTo(arrivalEye) < 0.75;
			if (placed || now - phaseNanos > ARRIVE_NANOS) {
				next(Phase.COVER);
				return null;
			}
			return new Pose(arrivalEye, endYaw, 0, 1, false);
		}
		return null;
	}

	/** How small the camera is this frame: the near plane and the fog are scaled by it. */
	public static float scale() {
		Pose p = phase == Phase.FLY || phase == Phase.OUT || glidingOut() ? pose() : null;
		return p == null ? 1 : p.scale();
	}

	/** Ends the covers once the chunks are drawn (and faded in), or after a while. */
	public static void tick() {
		Minecraft mc = Minecraft.getInstance();
		Phase p = phase;
		if (p == null) {
			return;
		}
		if (mc.level == null) {
			stop();
			return;
		}
		long now = System.nanoTime();
		long fade = (long) (mc.options.chunkSectionFadeInTime().get() * 1000);
		if (p == Phase.COVER) {
			RoomSnapshot snapshot = ClientRooms.snapshot(room);
			int size = snapshot == null ? 16 : snapshot.size();
			if (readyNanos == 0 && drawn(new BlockPos(RoomLayout.originX(room), RoomLayout.FLOOR_Y, RoomLayout.originZ(room)), size, fade)) {
				readyNanos = now;
			}
		} else if (p == Phase.OUT || p == Phase.OUT_COVER) {
			// block entities are drawn with their chunk section: the globe is back once that is shown
			globeBack = globeBack || mc.level.getBlockEntity(globe) instanceof RoomHolder && mc.levelRenderer.isSectionCompiledAndVisible(globe, fade);
			if (!worldDrawn) {
				Payloads.Outside around = OutsideView.drawnFor(room);
				worldDrawn = around == null || drawn(around.min(), around.area().size(), fade);
			}
			if (readyNanos == 0 && worldDrawn && globeBack) {
				readyNanos = now;
			}
		}
		if (p == Phase.COVER || p == Phase.OUT_COVER) {
			if (readyNanos != 0 && now - readyNanos > fade * 1_000_000L + 100_000_000L || now - phaseNanos > COVER_NANOS) {
				coverMillis = (now - phaseNanos) / 1_000_000;
				lastFlight += readyNanos == 0 ? " cover timed out" : " covered";
				stop();
			}
		}
	}

	/** Whether every chunk section of a box of blocks is compiled and shown. */
	private static boolean drawn(BlockPos min, int size, long fadeMillis) {
		Minecraft mc = Minecraft.getInstance();
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		for (int x = min.getX(); x < min.getX() + size; x = (x & ~15) + 16) {
			for (int y = min.getY(); y < min.getY() + size; y = (y & ~15) + 16) {
				for (int z = min.getZ(); z < min.getZ() + size; z = (z & ~15) + 16) {
					if (!mc.level.isOutsideBuildHeight(y) && !mc.levelRenderer.isSectionCompiledAndVisible(p.set(x, y, z), fadeMillis)) {
						return false;
					}
				}
			}
		}
		return true;
	}

	private static void next(Phase p) {
		phase = p;
		phaseNanos = System.nanoTime();
		readyNanos = 0;
		lastFlight += " " + p.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-');
	}

	private static void stop() {
		Minecraft mc = Minecraft.getInstance();
		if (phase != null && !hidGui && mc.gui.hud.isHidden()) {
			mc.gui.hud.toggle();
		}
		phase = null;
		room = -1;
		throughAim = null;
		heldOut = null;
		outPending = false;
	}

	/**
	 * The stand-ins. In the room's level while arriving or covered: its miniature's blocks at full size where the room is.
	 * In the globe's level while flying out: the world round the globe as the room's outside last showed it, at full size,
	 * until its chunks are drawn, and the miniature until the globe's own block entity is back.
	 */
	public static void submit(PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		Phase p = phase;
		Minecraft mc = Minecraft.getInstance();
		if (p == null || mc.level == null) {
			return;
		}
		boolean inRoom = mc.level.dimension() == PocketGlobes.POCKET;
		Vec3 cam = camera.pos;
		try {
			if ((p == Phase.ARRIVE || p == Phase.COVER) && inRoom) {
				RoomMesh mesh = ClientRooms.mesh(room);
				if (mesh != null) {
					at(pose, RoomLayout.originX(room) - cam.x, RoomLayout.FLOOR_Y - cam.y, RoomLayout.originZ(room) - cam.z);
					MiniatureRenderer.submitBlocks(mesh, pose, collector, true);
					pose.popPose();
				}
			} else if ((p == Phase.OUT || p == Phase.OUT_COVER || p == Phase.THROUGH && outPending) && !inRoom) {
				Payloads.Outside around = OutsideView.drawnFor(room);
				RoomMesh world = OutsideView.meshFor(room);
				if (!worldDrawn && around != null && world != null) {
					at(pose, around.min().getX() - cam.x, around.min().getY() - cam.y, around.min().getZ() - cam.z);
					MiniatureRenderer.submitBlocks(world, pose, collector, true);
					pose.popPose();
				}
				if (!globeBack && frame != null) {
					at(pose, globe.getX() - cam.x, globe.getY() - cam.y, globe.getZ() - cam.z);
					MiniatureRenderer.submit(room, frame, pose, collector, camera);
					pose.popPose();
				}
			}
		} catch (Throwable e) {
			PocketGlobes.LOG.error("drawing the stand-ins of room {} failed; dropped", room, e);
			stop();
		}
	}

	private static void at(PoseStack pose, double x, double y, double z) {
		pose.pushPose();
		pose.translate(x, y, z);
	}

	private GlobeZoom() {
	}
}
