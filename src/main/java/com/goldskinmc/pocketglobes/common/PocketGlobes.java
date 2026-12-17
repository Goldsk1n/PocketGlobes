package com.goldskinmc.pocketglobes.common;

import com.goldskinmc.pocketglobes.common.globe.GlobeBlock;
import com.goldskinmc.pocketglobes.common.globe.GlobeBlockEntity;
import com.goldskinmc.pocketglobes.common.globe.GlobeItem;
import com.goldskinmc.pocketglobes.common.room.RoomShellBlock;
import com.mojang.serialization.Codec;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The mod's constants and content, shared by the loaders. */
public final class PocketGlobes {
	public static final String ID = "pocketglobes";
	public static final Logger LOG = LoggerFactory.getLogger("Pocket Globes");
	public static Platform platform;

	/** The pocket dimension every room lives in. */
	public static final ResourceKey<Level> POCKET = ResourceKey.create(Registries.DIMENSION, id("pocket"));

	public static final Ref<Block> GLOBE = new Ref<>();
	public static final Ref<Block> ROOM_WALL = new Ref<>();
	public static final Ref<Block> ROOM_FLOOR = new Ref<>();
	/** The room's frame: its posts and rails, the globe's wood, as blocks (since the move to 1/16, Dec 11). */
	public static final Ref<Block> ROOM_FRAME = new Ref<>();
	public static final Ref<Item> GLOBE_ITEM = new Ref<>();
	/** Portal globes (Dec 11, first slice): made in linked pairs; each shows the place round the other and leads there. */
	public static final Ref<Block> PORTAL_GLOBE = new Ref<>();
	public static final Ref<Block> GLOBE_EXTENSION = new Ref<>();
	public static final Ref<Item> GLOBE_EXTENSION_ITEM = new Ref<>();
	public static final Ref<BlockEntityType<com.goldskinmc.pocketglobes.common.globe.GlobeExtensionBlockEntity>> GLOBE_EXTENSION_ENTITY = new Ref<>();
	public static final Ref<Item> PORTAL_GLOBE_ITEM = new Ref<>();
	public static final Ref<BlockEntityType<com.goldskinmc.pocketglobes.common.portal.PortalGlobeBlockEntity>> PORTAL_GLOBE_ENTITY = new Ref<>();
	/** Which end of which pair a portal globe is. */
	public static final Ref<DataComponentType<com.goldskinmc.pocketglobes.common.portal.PortalLink>> PORTAL = new Ref<>();
	/** Keeps a live portal view's partner loaded and ticking while someone stands near the globe showing it ({@code PortalWatch}). */
	public static final Ref<TicketType> PORTAL_TICKET = new Ref<>();
	/** The Globe Link (Dec 15): binds to one empty globe, then turns it and a second into a portal pair. */
	public static final Ref<Item> GLOBE_LINK_ITEM = new Ref<>();
	/** The globe a Globe Link is bound to. */
	public static final Ref<DataComponentType<com.goldskinmc.pocketglobes.common.portal.LinkBinding>> LINK = new Ref<>();
	/** Loads a bound globe and both rooms for a moment while a Link makes a pair. */
	public static final Ref<TicketType> LINK_TICKET = new Ref<>();
	public static final Ref<BlockEntityType<GlobeBlockEntity>> GLOBE_ENTITY = new Ref<>();
	/** The room a globe item opens: only an id, never the room's contents. */
	public static final Ref<DataComponentType<Integer>> ROOM = new Ref<>();
	/** On a globe item: what its room holds, for the tooltip. */
	public static final Ref<DataComponentType<com.goldskinmc.pocketglobes.common.settings.Held>> HELD = new Ref<>();
	/** A folded globe's room shape (its sections, packed), for the client's ghost outline and placing check. */
	public static final Ref<DataComponentType<java.util.List<Integer>>> SHAPE = new Ref<>();
	/** Quarter turns clockwise a folded room's globe will be set down with (Dec 14; 0 to 3, absent for none). */
	public static final Ref<DataComponentType<Integer>> TURN = new Ref<>();
	/** Which copy of its room's globe a globe item is (0 when never recovered): only the latest opens the room. */
	public static final Ref<DataComponentType<Integer>> COPY = new Ref<>();
	/**
	 * Which globe this is, given the first time someone goes in through it ({@code GlobeTrail}): the way out of a room follows
	 * this globe wherever it is taken (owner, Dec 10). A copy made in creative keeps the same id.
	 */
	public static final Ref<DataComponentType<java.util.UUID>> GLOBE_ID = new Ref<>();
	/** Keeps a reached room loaded and ticking; never saved, worked out again each second ({@code Rooms.tick}). */
	public static final Ref<TicketType> ROOM_TICKET = new Ref<>();
	/** Keeps the chunks round a globe loaded (not ticking) while someone inside its room sees them ({@code OutsideWatch}). */
	public static final Ref<TicketType> OUTSIDE_TICKET = new Ref<>();
	/**
	 * Runs the chunks round a globe while someone is inside its room, as a player standing there would (server option
	 * {@code outside_simulation}): blocks, block entities and creatures tick, and the dimension keeps running. It spawns
	 * nothing: natural spawning needs a player nearby.
	 */
	public static final Ref<TicketType> OUTSIDE_SIM_TICKET = new Ref<>();

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(ID, path);
	}

	/**
	 * How a loader registers into a vanilla registry. Values come as suppliers, made only when the loader calls them: NeoForge
	 * refuses an {@code Item} built before its registry's {@code RegisterEvent}.
	 */
	public interface Registrar {
		<T> void register(ResourceKey<? extends Registry<T>> registry, Identifier id, Supplier<T> value);
	}

	/** Holds a registered value once its registry made it. */
	public static final class Ref<T> {
		private T value;

		public T get() {
			if (value == null) {
				throw new IllegalStateException("not registered yet");
			}
			return value;
		}

		T set(T value) {
			this.value = value;
			return value;
		}
	}

	public static void register(Registrar registrar) {
		registrar.register(Registries.DATA_COMPONENT_TYPE, id("room"), () -> ROOM.set(DataComponentType.<Integer>builder()
				.persistent(Codec.INT).networkSynchronized(ByteBufCodecs.VAR_INT).build()));
		registrar.register(Registries.DATA_COMPONENT_TYPE, id("shape"), () -> SHAPE.set(DataComponentType.<java.util.List<Integer>>builder()
				.persistent(Codec.INT.listOf()).networkSynchronized(ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list(com.goldskinmc.pocketglobes.common.globe.Assemblies.MAX_REACHABLE))).build()));
		registrar.register(Registries.DATA_COMPONENT_TYPE, id("held"), () -> HELD.set(DataComponentType.<com.goldskinmc.pocketglobes.common.settings.Held>builder()
				.persistent(com.goldskinmc.pocketglobes.common.settings.Held.CODEC).networkSynchronized(com.goldskinmc.pocketglobes.common.settings.Held.STREAM_CODEC).build()));
		registrar.register(Registries.DATA_COMPONENT_TYPE, id("turn"), () -> TURN.set(DataComponentType.<Integer>builder()
				.persistent(Codec.intRange(0, 3)).networkSynchronized(ByteBufCodecs.VAR_INT).build()));
		registrar.register(Registries.DATA_COMPONENT_TYPE, id("copy"), () -> COPY.set(DataComponentType.<Integer>builder()
				.persistent(Codec.INT).networkSynchronized(ByteBufCodecs.VAR_INT).build()));
		registrar.register(Registries.DATA_COMPONENT_TYPE, id("globe_id"), () -> GLOBE_ID.set(DataComponentType.<java.util.UUID>builder()
				.persistent(net.minecraft.core.UUIDUtil.CODEC).networkSynchronized(net.minecraft.core.UUIDUtil.STREAM_CODEC).build()));
		// Keeps the pocket level active too: with no player there, a level without such a ticket stops ticking entities and
		// block entities after 300 ticks (ServerLevel.emptyTime), and rooms reached only by globes would stand still
		registrar.register(Registries.TICKET_TYPE, id("room"), () -> ROOM_TICKET.set(new TicketType(0L,
				TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION | TicketType.FLAG_KEEP_DIMENSION_ACTIVE)));
		registrar.register(Registries.DATA_COMPONENT_TYPE, id("portal"), () -> PORTAL.set(DataComponentType.<com.goldskinmc.pocketglobes.common.portal.PortalLink>builder()
				.persistent(com.goldskinmc.pocketglobes.common.portal.PortalLink.CODEC)
				.networkSynchronized(com.goldskinmc.pocketglobes.common.portal.PortalLink.STREAM_CODEC).build()));
		registrar.register(Registries.DATA_COMPONENT_TYPE, id("link"), () -> LINK.set(DataComponentType.<com.goldskinmc.pocketglobes.common.portal.LinkBinding>builder()
				.persistent(com.goldskinmc.pocketglobes.common.portal.LinkBinding.CODEC)
				.networkSynchronized(com.goldskinmc.pocketglobes.common.portal.LinkBinding.STREAM_CODEC).build()));
		registrar.register(Registries.TICKET_TYPE, id("link"), () -> LINK_TICKET.set(new TicketType(120L, TicketType.FLAG_LOADING)));
		registrar.register(Registries.TICKET_TYPE, id("portal"), () -> PORTAL_TICKET.set(new TicketType(0L,
				TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION | TicketType.FLAG_KEEP_DIMENSION_ACTIVE)));
		registrar.register(Registries.TICKET_TYPE, id("outside"), () -> OUTSIDE_TICKET.set(new TicketType(0L, TicketType.FLAG_LOADING)));
		registrar.register(Registries.TICKET_TYPE, id("outside_simulation"), () -> OUTSIDE_SIM_TICKET.set(new TicketType(0L,
				TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION | TicketType.FLAG_KEEP_DIMENSION_ACTIVE)));

		// Breaks as easily as glass, but stands blasts as obsidian does (its room must not be lost to a creeper)
		block(registrar, "globe", GLOBE, GlobeBlock::new, BlockBehaviour.Properties.of().mapColor(MapColor.NONE).strength(0.4F, 1200.0F)
				.sound(SoundType.GLASS).noOcclusion().pushReaction(PushReaction.IMMOVEABLE));
		// The shell: walls and roof of invisible glass (solid: attachments hang on it), an unbreakable floor under the room
		block(registrar, "room_wall", ROOM_WALL, p -> new RoomShellBlock(p, RoomShellBlock.Kind.GLASS), BlockBehaviour.Properties.of().mapColor(MapColor.NONE)
				.strength(-1.0F, 3_600_000.0F).noLootTable().noOcclusion().forceSolidOn().pushReaction(PushReaction.IMMOVEABLE).isValidSpawn((s, l, p, e) -> false));
		block(registrar, "room_floor", ROOM_FLOOR, p -> new RoomShellBlock(p, RoomShellBlock.Kind.FLOOR), BlockBehaviour.Properties.of().mapColor(MapColor.WOOD)
				.strength(-1.0F, 3_600_000.0F).noLootTable().pushReaction(PushReaction.IMMOVEABLE).isValidSpawn((s, l, p, e) -> false));
		block(registrar, "room_frame", ROOM_FRAME, p -> new RoomShellBlock(p, RoomShellBlock.Kind.FRAME), BlockBehaviour.Properties.of().mapColor(MapColor.WOOD)
				.strength(-1.0F, 3_600_000.0F).noLootTable().forceSolidOn().sound(SoundType.WOOD).pushReaction(PushReaction.IMMOVEABLE)
				.isValidSpawn((s, l, p, e) -> false));

		registrar.register(Registries.ITEM, id("globe"), () -> GLOBE_ITEM.set(new GlobeItem(GLOBE.get(),
				new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id("globe"))).useBlockDescriptionPrefix().stacksTo(1))));
		registrar.register(Registries.BLOCK_ENTITY_TYPE, id("globe"), () -> GLOBE_ENTITY.set(new BlockEntityType<>(GlobeBlockEntity::new, Set.of(GLOBE.get()))));

		// A Globe Extension: one more section for the room of the globe it is set against (Dec 12); as sturdy as the globe
		block(registrar, "globe_extension", GLOBE_EXTENSION, com.goldskinmc.pocketglobes.common.globe.GlobeExtensionBlock::new, BlockBehaviour.Properties.of()
				.mapColor(MapColor.NONE).strength(0.4F, 1200.0F).sound(SoundType.GLASS).noOcclusion().pushReaction(PushReaction.IMMOVEABLE));
		registrar.register(Registries.ITEM, id("globe_extension"), () -> GLOBE_EXTENSION_ITEM.set(new com.goldskinmc.pocketglobes.common.globe.GlobeExtensionItem(
				GLOBE_EXTENSION.get(), new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id("globe_extension"))).useBlockDescriptionPrefix())));
		registrar.register(Registries.BLOCK_ENTITY_TYPE, id("globe_extension"), () -> GLOBE_EXTENSION_ENTITY.set(new BlockEntityType<>(
				com.goldskinmc.pocketglobes.common.globe.GlobeExtensionBlockEntity::new, Set.of(GLOBE_EXTENSION.get()))));

		block(registrar, "portal_globe", PORTAL_GLOBE, com.goldskinmc.pocketglobes.common.portal.PortalGlobeBlock::new, BlockBehaviour.Properties.of()
				.mapColor(MapColor.NONE).strength(0.4F, 1200.0F).sound(SoundType.GLASS).noOcclusion().pushReaction(PushReaction.IMMOVEABLE));
		registrar.register(Registries.ITEM, id("portal_globe"), () -> PORTAL_GLOBE_ITEM.set(new com.goldskinmc.pocketglobes.common.portal.PortalGlobeItem(PORTAL_GLOBE.get(),
				new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id("portal_globe"))).useBlockDescriptionPrefix().stacksTo(1))));
		registrar.register(Registries.ITEM, id("globe_link"), () -> GLOBE_LINK_ITEM.set(new com.goldskinmc.pocketglobes.common.portal.GlobeLinkItem(
				new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id("globe_link"))).stacksTo(16))));
		// Our creative tab (Dec 15): the globe, its extension and the Globe Link (portal globes come only from a Link)
		registrar.register(Registries.CREATIVE_MODE_TAB, id("pocket_globes"), () -> platform.creativeTab()
				.title(net.minecraft.network.chat.Component.translatable("itemGroup.pocketglobes"))
				.icon(() -> new net.minecraft.world.item.ItemStack(GLOBE_ITEM.get()))
				.displayItems((parameters, out) -> {
					out.accept(GLOBE_ITEM.get());
					out.accept(GLOBE_EXTENSION_ITEM.get());
					out.accept(GLOBE_LINK_ITEM.get());
				}).build());
		registrar.register(Registries.BLOCK_ENTITY_TYPE, id("portal_globe"), () -> PORTAL_GLOBE_ENTITY.set(new BlockEntityType<>(
				com.goldskinmc.pocketglobes.common.portal.PortalGlobeBlockEntity::new, Set.of(PORTAL_GLOBE.get()))));
	}

	private static void block(Registrar registrar, String name, Ref<Block> ref, Function<BlockBehaviour.Properties, Block> factory,
			BlockBehaviour.Properties properties) {
		registrar.register(Registries.BLOCK, id(name), () -> ref.set(factory.apply(properties.setId(ResourceKey.create(Registries.BLOCK, id(name))))));
	}

	private PocketGlobes() {
	}
}
