package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.holder.MiniatureFrame;
import com.goldskinmc.pocketglobes.common.holder.RoomHolder;
import com.goldskinmc.pocketglobes.common.holder.RoomHolderBlock;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.room.RoomShape;
import com.goldskinmc.pocketglobes.common.room.Transitions;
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
		/** Going in with no flight (transitions off): the player's own camera until the move, then a crossfade. */
		CUT_IN,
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

	/**
	 * How long the glide into the opening lasts, and how far short of the glass it stops: there the opening (1.05 blocks
	 * across its middle) is far past the screen's edges, and the camera is still in front of the near plane's reach.
	 */
	public static final long THROUGH_NANOS = 350_000_000L;
	/** This glide's length: {@link #THROUGH_NANOS} for full transitions, shorter for short ones. */
	private static long throughNanos = THROUGH_NANOS;
	/** When use was first pressed for the hold that began this leave (for the tests' timings), or 0. */
	private static long pressNanos;
	/** Whether this glide runs on real time (short transitions) rather than the flight's clock. */
	private static boolean glideRealTime;
	private static final double THROUGH_SHORT = 0.07;
	/** Longest wait for the move after the flight ends, for the player to be placed, and for the chunks. */
	private static final long HOLD_NANOS = 3_000_000_000L;
	private static final long ARRIVE_NANOS = 3_000_000_000L;
	private static final long COVER_NANOS = 3_000_000_000L;
	/** The camera shrinks from this to the room's scale while the miniature's sky fades out (log scale). */
	private static final double SKY_SOLID = 0.3, SKY_GONE = 0.08;

	private static @Nullable Phase phase;
	private static int room = -1;
	/**
	 * Flying into a portal globe (Dec 11): the partner's level and the corner of the cube its miniature shows, which stands
	 * where a room's corner would. Null for a room.
	 */
	private static Payloads.@Nullable Dest dest;
	/**
	 * Where a portal flight began: a partner carried by someone may have moved on while the camera flew, so the landing can be
	 * some way from {@link #arrivalEye}; a jump away from here (or into another level) says the move came.
	 */
	private static @Nullable Vec3 destFromEye;
	private static net.minecraft.resources.@Nullable ResourceKey<net.minecraft.world.level.Level> destFromLevel;

	private static void setDest(Payloads.Zoom z, LocalPlayer player) {
		dest = z.dest().orElse(null);
		destFromEye = player.getEyePosition();
		destFromLevel = player.level().dimension();
	}

	/**
	 * The quarter turn a portal globe's view is drawn at while its partner is carried (degrees about the vertical,
	 * {@code PortalGlobeRenderer}), 0 for anything else.
	 */
	private static float portalTurn(Minecraft mc, BlockPos globe) {
		return mc.level != null && mc.level.getBlockEntity(globe) instanceof com.goldskinmc.pocketglobes.common.portal.PortalGlobeBlockEntity end
				&& end.partner() == com.goldskinmc.pocketglobes.common.portal.PortalGlobeBlockEntity.HELD
				? net.minecraft.core.Direction.from2DDataValue(end.facing()).toYRot() - 180 : 0;
	}

	/** The lowest corner of the place flown into: a room's, or a portal's cube. */
	private static BlockPos placeOrigin() {
		Payloads.Dest d = dest;
		return d != null ? d.origin() : new BlockPos(RoomLayout.originX(room), RoomLayout.FLOOR_Y, RoomLayout.originZ(room));
	}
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
	private static long flyClockStart = -1;
	private static final long LONGEST_STEP = 50_000_000L;
	/** The shortest flight out of a globe, however late the move came. */
	private static final long MIN_OUT_NANOS = 250_000_000L;
	/**
	 * The flight's clock: moves once a frame, never more than {@link #LONGEST_STEP}, so a frame stalled while the new world
	 * loads (up to 0.3 s seen) slows the flight and its fades rather than skipping them (owner, Dec 8: the end of the flight
	 * out jumped).
	 */
	private static long clock, clockFrame = -1, clockLastNanos;
	/** Through: where the glide's clock started. */
	private static long throughClock;

	private static long lastFrameNanos;

	/** After every frame: the gap since the last one, measured for tests while a flight is on. */
	/** Frames a loading screen was shown with no flight to hide it (for tests and the log). */
	public static int loadingShown;
	private static boolean loadingLogged;

	static void afterFrame() {
		long now = System.nanoTime();
		long gap = now - lastFrameNanos;
		lastFrameNanos = now;
		Phase p = phase;
		if (p == null && Minecraft.getInstance().gui.screen() instanceof net.minecraft.client.gui.screens.LevelLoadingScreen) {
			loadingShown++;
			if (!loadingLogged) {
				loadingLogged = true;
				com.goldskinmc.pocketglobes.common.PocketGlobes.LOG.info("a loading screen shown with no flight on; last flight:{}", lastFlight);
			}
		} else if (p != null) {
			loadingLogged = false;
		}
		if (p != null && flightNanos != 0 && now - flightNanos > gap) {
			longestGapMillis = Math.max(longestGapMillis, gap / 1_000_000);
			if (gap > 60_000_000L && longFrames.size() < 64) {
				longFrames.add(p.name().toLowerCase(java.util.Locale.ROOT) + ":" + System.currentTimeMillis() + ":" + gap / 1_000_000);
			}
		}
	}

	private static long clock() {
		long f = ScreenFade.frame();
		if (f != clockFrame) {
			long now = System.nanoTime();
			if (clockFrame >= 0) {
				long gap = now - clockLastNanos;
				clock += Math.min(gap, LONGEST_STEP);

			}
			clockFrame = f;
			clockLastNanos = now;
		}
		return clock;
	}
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
	/** The look the glide turns to: straight out through the opening. */
	private static float throughEndYaw;
	private static float throughEndPitch;
	/** Out after a glide: the camera held where the glide ended until the move comes. */
	private static @Nullable Pose heldOut;
	/** Through: the move was announced ({@link #onZoomOut}); once it comes the rest of the glide is flown in the miniature. */
	private static boolean outPending;
	/** Through: whether the leave was asked (as the glide ends), and what asks it. */
	private static boolean throughAsked;
	private static @Nullable Runnable throughDone;
	/** Going in: the HUD goes once the flight's first frame is kept, so it fades out ({@link ScreenFade}). */
	private static boolean hideHudNext;
	/** For tests: whether the HUD was shown while the camera glided. */
	public static volatile boolean hudInGlide;
	/** For tests: the phases this flight went through, and how long the stand-in was drawn. */
	public static volatile String lastFlight = "";
	public static volatile long coverMillis;
	/** For tests: frames drawn in flight, and the furthest along one got (0..1). */
	public static volatile int flyFrames;
	public static volatile double flyFurthest;
	/** For tests: the longest wait between two frames of the flight, in milliseconds. */
	public static volatile long longestGapMillis;
	/** For tests: frames of a flight over 60 ms, as "phase:end in wall-clock ms:length in ms". */
	public static final java.util.List<String> longFrames = new java.util.concurrent.CopyOnWriteArrayList<>();

	/** Whether the arrival's fade waits ({@link #holdsFade}), and for how many more client ticks once the flight is over. */
	private static boolean arrivalHold;
	private static int holdTicks;

	/** Whether the fade over an arrival in a room with its own sky waits, its frame fully up: until the room is set up. */
	public static boolean holdsFade() {
		return arrivalHold;
	}

	/** The level a flight in began in: frames the game draws in the next level before the flight lands are not kept to fade from. */
	private static @Nullable Object flightLevel;

	/**
	 * Whether this frame may be kept to fade from ({@link ScreenFade}): not while a flight in is still on after the game moved
	 * to the room's level. Those frames come before the room is set up round the camera (owner, Dec 21: the arrival faded
	 * from a frame of the room in the daylight of the place left).
	 */
	public static boolean keepsFrame() {
		return phase != Phase.FLY || Minecraft.getInstance().level == flightLevel;
	}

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
		if (ClientOptions.transitions() == Transitions.NONE) {
			// no flight: the player's own view until the move, crossfaded into the room, its blocks covered till built
			begin(Phase.CUT_IN, z.room(), z.globe(), f, m, 0);
			setDest(z, player);
			BlockPos o = placeOrigin();
			arrivalEye = new Vec3(o.getX() + z.ax(), o.getY() + z.ay() + player.getEyeHeight(), o.getZ() + z.az());
			lastFlight = "cut";
			flightNanos = System.nanoTime();
			return;
		}
		double eye = player.getEyeHeight();
		Camera camera = mc.gameRenderer.mainCamera();
		begin(Phase.FLY, z.room(), z.globe(), f, m, z.ticks());
		flightLevel = mc.level;
		arrivalHold = false;
		setDest(z, player);
		// a carried partner's view is drawn turned: the point flown to turns with it (about the cube's middle), as does the look
		float turn = portalTurn(mc, z.globe());
		double lx = z.ax(), lz = z.az(), half = snapshot.size() / 2.0;
		if (turn != 0) {
			double t = Math.toRadians(turn), dx = lx - half, dz = lz - half;
			lx = half + dx * Math.cos(t) + dz * Math.sin(t);
			lz = half - dx * Math.sin(t) + dz * Math.cos(t);
		}
		smallEye = miniature(new Vec3(lx, z.ay() + eye, lz));
		BlockPos o = placeOrigin();
		arrivalEye = new Vec3(o.getX() + z.ax(), o.getY() + z.ay() + eye, o.getZ() + z.az());
		bigEye = camera.position();
		startYaw = camera.yRot();
		startPitch = camera.xRot();
		endYaw = z.yaw() - turn;
		lastFlight = "fly";
		flightNanos = System.nanoTime();
	}

	/**
	 * Leaving by the glass: the camera glides from the eyes into the opening the hold made, along the look, until it is just
	 * short of the glass and the opening fills the screen (owner, Dec 7: the glide was not seen, the ring stayed a quarter
	 * of the screen). The opening and the HUD stay while it glides. {@code done} (the leave asked of the server) runs as the
	 * glide ends; the flight out of the miniature then starts from that same place, the HUD hidden, and when the opening
	 * showed the outside's light, that light fades off the world as it flies ({@link ScreenFade}).
	 */
	public static void flyThrough(LeaveHold.Aim aim, Vec3 eye, Vec3 glass, float yaw, float pitch, Runnable done) {
		Minecraft mc = Minecraft.getInstance();
		if (phase != null) {
			stop();
		}
		phase = Phase.THROUGH;
		room = aim.room();
		dest = null;
		throughAim = aim;
		throughFrom = eye;
		Vec3 along = glass.subtract(eye);
		throughTo = along.length() <= THROUGH_SHORT ? eye : glass.subtract(along.normalize().scale(THROUGH_SHORT));
		throughYaw = yaw;
		throughPitch = pitch;
		throughEndYaw = yaw;
		throughEndPitch = pitch;
		// into the opening's middle, turning to look straight out through it: at a slant the near plane cut the glass on one
		// side and the room's night showed in a wedge, and a steep look never filled the screen
		var env = ClientRoomEnvs.get(aim.room());
		Vec3 centre = env == null ? null : RoomGlass.openingCentre(aim, env.size);
		if (centre != null) {
			Vec3 out = RoomGlass.outward(aim.side());
			Vec3 at = centre.add(RoomLayout.originX(aim.room()) + 16 * RoomShape.x(aim.section()), RoomLayout.FLOOR_Y + 16 * RoomShape.y(aim.section()),
					RoomLayout.originZ(aim.room()) + 16 * RoomShape.z(aim.section()));
			throughTo = at.subtract(out.scale(THROUGH_SHORT));
			throughEndYaw = yaw + Mth.wrapDegrees((float) (Mth.atan2(-out.x, out.z) * Mth.RAD_TO_DEG) - yaw);
			throughEndPitch = (float) (-Math.asin(out.y) * Mth.RAD_TO_DEG);
		}
		heldOut = null;
		outPending = false;
		throughAsked = false;
		throughDone = done;
		Transitions t = ClientOptions.transitions();
		throughNanos = Math.max(1, t.glideNanos);
		glideRealTime = t.askAtHold;
		pressNanos = LeaveHold.pressedNanos;
		startNanos = phaseNanos = System.nanoTime();
		throughClock = clock();
		hidGui = mc.gui.hud.isHidden();   // the HUD stays until the flight out (owner, Dec 7)
		hudInGlide = !hidGui;
		lastFlight = "through";
		flightNanos = System.nanoTime();
		if (t.askAtHold) {
			// short: the leave is asked as the hold ends, and the move comes while the camera glides (owner, Dec 9)
			throughAsked = true;
			done.run();
			lastFlight += " asked@" + (System.nanoTime() - flightNanos) / 1_000_000;
		}
	}

	/**
	 * The flight out begins after a glide: the HUD goes, and the glide's last frame (the HUD, the room's dark corners round the
	 * opening, the outside's light in it) fades off the flight from now, so nothing changes in one frame (owner, Dec 8).
	 */
	private static void outAfterGlide() {
		Minecraft mc = Minecraft.getInstance();
		if (!hidGui && !mc.gui.hud.isHidden()) {
			mc.gui.hud.toggle();
		}
		ScreenFade.begin();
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
			flyClockStart = -1;
			readyNanos = 0;
			coverMillis = 0;
			flyFrames = 0;
			flyFurthest = 0;
			longestGapMillis = 0;
			startYaw = throughEndYaw;
			startPitch = throughEndPitch;
			smallEye = miniature(inRoom(throughTo));
			bigEye = z.to().add(0, eye, 0);
			worldDrawn = globeBack = false;
			settledCount = -1;
			outPending = true;
			lastFlight += " told@" + (System.nanoTime() - flightNanos) / 1_000_000;
			return;
		}
		begin(Phase.OUT_WAIT, z.room(), z.globe(), f, m, z.ticks());
		Camera camera = mc.gameRenderer.mainCamera();
		startYaw = camera.yRot();   // the turn they had in the room, eased into the one they have outside
		startPitch = camera.xRot();
		smallEye = miniature(z.from().add(0, eye, 0));
		bigEye = z.to().add(0, eye, 0);
		worldDrawn = globeBack = false;
		settledCount = -1;
		lastFlight = "out-wait";
		flightNanos = System.nanoTime();
		if (System.nanoTime() - LeaveHold.pressedNanos < 2_000_000_000L) {
			pressNanos = LeaveHold.pressedNanos;   // a hold with no glide (transitions off) asked for it
		}
	}

	private static void begin(Phase p, int r, BlockPos g, MiniatureFrame f, float m, int ticks) {
		Minecraft mc = Minecraft.getInstance();
		if (phase != null) {
			stop();
		}
		lingerRoom = -1;
		phase = p;
		room = r;
		dest = null;
		globe = g;
		frame = f;
		miniScale = m;
		startNanos = phaseNanos = System.nanoTime();
		flownNanos = 0;
		flyClockStart = -1;
		durationNanos = ticks * 50_000_000L;
		readyNanos = 0;
		hidGui = mc.gui.hud.isHidden();
		pressNanos = 0;
		hideHudNext = !hidGui && ticks > 0;   // no hand, crosshair or hotbar in the flight: gone once its first frame is kept, fading
		coverMillis = 0;
		flyFrames = 0;
		flyFurthest = 0;
		longestGapMillis = 0;
	}

	/** A point in the pocket level as the room's own (its blocks from its corner). */
	private static Vec3 inRoom(Vec3 pocket) {
		return pocket.subtract(RoomLayout.originX(room), RoomLayout.FLOOR_Y, RoomLayout.originZ(room));
	}

	/** Whether the glide through the glass goes on in the globe's level, the player already out. */
	private static boolean glidingOut() {
		Minecraft mc = Minecraft.getInstance();
		return phase == Phase.THROUGH && outPending && mc.level != null && !inRoom(mc);
	}

	/**
	 * Whether the player stands in the room flown into or out of. Not just whether they are in the rooms' dimension: going
	 * between a room and a room whose globe stands in it never leaves that dimension, and the flight in ended at once while
	 * the flight out never saw the move (owner, Dec 10).
	 */
	private static boolean inRoom(Minecraft mc) {
		LocalPlayer player = mc.player;
		Payloads.Dest d = dest;
		if (d != null) {
			// through a portal: set down beside its partner, which may be in this very level, even near
			if (mc.level == null || player == null || mc.level.dimension() != d.dimension()) {
				return false;
			}
			Vec3 eye = player.getEyePosition();
			return eye.distanceTo(arrivalEye) < 1.5 || destFromLevel != d.dimension() || destFromEye != null && eye.distanceTo(destFromEye) > 2.5;
		}
		return mc.level != null && mc.level.dimension() == PocketGlobes.POCKET && player != null
				&& RoomLayout.roomAt(player.getBlockX(), player.getBlockZ()) == room;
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
		if (room() != r || MiniatureSky.ownSkyNow(r)) {
			// a sky of its own stays all the way in: faded, the flight showed the outside's day and then the room's night
			// (owner, Dec 21: the end of the flight in was not smooth)
			return 1;
		}
		float s = scale();
		return (float) Mth.clamp(Math.log(s / SKY_GONE) / Math.log(SKY_SOLID / SKY_GONE), 0, 1);
	}

	/**
	 * The move came {@code late} after the glide ended (real ground: the new level takes a while): a short leave's flight out
	 * gives back what that took, down to {@link #MIN_OUT_NANOS}, so a leave keeps to its time (owner, Dec 10: 1.2 s from the
	 * press, on the demo world).
	 */
	private static void shortenOut(long late) {
		if (glideRealTime && late > 0) {
			long cut = Math.min(late, Math.max(0, durationNanos - MIN_OUT_NANOS));
			durationNanos -= cut;
			lastFlight += " shortened " + cut / 1_000_000;
		}
	}

	/** Whether the player is held still: while the camera flies or glides, never while the arrival is covered. */
	public static boolean holdsMovement() {
		Phase p = phase;
		return p == Phase.FLY || p == Phase.ARRIVE || p == Phase.THROUGH || p == Phase.OUT_WAIT || p == Phase.OUT;
	}

	/** Whether a flight has landed where the player's own chunk is loaded: the game's level counts as ready then. */
	public static boolean landed() {
		Phase p = phase;
		if (p != Phase.COVER && p != Phase.OUT_COVER) {
			return false;
		}
		Minecraft mc = Minecraft.getInstance();
		return mc.level != null && mc.player != null && mc.level.hasChunkAt(mc.player.blockPosition());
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
		boolean inRoom = inRoom(mc);
		long now = System.nanoTime();
		if (hideHudNext && ScreenFade.held()) {
			hideHudNext = false;
			if (!mc.gui.hud.isHidden()) {
				mc.gui.hud.toggle();
				ScreenFade.begin();
			}
		}
		if (p == Phase.CUT_IN) {
			if (inRoom) {
				ScreenFade.begin();   // the last frame outside fades off the room
				next(Phase.COVER);
			} else if (now - startNanos > HOLD_NANOS) {
				lastFlight += " no move";
				stop();
			}
			return null;
		}
		if (p == Phase.FLY && (inRoom || mc.level != flightLevel)) {
			if (room > 0 && MiniatureSky.ownSkyNow(room) && !arrivalHold) {
				// a room with a sky of its own (owner, Dec 21: the end of the flight in was not smooth): the flight's last frame,
				// the room at full size under its own sky, stays up while the game sets the room's level up (its first frames
				// come with the sky and light of the place left, and an empty world before its chunks), then fades off it
				ScreenFade.begin();
				arrivalHold = true;
			}
			if (inRoom) {
				next(Phase.ARRIVE);
				p = Phase.ARRIVE;
			}
		}
		if (p == Phase.THROUGH) {
			// short transitions: the glide goes by real time, so a frame frozen by the move (it happens during the glide) is
			// taken out of the glide instead of added on (up to 0.4 s seen); full ones keep the clock that slows for it
			long glided = glideRealTime ? now - startNanos : clock() - throughClock;
			double t = Math.min(1, glided / (double) throughNanos);
			if (t >= 1 && !throughAsked) {
				throughAsked = true;
				if (throughDone != null) {
					throughDone.run();   // the opening fills the screen: now the leave is asked of the server
				}
			}
			if (t >= 1 && outPending) {
				// the glide is over: fly out of the miniature from where it ended, or wait there for the move
				if (inRoom) {
					next(Phase.OUT_WAIT);
					heldOut = new Pose(throughTo, throughEndYaw, throughEndPitch, 1, false);
					return heldOut;
				}
				shortenOut(now - (startNanos + throughNanos));   // the move came during a frame that stalled past the glide's end
				next(Phase.OUT);
				outAfterGlide();
				startNanos = now;
				flownNanos = 0;
				flyClockStart = -1;
				p = Phase.OUT;
			} else {
				if (!inRoom && !outPending || now - startNanos > throughNanos + HOLD_NANOS) {
					lastFlight += inRoom ? " no move" : " moved without a flight";
					stop();
					return null;
				}
				double e = t * t * (3 - 2 * t);
				Vec3 at = throughFrom.add(throughTo.subtract(throughFrom).scale(e));
				float yaw = Mth.lerp((float) e, throughYaw, throughEndYaw), pitch = Mth.lerp((float) e, throughPitch, throughEndPitch);
				if (!inRoom) {
					flyFrames++;
					return new Pose(miniature(inRoom(at)), yaw, pitch, miniScale, false);   // out: the same glide, in the miniature
				}
				return new Pose(at, yaw, pitch, 1, false);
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
			if (durationNanos <= 0) {
				// no flight out (transitions off): the last frame in the room fades off the world, covered till it is built
				ScreenFade.begin();
				next(Phase.OUT_COVER);
				return null;
			}
			long waited = now - (startNanos + throughNanos);   // since the glide ended (startNanos is still the glide's start)
			next(Phase.OUT);
			if (heldOut != null) {
				outAfterGlide();
				shortenOut(waited);
			}
			startNanos = now;
			flownNanos = 0;
			flyClockStart = -1;
			p = Phase.OUT;
		}
		if (p == Phase.FLY || p == Phase.OUT) {
			long c = clock();
			if (flyClockStart < 0) {
				flyClockStart = c;
			}
			// short leaves fly out by real time, as they glide: a long frame as the new level comes is taken out, not added on
			flownNanos = p == Phase.OUT && glideRealTime ? now - startNanos : c - flyClockStart;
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
			if (!placed && dest != null && player != null && inRoom(mc)) {
				arrivalEye = player.getEyePosition();   // set down beside a carrier who moved on while the camera flew
				placed = true;
			}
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

	/**
	 * A room whose cover timed out before its chunk was drawn (a busy machine: 3 of 5 filmed entries, Dec 11): its stand-in
	 * stays, with no cover, until the room's own section has faded in fully. Without it the room faded in over the giant
	 * world outside, seen through it as stripes and see-through squares for a second (owner, Dec 11). -1 when none.
	 */
	private static int lingerRoom = -1;
	private static @Nullable BlockPos lingerOrigin;
	private static long lingerStart, lingerReady;
	/** The longest a stand-in lingers, whatever happens. */
	private static final long LINGER_NANOS = 20_000_000_000L;

	/** For tests: how the last lingering stand-in ended ("none" if none came). */
	public static String lastLinger = "none";

	private static void tickLinger(Minecraft mc, long now, long fade) {
		BlockPos o = lingerOrigin;
		var cam = mc.gameRenderer.mainCamera().position();
		boolean here = mc.level != null && o != null && mc.level.dimension() == PocketGlobes.POCKET
				&& RoomLayout.roomAt(Mth.floor(cam.x), Mth.floor(cam.z)) == lingerRoom;
		if (!here || now - lingerStart > LINGER_NANOS) {
			lastLinger = (here ? "timed out@" : "left@") + (now - lingerStart) / 1_000_000;
			lingerRoom = -1;
			return;
		}
		RoomSnapshot snapshot = ClientRooms.snapshot(lingerRoom);
		if (lingerReady == 0 && drawn(o, snapshot == null ? RoomLayout.SIZE : snapshot.size(), fade)) {
			lingerReady = now;
		}
		if (lingerReady != 0 && now - lingerReady > fade * 1_000_000L + 100_000_000L) {
			lastLinger = "drawn@" + Math.max(0, (lingerReady - lingerStart) / 1_000_000) + " gone@" + (now - lingerStart) / 1_000_000;
			lingerRoom = -1;
		}
	}

	/** Ends the covers once the chunks are drawn (and faded in), or after a while. */
	public static void tick() {
		Minecraft mc = Minecraft.getInstance();
		Phase p = phase;
		if (p == null && arrivalHold && --holdTicks <= 0) {
			arrivalHold = false;
		}
		if (p == null) {
			if (lingerRoom >= 0) {
				tickLinger(mc, System.nanoTime(), (long) (mc.options.chunkSectionFadeInTime().get() * 1000));
			}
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
			int size = snapshot == null ? RoomLayout.SIZE : snapshot.size();
			BlockPos o = placeOrigin();
			if (!chunkSeen && mc.level.getChunkSource().hasChunk(o.getX() >> 4, o.getZ() >> 4)) {
				chunkSeen = true;
				lastFlight += " chunk@" + (now - flightNanos) / 1_000_000;
			}
			if (readyNanos == 0 && drawn(o, size, fade)) {
				readyNanos = now;
				lastFlight += " built@" + (now - flightNanos) / 1_000_000;
			}
		} else if (p == Phase.OUT || p == Phase.OUT_COVER) {
			// block entities are drawn with their chunk section: the globe is back once that is shown
			globeBack = globeBack || mc.level.getBlockEntity(globe) instanceof RoomHolder && mc.levelRenderer.isSectionCompiledAndVisible(globe, fade);
			if (!worldDrawn) {
				Payloads.Outside around = OutsideView.drawnFor(room);
				worldDrawn = around == null || settled(around.min(), around.area().size(), fade, now);
			}
			if (readyNanos == 0 && worldDrawn && globeBack) {
				readyNanos = now;
				lastFlight += " built@" + (now - flightNanos) / 1_000_000;
			}
		}
		if (p == Phase.COVER || p == Phase.OUT_COVER) {
			if (readyNanos != 0 && now - readyNanos > fade * 1_000_000L + 100_000_000L || now - phaseNanos > COVER_NANOS) {
				coverMillis = (now - phaseNanos) / 1_000_000;
				lastFlight += (readyNanos == 0 ? " cover timed out@" : " covered@") + (now - flightNanos) / 1_000_000
						+ (readyNanos == 0 && p == Phase.OUT_COVER ? "(world " + worldDrawn + " globe " + globeBack + ")" : "");
				// timed out before the room had faded in fully (not built yet, or built only just: the same tick, Dec 11)
				boolean faded = readyNanos != 0 && now - readyNanos > fade * 1_000_000L + 100_000_000L;
				boolean linger = p == Phase.COVER && !faded && room > 0;
				int r = room;
				long ready = readyNanos;
				BlockPos o = linger ? placeOrigin() : null;
				stop();
				if (linger) {
					lingerRoom = r;
					lingerOrigin = o;
					lingerStart = now;
					lingerReady = ready;
					lastLinger = "lingering";
				}
			}
		}
	}

	/** Whether every chunk section of a box of blocks is compiled and shown. */
	/** For {@link #settled}: how many sections were drawn last frame, and when that last grew. */
	private static int settledCount = -1;
	private static long settledSince;
	/** How long the drawn sections must stay as many before the rest count as never to be drawn. */
	private static final long SETTLE_NANOS = 250_000_000L;

	/**
	 * Whether the area round the globe is drawn, as far as it will be: every section drawn, or no more drawn for
	 * {@link #SETTLE_NANOS}. The game builds only the sections it can see, so on real ground those under the hill or behind
	 * the camera never come, and every leave waited its full cover time (owner's world, Dec 10).
	 */
	private static boolean settled(BlockPos min, int size, long fadeMillis, long now) {
		Minecraft mc = Minecraft.getInstance();
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		int total = 0, count = 0;
		for (int x = min.getX(); x < min.getX() + size; x = (x & ~15) + 16) {
			for (int y = min.getY(); y < min.getY() + size; y = (y & ~15) + 16) {
				for (int z = min.getZ(); z < min.getZ() + size; z = (z & ~15) + 16) {
					if (!mc.level.isOutsideBuildHeight(y)) {
						total++;
						if (mc.levelRenderer.isSectionCompiledAndVisible(p.set(x, y, z), fadeMillis)) {
							count++;
						}
					}
				}
			}
		}
		if (count == total) {
			return true;
		}
		if (count != settledCount) {
			settledCount = count;
			settledSince = now;
			return false;
		}
		return count > 0 && now - settledSince > SETTLE_NANOS;
	}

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
		chunkSeen = false;
		lastFlight += " " + p.name().toLowerCase(java.util.Locale.ROOT).replace('_', '-') + "@" + (phaseNanos - flightNanos) / 1_000_000;
		if (p == Phase.OUT_COVER && pressNanos != 0) {
			lastFlight += " from-press@" + (phaseNanos - pressNanos) / 1_000_000;
		}
		if (p == Phase.COVER || p == Phase.OUT_COVER) {
			// arrived: the HUD and hand come back now, while the stand-ins cover what is still being built (owner, Dec 9: the
			// hotbar came back only once the new chunks were built and faded in, 1-1.2 s after arriving)
			showHud();
		}
	}

	/** Whether the cover has seen the new place's first chunk arrive (logged in {@link #lastFlight}). */
	private static boolean chunkSeen;

	/** The HUD back, fading in, if the flight hid it. */
	private static void showHud() {
		Minecraft mc = Minecraft.getInstance();
		hideHudNext = false;
		if (!hidGui && mc.gui.hud.isHidden()) {
			mc.gui.hud.toggle();
			ScreenFade.begin();
		}
	}

	/** When the flight began (its first phase), for the phases' times in {@link #lastFlight}. */
	private static long flightNanos;

	private static void stop() {
		if (arrivalHold) {
			holdTicks = 3;   // the game's own ticks bring the room's sky and light: a few of them, then the fade
		}
		if (phase != null) {
			showHud();   // the HUD fades back in, if the cover did not bring it already
		}
		phase = null;
		room = -1;
		dest = null;
		throughAim = null;
		heldOut = null;
		outPending = false;
		throughDone = null;
	}

	/**
	 * The stand-ins. In the room's level while arriving or covered: its miniature's blocks at full size where the room is.
	 * In the globe's level while flying out: the world round the globe as the room's outside last showed it, at full size,
	 * until its chunks are drawn, and the miniature until the globe's own block entity is back.
	 */
	/** For tests: the stand-ins left undrawn. */
	public static boolean standInsOff;

	public static void submit(PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
		Phase p = phase;
		Minecraft mc = Minecraft.getInstance();
		if (p == null && lingerRoom >= 0 && mc.level != null && !standInsOff && lingerOrigin != null) {
			RoomMesh mesh = ClientRooms.mesh(lingerRoom);
			if (mesh != null && mc.level.dimension() == PocketGlobes.POCKET) {
				Vec3 c = camera.pos;
				try {
					at(pose, lingerOrigin.getX() + mesh.boxX - c.x, lingerOrigin.getY() + mesh.boxY - c.y, lingerOrigin.getZ() + mesh.boxZ - c.z);
					MiniatureRenderer.submitBlocks(mesh, pose, collector, true);
					pose.popPose();
				} catch (Throwable e) {
					PocketGlobes.LOG.error("drawing the lingering stand-in of room {} failed; dropped", lingerRoom, e);
					lingerRoom = -1;
				}
			}
			return;
		}
		if (p == null || mc.level == null || standInsOff) {
			return;
		}
		boolean inRoom = inRoom(mc);
		Vec3 cam = camera.pos;
		try {
			if ((p == Phase.ARRIVE || p == Phase.COVER) && inRoom) {
				RoomMesh mesh = ClientRooms.mesh(room);
				if (mesh != null) {
					BlockPos o = placeOrigin();
					at(pose, o.getX() + mesh.boxX - cam.x, o.getY() + mesh.boxY - cam.y, o.getZ() + mesh.boxZ - cam.z);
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
				RoomMesh globeAlone = OutsideView.globeMeshFor(room);
				if (!globeBack && around != null && globeAlone != null) {
					// the outside leaves the globe's own block out (see OutsideView); its frame and glass until its chunk is drawn
					at(pose, around.min().getX() - cam.x, around.min().getY() - cam.y, around.min().getZ() - cam.z);
					MiniatureRenderer.submitBlocks(globeAlone, pose, collector, true);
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

	/**
	 * How much farther from the camera the stand-ins are drawn: a hair, so where the real chunk is already drawn (fading in
	 * while the cover lasts) its faces win the depth test instead of fighting the stand-in's on the very same planes (owner,
	 * Dec 11: hatched stripes along the room's floor for a second after entering).
	 */
	private static final float PUSH = Float.parseFloat(System.getProperty("pocketglobes.standInPush", "1.002"));

	/** Places a stand-in: the pose's origin is the camera, so scaling there moves everything straight away from it. */
	private static void at(PoseStack pose, double x, double y, double z) {
		pose.pushPose();
		pose.scale(PUSH, PUSH, PUSH);
		pose.translate(x, y, z);
	}

	private GlobeZoom() {
	}
}
