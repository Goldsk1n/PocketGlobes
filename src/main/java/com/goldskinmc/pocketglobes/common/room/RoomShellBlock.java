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
 * {@code RoomGlass}: they cannot be aimed at, and they hold in everything, players too (owner, Dec 7: walking into the glass
 * never leaves; a player leaves by holding use on it, {@code LeaveHold}). With {@code /pocketglobes walkout on} players walk
 * through them to leave instead, as before (Parabox-style, by the side they walk out of). No block can be placed in them, so
 * nothing is built outside the room. Sky and block light pass through both, so daylight reaches the room from its own sky.
 * Only an entity's own collision sees the walls: with no entity (heightmaps, light, pathfinding's first look) they are still
 * empty, so rain and lightning fall through the roof as before.
 */
public final class RoomShellBlock extends Block {
	/**
	 * Whether players walk through the walls and roof to leave ({@code /pocketglobes walkout}), as the server has it and as
	 * the client was told: one game holds both in single player, and each side's collision must ask its own.
	 */
	public static volatile boolean serverWalkOut, clientWalkOut;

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
		if (!(context instanceof EntityCollisionContext e) || e.getEntity() == null) {
			return Shapes.empty();
		}
		if (e.getEntity() instanceof Player player) {
			boolean walkOut = player.level().isClientSide() ? clientWalkOut : serverWalkOut;
			return walkOut || player.isSpectator() ? Shapes.empty() : Shapes.block();
		}
		return Shapes.block();
	}

	@Override
	protected boolean propagatesSkylightDown(BlockState state) {
		return !floor;
	}
}
