package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.env.RoomEnv;
import com.goldskinmc.pocketglobes.common.room.ParaboxRules;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * Leaving a room (owner, Dec 7): aim at its glass from close by and hold use about half a second, with an empty hand or an
 * item that has no use of its own. An opening grows in the glass from the crosshair, with a bright rim ({@link RoomGlass}),
 * and a rising chime; then the camera flies out of the globe on that side. The hold counts only when the press began on
 * the glass, so holding use to place blocks and sweeping onto the glass never leaves. An item with a use of its own (food,
 * shield, bow, potion, pearl, spyglass, armour and the like: {@link #hasOwnUse}) keeps it at the glass and never leaves.
 * Sneak + use with an empty hand on the glass opens the room's settings. A hint near the glass says how, and names the
 * leave key ({@link #KEY}, unbound by default), which leaves by the side looked at, from anywhere in the room.
 */
public final class LeaveHold {
	/** How far the glass may be from the eyes for the hold: close by, under the game's reach. */
	public static final double REACH = 3.0;
	/** How long the hold lasts before the player leaves, in ticks: half a second for full transitions, 0.3 s otherwise. */
	public static int holdTicks() {
		return ClientOptions.transitions().holdTicks;
	}

	/** When use was pressed for the hold under way or last finished (for the tests' timings). */
	public static volatile long pressedNanos;
	/** Ticks between the hint's repeats while the crosshair stays on the glass. */
	private static final int HINT_EVERY = 50;

	/** The leave key: unbound until a player binds it (a fallback, so it takes no one's key). */
	public static final KeyMapping KEY = new KeyMapping("key.pocketglobes.leave", com.mojang.blaze3d.platform.InputConstants.UNKNOWN.getValue(),
			KeyMapping.Category.MISC);

	/**
	 * Where the crosshair meets the glass: the side (a {@code Direction}'s 3D data value, 1 roof to 5 east), the point on it
	 * along the side's two axes in room coordinates as {@link RoomGlass}'s flashes take them, and how far it is.
	 */
	public record Aim(int room, int side, float a, float b, double distance) {
	}

	private static boolean wasDown;
	private static boolean holding;
	private static int held;
	private static @Nullable Aim aim;
	private static int hintTicks;
	/** Leaves asked for, settings asked for, and hints shown, for tests. */
	public static int sent, settingsAsked, hints;
	/** The last hint shown, for tests. */
	public static volatile String lastHint = "";

	/** The glass the crosshair is on from close by, or null. */
	public static @Nullable Aim aim() {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer player = mc.player;
		if (player == null || mc.level == null || mc.level.dimension() != PocketGlobes.POCKET || player.isSpectator()
				|| mc.getCameraEntity() != player || GlobeZoom.active()) {
			return null;
		}
		Vec3 eye = player.getEyePosition();
		int room = RoomLayout.roomAt(Mth.floor(eye.x), Mth.floor(eye.z));
		int s = size(room);
		if (s <= 0) {
			return null;
		}
		double x = eye.x - RoomLayout.originX(room), y = eye.y - RoomLayout.FLOOR_Y, z = eye.z - RoomLayout.originZ(room);
		if (x <= 0 || x >= s || z <= 0 || z >= s || y <= 0 || y >= s) {
			return null;
		}
		Vec3 d = player.getViewVector(1.0F);
		// the plane the look leaves the room's box by first: from inside a box that point is always on the box
		double best = Double.MAX_VALUE;
		int side = -1;
		if (d.y > 1e-6 && (s - y) / d.y < best) { best = (s - y) / d.y; side = 1; }
		if (d.y < -1e-6 && -y / d.y < best) { best = -y / d.y; side = 0; }
		if (d.z < -1e-6 && -z / d.z < best) { best = -z / d.z; side = 2; }
		if (d.z > 1e-6 && (s - z) / d.z < best) { best = (s - z) / d.z; side = 3; }
		if (d.x < -1e-6 && -x / d.x < best) { best = -x / d.x; side = 4; }
		if (d.x > 1e-6 && (s - x) / d.x < best) { best = (s - x) / d.x; side = 5; }
		if (side <= 0 || best > REACH) {
			return null;   // the floor is no way out; the glass too far
		}
		HitResult hit = mc.hitResult;
		if (hit != null && hit.getType() != HitResult.Type.MISS && hit.getLocation().distanceTo(eye) < best - 1e-3) {
			return null;   // a block or creature in the way
		}
		float hx = (float) (x + d.x * best), hy = (float) (y + d.y * best), hz = (float) (z + d.z * best);
		return switch (side) {
			case 1 -> new Aim(room, side, hx, hz, best);
			case 2, 3 -> new Aim(room, side, hx, hy, best);
			default -> new Aim(room, side, hz, hy, best);
		};
	}

	private static int size(int room) {
		if (room == ParaboxRules.INFINITY_ROOM) {
			return Rooms.INFINITY_SIZE;
		}
		RoomEnv env = room > 0 ? ClientRoomEnvs.get(room) : null;
		return env == null ? 0 : env.size;
	}

	/** Item classes that override {@code use} but do nothing used in the air (they act on water or blocks they are aimed at). */
	private static final java.util.Set<String> AIR_NO_USE = java.util.Set.of("BucketItem", "MobBucketItem", "SolidBucketItem", "BoatItem",
			"SpawnEggItem", "PlaceOnWaterBlockItem", "BottleItem", "FireworkRocketItem");
	private static final java.util.Map<Class<?>, Boolean> OVERRIDES_USE = new java.util.concurrent.ConcurrentHashMap<>();

	/**
	 * Whether an item does something of its own when used in the air: eaten or drunk, raised (shield), drawn (bow, crossbow,
	 * trident, spear), looked through, put on (armour), thrown (pearl, snowball, potion), cast, shaken (a globe), opened (a
	 * book). Such items keep their use at the glass (owner, Dec 7).
	 */
	public static boolean hasOwnUse(ItemStack stack) {
		if (stack.isEmpty()) {
			return false;
		}
		if (stack.getUseAnimation() != ItemUseAnimation.NONE || stack.has(net.minecraft.core.component.DataComponents.CONSUMABLE)
				|| stack.has(net.minecraft.core.component.DataComponents.BLOCKS_ATTACKS) || stack.has(net.minecraft.core.component.DataComponents.KINETIC_WEAPON)) {
			return true;
		}
		var equippable = stack.get(net.minecraft.core.component.DataComponents.EQUIPPABLE);
		if (equippable != null && equippable.swappable()) {
			return true;
		}
		return OVERRIDES_USE.computeIfAbsent(stack.getItem().getClass(), LeaveHold::overridesUse);
	}

	private static boolean overridesUse(Class<?> c) {
		for (Class<?> k = c; k != null && k != Item.class; k = k.getSuperclass()) {
			if (AIR_NO_USE.contains(k.getSimpleName())) {
				return false;
			}
		}
		try {
			return c.getMethod("use", Level.class, Player.class, InteractionHand.class).getDeclaringClass() != Item.class;
		} catch (NoSuchMethodException e) {
			return false;
		}
	}

	private static boolean handsFree(LocalPlayer player) {
		return !hasOwnUse(player.getMainHandItem()) && !hasOwnUse(player.getOffhandItem());
	}

	/**
	 * Whether the game should leave out the use it is about to make: the crosshair is on the glass close by and the hands
	 * hold nothing with a use of its own (the hold to leave), or the player sneaks with an empty hand (the settings).
	 */
	public static boolean blocksUse() {
		LocalPlayer player = Minecraft.getInstance().player;
		if (player == null || aim() == null) {
			return false;
		}
		return player.isSecondaryUseActive() ? player.getMainHandItem().isEmpty() : handsFree(player);
	}

	/** Each client tick, after the game read its keys. */
	public static void tick() {
		Minecraft mc = Minecraft.getInstance();
		while (KEY.consumeClick()) {
			leaveByLook(mc);
		}
		LocalPlayer player = mc.player;
		boolean down = player != null && mc.gui.screen() == null && mc.options.keyUse.isDown() && !GlobeZoom.active();
		Aim now = down ? aim() : null;
		boolean sneaking = player != null && player.isSecondaryUseActive();
		if (down && !wasDown) {
			if (now != null && sneaking && player.getMainHandItem().isEmpty()) {
				Payloads.toServer.accept(new Payloads.OpenSettings(now.room()));   // sneak + use, empty hand: the room's settings
				settingsAsked++;
				holding = false;
			} else {
				holding = now != null && !sneaking && handsFree(player) && !player.isUsingItem();   // only a press begun on the glass
				if (holding) {
					pressedNanos = System.nanoTime();
				}
			}
			held = 0;
			aim = now;
		} else if (holding && (now == null || sneaking || now.side() != aim.side())) {
			holding = false;   // looked away, sneaked or let go: a new press is needed
		}
		if (holding && now != null) {
			aim = now;
			if (held % 2 == 0) {
				chime(mc, now, held / 2);
			}
			if (++held >= holdTicks()) {
				// the opening is full: glide out through it, then ask to leave (GlobeZoom keeps it open until the move)
				Aim by = now;
				if (ClientOptions.transitions() == com.goldskinmc.pocketglobes.common.room.Transitions.NONE) {
					Payloads.toServer.accept(new Payloads.Leave(by.side()));   // no glide: out at once, a cut
					sent++;
					holding = false;
					wasDown = down;
					hint(mc, player);
					return;
				}
				GlobeZoom.flyThrough(by, player.getEyePosition(), worldPoint(by), player.getYRot(), player.getXRot(), () -> {
					Payloads.toServer.accept(new Payloads.Leave(by.side()));
					sent++;
				});
				holding = false;
			}
		} else {
			holding = false;
			held = 0;
		}
		wasDown = down;
		hint(mc, player);
	}

	/** The hold's rising sound: five chimes, each higher, from where the opening grows. */
	private static void chime(Minecraft mc, Aim at, int step) {
		Vec3 p = worldPoint(at);
		mc.level.playLocalSound(p.x, p.y, p.z, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.7F, 0.8F + step * 0.22F, false);
		if (step == (holdTicks() + 1) / 2 - 1) {
			mc.level.playLocalSound(p.x, p.y, p.z, SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 0.6F, 1.6F, false);
		}
	}

	/** Where on the glass a hold is, in the world. */
	private static Vec3 worldPoint(Aim at) {
		int s = size(at.room());
		double ox = RoomLayout.originX(at.room()), oy = RoomLayout.FLOOR_Y, oz = RoomLayout.originZ(at.room());
		return switch (at.side()) {
			case 1 -> new Vec3(ox + at.a(), oy + s, oz + at.b());
			case 2 -> new Vec3(ox + at.a(), oy + at.b(), oz);
			case 3 -> new Vec3(ox + at.a(), oy + at.b(), oz + s);
			case 4 -> new Vec3(ox, oy + at.b(), oz + at.a());
			default -> new Vec3(ox + s, oy + at.b(), oz + at.a());
		};
	}

	/**
	 * The hint near the glass: shown over the hotbar when the crosshair comes onto the glass, and again every few seconds
	 * while it stays there. It says how to leave and names the leave key, bound or not.
	 */
	private static void hint(Minecraft mc, @Nullable LocalPlayer player) {
		Aim on = player == null || holding ? null : aim();
		if (on == null) {
			hintTicks = 0;
			return;
		}
		if (hintTicks++ % HINT_EVERY != 0) {
			return;
		}
		Component use = mc.options.keyUse.getTranslatedKeyMessage();
		Component key = KEY.isUnbound() ? Component.translatable("pocketglobes.hint.key_unbound") : KEY.getTranslatedKeyMessage();
		Component how = handsFree(player) ? Component.translatable("pocketglobes.hint.hold", use) : Component.translatable("pocketglobes.hint.empty_hand", use);
		Component line = Component.translatable("pocketglobes.hint.line", how, Component.translatable(KEY.getName()), key);
		player.sendOverlayMessage(line);
		lastHint = line.getString();
		hints++;
	}

	/** The leave key: out by the side the player looks toward (the roof when looking well up). */
	private static void leaveByLook(Minecraft mc) {
		if (mc.player == null || mc.level == null || mc.level.dimension() != PocketGlobes.POCKET) {
			return;
		}
		Vec3 d = mc.player.getViewVector(1.0F);
		Direction side = d.y > 0.7 ? Direction.UP : Direction.getApproximateNearest(d.x, 0, d.z);
		Payloads.toServer.accept(new Payloads.Leave(side.get3DDataValue()));
		sent++;
	}

	/** The opening in the glass: the hold under way, or the opening the camera is gliding out through; null for none. */
	public static @Nullable Aim holdAim() {
		Aim shown = stillOpening;
		return holding ? aim : shown != null ? shown : GlobeZoom.leavingBy();
	}

	/** How far open the opening is, 0 to 1, eased by the frame: full while gliding out. */
	public static float progress(float partial) {
		return holding ? Math.min(1, (held + partial) / holdTicks()) : stillOpening != null || GlobeZoom.leavingBy() != null ? 1 : 0;
	}

	/** For stills of the opening: one held open at full size where set, never left by. */
	public static volatile @Nullable Aim stillOpening;

	private LeaveHold() {
	}
}
