package com.goldskinmc.pocketglobes.common.portal;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.globe.GlobeBlock;
import com.goldskinmc.pocketglobes.common.globe.GlobeBlockEntity;
import com.goldskinmc.pocketglobes.common.room.GlobeRef;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.settings.ServerConfig;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import org.jspecify.annotations.Nullable;

/**
 * Unlinking a portal pair (owner, Dec 15; since Dec 17 by sneak-using a free Globe Link on an end, which is not used up):
 * unlinked, both ends go back to plain globes and the Globe
 * Link is not returned. Ends set down and loaded turn at once, each with a new empty room named as the end was; the others
 * when next seen (set down and loaded, carried, lying about, in a frame or a creature's hand) turn into plain globes, named
 * ones with a new empty room of their name (from the pair's record, else the item's name), others fresh. A pair
 * may not be relinked: the Link refuses portal globes. Who may unlink follows {@code settings_editors} (everyone; owner: either
 * of the pair's makers, and operators; operators), and only where the player may use the globe's block.
 */
public final class Unlinking {
	/** How near a player must stand to the globe they unlink. */
	private static final double REACH = 8;
	/** For tests: the key of the last refusal, or empty. */
	public static volatile String lastRefusal = "";

	private Unlinking() {
	}

	/**
	 * A free Globe Link used on a portal globe (owner, Dec 17; the screen is gone): who it is linked with, where, and who made
	 * the pair, in chat. Sneak-use unlinks ({@link #unlink}).
	 */
	public static void report(ServerPlayer player, BlockPos pos) {
		ServerLevel level = player.level();
		if (!(level.getBlockEntity(pos) instanceof PortalGlobeBlockEntity end) || end.link() == null) {
			return;
		}
		MinecraftServer server = level.getServer();
		PortalData data = PortalData.get(server);
		PortalLink link = end.link();
		String partnerName = data.name(link.partner());
		Component partner = partnerName.isEmpty() ? Component.translatable("pocketglobes.unlink.unnamed") : Component.literal(partnerName);
		List<UUID> makers = data.owners(link.pair());
		Component made = makers.isEmpty() ? Component.translatable("pocketglobes.unlink.makers_unknown")
				: Component.literal(String.join(" and ", makers.stream().map(u -> nameOf(server, u)).toList()));
		Optional<GlobalPos> there = data.end(link.partner());
		// the partner's place only for the pair's makers and operators (owner, Dec 17); others see its name and makers
		boolean seesPlace = player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER) || data.isOwner(link.pair(), player.getUUID());
		Component line;
		if (!seesPlace) {
			line = Component.translatable("pocketglobes.unlink.report_hidden", partner, made);
		} else {
			line = there.map(p -> (Component) Component.translatable("pocketglobes.unlink.report", partner,
					p.pos().getX() + ", " + p.pos().getY() + ", " + p.pos().getZ(), dimensionName(p.dimension()), made))
					.orElseGet(() -> Component.translatable("pocketglobes.unlink.report_away", partner, made));
		}
		player.sendSystemMessage(line);
		lastReport = line.getString();
		player.sendSystemMessage(Component.translatable("pocketglobes.unlink.hint").withStyle(net.minecraft.ChatFormatting.GRAY));
		reports++;
	}

	/** For tests: reports given, and the last one's text. */
	public static int reports;
	public static volatile String lastReport = "";

	/** A dimension by its plain name: "the Overworld", "the Nether", "the End", "a pocket room", else its path in words. */
	public static Component dimensionName(net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension) {
		net.minecraft.resources.Identifier id = dimension.identifier();
		String key = "pocketglobes.dimension." + id.getNamespace() + "." + id.getPath();
		String words = id.getPath().replace('_', ' ');
		return Component.translatableWithFallback(key, words.isEmpty() ? id.toString() : Character.toUpperCase(words.charAt(0)) + words.substring(1));
	}

	static String nameOf(MinecraftServer server, UUID id) {
		ServerPlayer online = server.getPlayerList().getPlayer(id);
		if (online != null) {
			return online.getScoreboardName();
		}
		return server.services().nameToIdCache().get(id).map(n -> n.name()).orElse(id.toString().substring(0, 8));
	}

	/** Why the player may not unlink this end now (a translation key), or null. */
	private static @Nullable String refusal(ServerPlayer player, BlockPos pos, PortalGlobeBlockEntity end) {
		MinecraftServer server = player.level().getServer();
		PortalLink link = end.link();
		if (link == null || !PortalData.get(server).exists(link.pair())) {
			return "pocketglobes.unlink.refused.gone";
		}
		boolean operator = player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
		boolean allowed = switch (ServerConfig.editors()) {
			case EVERYONE -> true;
			case OPERATORS -> operator;
			case OWNER -> operator || PortalData.get(server).isOwner(link.pair(), player.getUUID());
		};
		if (!allowed) {
			return "pocketglobes.unlink.refused.owner";
		}
		if (!PortalTravel.mayUse(player, player.level(), pos)) {
			return "pocketglobes.unlink.refused.protected";
		}
		if (PortalTravel.pairInUse(link.pair())) {
			return "pocketglobes.unlink.refused.in_use";
		}
		return null;
	}

	/** A free Globe Link used sneaking on the portal globe at {@code pos}: the pair is unlinked, if the player may. */
	public static void unlink(ServerPlayer player, BlockPos pos) {
		ServerLevel level = player.level();
		if (player.position().distanceTo(net.minecraft.world.phys.Vec3.atCenterOf(pos)) > REACH || !(level.getBlockEntity(pos) instanceof PortalGlobeBlockEntity end)
				|| end.link() == null) {
			return;
		}
		String why = refusal(player, pos, end);
		if (why != null) {
			lastRefusal = why;
			player.sendOverlayMessage(Component.translatable(why));
			return;
		}
		lastRefusal = "";
		MinecraftServer server = level.getServer();
		PortalData data = PortalData.get(server);
		PortalLink link = end.link();
		List<UUID> owner = data.owners(link.pair());
		Optional<GlobalPos> partner = data.end(link.partner());
		data.unlink(link.pair());
		revertPlaced(level, pos, end);
		partner.ifPresent(p -> {
			ServerLevel there = server.getLevel(p.dimension());
			if (there != null && there.isLoaded(p.pos()) && there.getBlockEntity(p.pos()) instanceof PortalGlobeBlockEntity other
					&& other.link() != null && other.link().pair() == link.pair()) {
				revertPlaced(there, p.pos(), other);
			}
		});
		player.sendOverlayMessage(Component.translatable("pocketglobes.unlink.done"));
		PocketGlobes.LOG.info("{} unlinked portal pair {} (made by {})", player.getScoreboardName(), link.pair(), owner.isEmpty() ? "nobody" : owner);
	}

	/** A set-down end of an unlinked pair turned into a plain globe, with a new empty room named as the end was. */
	public static void revertPlaced(ServerLevel level, BlockPos pos, PortalGlobeBlockEntity end) {
		String name = end.link() == null ? "" : PortalData.get(level.getServer()).name(end.link());
		if (name.isEmpty()) {
			name = roomName(end.components().get(DataComponents.ITEM_NAME));
		}
		Optional<UUID> owner = Optional.empty();
		level.setBlock(pos, PocketGlobes.GLOBE.get().defaultBlockState(), Block.UPDATE_ALL | Block.UPDATE_SKIP_BLOCK_ENTITY_SIDEEFFECTS);
		if (level.getBlockEntity(pos) instanceof GlobeBlockEntity globe) {
			GlobeBlock.makeRoom(level, pos, globe);
			RoomData rooms = RoomData.get(level.getServer());
			rooms.setHome(globe.room(), GlobeRef.placed(GlobalPos.of(level.dimension(), pos)));
			if (!name.isEmpty()) {
				rooms.setName(globe.room(), name);
			}
		}
		GlobeLinking.sound(level, pos, SoundEvents.AMETHYST_BLOCK_BREAK, SoundSource.BLOCKS, 1.0F, 1.0F);   // the pair broken (owner, Dec 17)
		level.sendParticles(ParticleTypes.REVERSE_PORTAL, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, 30, 0.4, 0.4, 0.4, 0.05);
	}

	/** The room name a linked globe's end carries ("Portal Globe: Alpha"), or empty for an end named by its pair. */
	private static String roomName(@Nullable Component itemName) {
		if (itemName != null && itemName.getContents() instanceof TranslatableContents t && t.getKey().equals("item.pocketglobes.portal_globe.named")
				&& t.getArgs().length == 1) {
			Object arg = t.getArgs()[0];
			return arg instanceof Component c ? c.getString() : String.valueOf(arg);
		}
		return "";
	}

	/** A portal globe item of an unlinked pair as the fresh globe it turns into, or null for any other stack. */
	public static @Nullable ItemStack plain(MinecraftServer server, ItemStack stack) {
		PortalLink link = stack.get(PocketGlobes.PORTAL.get());
		if (link == null || !PortalData.get(server).isUnlinked(link.pair())) {
			return null;
		}
		ItemStack globe = new ItemStack(PocketGlobes.GLOBE_ITEM.get(), stack.getCount());
		String name = PortalData.get(server).name(link);
		if (name.isEmpty()) {
			name = roomName(stack.get(DataComponents.ITEM_NAME));
		}
		if (!name.isEmpty()) {
			// a named end: a new empty room of that name, made now, so the globe carries its name (set down, it takes the biome there)
			int room = com.goldskinmc.pocketglobes.common.room.Rooms.create(server, GlobeBlock.DEFAULT_SIZE).id();
			RoomData.get(server).setName(room, name);
			globe.set(PocketGlobes.ROOM.get(), room);
			com.goldskinmc.pocketglobes.common.settings.RoomSettings.name(globe, room, name);
		}
		return globe;
	}
}
