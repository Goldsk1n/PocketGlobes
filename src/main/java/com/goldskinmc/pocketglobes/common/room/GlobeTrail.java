package com.goldskinmc.pocketglobes.common.room;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.globe.GlobeBlockEntity;
import com.goldskinmc.pocketglobes.common.holder.HolderIndex;
import com.goldskinmc.pocketglobes.common.holder.RoomHolder;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;

/**
 * The globe a player went in through, followed wherever it is taken while they are inside (owner, Dec 10: the way out
 * follows that globe, never another copy of the room's globe). Each globe is given an id ({@link PocketGlobes#GLOBE_ID}) the
 * first time someone goes in through it; the step of the player's chain keeps it. Once a second, for each player inside a
 * room, the globe of their last step is looked for where the step says, and when it is not there, by its id: in any online
 * player's inventory, placed anywhere loaded, and round where it was last known (lying on the ground, in a frame, in a
 * creature's hand, in a minecart or a container). The step is moved to where it is found, and is saved with the chain, so a
 * player who logs out inside still leaves by it. Not found (in a chest in a chunk nobody has loaded, in the inventory of a
 * player who is offline), the step stays where it was last known: the view keeps the last place, and leaving goes by the
 * rules for a globe that is gone.
 */
public final class GlobeTrail {
	/** How far round where the globe was last known it is looked for, in blocks. */
	static final int SEARCH = 24;
	/** For tests: how many times a step was moved to where its globe went. */
	public static int followed;

	private GlobeTrail() {
	}

	/** Dev only, for before-and-after: no ids given and nothing followed, as before Dec 10 ({@code -Dpocketglobes.debug.noTrail=true}). */
	public static final boolean OFF = Boolean.getBoolean("pocketglobes.debug.noTrail");

	/** The reference with the id of the globe it points at, giving that globe an id now if it has none. */
	public static GlobeRef identify(MinecraftServer server, GlobeRef ref, int room) {
		if (OFF || ref.id().isPresent()) {
			return ref;
		}
		if (ref.placed().isPresent() && !ref.stored()) {
			ServerLevel level = server.getLevel(ref.placed().get().dimension());
			if (level != null && level.isLoaded(ref.placed().get().pos())
					&& level.getBlockEntity(ref.placed().get().pos()) instanceof GlobeBlockEntity globe && globe.room() == room) {
				return ref.withId(Optional.of(globe.ensureGlobeId()));
			}
			return ref;
		}
		if (ref.holder().isPresent() && entity(server, ref.holder().get()) instanceof LivingEntity living) {
			for (InteractionHand hand : InteractionHand.values()) {
				ItemStack stack = living.getItemInHand(hand);
				Integer r = stack.get(PocketGlobes.ROOM.get());
				if (r != null && r == room) {
					UUID id = stack.get(PocketGlobes.GLOBE_ID.get());
					if (id == null) {
						id = UUID.randomUUID();
						stack.set(PocketGlobes.GLOBE_ID.get(), id);
					}
					return ref.withId(Optional.of(id));
				}
			}
		}
		return ref;
	}

	public static @Nullable Entity entity(MinecraftServer server, UUID id) {
		for (ServerLevel level : server.getAllLevels()) {
			Entity e = level.getEntity(id);
			if (e != null && !e.isRemoved()) {
				return e;
			}
		}
		return null;
	}

	private static boolean isIt(ItemStack stack, UUID id) {
		return !stack.isEmpty() && id.equals(stack.get(PocketGlobes.GLOBE_ID.get()));
	}

	private static boolean containsIt(Container container, UUID id) {
		for (int i = 0; i < container.getContainerSize(); i++) {
			if (isIt(container.getItem(i), id)) {
				return true;
			}
		}
		return false;
	}

	/** Whether this entity has the globe: in a hand, in a player's inventory, lying as an item, in a frame, in a minecart. */
	public static boolean holds(Entity e, UUID id) {
		if (e instanceof ItemEntity item) {
			return isIt(item.getItem(), id);
		}
		if (e instanceof ItemFrame frame) {
			return isIt(frame.getItem(), id);
		}
		if (e instanceof ServerPlayer player) {
			return containsIt(player.getInventory(), id);
		}
		if (e instanceof Container container && !(e instanceof LivingEntity)) {
			return containsIt(container, id);
		}
		if (e instanceof LivingEntity living) {
			return isIt(living.getMainHandItem(), id) || isIt(living.getOffhandItem(), id);
		}
		return false;
	}

	/**
	 * Whether the globe is where the reference says. A place in a chunk not loaded counts as yes (it is looked at once it
	 * loads). Without an id: any globe placed there, or a creature holding any globe (as before globes had ids).
	 */
	public static boolean stillThere(MinecraftServer server, GlobeRef ref) {
		UUID id = ref.id().orElse(null);
		if (ref.placed().isPresent()) {
			GlobalPos at = ref.placed().get();
			ServerLevel level = server.getLevel(at.dimension());
			if (level == null) {
				return false;
			}
			if (!level.isLoaded(at.pos())) {
				return true;
			}
			BlockEntity be = level.getBlockEntity(at.pos());
			if (ref.stored()) {
				return id != null && be instanceof Container container && containsIt(container, id);
			}
			if (!(be instanceof RoomHolder holder) || holder.room() <= 0) {
				return false;
			}
			return id == null || !(be instanceof GlobeBlockEntity globe) || globe.globeId() == null || id.equals(globe.globeId());
		}
		if (ref.holder().isPresent()) {
			Entity e = entity(server, ref.holder().get());
			if (e == null) {
				return false;
			}
			if (id == null) {
				return e instanceof LivingEntity living && !Rooms.heldRooms(living).isEmpty();
			}
			return holds(e, id);
		}
		return false;
	}

	/** Where the globe with the reference's id is now: the reference while it is still there, else found again; null when not found. */
	public static @Nullable GlobeRef locate(MinecraftServer server, GlobeRef ref) {
		if (stillThere(server, ref)) {
			return ref;
		}
		UUID id = ref.id().orElse(null);
		if (id == null) {
			return null;
		}
		Optional<UUID> keep = ref.id();
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (holds(player, id)) {
				return GlobeRef.held(player.getUUID()).withId(keep);
			}
		}
		for (ServerLevel level : server.getAllLevels()) {
			for (RoomHolder holder : HolderIndex.loaded(level)) {
				if (holder instanceof GlobeBlockEntity globe && id.equals(globe.globeId())) {
					return GlobeRef.placed(GlobalPos.of(level.dimension(), globe.getBlockPos())).withId(keep);
				}
			}
		}
		GlobalPos near = lastKnown(server, ref);
		ServerLevel level = near == null ? null : server.getLevel(near.dimension());
		if (level == null) {
			return null;
		}
		for (Entity e : level.getEntities((Entity) null, new AABB(near.pos()).inflate(SEARCH), e -> !(e instanceof ServerPlayer))) {
			if (holds(e, id)) {
				return GlobeRef.held(e.getUUID()).withId(keep);
			}
		}
		BlockPos c = near.pos();
		for (int cx = (c.getX() - SEARCH) >> 4; cx <= (c.getX() + SEARCH) >> 4; cx++) {
			for (int cz = (c.getZ() - SEARCH) >> 4; cz <= (c.getZ() + SEARCH) >> 4; cz++) {
				LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
				if (chunk == null) {
					continue;
				}
				for (BlockEntity be : List.copyOf(chunk.getBlockEntities().values())) {
					if (be instanceof Container container && be.getBlockPos().closerThan(c, SEARCH) && containsIt(container, id)) {
						return GlobeRef.stored(GlobalPos.of(level.dimension(), be.getBlockPos()), id);
					}
				}
			}
		}
		return null;
	}

	/** Where the globe was last known to be: its place, or where its holder is (or was last, while still loaded). */
	private static @Nullable GlobalPos lastKnown(MinecraftServer server, GlobeRef ref) {
		if (ref.placed().isPresent()) {
			return ref.placed().get();
		}
		Entity e = ref.holder().map(h -> {
			for (ServerLevel level : server.getAllLevels()) {
				Entity found = level.getEntity(h);
				if (found != null) {
					return found;
				}
			}
			return null;
		}).orElse(null);
		if (e != null) {
			return GlobalPos.of(e.level().dimension(), e.blockPosition());
		}
		return lastHolderPlace.get(ref.holder().orElse(null));
	}

	/** Where each holder followed was last seen, for when it is gone (an item picked up, a frame broken). */
	private static final java.util.Map<UUID, GlobalPos> lastHolderPlace = new java.util.HashMap<>();

	/** Once a second: every player inside a room follows the globe they came in through to wherever it is now. */
	public static void tick(MinecraftServer server) {
		if (OFF || server.getTickCount() % 20 != 0) {
			return;
		}
		ServerLevel pocket = server.getLevel(PocketGlobes.POCKET);
		if (pocket == null) {
			return;
		}
		RoomData data = RoomData.get(server);
		List<UUID> seen = new ArrayList<>();
		for (ServerPlayer player : pocket.players()) {
			int room = RoomLayout.roomAt(player.getBlockX(), player.getBlockZ());
			List<RoomData.Step> chain = data.chain(player.getUUID());
			if (room <= 0 || chain.isEmpty() || chain.getLast().room() != room) {
				continue;
			}
			GlobeRef ref = chain.getLast().globe();
			GlobeRef now = ref.id().isPresent() ? locate(server, ref) : identify(server, ref, room);
			if (now != null && now.holder().isPresent()) {
				Entity e = entity(server, now.holder().get());
				if (e != null) {
					lastHolderPlace.put(now.holder().get(), GlobalPos.of(e.level().dimension(), e.blockPosition()));
					seen.add(now.holder().get());
				}
			}
			if (now != null && !now.equals(ref)) {
				List<RoomData.Step> next = new ArrayList<>(chain);
				next.set(next.size() - 1, new RoomData.Step(now, room));
				data.setChain(player.getUUID(), next);
				followed++;
				PocketGlobes.LOG.debug("{}'s way out of room {} moved from {} to {}", player.getScoreboardName(), room, ref, now);
			}
		}
		if (lastHolderPlace.size() > 256) {
			lastHolderPlace.keySet().retainAll(seen);
		}
	}
}
