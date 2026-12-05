package com.goldskinmc.pocketglobes.common.globe;

import com.goldskinmc.pocketglobes.common.swap.SwapGesture;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;

/** The globe as an item: used on a block it is placed; sneak + use on a block shows, then makes, a swap ({@link SwapGesture}). */
public final class GlobeItem extends BlockItem {
	public GlobeItem(Block block, Properties properties) {
		super(block, properties);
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
}
