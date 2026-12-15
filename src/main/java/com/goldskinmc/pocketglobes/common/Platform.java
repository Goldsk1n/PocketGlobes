package com.goldskinmc.pocketglobes.common;

import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;

/** What the shared code needs from a loader. */
public interface Platform {
	/** Sends a payload registered in {@link com.goldskinmc.pocketglobes.common.sync.Payloads} to one player. */
	void send(ServerPlayer player, CustomPacketPayload payload);

	boolean isModLoaded(String id);

	/** The game's config folder. */
	java.nio.file.Path configDir();

	/**
	 * Whether the player may break this block here, as far as other mods say: the loader's block-break check, which claim
	 * and protection mods veto. Nothing is broken.
	 */
	boolean mayBreak(ServerPlayer player, ServerLevel level, BlockPos pos, BlockState state);

	/**
	 * Whether the player may use (right-click) this block here, as far as other mods say: the loader's block-use event,
	 * which claim and protection mods (Open Parties and Claims, FTB Chunks) veto, fired as a use of the block's top with
	 * the main hand. Handlers other than vetoes run as for a real use; the block's own use does not.
	 */
	boolean mayUse(ServerPlayer player, ServerLevel level, BlockPos pos);

	/** A creative tab builder the loader places among the tabs (vanilla's own needs a row and column). */
	net.minecraft.world.item.CreativeModeTab.Builder creativeTab();
}
