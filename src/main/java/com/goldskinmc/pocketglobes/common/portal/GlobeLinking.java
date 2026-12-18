package com.goldskinmc.pocketglobes.common.portal;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.globe.GlobeBlockEntity;
import com.goldskinmc.pocketglobes.common.globe.GlobeExtensionBlockEntity;
import com.goldskinmc.pocketglobes.common.room.GlobeCopies;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.RoomShape;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.jspecify.annotations.Nullable;

/**
 * Making a portal pair with a Globe Link (owner, Dec 15). The first use on a placed globe binds the Link to it; a use on a
 * second globe turns both into the two ends of a new pair, keeping their names, and uses the Link up. Both globes' rooms must
 * be untouched ({@link #untouched}): one section, no blocks, no players, no items lying there, no creatures that would stay;
 * creatures that may despawn go with the room. Each player's block-use rights are checked only at the globe they click, so a
 * bound Link can be handed to a friend. The rooms are retired: their globes' other copies are fresh globes when next used.
 * The second globe's use waits until both rooms' creatures are loaded (the first may stand far away or in another dimension),
 * then checks everything again in one tick, so two players racing for one globe cannot both have it.
 */
public final class GlobeLinking {
	/** How long a second use waits for far rooms to load before it gives up. */
	private static final int WAIT_TICKS = 100;

	private record Pending(UUID player, InteractionHand hand, LinkBinding a, GlobalPos b, int roomB, String nameB, int since) {
	}

	private static final List<Pending> PENDING = new ArrayList<>();
	/** The last aim line each player was shown, and when. */
	private static final Map<UUID, Shown> SHOWN = new HashMap<>();

	private record Shown(String key, int tick) {
	}

	/** The key of the last line a Link's use showed anyone, and of the last aim line (for tests). */
	public static volatile String lastMessage = "", lastAim = "";

	private GlobeLinking() {
	}

	private static void say(ServerPlayer player, @Nullable Component line) {
		if (line == null) {
			return;
		}
		if (line.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents t) {
			lastMessage = t.getKey();
		}
		player.sendOverlayMessage(line);
		SAID.put(player.getUUID(), player.level().getServer().getTickCount());
	}

	/**
	 * When each player was last told something by a Link's use: the aim line waits {@link #SAID_TICKS} after it (owner, Dec 15:
	 * the bind message showed for a split second, the line for aiming at the same globe replacing it at once).
	 */
	private static final Map<UUID, Integer> SAID = new HashMap<>();
	private static final int SAID_TICKS = 60;

	/** A Link used on a globe, an extension or a portal globe at {@code pos}. */
	public static void click(ServerPlayer player, InteractionHand hand, BlockPos pos) {
		ServerLevel level = player.level();
		ItemStack stack = player.getItemInHand(hand);
		BlockEntity be = level.getBlockEntity(pos);
		if (be instanceof PortalGlobeBlockEntity) {
			if (stack.has(PocketGlobes.LINK.get())) {
				say(player, Component.translatable("pocketglobes.link.portal"));   // a bound Link: a pair is never relinked
			} else if (player.isSecondaryUseActive()) {
				Unlinking.unlink(player, pos);   // a free Link, sneaking: unlinks (the Link is not used up)
			} else {
				Unlinking.report(player, pos);   // a free Link: who it is linked with, where, who made it
			}
			return;
		}
		if (be instanceof GlobeExtensionBlockEntity) {
			say(player, Component.translatable("pocketglobes.link.sections"));
			return;
		}
		if (!(be instanceof GlobeBlockEntity globe)) {
			return;
		}
		GlobalPos here = GlobalPos.of(level.dimension(), pos);
		LinkBinding bound = stack.get(PocketGlobes.LINK.get());
		if (bound != null && bound.pos().equals(here)) {
			clear(player, stack);
			return;
		}
		if (!PortalTravel.mayUse(player, level, pos)) {
			say(player, Component.translatable("pocketglobes.link.protected"));
			return;
		}
		int room = globe.check();
		if (room < 0) {
			say(player, GlobeCopies.refusal(room));
			return;
		}
		if (bound != null && room > 0 && bound.room() == room) {
			say(player, Component.translatable("pocketglobes.link.same_room"));
			return;
		}
		String name = nameOf(level.getServer(), room);
		Component label = LinkBinding.label(name, here);
		if (isPending(player.getUUID())) {
			return;   // already linking; a double click does nothing
		}
		if (bound == null) {
			Component why = untouched(level.getServer(), room, Component.translatable("pocketglobes.link.this_globe"));
			if (why != null) {
				say(player, why);
				return;
			}
			stack.set(PocketGlobes.LINK.get(), new LinkBinding(here, room, name, Optional.of(player.getUUID())));
			say(player, Component.translatable("pocketglobes.link.bound", label));
			sound(level, pos, SoundEvents.AMETHYST_BLOCK_RESONATE, SoundSource.PLAYERS, 1.0F, 1.0F);   // the fork struck (owner, Dec 17)
			return;
		}
		// the second globe: load what is needed, then check and convert in one tick
		MinecraftServer server = level.getServer();
		ServerLevel la = server.getLevel(bound.pos().dimension());
		if (la != null) {
			addTicket(la, ChunkPos.containing(bound.pos().pos()));
		}
		for (int r : new int[] {bound.room(), room}) {
			if (r > 0) {
				Rooms.interiorChunks(r, Rooms.shapeOf(server, r)).forEach(c -> addTicket(Rooms.pocket(server), c));
			}
		}
		PENDING.add(new Pending(player.getUUID(), hand, bound, here, room, name, server.getTickCount()));
		tickPending(server);
	}

	/** For tests: the Link's and unlinking's sounds, newest last ("block.amethyst_block.chime@0.60"), at most 32. */
	public static final java.util.List<String> SOUNDS = java.util.Collections.synchronizedList(new java.util.ArrayList<>());

	static void sound(net.minecraft.world.level.Level level, BlockPos pos, net.minecraft.sounds.SoundEvent sound, SoundSource source, float volume, float pitch) {
		level.playSound(null, pos, sound, source, volume, pitch);
		SOUNDS.add(sound.location().getPath() + String.format(java.util.Locale.ROOT, "@%.2f", pitch));
		while (SOUNDS.size() > 32) {
			SOUNDS.remove(0);
		}
	}

	/** Clears a Link's binding. */
	public static void clear(ServerPlayer player, ItemStack stack) {
		if (stack.remove(PocketGlobes.LINK.get()) != null) {
			say(player, Component.translatable("pocketglobes.link.cleared"));
			sound(player.level(), player.blockPosition(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.6F, 0.6F);   // a soft, low chime
		}
	}

	private static boolean isPending(UUID player) {
		return PENDING.stream().anyMatch(p -> p.player.equals(player));
	}

	private static void addTicket(ServerLevel level, ChunkPos chunk) {
		level.getChunkSource().addTicketWithRadius(PocketGlobes.LINK_TICKET.get(), chunk, 0);
	}

	public static void tick(MinecraftServer server) {
		tickPending(server);
		if (server.getTickCount() % 4 == 0) {
			for (ServerPlayer player : server.getPlayerList().getPlayers()) {
				aim(player);
			}
		}
	}

	private static void tickPending(MinecraftServer server) {
		for (Iterator<Pending> it = PENDING.iterator(); it.hasNext(); ) {
			Pending p = it.next();
			ServerPlayer player = server.getPlayerList().getPlayer(p.player);
			if (player == null) {
				it.remove();
				continue;
			}
			boolean ready = ready(server, p);
			if (!ready && server.getTickCount() - p.since < WAIT_TICKS) {
				continue;
			}
			it.remove();
			if (!ready) {
				say(player, Component.translatable("pocketglobes.link.unreachable", p.a.label()));
				continue;
			}
			complete(server, player, p);
		}
	}

	/** Whether the first globe's chunk is loaded and both rooms' creatures are. */
	private static boolean ready(MinecraftServer server, Pending p) {
		ServerLevel la = server.getLevel(p.a.pos().dimension());
		if (la == null || !la.hasChunkAt(p.a.pos().pos())) {
			return la == null;   // a dimension that is gone: checked (and refused) at once
		}
		ServerLevel pocket = Rooms.pocket(server);
		for (int r : new int[] {p.a.room(), p.roomB}) {
			if (r > 0 && RoomData.get(server).room(r).isPresent()) {
				for (ChunkPos c : Rooms.interiorChunks(r, Rooms.shapeOf(server, r))) {
					if (!pocket.areEntitiesLoaded(c.pack())) {
						return false;
					}
				}
			}
		}
		return true;
	}

	private static void complete(MinecraftServer server, ServerPlayer player, Pending p) {
		ItemStack stack = player.getItemInHand(p.hand);
		if (!GlobeLinkItem.is(stack) || !p.a.equals(stack.get(PocketGlobes.LINK.get()))) {
			return;   // the Link left the hand meanwhile: nothing happens
		}
		ServerLevel la = server.getLevel(p.a.pos().dimension());
		BlockPos aPos = p.a.pos().pos();
		if (la == null || !(la.getBlockEntity(aPos) instanceof GlobeBlockEntity ga) || ga.check() != p.a.room()) {
			stack.remove(PocketGlobes.LINK.get());
			say(player, Component.translatable("pocketglobes.link.gone", p.a.label()));
			return;
		}
		ServerLevel lb = server.getLevel(p.b.dimension());
		BlockPos bPos = p.b.pos();
		if (lb == null || !(lb.getBlockEntity(bPos) instanceof GlobeBlockEntity gb) || gb.check() != p.roomB) {
			say(player, Component.translatable("pocketglobes.link.changed"));
			return;
		}
		if (!PortalTravel.mayUse(player, lb, bPos)) {
			say(player, Component.translatable("pocketglobes.link.protected"));
			return;
		}
		// named by which globe it is, not where it stands: the place made these lines run across the screen (owner, Dec 18)
		Component why = untouched(server, p.a.room(), Component.translatable("pocketglobes.link.first_globe"));
		if (why == null) {
			why = untouched(server, p.roomB, Component.translatable("pocketglobes.link.this_globe"));
		}
		if (why != null) {
			say(player, why);
			return;
		}
		Component limit = PairLimit.refusal(server, player, p.a.binder().orElse(null));
		if (limit != null) {
			say(player, limit);
			return;
		}
		int pair = PortalData.get(server).create(player.getUUID(), p.a.binder().orElse(null));   // both makers: who bound it, who used it
		retire(server, p.a.room());
		retire(server, p.roomB);
		PortalGlobeBlockEntity endA = convert(la, aPos, ga, new PortalLink(pair, 0), p.a.name());
		PortalGlobeBlockEntity endB = convert(lb, bPos, gb, new PortalLink(pair, 1), p.nameB);
		if (endA != null && endB != null) {
			endA.setPartner(PortalGlobeBlockEntity.PLACED, 0);
			endB.setPartner(PortalGlobeBlockEntity.PLACED, 0);
		}
		stack.consume(1, player);
		if (!stack.isEmpty() && GlobeLinkItem.is(stack)) {
			stack.remove(PocketGlobes.LINK.get());   // not used up (creative): a fresh Link, not one bound to a globe now a portal
		}
		say(player, Component.translatable("pocketglobes.link.done", p.a.label(), LinkBinding.label(p.nameB, p.b)));
		PocketGlobes.LOG.info("{} linked {} (room {}) and {} (room {}) as portal pair {}", player.getScoreboardName(), p.a.pos(), p.a.room(),
				p.b, p.roomB, pair);
	}

	/** A globe turned into an end of a pair, named as its room was. */
	private static @Nullable PortalGlobeBlockEntity convert(ServerLevel level, BlockPos pos, GlobeBlockEntity globe, PortalLink link, String name) {
		globe.setRoom(0, 0);   // its room is retired: nothing to fold or keep
		level.setBlock(pos, PocketGlobes.PORTAL_GLOBE.get().defaultBlockState(), Block.UPDATE_ALL | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS);
		if (!(level.getBlockEntity(pos) instanceof PortalGlobeBlockEntity end)) {
			return null;
		}
		Component itemName = name.isEmpty()
				? Component.translatable("item.pocketglobes.portal_globe.end", link.pair(), link.side() == 0 ? "A" : "B")
				: Component.translatable("item.pocketglobes.portal_globe.named", name);
		end.setComponents(DataComponentMap.builder().set(DataComponents.ITEM_NAME, itemName).set(PocketGlobes.PORTAL.get(), link).build());
		end.setLink(link);
		PortalData data = PortalData.get(level.getServer());
		end.setStamp(data.place(link, GlobalPos.of(level.dimension(), pos)));
		data.setName(link, name);   // kept for its item, should the pair be unlinked while it is carried
		// one chime per globe, at two pitches, over the portal frame's sound made quieter (owner, Dec 17)
		sound(level, pos, SoundEvents.END_PORTAL_FRAME_FILL, SoundSource.BLOCKS, 0.4F, 1.0F);
		sound(level, pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 1.0F, link.side() == 0 ? 1.25F : 0.85F);
		level.sendParticles(ParticleTypes.PORTAL, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 40, 0.4, 0.4, 0.4, 0.3);
		return end;
	}

	/** A room given up for a portal end: creatures that may despawn go with it, the cell is cleared and the room forgotten. */
	private static void retire(MinecraftServer server, int room) {
		if (room <= 0) {
			return;
		}
		Optional<RoomData.Room> data = RoomData.get(server).room(room);
		if (data.isEmpty()) {
			return;
		}
		ServerLevel pocket = Rooms.pocket(server);
		int size = data.get().size();
		BlockPos o = Rooms.origin(room);
		BlockPos min = o.offset(-1, -1, -1), max = o.offset(size, size, size);
		AABB box = new AABB(min.getX(), min.getY(), min.getZ(), max.getX() + 1, max.getY() + 1, max.getZ() + 1);
		pocket.getEntities((Entity) null, box, e -> !(e instanceof Player)).forEach(Entity::discard);
		int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS;
		for (BlockPos p : BlockPos.betweenClosed(min, max)) {
			if (!pocket.getBlockState(p).isAir()) {
				pocket.setBlock(p, Blocks.AIR.defaultBlockState(), flags);
			}
		}
		RoomData.get(server).delete(room);
	}

	/**
	 * Why a room may not become a portal end, or null when it is untouched: one section, nobody in it (or on their way through
	 * it), no blocks but the old starting ground, no items lying there and no creature that would not despawn anyway.
	 */
	static @Nullable Component untouched(MinecraftServer server, int room, Component label) {
		if (room <= 0) {
			return null;   // a globe holding no room yet
		}
		Optional<RoomData.Room> data = RoomData.get(server).room(room);
		if (data.isEmpty()) {
			return null;
		}
		RoomShape shape = data.get().shape();
		if (shape.count() > 1) {
			return Component.translatable("pocketglobes.link.not_empty.sections", label);
		}
		if (!RoomData.get(server).through(room).isEmpty()) {
			return Component.translatable("pocketglobes.link.not_empty.players", label);
		}
		ServerLevel pocket = Rooms.pocket(server);
		int size = data.get().size();
		BlockPos o = Rooms.origin(room);
		AABB box = new AABB(o.getX(), o.getY(), o.getZ(), o.getX() + size, o.getY() + size, o.getZ() + size);
		for (Entity e : pocket.getEntities((Entity) null, box, e -> true)) {
			if (e instanceof Player) {
				return Component.translatable("pocketglobes.link.not_empty.players", label);
			}
			if (e instanceof ItemEntity) {
				return Component.translatable("pocketglobes.link.not_empty.items", label);
			}
			if (!(e instanceof Mob mob && despawns(mob))) {
				return Component.translatable("pocketglobes.link.not_empty.creatures", label);
			}
		}
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		for (int y = 0; y < size; y++) {
			for (int z = 0; z < size; z++) {
				for (int x = 0; x < size; x++) {
					var state = pocket.getBlockState(p.set(o.getX() + x, o.getY() + y, o.getZ() + z));
					if (!state.isAir() && !Rooms.startingGround(shape, x, y, z, state)) {
						return Component.translatable("pocketglobes.link.not_empty.blocks", label);
					}
				}
			}
		}
		return null;
	}

	/** A creature the game would remove anyway once nobody is near: one that goes with its room. */
	private static boolean despawns(Mob mob) {
		return !mob.isPersistenceRequired() && !mob.requiresCustomPersistence() && mob.removeWhenFarAway(Double.MAX_VALUE) && !mob.isLeashed()
				&& !mob.isPassenger() && !mob.isVehicle();
	}

	static String nameOf(MinecraftServer server, int room) {
		return room <= 0 ? "" : RoomData.get(server).room(room).map(RoomData.Room::name).orElse("");
	}

	/** While a bound Link is held and aimed at another globe, the action bar names it. */
	private static void aim(ServerPlayer player) {
		ItemStack stack = player.getMainHandItem();
		if (!GlobeLinkItem.is(stack)) {
			stack = player.getOffhandItem();
		}
		LinkBinding bound = GlobeLinkItem.is(stack) ? stack.get(PocketGlobes.LINK.get()) : null;
		if (bound == null) {
			SHOWN.remove(player.getUUID());
			return;
		}
		HitResult hit = player.pick(player.blockInteractionRange(), 1.0F, false);
		if (!(hit instanceof BlockHitResult block) || hit.getType() != HitResult.Type.BLOCK) {
			SHOWN.remove(player.getUUID());
			return;
		}
		ServerLevel level = player.level();
		GlobalPos at = GlobalPos.of(level.dimension(), block.getBlockPos());
		Component line;
		if (at.equals(bound.pos())) {
			line = Component.translatable("pocketglobes.link.aim_self");
		} else if (level.getBlockEntity(block.getBlockPos()) instanceof GlobeBlockEntity globe && globe.room() >= 0) {
			line = Component.translatable("pocketglobes.link.aim", LinkBinding.label(nameOf(level.getServer(), globe.room()), at));
		} else {
			SHOWN.remove(player.getUUID());
			return;
		}
		String key = at.toString() + line.getString();
		Shown last = SHOWN.get(player.getUUID());
		int now = level.getServer().getTickCount();
		Integer said = SAID.get(player.getUUID());
		if (said != null && now - said < SAID_TICKS) {
			SHOWN.remove(player.getUUID());   // shown once the message has had its time
			return;
		}
		if (last == null || !last.key.equals(key) || now - last.tick >= 40) {
			lastAim = ((net.minecraft.network.chat.contents.TranslatableContents) line.getContents()).getKey();
			player.sendOverlayMessage(line);
			SHOWN.put(player.getUUID(), new Shown(key, now));
		}
	}

	public static void serverStopped() {
		PENDING.clear();
		SHOWN.clear();
		SAID.clear();
	}
}
