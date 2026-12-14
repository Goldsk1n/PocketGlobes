package com.goldskinmc.pocketglobes.common.swap;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;

/**
 * Boxes frozen while a swap spread over ticks runs (owner, Dec 14): what was copied on its first tick must still be there,
 * unchanged, when its section is emptied ticks later, and nothing may come into a box half swapped. In a frozen box nothing
 * changes but by the swap itself:
 *
 * <ul>
 *   <li>blocks: no block is set or destroyed there ({@code Level.setBlock}, {@code destroyBlock}), whoever asks (fluids,
 *       pistons, redstone, fire, growth, players, explosions); scheduled block and fluid ticks wait a tick at a time; random
 *       ticks, block events and block entities (hoppers, furnaces, moving pistons) do not run;</li>
 *   <li>containers: hoppers, droppers and hopper minecarts round the box neither take from nor put into one in it, and pick up
 *       no item lying in it; players cannot use a block there, and a container screen open on one is closed when the swap
 *       starts;</li>
 *   <li>creatures and other entities: those in the box or within {@link #MARGIN} blocks of it do not tick (nothing walks,
 *       rolls or is pushed in or out); they take no damage, players cannot hit or use them and pick nothing up there, and
 *       mobs pick up no item lying there;</li>
 *   <li>pistons outside push nothing into or out of a box; fluids do not flow into one.</li>
 * </ul>
 *
 * Players themselves are not frozen; {@link Swap#checkWorld} keeps a swap from starting with one in the box.
 */
public final class Freeze {
	/** Blocks round a box in which entities stand still too, so none walks or rolls in during a swap (a tick's move is less). */
	static final double MARGIN = 2;

	private record Box(ResourceKey<Level> dimension, int x0, int y0, int z0, int x1, int y1, int z1, AABB around) {
		boolean has(int x, int y, int z) {
			return x >= x0 && x <= x1 && y >= y0 && y <= y1 && z >= z0 && z <= z1;
		}
	}

	private static final List<Box> BOXES = new ArrayList<>();
	private static volatile boolean any;
	/** True while the swap itself writes: its own emptying and placing pass. Server thread only. */
	static boolean writing;

	private Freeze() {
	}

	static Object add(ServerLevel level, BlockPos min, BlockPos max) {
		Box b = new Box(level.dimension(), min.getX(), min.getY(), min.getZ(), max.getX(), max.getY(), max.getZ(),
				AABB.encapsulatingFullBlocks(min, max).inflate(MARGIN));
		synchronized (BOXES) {
			BOXES.add(b);
			any = true;
		}
		closeScreens(level, b);
		return b;
	}

	static void remove(Object box) {
		synchronized (BOXES) {
			BOXES.remove(box);
			any = !BOXES.isEmpty();
		}
	}

	static void clear() {
		synchronized (BOXES) {
			BOXES.clear();
			any = false;
		}
	}

	/** Whether the block at {@code pos} is in a frozen box, and the change asked for is not the swap's own. */
	public static boolean frozen(Level level, BlockPos pos) {
		if (!any || writing || level.isClientSide()) {
			return false;
		}
		ResourceKey<Level> dim = level.dimension();
		synchronized (BOXES) {
			for (Box b : BOXES) {
				if (b.dimension == dim && b.has(pos.getX(), pos.getY(), pos.getZ())) {
					return true;
				}
			}
		}
		return false;
	}

	/** Whether an entity (never a player) stands in a frozen box or within {@link #MARGIN} of one. */
	public static boolean frozen(Entity e) {
		if (!any || writing || e instanceof Player || e.level().isClientSide()) {
			return false;
		}
		ResourceKey<Level> dim = e.level().dimension();
		double x = e.getX(), y = e.getY(), z = e.getZ();
		synchronized (BOXES) {
			for (Box b : BOXES) {
				if (b.dimension == dim && b.around.contains(x, y, z)) {
					return true;
				}
			}
		}
		return false;
	}

	/** A player's open container screen on a block or entity in the box closes: nothing taken out after it was copied. */
	private static void closeScreens(ServerLevel level, Box b) {
		for (ServerPlayer player : level.getServer().getPlayerList().getPlayers()) {
			if (player.containerMenu == player.inventoryMenu || player.level() != level) {
				continue;
			}
			for (Slot slot : player.containerMenu.slots) {
				Container c = slot.container;
				boolean inBox = c instanceof BlockEntity be && b.has(be.getBlockPos().getX(), be.getBlockPos().getY(), be.getBlockPos().getZ())
						|| c instanceof Entity e && b.around.contains(e.position());
				if (inBox) {
					player.closeContainer();
					break;
				}
			}
		}
	}
}
