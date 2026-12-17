package com.goldskinmc.pocketglobes.common.portal;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import org.jspecify.annotations.Nullable;

/** A portal globe as an item: one carried after its pair was unlinked turns into a fresh plain globe ({@link Unlinking#plain}). */
public final class PortalGlobeItem extends BlockItem {
	public PortalGlobeItem(Block block, Properties properties) {
		super(block, properties);
	}

	@Override
	public void inventoryTick(ItemStack stack, ServerLevel level, Entity owner, @Nullable EquipmentSlot slot) {
		super.inventoryTick(stack, level, owner, slot);
		// only where the stack can be swapped: a named end's plain globe gets a room of its own, made once
		if (slot != null && owner instanceof net.minecraft.world.entity.LivingEntity living) {
			ItemStack plain = Unlinking.plain(level.getServer(), stack);
			if (plain != null) {
				living.setItemSlot(slot, plain);
			}
		} else if (owner instanceof Player player) {
			var inventory = player.getInventory();
			for (int i = 0; i < inventory.getContainerSize(); i++) {
				if (inventory.getItem(i) == stack) {
					ItemStack plain = Unlinking.plain(level.getServer(), stack);
					if (plain != null) {
						inventory.setItem(i, plain);
					}
					return;
				}
			}
		}
	}

	@Override
	public void appendHoverText(ItemStack stack, TooltipContext context, net.minecraft.world.item.component.TooltipDisplay display,
			java.util.function.Consumer<net.minecraft.network.chat.Component> out, net.minecraft.world.item.TooltipFlag flag) {
		super.appendHoverText(stack, context, display, out, flag);
		out.accept(net.minecraft.network.chat.Component.translatable("item.pocketglobes.portal_globe.clock_hint").withStyle(net.minecraft.ChatFormatting.GRAY));
	}
}
