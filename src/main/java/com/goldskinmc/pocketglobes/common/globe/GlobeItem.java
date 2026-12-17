package com.goldskinmc.pocketglobes.common.globe;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.env.RoomEnvServer;
import com.goldskinmc.pocketglobes.common.room.GlobeCopies;
import com.goldskinmc.pocketglobes.common.room.RoomShape;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import com.goldskinmc.pocketglobes.common.swap.SwapGesture;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;

/**
 * The globe as an item: used on a block it is placed; sneak + use on a block shows, then makes, a swap ({@link SwapGesture});
 * used in the air it is shaken, as a snow globe is: snow in its room for a while, seen in the miniature in the hand.
 */
public final class GlobeItem extends BlockItem {
	/** Ticks between shakes. */
	public static final int SHAKE_COOLDOWN = 20;
	/** How long a shake's snow falls: a few seconds, as a snow globe's. */
	public static final int SHAKE_TICKS = 200;

	public GlobeItem(Block block, Properties properties) {
		super(block, properties);
	}

	/** Globes carried are brought up to date once their room moved or went ({@link GlobeCopies}). */
	@Override
	public void inventoryTick(ItemStack stack, ServerLevel level, net.minecraft.world.entity.Entity owner, net.minecraft.world.entity.@org.jspecify.annotations.Nullable EquipmentSlot slot) {
		super.inventoryTick(stack, level, owner, slot);
		if (owner.tickCount % 20 == 0) {
			GlobeCopies.check(level.getServer(), stack);
			shapeOn(level.getServer(), stack);
		}
	}

	/** Keeps a carried globe's shape component the room's own: the client draws the ghost outline and checks placing by it. */
	public static void shapeOn(net.minecraft.server.MinecraftServer server, ItemStack stack) {
		Integer room = stack.get(PocketGlobes.ROOM.get());
		RoomShape shape = room == null || room <= 0 ? RoomShape.SINGLE : Rooms.shapeOf(server, room);
		java.util.List<Integer> want = shape.single() ? null : java.util.Arrays.stream(shape.sections()).boxed().toList();
		if (!java.util.Objects.equals(want, stack.get(PocketGlobes.SHAPE.get()))) {
			if (want == null) {
				stack.remove(PocketGlobes.SHAPE.get());
			} else {
				stack.set(PocketGlobes.SHAPE.get(), want);
			}
		}
	}

	/** A globe item's room shape: the room's own on the server, the item's component on the client. */
	public static RoomShape shapeOf(Level level, ItemStack stack) {
		Integer room = stack.get(PocketGlobes.ROOM.get());
		if (room == null || room <= 0) {
			return RoomShape.SINGLE;
		}
		if (level instanceof ServerLevel server) {
			return Rooms.shapeOf(server.getServer(), room);
		}
		java.util.List<Integer> sections = stack.get(PocketGlobes.SHAPE.get());
		return sections == null || sections.isEmpty() ? RoomShape.SINGLE : RoomShape.of(sections.stream().mapToInt(Integer::intValue).toArray());
	}

	/** The quarter turns a folded globe is set down with (scroll while its ghost outline shows, Dec 14). */
	public static int turnOf(ItemStack stack) {
		Integer q = stack.get(PocketGlobes.TURN.get());
		return q == null ? 0 : Math.floorMod(q, 4);
	}

	/** The shape a folded globe takes when set down: its room's, turned as the player chose. */
	public static RoomShape placedShape(Level level, ItemStack stack) {
		return shapeOf(level, stack).turned(turnOf(stack));
	}

	/** The server's side of a scroll: the folded globe in the player's hand is set down with this many quarter turns. */
	public static void turnHeld(ServerPlayer player, int quarters) {
		for (net.minecraft.world.InteractionHand hand : net.minecraft.world.InteractionHand.values()) {
			ItemStack stack = player.getItemInHand(hand);
			if (stack.getItem() instanceof GlobeItem && shapeOf(player.level(), stack).count() > 1) {
				int q = Math.floorMod(quarters, 4);
				if (q == 0) {
					stack.remove(PocketGlobes.TURN.get());
				} else {
					stack.set(PocketGlobes.TURN.get(), q);
				}
				return;
			}
		}
	}

	/** A folded room is set down whole or not at all: every section's place must be free. */
	@Override
	protected boolean canPlace(net.minecraft.world.item.context.BlockPlaceContext context, net.minecraft.world.level.block.state.BlockState state) {
		if (!super.canPlace(context, state)) {
			return false;
		}
		RoomShape shape = placedShape(context.getLevel(), context.getItemInHand());
		if (shape.single()) {
			return true;
		}
		java.util.List<net.minecraft.core.BlockPos> blocked = Assemblies.blocked(context.getLevel(), context.getClickedPos(), shape, context.getPlayer());
		if (!blocked.isEmpty() && context.getPlayer() instanceof ServerPlayer player) {
			player.sendOverlayMessage(net.minecraft.network.chat.Component.translatable("pocketglobes.globe.refused.no_room", shape.count()));
		}
		return blocked.isEmpty();
	}

	/**
	 * "Room 12, 14×14×14", or for a joined room its box and sections ("Room 1, 30×14×14, 2 sections"; not a box: "Room 3,
	 * 3 sections, up to 30×14×30"), as the settings screen gave it (owner, Dec 17).
	 */
	public static net.minecraft.network.chat.MutableComponent roomLine(int room, java.util.@org.jspecify.annotations.Nullable List<Integer> sections) {
		com.goldskinmc.pocketglobes.common.room.RoomShape shape = sections == null || sections.size() <= 1 ? null
				: com.goldskinmc.pocketglobes.common.room.RoomShape.of(sections.stream().mapToInt(Integer::intValue).toArray());
		int sx = shape == null ? 1 : shape.spanX(), sy = shape == null ? 1 : shape.spanY(), sz = shape == null ? 1 : shape.spanZ();
		int n = shape == null ? 1 : shape.count();
		int x = 16 * sx - 2, y = 16 * sy - 2, z = 16 * sz - 2;
		net.minecraft.network.chat.Component size = n <= 1 ? net.minecraft.network.chat.Component.translatable("pocketglobes.room.size.one", x, y, z)
				: net.minecraft.network.chat.Component.translatable(n == sx * sy * sz ? "pocketglobes.room.size.box" : "pocketglobes.room.size.shaped", x, y, z, n);
		return net.minecraft.network.chat.Component.translatable("pocketglobes.room.line", room, size);
	}

	@Override
	public void appendHoverText(ItemStack stack, TooltipContext context, net.minecraft.world.item.component.TooltipDisplay display,
			java.util.function.Consumer<net.minecraft.network.chat.Component> out, net.minecraft.world.item.TooltipFlag flag) {
		super.appendHoverText(stack, context, display, out, flag);
		Integer room = stack.get(PocketGlobes.ROOM.get());
		if (room != null && room > 0) {
			out.accept(roomLine(room, stack.get(PocketGlobes.SHAPE.get())).withStyle(net.minecraft.ChatFormatting.GRAY));
		}
		com.goldskinmc.pocketglobes.common.settings.Held held = stack.get(PocketGlobes.HELD.get());
		if (held != null && held.time() >= 0) {
			out.accept(net.minecraft.network.chat.Component.translatable(held.running() ? "item.pocketglobes.globe.own_sky" : "item.pocketglobes.globe.holds_sky",
					com.goldskinmc.pocketglobes.common.settings.GlobeCapture.time(held.time()),
					net.minecraft.network.chat.Component.translatable("pocketglobes.settings.weather." + held.weather())).withStyle(net.minecraft.ChatFormatting.BLUE));
		}
		if (held != null && !held.biome().isEmpty()) {
			net.minecraft.resources.Identifier id = net.minecraft.resources.Identifier.tryParse(held.biome());
			if (id != null) {
				out.accept(net.minecraft.network.chat.Component.translatable("item.pocketglobes.globe.holds_biome", com.goldskinmc.pocketglobes.common.settings.GlobeCapture
						.biomeName(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.BIOME, id))).withStyle(net.minecraft.ChatFormatting.BLUE));
			}
		}
		out.accept(net.minecraft.network.chat.Component.translatable("item.pocketglobes.globe.capture_hint").withStyle(net.minecraft.ChatFormatting.GRAY));
		java.util.List<Integer> sections = stack.get(PocketGlobes.SHAPE.get());
		if (sections != null && sections.size() > 1) {
			out.accept(net.minecraft.network.chat.Component.translatable("item.pocketglobes.globe.folded", sections.size())
					.withStyle(net.minecraft.ChatFormatting.GRAY));
		}
	}

	@Override
	public InteractionResult useOn(UseOnContext context) {
		if (context.getPlayer() == null || !context.getPlayer().isSecondaryUseActive()) {
			return super.useOn(context);
		}
		if (context.getPlayer() instanceof ServerPlayer player) {
			SwapGesture.use(player, context.getHand(), context.getClickedPos());
		}
		return InteractionResult.SUCCESS;
	}

	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		ItemStack stack = player.getItemInHand(hand);
		Integer room = stack.get(PocketGlobes.ROOM.get());
		if (level instanceof ServerLevel server && room != null && room > 0) {
			room = GlobeCopies.check(server.getServer(), stack);
		}
		if (room != null && room < 0) {
			if (player instanceof ServerPlayer serverPlayer) {
				serverPlayer.sendOverlayMessage(GlobeCopies.refusal(room));
			}
			return InteractionResult.SUCCESS;
		}
		if (room == null || room == 0) {
			return InteractionResult.PASS;   // a globe with no room yet: nothing inside to shake
		}
		if (level instanceof ServerLevel server) {
			RoomEnvServer.shake(server.getServer(), room, SHAKE_TICKS);
			level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.PLAYERS, 0.8F, 1.6F);
			level.playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.POWDER_SNOW_STEP, SoundSource.PLAYERS, 0.6F, 1.2F);
		}
		player.getCooldowns().addCooldown(stack, SHAKE_COOLDOWN);
		return InteractionResult.SUCCESS;
	}
}
