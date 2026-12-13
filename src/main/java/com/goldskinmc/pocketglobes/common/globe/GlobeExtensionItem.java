package com.goldskinmc.pocketglobes.common.globe;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;

/**
 * A Globe Extension's item: it goes only against a placed globe or an extension joined to one (sneak + use, since using a
 * globe goes in), and joins that globe's room there ({@link Assemblies#join}); anywhere else it says why not.
 */
public final class GlobeExtensionItem extends BlockItem {
	public GlobeExtensionItem(Block block, Properties properties) {
		super(block, properties);
	}

	@Override
	public InteractionResult place(BlockPlaceContext context) {
		BlockPos pos = context.getClickedPos();
		BlockPos against = pos.relative(context.getClickedFace().getOpposite());
		Component why = Assemblies.cannotJoin(context.getLevel(), against, context.getClickedFace());
		if (why != null) {
			if (context.getPlayer() instanceof ServerPlayer player) {
				player.sendOverlayMessage(why);
			}
			return InteractionResult.FAIL;
		}
		InteractionResult result = super.place(context);
		if (result.consumesAction() && context.getLevel() instanceof ServerLevel level) {
			Assemblies.join(level, pos, against);
		}
		return result;
	}
}
