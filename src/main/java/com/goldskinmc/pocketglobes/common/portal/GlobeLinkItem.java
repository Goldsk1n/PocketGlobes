package com.goldskinmc.pocketglobes.common.portal;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.globe.GlobeBlockEntity;
import com.goldskinmc.pocketglobes.common.globe.GlobeExtensionBlockEntity;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;

/**
 * The Globe Link (Dec 15): used on one empty globe it binds to it, as a compass to a lodestone; used on a second it turns both
 * into a portal pair and is used up ({@link GlobeLinking}). In hand it has every use on a globe, plain or sneaking, so it
 * never starts an entry. Used on the bound globe again, or sneak-used in the air, it is cleared.
 */
public final class GlobeLinkItem extends Item {
	public GlobeLinkItem(Properties properties) {
		super(properties);
	}

	public static boolean is(ItemStack stack) {
		return stack.is(PocketGlobes.GLOBE_LINK_ITEM.get());
	}

	@Override
	public InteractionResult useOn(UseOnContext context) {
		BlockEntity be = context.getLevel().getBlockEntity(context.getClickedPos());
		if (!(be instanceof GlobeBlockEntity || be instanceof GlobeExtensionBlockEntity || be instanceof PortalGlobeBlockEntity)) {
			return InteractionResult.FAIL;   // not a globe: nothing, and no use in the air after it
		}
		if (context.getPlayer() instanceof ServerPlayer player) {
			GlobeLinking.click(player, context.getHand(), context.getClickedPos());
		}
		return InteractionResult.SUCCESS;
	}

	@Override
	public InteractionResult use(Level level, Player player, InteractionHand hand) {
		ItemStack stack = player.getItemInHand(hand);
		if (!player.isSecondaryUseActive() || !stack.has(PocketGlobes.LINK.get())) {
			return InteractionResult.PASS;
		}
		if (player instanceof ServerPlayer serverPlayer) {
			GlobeLinking.clear(serverPlayer, stack);
		}
		return InteractionResult.SUCCESS;
	}

	@Override
	public boolean isFoil(ItemStack stack) {
		return stack.has(PocketGlobes.LINK.get()) || super.isFoil(stack);
	}

	@Override
	public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> out, TooltipFlag flag) {
		super.appendHoverText(stack, context, display, out, flag);
		LinkBinding bound = stack.get(PocketGlobes.LINK.get());
		if (bound == null) {
			out.accept(Component.translatable("item.pocketglobes.globe_link.hint").withStyle(ChatFormatting.GRAY));
			return;
		}
		out.accept(Component.translatable("item.pocketglobes.globe_link.bound", bound.label()).withStyle(ChatFormatting.GRAY));
		var p = bound.pos().pos();
		out.accept(Component.translatable("item.pocketglobes.globe_link.at", p.getX(), p.getY(), p.getZ(),
				bound.pos().dimension().identifier().toString()).withStyle(ChatFormatting.DARK_GRAY));
	}
}
