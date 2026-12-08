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
		List<EntitySnap> before = PENDING.get(payload.room());
		List<EntitySnap> list = payload.entities();
		if (before != null) {
			// two lists in one client tick: equipment and data the first brought must not be lost under the second's "unchanged"
			Map<Integer, EntitySnap> carried = new HashMap<>();
			for (EntitySnap snap : before) {
				if (snap.equipment() != null || snap.data() != null) {
					carried.put(snap.id(), snap);
				}
			}
			if (!carried.isEmpty()) {
				list = new java.util.ArrayList<>(list);
				for (int i = 0; i < list.size(); i++) {
					EntitySnap snap = list.get(i);
					EntitySnap old = carried.get(snap.id());
					if (old != null && snap.equipment() == null && old.equipment() != null) {
						snap = snap.withEquipment(old.equipment());
					}
					if (old != null && snap.data() == null && old.data() != null) {
						snap = snap.withData(old.data());
					}
					list.set(i, snap);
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
				if (snap.data() != null) {
					applyData(mc, stand, snap);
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
				Entity pristine = PRISTINE.computeIfAbsent(stand.entity.getType(), t -> create(mc, snap));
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
		return b.toString();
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
