package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.sync.EntitySnap;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
import com.goldskinmc.pocketglobes.common.sync.RoomSnapshot;
import com.mojang.authlib.GameProfile;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import com.goldskinmc.pocketglobes.common.PocketGlobes;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntitySpawnRequest;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The rooms this client was sent: snapshots, their baked meshes (made on first draw after a change), and stand-in entities
 * for the ones inside. The stand-ins are client-only copies made in the player's own level but never added to it, moved to
 * each tick's sent pose and ticked so their walk and other animations play. Render and client threads only.
 */
public final class ClientRooms {
	private static final Map<Integer, RoomSnapshot> SNAPSHOTS = new HashMap<>();
	private static final Map<Integer, RoomMesh> MESHES = new java.util.concurrent.ConcurrentHashMap<>();
	private static final Map<Integer, Map<Integer, Stand>> ENTITIES = new HashMap<>();
	private static final Map<Integer, Pending> PENDING = new HashMap<>();
	private static final Map<Integer, CompletableFuture<RoomMesh>> BAKING = new HashMap<>();
	/** The last bake's time, for tests (G5: under 5 ms a change). */
	public static volatile long lastBakeNanos;
	public static volatile int bakes;
	/** Every bake's time and cubes baked again since last taken, for tests (render thread). */
	public static final List<long[]> BAKE_LOG = new java.util.ArrayList<>();

	/** The lists come in one client tick for a room, merged: later snaps over earlier ones, ids gone, whether whole. */
	private static final class Pending {
		final Map<Integer, EntitySnap> snaps = new java.util.LinkedHashMap<>();
		final Set<Integer> gone = new HashSet<>();
		boolean full;
		int tick;
	}

	private static final class Stand {
		final Entity entity;
		EntitySnap snap;
		boolean fresh = true;
		/** The server tick of the last move, and how many client ticks are left to glide to it (the game's 3 for a creature). */
		int movedAt;
		int glide;
		/** The id of the entity holding its lead, 0 for none. */
		int leash;
		/** Whether the creature's synced data has come (its pose then comes with it), and which values it set. */
		boolean hasData;
		Set<Integer> dataIds = Set.of();

		Stand(Entity entity, EntitySnap snap) {
			this.entity = entity;
			this.snap = snap;
		}
	}

	public static void onSnapshot(Payloads.Snapshot payload) {
		RoomSnapshot snapshot = payload.snapshot();
		SNAPSHOTS.put(snapshot.room(), snapshot);
	}

	public static void onEntities(Payloads.Entities payload) {
		Pending p = PENDING.get(payload.room());
		if (p == null || payload.full()) {
			// a whole list replaces whatever came before it this tick
			p = new Pending();
			p.full = payload.full();
			PENDING.put(payload.room(), p);
		}
		p.tick = payload.tick();
		for (int id : payload.gone()) {
			p.snaps.remove(id);
			p.gone.add(id);
		}
		for (EntitySnap snap : payload.entities()) {
			p.gone.remove(snap.id());
			EntitySnap old = p.snaps.get(snap.id());
			// two lists in one client tick: what the first brought (equipment, data, being whole) is kept under the second
			if (old != null) {
				if (snap.equipment() == null && old.equipment() != null) {
					snap = snap.withEquipment(old.equipment());
				}
				if (snap.data() == null && old.data() != null) {
					snap = snap.withData(old.data());
				}
				if (snap.leash() == EntitySnap.LEASH_KEPT && old.leash() != EntitySnap.LEASH_KEPT) {
					snap = snap.withLeash(old.leash());
				}
				if (old.has(EntitySnap.FULL) && !snap.has(EntitySnap.FULL)) {
					snap = snap.asFull(old.type(), old.player(), old.name());
				}
			}
			p.snaps.put(snap.id(), snap);
		}
	}

	public static @Nullable RoomSnapshot snapshot(int room) {
		return SNAPSHOTS.get(room);
	}

	/**
	 * The room's mesh. When its snapshot changed, a new one is baked on a worker thread (as vanilla compiles chunk sections)
	 * and the old one is drawn until it is done, so the render thread never waits: a 32³ room takes 5-11 ms to bake, and
	 * several changing in one frame stalled it for 27 ms (G5, day 2). Baked again after a resource reload too (new models
	 * and atlas). Render thread.
	 */
	/** The mesh installed now, without baking or installing anything: for chunk meshing threads (spike, Dec 14). */
	public static @Nullable RoomMesh meshNow(int room) {
		return MESHES.get(room);
	}

	/** How long a frame waits for a room's picture after its shape changed. */
	private static final long SHAPE_WAIT_MS = 25;

	public static @Nullable RoomMesh mesh(int room) {
		RoomSnapshot snapshot = SNAPSHOTS.get(room);
		if (snapshot == null) {
			return null;
		}
		CompletableFuture<RoomMesh> baking = BAKING.get(room);
		if (baking != null && baking.isDone()) {
			BAKING.remove(room);
			RoomMesh baked = baking.getNow(null);
			if (baked != null) {
				lastBakeNanos = baked.bakeNanos;
				bakes++;
				if (BAKE_LOG.size() < 10_000) {
					BAKE_LOG.add(new long[] {baked.bakeNanos, baked.sectionsBaked, baked.sections().length});
				}
				MESHES.put(room, baked);
			}
			baking = null;
		}
		RoomMesh mesh = MESHES.get(room);
		boolean stale = mesh == null || mesh.version != snapshot.version()
				|| mesh.models != Minecraft.getInstance().getModelManager().getBlockStateModelSet()   // resources reloaded
				|| !mesh.biomeKey.equals(RoomMesh.roomBiome(room));   // the room's biome changed: its colours
		if (stale && baking == null) {
			// only the cubes the change touches are baked again; the rest come from the mesh drawn now
			CompletableFuture<RoomMesh> bake = CompletableFuture.supplyAsync(RoomMesh.prepare(snapshot, mesh), Util.backgroundExecutor())
					.exceptionally(e -> {
						PocketGlobes.LOG.error("baking room {} failed", room, e);
						return null;
					});
			BAKING.put(room, bake);
			if (mesh != null && !java.util.Arrays.equals(mesh.snapshot.shape(), snapshot.shape())) {
				// the room's shape changed, an extension on or off: worth a short wait once, so its new picture comes with its
				// new blocks; one that takes longer (a big room) is drawn as MiniatureRenderer says until it is ready
				try {
					return bake.get(SHAPE_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS) == null ? mesh : mesh(room);
				} catch (java.util.concurrent.TimeoutException | java.util.concurrent.ExecutionException e) {
					return mesh;
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}
		}
		return mesh;
	}

	/** Applies the latest entity lists and ticks the stand-ins once. Client tick. */
	public static void tick() {
		SwapAnimations.tick();
		GlobeZoom.tick();
		RoomGlass.tick();
		LeaveHold.tick();
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null) {
			clear();
			return;
		}
		ClientOptions.tell();
		for (Map.Entry<Integer, Pending> e : PENDING.entrySet()) {
			Map<Integer, Stand> room = ENTITIES.computeIfAbsent(e.getKey(), r -> new HashMap<>());
			Pending p = e.getValue();
			if (p.full) {
				room.keySet().retainAll(p.snaps.keySet());
			}
			room.keySet().removeAll(p.gone);
			for (EntitySnap snap : p.snaps.values()) {
				Stand stand = room.get(snap.id());
				if (stand == null || snap.type() != null && stand.entity.getType() != snap.type()) {
					if (!snap.has(EntitySnap.FULL)) {
						continue;   // made from a whole snap only (one comes within ten seconds)
					}
					Entity entity = create(mc, snap);
					if (entity == null) {
						continue;
					}
					entity.setId(snap.id());
					entity.setSilent(true);
					entity.setNoGravity(true);
					room.put(snap.id(), stand = new Stand(entity, snap));
					stand.movedAt = p.tick;
				}
				if (!stand.fresh && moved(stand.snap, snap)) {
					// glide over the ticks since its last move, as the game spreads a creature's moves (at most 3)
					stand.glide = Mth.clamp(p.tick - stand.movedAt, 1, 3);
					stand.movedAt = p.tick;
				}
				stand.snap = snap;
				if (snap.equipment() != null && stand.entity instanceof LivingEntity living) {
					for (int i = 0; i < EntitySnap.SLOTS.length && i < snap.equipment().size(); i++) {
						living.setItemSlot(EntitySnap.SLOTS[i], snap.equipment().get(i));
					}
				}
				if (snap.data() != null) {
					applyData(mc, stand, snap);
				}
				if (snap.leash() != EntitySnap.LEASH_KEPT) {
					stand.leash = snap.leash();
				}
			}
			tieLeads(room);
		}
		PENDING.clear();
		for (Map<Integer, Stand> room : ENTITIES.values()) {
			for (Stand stand : room.values()) {
				step(stand);
			}
		}
	}

	/**
	 * Ties each stand-in to the stand-in holding its lead (a fence knot, a player, another creature), so the game's own
	 * renderer draws the rope (owner, Dec 11). A holder outside the view leaves it untied.
	 */
	private static void tieLeads(Map<Integer, Stand> room) {
		for (Stand stand : room.values()) {
			if (!(stand.entity instanceof net.minecraft.world.entity.Leashable leashable)) {
				continue;
			}
			Stand holder = stand.leash > 0 ? room.get(stand.leash) : null;
			Entity now = leashable.getLeashData() == null ? null : leashable.getLeashHolder();
			if (holder == null || holder == stand) {
				if (leashable.getLeashData() != null) {
					leashable.setLeashData(null);
				}
			} else if (now != holder.entity) {
				leashable.setLeashedTo(holder.entity, false);
			}
		}
	}

	private static @Nullable Entity create(Minecraft mc, EntitySnap snap) {
		if (snap.player() != null) {
			return new RemotePlayer(mc.level, new GameProfile(snap.player(), snap.name() == null ? "" : snap.name()));
		}
		return snap.type().create(mc.level, new EntitySpawnRequest(EntitySpawnReason.LOAD, true));
	}

	/** A fresh creature of each type, whose synced values are the defaults. */
	private static final Map<net.minecraft.world.entity.EntityType<?>, Entity> PRISTINE = new HashMap<>();
	private static boolean dataFailed;

	/**
	 * The creature's synced data on its stand-in, as the game's own data packet sets it on a client entity. Values sent before
	 * and not now went back to their defaults (a baby grown up): they are set from a fresh creature of the type.
	 */
	private static void applyData(Minecraft mc, Stand stand, EntitySnap snap) {
		try {
			Set<Integer> ids = new HashSet<>();
			for (var value : snap.data()) {
				ids.add(value.id());
			}
			List<net.minecraft.network.syncher.SynchedEntityData.DataValue<?>> all = new java.util.ArrayList<>();
			if (!stand.dataIds.isEmpty() && !ids.containsAll(stand.dataIds)) {
				// by the stand-in's own type: a snap of changes only carries none (it threw for a horse whose look changed)
				Entity pristine = PRISTINE.computeIfAbsent(stand.entity.getType(), t -> t.create(mc.level, new EntitySpawnRequest(EntitySpawnReason.LOAD, true)));
				if (pristine != null) {
					var items = ((com.goldskinmc.pocketglobes.common.mixin.SynchedEntityDataAccessor) pristine.getEntityData()).pocketglobes$items();
					for (int id : stand.dataIds) {
						if (!ids.contains(id) && id < items.length && items[id] != null) {
							all.add(items[id].value());
						}
					}
				}
			}
			all.addAll(snap.data());
			if (!all.isEmpty()) {
				stand.entity.getEntityData().assignValues(all);
			}
			stand.dataIds = ids;
			stand.hasData = true;
		} catch (RuntimeException e) {
			if (!dataFailed) {
				dataFailed = true;
				PocketGlobes.LOG.warn("a {} stand-in refused its synced data; drawn with its defaults", stand.entity.getType(), e);
			}
		}
	}

	/** For tests: what a stand-in's synced data made of it (a villager's biome and job, a sheep's colour, a baby). */
	public static String describe(Entity entity) {
		return describe(entity, true);
	}

	/** As {@link #describe(Entity)}; what it wears and holds only when {@code gear}. */
	public static String describe(Entity entity, boolean gear) {
		StringBuilder b = new StringBuilder(net.minecraft.world.entity.EntityType.getKey(entity.getType()).getPath());
		if (entity instanceof net.minecraft.world.entity.npc.villager.VillagerDataHolder villager) {
			b.append(" type=").append(villager.getVillagerData().type().unwrapKey().map(k -> k.identifier().getPath()).orElse("?"))
					.append(" job=").append(villager.getVillagerData().profession().unwrapKey().map(k -> k.identifier().getPath()).orElse("?"));
		}
		if (entity instanceof net.minecraft.world.entity.animal.sheep.Sheep sheep) {
			b.append(" colour=").append(sheep.getColor().getName());
		}
		if (entity instanceof net.minecraft.world.entity.AgeableMob mob && mob.isBaby()) {
			b.append(" baby");
		}
		if (entity instanceof net.minecraft.world.entity.player.Player player) {
			b.append(" name=").append(player.getGameProfile().name());
		}
		if (gear && entity instanceof LivingEntity living) {
			// what it holds and wears, by item path (main hand, off hand; feet to head)
			StringBuilder holds = new StringBuilder(), wears = new StringBuilder();
			for (net.minecraft.world.entity.EquipmentSlot slot : EntitySnap.SLOTS) {
				net.minecraft.world.item.ItemStack stack = living.getItemBySlot(slot);
				if (stack.isEmpty()) {
					continue;
				}
				StringBuilder to = slot.getType() == net.minecraft.world.entity.EquipmentSlot.Type.HAND ? holds : wears;
				to.append(to.isEmpty() ? "" : ",").append(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath());
			}
			if (!holds.isEmpty()) {
				b.append(" holds=").append(holds);
			}
			if (!wears.isEmpty()) {
				b.append(" wears=").append(wears);
			}
		}
		return b.toString();
	}

	private static boolean moved(EntitySnap a, EntitySnap b) {
		return a.x() != b.x() || a.y() != b.y() || a.z() != b.z() || a.yRot() != b.yRot() || a.xRot() != b.xRot() || a.headYaw() != b.headYaw()
				|| a.bodyYaw() != b.bodyYaw();
	}

	private static void step(Stand stand) {
		Entity entity = stand.entity;
		EntitySnap target = stand.snap;
		if (stand.fresh) {
			entity.setPos(target.x(), target.y(), target.z());
			stand.fresh = false;
			stand.glide = 0;
		}
		double ox = entity.getX(), oy = entity.getY(), oz = entity.getZ();
		float oYaw = entity.getYRot(), oPitch = entity.getXRot(), oHead = entity.getYHeadRot();
		float oBody = entity instanceof LivingEntity l ? l.yBodyRot : oYaw;
		entity.setOldPosAndRot();
		if (entity instanceof LivingEntity living) {
			living.yHeadRotO = living.yHeadRot;
			living.yBodyRotO = living.yBodyRot;
		}
		// this tick's share of the way to the latest pose (all of it when no glide is left)
		EntitySnap s = target;
		if (stand.glide > 1) {
			float t = 1.0F / stand.glide;
			s = target.at((float) Mth.lerp(t, ox, target.x()), (float) Mth.lerp(t, oy, target.y()), (float) Mth.lerp(t, oz, target.z()),
					Mth.rotLerp(t, oYaw, target.yRot()), Mth.lerp(t, oPitch, target.xRot()), Mth.rotLerp(t, oHead, target.headYaw()),
					Mth.rotLerp(t, oBody, target.bodyYaw()), target.flags());
		}
		if (stand.glide > 0) {
			stand.glide--;
		}
		apply(entity, s, stand.hasData);
		entity.setDeltaMovement(new Vec3(s.x() - ox, s.y() - oy, s.z() - oz));
		try {
			entity.tick();
		} catch (Throwable ignored) {
			// a type that cannot tick outside a real level is drawn without its animation
		}
		apply(entity, s, stand.hasData);
	}

	/** The snapshot's place and facing on the stand-in; its pose too until the creature's synced data (which has it) came. */
	private static void apply(Entity entity, EntitySnap s, boolean hasData) {
		entity.setPos(s.x(), s.y(), s.z());
		entity.setYRot(s.yRot());
		entity.setXRot(s.xRot());
		entity.setYHeadRot(s.headYaw());
		entity.setYBodyRot(s.bodyYaw());
		entity.setOnGround(s.has(EntitySnap.ON_GROUND));
		if (!hasData) {
			entity.setPose(s.has(EntitySnap.CROUCHING) ? Pose.CROUCHING : Pose.STANDING);
			entity.setShiftKeyDown(s.has(EntitySnap.CROUCHING));
		}
		if (entity instanceof net.minecraft.world.entity.LivingEntity living) {
			if (s.has(EntitySnap.HURT) && living.hurtTime == 0) {
				living.hurtDuration = 10;
				living.hurtTime = 10;   // the red flash, as a hit starts it
			} else if (!s.has(EntitySnap.HURT) && living.hurtTime > 0 && living.getHealth() > 0) {
				living.hurtTime = 0;
			}
		}
		if (entity instanceof net.minecraft.world.entity.decoration.ArmorStand stand && stand.showArms() != s.has(EntitySnap.ARMS)) {
			stand.setShowArms(s.has(EntitySnap.ARMS));
		}
	}

	/** For tests: a room's creature stand-ins as {@link #describe} gives them, in one line. */
	public static String describeRoom(int room) {
		StringBuilder b = new StringBuilder();
		for (Entity entity : entities(room)) {
			b.append(b.isEmpty() ? "" : ", ").append(describe(entity));
		}
		return b.isEmpty() ? "none" : b.toString();
	}

	/** Forgets a room's stand-ins (they are made again, in place, from the next list). */
	public static void dropEntities(int room) {
		ENTITIES.remove(room);
		PENDING.remove(room);
	}

	/** The stand-ins of a room's entities, to draw. */
	public static Iterable<Entity> entities(int room) {
		Map<Integer, Stand> stands = ENTITIES.get(room);
		if (stands == null) {
			return List.of();
		}
		return stands.values().stream().map(s -> s.entity).toList();
	}

	public static void clear() {
		SwapAnimations.clear();
		OutsideView.clear();
		SNAPSHOTS.clear();
		MESHES.clear();
		ENTITIES.clear();
		PENDING.clear();
		PRISTINE.clear();
		BAKING.clear();   // a bake still running finishes into nothing
		GpuRoomMeshes.clear();
	}

	private ClientRooms() {
	}
}
