package com.goldskinmc.pocketglobes.common.globe;

import com.goldskinmc.pocketglobes.common.room.GlobeCopies;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/**
 * A Globe Extension (Dec 12): set against a placed globe, or against an extension joined to one, it adds one chunk section
 * to that globe's room on that side; the shell between the sections opens. Used, it goes into the room as the globe does,
 * arriving in its own section; sneak + use with an empty hand opens the room's settings. Taken off only while its section is
 * empty ({@link Assemblies#refusal}). Its model is empty: its renderer draws its section's frame, glass and miniature.
 */
public final class GlobeExtensionBlock extends BaseEntityBlock {
	public GlobeExtensionBlock(Properties properties) {
		super(properties);
	}

	@Override
	public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
		return new GlobeExtensionBlockEntity(pos, state);
	}

	@Override
	protected RenderShape getRenderShape(BlockState state) {
		return RenderShape.MODEL;
	}

	@Override
	protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		return Shapes.block();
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
		return player.isSecondaryUseActive() ? InteractionResult.TRY_WITH_EMPTY_HAND : enter(level, pos, player);
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		return enter(level, pos, player);   // sneaking too, as a chest opens to a sneaking player with an empty hand
	}

	private static InteractionResult openSettings(Level level, BlockPos pos, Player player, ItemStack stack) {
		if (level instanceof ServerLevel && player instanceof ServerPlayer serverPlayer) {
			GlobeBlockEntity globe = Assemblies.globeOf(level, pos);
			int room = globe == null ? 0 : globe.check();
			if (room > 0) {
				com.goldskinmc.pocketglobes.common.settings.GlobeCapture.use(serverPlayer, room, stack);
			} else if (room < 0) {
				serverPlayer.sendOverlayMessage(GlobeCopies.refusal(room));
			}
		}
		return InteractionResult.SUCCESS;
	}

	private static InteractionResult enter(Level level, BlockPos pos, Player player) {
		if (!(level.getBlockEntity(pos) instanceof GlobeExtensionBlockEntity part)) {
			return InteractionResult.PASS;
		}
		if (level instanceof ServerLevel && player instanceof ServerPlayer serverPlayer) {
			GlobeBlockEntity globe = Assemblies.globeOf(level, pos);
			int room = globe == null ? 0 : globe.check();
			if (room < 0) {
				serverPlayer.sendOverlayMessage(GlobeCopies.refusal(room));
				return InteractionResult.SUCCESS;
			}
			if (room == 0) {
				serverPlayer.sendOverlayMessage(net.minecraft.network.chat.Component.translatable("pocketglobes.extension.loose"));
				return InteractionResult.SUCCESS;
			}
			Rooms.zoomInto(serverPlayer, GlobalPos.of(level.dimension(), globe.getBlockPos()), Vec3.atCenterOf(pos), room, part.section());
		}
		return InteractionResult.SUCCESS;
	}

	@Override
	public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
		if (level instanceof ServerLevel server) {
			Assemblies.detach(server, pos);   // refused before this when its section is not empty (ServerPlayerGameModeMixin)
		}
		return super.playerWillDestroy(level, pos, state, player);
	}
}
