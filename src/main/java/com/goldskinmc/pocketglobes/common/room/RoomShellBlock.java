package com.goldskinmc.pocketglobes.common.room;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A room's shell. The floor is solid and unbreakable. The frame (since Dec 11, the move to 1/16) is the globe's posts and
 * rails as real blocks, one block thick: a post up each corner and a rail round the roof's edge, drawn as wood, solid as
 * the walls are and walked through as they are (it is part of the wall the player leaves by). The walls and roof are the globe's glass, "Globe Glass", drawn from
 * inside by {@code RoomGlass}: real blocks since Dec 10 (owner), aimed at, built against and hung on like any block (a block,
 * a torch or an item frame placed on them goes into the room), but invisible, unbreakable (creative players too:
 * {@code ShellBreaking}), immune to withers and the dragon, and they hold in everything, players too (owner, Dec 7: walking
 * into the glass never leaves; a player leaves by holding use on it, {@code LeaveHold}). With {@code /pocketglobes walkout on}
 * players walk through them to leave instead (Parabox-style, by the side they walk out of). Nothing can be placed in them, so
 * nothing is built outside the room. Sky and block light pass through both, so daylight reaches the room from its own sky.
 * Rain, snow and lightning fall through the roof: the game's heightmaps go by the {@code minecraft:blocks_motion} tag, which
 * the shell is not in, not by collision.
 */
public final class RoomShellBlock extends Block {
	/**
	 * Whether players walk through the walls and roof to leave ({@code /pocketglobes walkout}), as the server has it and as
	 * the client was told: one game holds both in single player, and each side's collision must ask its own.
	 */
	public static volatile boolean serverWalkOut, clientWalkOut;

	/** What part of the shell a block is. */
	public enum Kind { FLOOR, GLASS, FRAME }

	private final boolean floor;
	private final Kind kind;

	public RoomShellBlock(Properties properties, Kind kind) {
		super(properties);
		this.kind = kind;
		this.floor = kind == Kind.FLOOR;
	}

	public Kind kind() {
		return kind;
	}

	@Override
	protected RenderShape getRenderShape(BlockState state) {
		return kind == Kind.GLASS ? RenderShape.INVISIBLE : RenderShape.MODEL;
	}

	/** Whether this is the floor (drawn) rather than the glass of the walls and roof. */
	public boolean isFloor() {
		return floor;
	}

	/** Whether this is the walls' and roof's glass (drawn by the room's glass, not as a block). */
	public boolean isGlass() {
		return kind == Kind.GLASS;
	}

	@Override
	protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		return Shapes.block();
	}

	@Override
	protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		if (!floor && context instanceof EntityCollisionContext e && e.getEntity() instanceof Player player) {
			boolean walkOut = player.level().isClientSide() ? clientWalkOut : serverWalkOut;
			return walkOut || player.isSpectator() ? Shapes.empty() : Shapes.block();
		}
		return Shapes.block();
	}

	/**
	 * The glass casts no corner shade (Dec 13, owner: the posts and rails looked dark inside): counted solid, as full blocks
	 * are, it shaded every post, rail and floor edge beside it as if walled in.
	 */
	@Override
	protected float getShadeBrightness(BlockState state, BlockGetter level, BlockPos pos) {
		return kind == Kind.GLASS ? 1.0F : super.getShadeBrightness(state, level, pos);
	}

	@Override
	protected boolean propagatesSkylightDown(BlockState state) {
		return kind == Kind.GLASS;
	}
}
