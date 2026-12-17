package com.goldskinmc.pocketglobes.common.portal;

import com.goldskinmc.pocketglobes.common.holder.MiniatureFrame;
import com.goldskinmc.pocketglobes.common.holder.RoomHolderBlock;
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
 * A portal globe set down (Dec 11, first slice): one of a pair, showing the place round its partner as a miniature at 1/16,
 * the partner's 14-block cube, under the partner's sky. Use flies into it and sets the player down beside the partner, in
 * the same dimension or another, if they may use blocks there ({@link PortalTravel}). A globe whose partner is not set down
 * anywhere shows empty glass and leads nowhere.
 */
public final class PortalGlobeBlock extends BaseEntityBlock implements RoomHolderBlock {
	public PortalGlobeBlock(Properties properties) {
		super(properties);
	}

	@Override
	public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
		return new PortalGlobeBlockEntity(pos, state);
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
		return Shapes.block();
	}

	@Override
	public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity by, ItemStack stack) {
		super.setPlacedBy(level, pos, state, by, stack);
		if (level instanceof ServerLevel server && level.getBlockEntity(pos) instanceof PortalGlobeBlockEntity end && end.link() != null) {
			PortalData data = PortalData.get(server.getServer());
			end.setStamp(data.place(end.link(), GlobalPos.of(level.dimension(), pos)));   // the newest copy set down is the pair's
			if (data.end(end.link().partner()).isPresent()) {
				end.setPartner(PortalGlobeBlockEntity.PLACED, 0);
			}
		}
	}

	@Override
	protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand,
			BlockHitResult hit) {
		if (com.goldskinmc.pocketglobes.common.portal.GlobeLinkItem.is(stack)) {
			return InteractionResult.PASS;   // a Globe Link has every use on a globe, and never starts an entry
		}
		if (com.goldskinmc.pocketglobes.common.settings.RoomSettings.opens(stack)) {
			if (player instanceof ServerPlayer serverPlayer) {
				if (stack.is(net.minecraft.world.item.Items.CLOCK)) {
					Unlinking.open(serverPlayer, pos);   // a clock: the globe's screen, with Unlink
				} else {
					serverPlayer.sendOverlayMessage(net.minecraft.network.chat.Component.translatable("pocketglobes.capture.portal"));
				}
			}
			return InteractionResult.SUCCESS;
		}
		// as a globe: the block first, unless the player sneaks with something in hand (then the item has the use)
		return player.isSecondaryUseActive() ? InteractionResult.TRY_WITH_EMPTY_HAND : enter(level, pos, player);
	}

	@Override
	protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
		return enter(level, pos, player);
	}

	private static InteractionResult enter(Level level, BlockPos pos, Player player) {
		if (!(level.getBlockEntity(pos) instanceof PortalGlobeBlockEntity end)) {
			return InteractionResult.PASS;
		}
		if (level instanceof ServerLevel && player instanceof ServerPlayer serverPlayer) {
			PortalTravel.zoomInto(serverPlayer, end);
		}
		return InteractionResult.SUCCESS;
	}
}
