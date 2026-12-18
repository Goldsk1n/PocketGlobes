package com.goldskinmc.pocketglobes.common.globe;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * A globe holding a room is never lost to the world (owner, Dec 8, rule 1): lying about it stands fire, lava, cactus, lightning
 * and blasts ({@code pocketglobes:globe_resists}), never despawns, and one that falls out of the world is put back where it
 * last lay, else on the ground under where it fell, else at the world's spawn. Placed, it stands blasts as obsidian does and
 * always drops (block properties and loot table). The mixins on {@code ItemStack}, {@code ItemEntity} and {@code Entity} call
 * this.
 */
public final class GlobeSafety {
	public static final TagKey<DamageType> RESISTS = TagKey.create(Registries.DAMAGE_TYPE, PocketGlobes.id("globe_resists"));

	/** A globe item holding a room (or holding one that moved to another globe), or one end of a portal pair. */
	public static boolean holdsRoom(ItemStack stack) {
		Integer room = stack.get(PocketGlobes.ROOM.get());
		return room != null && room != 0 || stack.has(PocketGlobes.PORTAL.get());   // a portal globe end too (Dec 15)
	}

	/** Whether the stack stands the damage: globes holding a room stand {@link #RESISTS}. */
	public static boolean resists(ItemStack stack, DamageSource source) {
		return source.is(RESISTS) && holdsRoom(stack);
	}

	/** An item entity that remembers where it last lay on the ground. */
	public interface Grounded {
		@Nullable Vec3 pocketglobes$lastGround();
	}

	/**
	 * A globe item fell out of the world: put back, and true. False for any other entity, which goes as before. On the client
	 * the globe only waits for the server to move it.
	 */
	public static boolean belowWorld(Entity entity) {
		if (!(entity instanceof ItemEntity item) || !holdsRoom(item.getItem())) {
			return false;
		}
		if (!(item.level() instanceof ServerLevel level)) {
			return true;
		}
		MinecraftServer server = level.getServer();
		ServerLevel to = level;
		Vec3 at = item instanceof Grounded g ? g.pocketglobes$lastGround() : null;
		if (at == null || at.y < level.getMinY()) {
			BlockPos top = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, BlockPos.containing(item.getX(), 0, item.getZ()));
			if (top.getY() > level.getMinY()) {
				at = Vec3.atBottomCenterOf(top);
			} else {   // nothing under it (the End's gaps, the pocket's space between rooms): the world's spawn
				GlobalPos spawn = server.getRespawnData().globalPos();
				ServerLevel spawnLevel = server.getLevel(spawn.dimension());
				to = spawnLevel == null ? server.overworld() : spawnLevel;
				at = Vec3.atBottomCenterOf(to.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, spawn.pos()));
			}
		}
		item.teleport(new TeleportTransition(to, at.add(0, 0.25, 0), Vec3.ZERO, item.getYRot(), item.getXRot(), TeleportTransition.DO_NOTHING));
		item.setDeltaMovement(Vec3.ZERO);
		item.resetFallDistance();
		PocketGlobes.LOG.info("a globe of room {} fell out of {} and was put back at {} {}", item.getItem().get(PocketGlobes.ROOM.get()),
				level.dimension().identifier(), to.dimension().identifier(), BlockPos.containing(at).toShortString());
		tell(server, item, to, BlockPos.containing(at));
		return true;
	}

	/** The room's owner and whoever threw the globe, if online, hear where it was put. */
	private static void tell(MinecraftServer server, ItemEntity item, ServerLevel to, BlockPos at) {
		Integer room = item.getItem().get(PocketGlobes.ROOM.get());
		Set<UUID> who = new LinkedHashSet<>();
		if (room != null) {
			RoomData.get(server).room(Math.abs(room)).flatMap(RoomData.Room::owner).ifPresent(who::add);
		}
		if (item.getOwner() != null) {
			who.add(item.getOwner().getUUID());
		}
		Component line = Component.translatable("pocketglobes.globe.rescued", item.getItem().getHoverName(), at.getX(), at.getY(), at.getZ(),
				com.goldskinmc.pocketglobes.common.portal.Unlinking.dimensionName(to.dimension()));
		for (UUID id : who) {
			ServerPlayer player = server.getPlayerList().getPlayer(id);
			if (player != null) {
				player.sendSystemMessage(line);
			}
		}
	}

	private GlobeSafety() {
	}
}
