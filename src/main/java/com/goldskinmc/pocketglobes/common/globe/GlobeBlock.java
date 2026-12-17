package com.goldskinmc.pocketglobes.common.globe;

import com.goldskinmc.pocketglobes.common.env.RoomEnvData;
import com.goldskinmc.pocketglobes.common.env.RoomEnvServer;
import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.holder.MiniatureFrame;
import com.goldskinmc.pocketglobes.common.holder.RoomHolderBlock;
import com.goldskinmc.pocketglobes.common.room.GlobeCopies;
import com.goldskinmc.pocketglobes.common.room.GlobeRef;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/**
 * A globe placed as a block. Its room is shown live inside the glass (the client's {@code MiniatureRenderer}). Use goes in,
 * whatever is in the hand (owner, Dec 7); sneak + use with an item does what the item does (a block is placed against the
 * globe, a globe swaps), and sneak + use with an empty hand opens the room's settings screen. A globe placed without a room (a
 * fresh one) makes a 14³ room at once.
 */
public final class GlobeBlock extends BaseEntityBlock implements RoomHolderBlock {
	private static final VoxelShape SHAPE = Shapes.block();   // the room's whole section at 1/16
	public static final int DEFAULT_SIZE = com.goldskinmc.pocketglobes.common.room.RoomLayout.SIZE;

	/**
	 * Whether Globe Extensions are joined to it (Dec 12): its model is left out then, and its renderer draws its section's
	 * part of the room's frame and glass with the rest of the assembly ({@code AssemblySection}).
	 */
	public static final net.minecraft.world.level.block.state.properties.BooleanProperty JOINED =
			net.minecraft.world.level.block.state.properties.BooleanProperty.create("joined");

	public GlobeBlock(Properties properties) {
		super(properties);
		registerDefaultState(stateDefinition.any().setValue(JOINED, false));
	}

	@Override
	protected void createBlockStateDefinition(net.minecraft.world.level.block.state.StateDefinition.Builder<net.minecraft.world.level.block.Block, BlockState> builder) {
		builder.add(JOINED);
	}

	@Override
	public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
		return new GlobeBlockEntity(pos, state);
	}

	@Override
	public MiniatureFrame frame(BlockState state) {
		return MiniatureFrame.GLOBE;
	}

	@Override
	protected RenderShape getRenderShape(BlockState state) {
		return RenderShape.MODEL;
	}

	@Override
	protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		return SHAPE;
	}

	@Override
	public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity by, ItemStack stack) {
		super.setPlacedBy(level, pos, state, by, stack);
		if (level instanceof ServerLevel server && level.getBlockEntity(pos) instanceof GlobeBlockEntity globe) {
			int room = globe.check();
			if (room < 0) {
				return;   // its room moved to another globe: it opens nothing
			}
			if (room == 0) {
				makeRoom(server, pos, globe);
			} else if (RoomEnvData.get(server.getServer()).unsettled(room)) {
				RoomEnvData.get(server.getServer()).setBiomeFollows(room, true);
				RoomEnvServer.biomeFrom(server.getServer(), room, level, pos);
			} else if (RoomEnvData.get(server.getServer()).biomeFollows(room)) {
				RoomEnvServer.biomeFrom(server.getServer(), room, level, pos);   // a room that follows takes the biome where it is set down
			}
			RoomData.get(server.getServer()).setHome(globe.room(), GlobeRef.placed(GlobalPos.of(level.dimension(), pos)));
			int quarters = GlobeItem.turnOf(stack);
			if (quarters != 0 && room > 0 && !Rooms.shapeOf(server.getServer(), globe.room()).single()) {
				com.goldskinmc.pocketglobes.common.swap.RoomTurn.turn(server.getServer(), globe.room(), quarters);
			}
			Assemblies.unfold(server, pos, globe.room(), Rooms.shapeOf(server.getServer(), globe.room()));
			if (by instanceof Player player) {
				RoomData.get(server.getServer()).claim(globe.room(), player.getUUID());   // the first to set it down owns it
			}
			// renamed on an anvil: the room takes the name (the globe's item then carries it, as from the screen)
			net.minecraft.network.chat.Component custom = stack.get(net.minecraft.core.component.DataComponents.CUSTOM_NAME);
			if (custom != null && globe.room() > 0
					&& (!(by instanceof ServerPlayer p) || com.goldskinmc.pocketglobes.common.settings.RoomSettings.canEdit(p, globe.room()))) {
				com.goldskinmc.pocketglobes.common.settings.RoomSettings.rename(server.getServer(), globe.room(), custom.getString());
			}
		}
	}

	/** A 14³ room for a placed globe holding none, in the biome where it stands. */
	public static void makeRoom(ServerLevel level, BlockPos pos, GlobeBlockEntity globe) {
		globe.setRoom(Rooms.create(level.getServer(), DEFAULT_SIZE).id(), 0);
		RoomEnvServer.biomeFrom(level.getServer(), globe.room(), level, pos);   // first set down: the biome here
		RoomEnvData.get(level.getServer()).setBiomeFollows(globe.room(), true);   // and wherever it is set down, until a compass holds it
	}

	@Override
	protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand,
			BlockHitResult hit) {
		if (com.goldskinmc.pocketglobes.common.portal.GlobeLinkItem.is(stack)) {
			return InteractionResult.PASS;   // a Globe Link has every use on a globe, and never starts an entry
		}
		if (com.goldskinmc.pocketglobes.common.settings.RoomSettings.opens(stack)) {
			return openSettings(level, pos, player, stack);   // a clock or compass: the room's settings, or holding its sky or biome
		}
		// the game asks the block first unless the player sneaks with something in hand: then the item has the use
		return player.isSecondaryUseActive() ? InteractionResult.TRY_WITH_EMPTY_HAND : enter(level, pos, player);
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		return enter(level, pos, player);   // sneaking too, as a chest opens to a sneaking player with an empty hand
	}

	private static InteractionResult openSettings(Level level, BlockPos pos, Player player, ItemStack stack) {
		if (level instanceof ServerLevel server && player instanceof ServerPlayer serverPlayer && level.getBlockEntity(pos) instanceof GlobeBlockEntity globe) {
			int room = globe.check();
			if (room > 0) {
				com.goldskinmc.pocketglobes.common.settings.GlobeCapture.use(serverPlayer, room, stack);
			} else if (room < 0) {
				serverPlayer.sendOverlayMessage(GlobeCopies.refusal(room));
			}
		}
		return InteractionResult.SUCCESS;
	}

	private static InteractionResult enter(Level level, BlockPos pos, Player player) {
		if (!(level.getBlockEntity(pos) instanceof GlobeBlockEntity globe)) {
			return InteractionResult.PASS;
		}
		if (level instanceof ServerLevel server && player instanceof ServerPlayer serverPlayer) {
			int room = globe.check();
			if (room < 0) {
				serverPlayer.sendOverlayMessage(GlobeCopies.refusal(room));
				return InteractionResult.SUCCESS;
			}
			if (room == 0) {
				// a globe whose room was deleted is a fresh globe: used, it makes its room as one set down does
				makeRoom(server, pos, globe);
				RoomData.get(server.getServer()).setHome(globe.room(), GlobeRef.placed(GlobalPos.of(level.dimension(), pos)));
				RoomData.get(server.getServer()).claim(globe.room(), player.getUUID());
			}
			Rooms.zoomInto(serverPlayer, GlobalPos.of(level.dimension(), pos), globe.bounds().getCenter(), globe.room());
		}
		return InteractionResult.SUCCESS;
	}

	public static boolean isGlobe(BlockState state) {
		return state.is(PocketGlobes.GLOBE.get());
	}
}
