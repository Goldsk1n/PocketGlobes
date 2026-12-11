package com.goldskinmc.pocketglobes.common.portal;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.GlobeTrail;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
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
 * Where a portal end is when it is not set down (Dec 11, second slice): carried in a hand (by a player or a creature), put
 * away (anywhere else in an inventory, in a chest, lying on the ground, in a frame), or not found (in a chunk nobody has
 * loaded, with a player who is offline, or gone). An end found with someone is checked on them every time; a full search
 * (every online player, then round where it was last known) at most once a second per end.
 */
public final class PortalFinder {
	/** What was found: {@link PortalGlobeBlockEntity#PLACED}, {@code HELD}, {@code AWAY} or {@code GONE}. */
	public record Where(int state, @Nullable GlobalPos place, @Nullable LivingEntity holder) {
		static final Where GONE = new Where(PortalGlobeBlockEntity.GONE, null, null);
	}

	private static final int SEARCH = 24;
	private static final Map<PortalLink, UUID> withEntity = new HashMap<>();
	private static final Map<PortalLink, GlobalPos> lastKnown = new HashMap<>();
	private static final Map<PortalLink, Where> last = new HashMap<>();
	private static final Map<PortalLink, Integer> searchedAt = new HashMap<>();

	public static Where locate(MinecraftServer server, PortalLink link) {
		Optional<GlobalPos> placed = PortalData.get(server).end(link).filter(p -> server.getLevel(p.dimension()) != null);
		if (placed.isPresent()) {
			lastKnown.put(link, placed.get());
			withEntity.remove(link);
			return remember(link, new Where(PortalGlobeBlockEntity.PLACED, placed.get(), null));
		}
		UUID id = withEntity.get(link);
		if (id != null) {
			Entity e = GlobeTrail.entity(server, id);
			Where w = e == null ? null : on(e, link);
			if (w != null) {
				return remember(link, w);
			}
			withEntity.remove(link);
		}
		int now = server.getTickCount();
		Integer at = searchedAt.get(link);
		if (at != null && now - at < 20 && last.containsKey(link)) {
			Where w = last.get(link);
			return w.state() == PortalGlobeBlockEntity.HELD ? Where.GONE : w;   // a holder that let go is looked for again next second
		}
		searchedAt.put(link, now);
		return remember(link, search(server, link));
	}

	private static Where remember(PortalLink link, Where w) {
		last.put(link, w);
		if (w.holder() != null) {
			lastKnown.put(link, GlobalPos.of(w.holder().level().dimension(), w.holder().blockPosition()));
		} else if (w.place() != null) {
			lastKnown.put(link, w.place());
		}
		return w;
	}

	/** An end taken up from where it stood: it is looked for round there. */
	public static void removedAt(PortalLink link, GlobalPos at) {
		lastKnown.put(link, at);
		searchedAt.remove(link);
	}

	private static boolean isIt(ItemStack stack, PortalLink link) {
		return !stack.isEmpty() && link.equals(stack.get(PocketGlobes.PORTAL.get()));
	}

	private static boolean holds(Container container, PortalLink link) {
		for (int i = 0; i < container.getContainerSize(); i++) {
			if (isIt(container.getItem(i), link)) {
				return true;
			}
		}
		return false;
	}

	/** The end on this entity: in a hand, or elsewhere on it; null if it does not have it. */
	private static @Nullable Where on(Entity e, PortalLink link) {
		GlobalPos here = GlobalPos.of(e.level().dimension(), e.blockPosition());
		if (e instanceof LivingEntity living && (isIt(living.getMainHandItem(), link) || isIt(living.getOffhandItem(), link))) {
			withEntity.put(link, e.getUUID());
			return new Where(PortalGlobeBlockEntity.HELD, here, living);
		}
		boolean has = e instanceof ServerPlayer player ? holds(player.getInventory(), link)
				: e instanceof ItemEntity item ? isIt(item.getItem(), link)
				: e instanceof ItemFrame frame ? isIt(frame.getItem(), link)
				: e instanceof Container container && !(e instanceof LivingEntity) && holds(container, link);
		if (has) {
			withEntity.put(link, e.getUUID());
			return new Where(PortalGlobeBlockEntity.AWAY, here, null);
		}
		return null;
	}

	private static Where search(MinecraftServer server, PortalLink link) {
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			Where w = on(player, link);
			if (w != null) {
				return w;
			}
		}
		GlobalPos near = lastKnown.get(link);
		ServerLevel level = near == null ? null : server.getLevel(near.dimension());
		if (level == null) {
			return Where.GONE;
		}
		for (Entity e : level.getEntities((Entity) null, new AABB(near.pos()).inflate(SEARCH), e -> !(e instanceof ServerPlayer))) {
			Where w = on(e, link);
			if (w != null) {
				return w;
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
					if (be instanceof Container container && be.getBlockPos().closerThan(c, SEARCH) && holds(container, link)) {
						return new Where(PortalGlobeBlockEntity.AWAY, GlobalPos.of(level.dimension(), be.getBlockPos()), null);
					}
				}
			}
		}
		return Where.GONE;
	}

	public static void serverStopped() {
		withEntity.clear();
		lastKnown.clear();
		last.clear();
		searchedAt.clear();
	}

	private PortalFinder() {
	}
}
