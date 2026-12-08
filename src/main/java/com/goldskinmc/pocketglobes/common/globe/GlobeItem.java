package com.goldskinmc.pocketglobes.common.globe;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.env.RoomEnvServer;
import com.goldskinmc.pocketglobes.common.room.GlobeCopies;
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
