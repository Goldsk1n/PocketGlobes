package com.goldskinmc.pocketglobes.common.room;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A room's shell. The floor is solid and unbreakable. The walls and roof cannot be seen, touched or aimed at: the player
 * walks into them to leave (Parabox-style, by the side they walk out of), and no block can be placed in them, so nothing is
 * built outside the room. Sky and block light pass through both, so daylight reaches the room from its own sky.
 */
public final class RoomShellBlock extends Block {
	private final boolean floor;

	public RoomShellBlock(Properties properties, boolean floor) {
		super(properties);
		this.floor = floor;
	}

	@Override
	protected RenderShape getRenderShape(BlockState state) {
		return floor ? RenderShape.MODEL : RenderShape.INVISIBLE;
	}

	@Override
	protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		return floor ? Shapes.block() : Shapes.empty();
	}

	@Override
	protected boolean propagatesSkylightDown(BlockState state) {
		return !floor;
	}
}
