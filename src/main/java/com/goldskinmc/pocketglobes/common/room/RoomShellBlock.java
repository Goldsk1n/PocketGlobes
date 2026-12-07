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
 * A room's shell. The floor is solid and unbreakable. The walls and roof are the globe's glass, drawn from inside by
 * {@code RoomGlass}: they cannot be aimed at, players walk into them to leave (Parabox-style, by the side they walk out of),
 * and everything else (mobs, items, arrows, boats) is held in by them. No block can be placed in them, so nothing is built
 * outside the room. Sky and block light pass through both, so daylight reaches the room from its own sky. Only an entity's
 * own collision sees the walls: with no entity (heightmaps, light, pathfinding's first look) they are still empty, so rain
 * and lightning fall through the roof as before.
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
	protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
		if (floor) {
			return Shapes.block();
		}
		return context instanceof EntityCollisionContext e && e.getEntity() != null && !(e.getEntity() instanceof Player) ? Shapes.block() : Shapes.empty();
	}

	@Override
	protected boolean propagatesSkylightDown(BlockState state) {
		return !floor;
	}
}
