package com.goldskinmc.pocketglobes.common.globe;

import com.goldskinmc.pocketglobes.common.env.RoomEnvCommands;
import com.goldskinmc.pocketglobes.common.env.RoomEnvData;
import com.goldskinmc.pocketglobes.common.env.RoomEnvServer;
import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.holder.MiniatureFrame;
import com.goldskinmc.pocketglobes.common.holder.RoomHolderBlock;
import com.goldskinmc.pocketglobes.common.room.GlobeRef;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;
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
 * globe, a globe swaps), and sneak + use with an empty hand shows the room's settings. A globe placed without a room (a
 * fresh one) makes a 16³ room at once.
 */
public final class GlobeBlock extends BaseEntityBlock implements RoomHolderBlock {
	private static final VoxelShape SHAPE = Shapes.box(1 / 16.0, 0, 1 / 16.0, 15 / 16.0, 15 / 16.0, 15 / 16.0);
	public static final int DEFAULT_SIZE = 16;

	public GlobeBlock(Properties properties) {
		super(properties);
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
			if (globe.room() <= 0) {
				globe.setRoom(Rooms.create(server.getServer(), DEFAULT_SIZE).id());
				RoomEnvServer.biomeFrom(server.getServer(), globe.room(), level, pos);   // first set down: the biome here
			} else if (RoomEnvData.get(server.getServer()).unsettled(globe.room())) {
				RoomEnvServer.biomeFrom(server.getServer(), globe.room(), level, pos);
			}
			RoomData.get(server.getServer()).setHome(globe.room(), GlobeRef.placed(GlobalPos.of(level.dimension(), pos)));
		}
	}

	@Override
	protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand,
			BlockHitResult hit) {
		// the game asks the block first unless the player sneaks with something in hand: then the item has the use
		return player.isSecondaryUseActive() ? InteractionResult.TRY_WITH_EMPTY_HAND : enter(level, pos, player);
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		if (!player.isSecondaryUseActive()) {
			return enter(level, pos, player);
		}
		if (level instanceof ServerLevel server && player instanceof ServerPlayer serverPlayer && level.getBlockEntity(pos) instanceof GlobeBlockEntity globe
				&& globe.room() > 0) {
			showSettings(server, serverPlayer, globe.room());
		}
		return InteractionResult.SUCCESS;
	}

	private static InteractionResult enter(Level level, BlockPos pos, Player player) {
		if (!(level.getBlockEntity(pos) instanceof GlobeBlockEntity globe) || globe.room() <= 0) {
			return InteractionResult.PASS;
		}
		if (level instanceof ServerLevel && player instanceof ServerPlayer serverPlayer) {
			Rooms.zoomInto(serverPlayer, GlobalPos.of(level.dimension(), pos), globe.bounds().getCenter(), globe.room());
		}
		return InteractionResult.SUCCESS;
	}

	/**
	 * The room's settings. No screen yet: they are listed in chat, with the command that changes them, until the settings
	 * screen is designed.
	 */
	private static void showSettings(ServerLevel level, ServerPlayer player, int room) {
		player.sendSystemMessage(Component.translatable("pocketglobes.settings.title").withStyle(ChatFormatting.GOLD));
		RoomEnvCommands.describe(level.getServer(), room, player::sendSystemMessage);
		player.sendSystemMessage(Component.translatable("pocketglobes.settings.how").withStyle(ChatFormatting.GRAY));
	}

	public static boolean isGlobe(BlockState state) {
		return state.is(PocketGlobes.GLOBE.get());
	}
}
