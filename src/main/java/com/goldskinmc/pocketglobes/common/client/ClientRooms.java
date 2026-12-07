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
	private static final Map<Integer, RoomMesh> MESHES = new HashMap<>();
	private static final Map<Integer, Map<Integer, Stand>> ENTITIES = new HashMap<>();
	private static final Map<Integer, List<EntitySnap>> PENDING = new HashMap<>();
	private static final Map<Integer, CompletableFuture<RoomMesh>> BAKING = new HashMap<>();
	/** The last bake's time, for tests (G5: under 5 ms a change). */
	public static volatile long lastBakeNanos;
	public static volatile int bakes;
	/** Every bake's time and cubes baked again since last taken, for tests (render thread). */
	public static final List<long[]> BAKE_LOG = new java.util.ArrayList<>();

	private static final class Stand {
		final Entity entity;
		EntitySnap snap;
		boolean fresh = true;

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
		List<EntitySnap> before = PENDING.get(payload.room());
		List<EntitySnap> list = payload.entities();
		if (before != null) {
			// two lists in one client tick: equipment the first brought must not be lost under the second's "unchanged"
			Map<Integer, List<net.minecraft.world.item.ItemStack>> carried = new HashMap<>();
			for (EntitySnap snap : before) {
				if (snap.equipment() != null) {
					carried.put(snap.id(), snap.equipment());
				}
			}
			if (!carried.isEmpty()) {
				list = new java.util.ArrayList<>(list);
				for (int i = 0; i < list.size(); i++) {
					EntitySnap snap = list.get(i);
					if (snap.equipment() == null && carried.containsKey(snap.id())) {
						list.set(i, snap.withEquipment(carried.get(snap.id())));
					}
				}
			}
		}
		PENDING.put(payload.room(), list);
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
			BAKING.put(room, CompletableFuture.supplyAsync(RoomMesh.prepare(snapshot, mesh), Util.backgroundExecutor())
					.exceptionally(e -> {
						PocketGlobes.LOG.error("baking room {} failed", room, e);
						return null;
					}));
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
		for (Map.Entry<Integer, List<EntitySnap>> e : PENDING.entrySet()) {
			Map<Integer, Stand> room = ENTITIES.computeIfAbsent(e.getKey(), r -> new HashMap<>());
			Set<Integer> seen = new HashSet<>();
			for (EntitySnap snap : e.getValue()) {
				seen.add(snap.id());
				Stand stand = room.get(snap.id());
				if (stand == null || stand.entity.getType() != snap.type()) {
					Entity entity = create(mc, snap);
					if (entity == null) {
						continue;
					}
					entity.setId(snap.id());
					entity.setSilent(true);
					entity.setNoGravity(true);
					room.put(snap.id(), stand = new Stand(entity, snap));
				}
				stand.snap = snap;
				if (snap.equipment() != null && stand.entity instanceof LivingEntity living) {
					for (int i = 0; i < EntitySnap.SLOTS.length && i < snap.equipment().size(); i++) {
						living.setItemSlot(EntitySnap.SLOTS[i], snap.equipment().get(i));
					}
				}
			}
			room.keySet().retainAll(seen);
		}
		PENDING.clear();
		for (Map<Integer, Stand> room : ENTITIES.values()) {
			for (Stand stand : room.values()) {
				step(stand);
			}
		}
	}

	private static @Nullable Entity create(Minecraft mc, EntitySnap snap) {
		if (snap.player() != null) {
			return new RemotePlayer(mc.level, new GameProfile(snap.player(), snap.name() == null ? "" : snap.name()));
		}
		return snap.type().create(mc.level, new EntitySpawnRequest(EntitySpawnReason.LOAD, true));
	}

	private static void step(Stand stand) {
		Entity entity = stand.entity;
		EntitySnap s = stand.snap;
		if (stand.fresh) {
			entity.setPos(s.x(), s.y(), s.z());
			stand.fresh = false;
		}
		double ox = entity.getX(), oy = entity.getY(), oz = entity.getZ();
		entity.setOldPosAndRot();
		if (entity instanceof LivingEntity living) {
			living.yHeadRotO = living.yHeadRot;
			living.yBodyRotO = living.yBodyRot;
		}
		apply(entity, s);
		entity.setDeltaMovement(new Vec3(s.x() - ox, s.y() - oy, s.z() - oz));
		try {
			entity.tick();
		} catch (Throwable ignored) {
			// a type that cannot tick outside a real level is drawn without its animation
		}
		apply(entity, s);
	}

	private static void apply(Entity entity, EntitySnap s) {
		entity.setPos(s.x(), s.y(), s.z());
		entity.setYRot(s.yRot());
		entity.setXRot(s.xRot());
		entity.setYHeadRot(s.headYaw());
		entity.setYBodyRot(s.bodyYaw());
		entity.setOnGround(s.has(EntitySnap.ON_GROUND));
		entity.setPose(s.has(EntitySnap.CROUCHING) ? Pose.CROUCHING : Pose.STANDING);
		entity.setShiftKeyDown(s.has(EntitySnap.CROUCHING));
		if (entity instanceof net.minecraft.world.entity.decoration.ArmorStand stand && stand.showArms() != s.has(EntitySnap.ARMS)) {
			stand.setShowArms(s.has(EntitySnap.ARMS));
		}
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
		BAKING.clear();   // a bake still running finishes into nothing
		GpuRoomMeshes.clear();
	}

	private ClientRooms() {
	}
}
