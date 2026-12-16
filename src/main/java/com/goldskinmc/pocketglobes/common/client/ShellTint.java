package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.room.RoomShape;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.color.block.BlockTintSource;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

/**
 * The room's floor and frame blocks, coloured as their pixel of the globe's art (owner, Dec 15: one pixel of the globe is one
 * block of its room, so the floor and frame seen from outside are the blocks inside). A floor block takes the texel of the
 * globe's base top its middle falls on (the base's 14 texels span the section's 16 blocks, as the model draws them); a frame
 * block its place along the post or rail it is part of, on that strip of the sheet. The blocks' own textures are a pale
 * grain, so the colour is the texel's once the grain averages out.
 */
public final class ShellTint implements BlockTintSource {
	public static final ShellTint FLOOR = new ShellTint(false), FRAME = new ShellTint(true);

	private static final Identifier SHEET = PocketGlobes.id("textures/block/globe.png");
	private static final Identifier FLOOR_TEXTURE = PocketGlobes.id("textures/block/room_floor_top.png");
	private static final Identifier FRAME_TEXTURE = PocketGlobes.id("textures/block/room_frame.png");
	/** The base's top on the sheet (texels x 14-27, y 0-13), the post strip (x 10, y 14-23), the rail strip (x 25-36, y 14), a rail's end. */
	private static final int FLOOR_U = 14, FLOOR_V = 0, ART = 14, POST_U = 10, POST_V = 14, POST_LEN = 10, RAIL_U = 25, RAIL_V = 14, RAIL_LEN = 12;
	private static final int END_U = 47, END_V = 14;
	private static final int FLOOR_DEFAULT = 0x614B2E, FRAME_DEFAULT = 0xB8945F;

	private record Loaded(ResourceManager from, int @Nullable [] sheet, float[] floorMean, float[] frameMean) {
	}

	private static volatile @Nullable Loaded loaded;

	private final boolean frame;

	private ShellTint(boolean frame) {
		this.frame = frame;
	}

	@Override
	public int color(BlockState state) {
		return scaled(frame ? FRAME_DEFAULT : FLOOR_DEFAULT);
	}

	@Override
	public int colorInWorld(BlockState state, BlockAndTintGetter level, BlockPos pos) {
		try {
			BlockPos world = level instanceof SnapshotGetter g ? g.worldOf(pos) : pos;
			int room = RoomLayout.roomAt(world.getX(), world.getZ());
			if (room <= 0) {
				return color(state);
			}
			int lx = world.getX() - RoomLayout.originX(room), ly = world.getY() - RoomLayout.FLOOR_Y, lz = world.getZ() - RoomLayout.originZ(room);
			Joined joined;
			if (level instanceof SnapshotGetter) {
				RoomShape shape = LeaveHold.shapeOf(room);
				joined = shape::room;
			} else {
				// in the world: a join is where no wall or frame stands above the cube's edge
				int ox = pos.getX() - lx, oy = pos.getY() - ly, oz = pos.getZ() - lz;
				joined = (x, y, z) -> !(level.getBlockState(new BlockPos(ox + x, oy + y, oz + z)).getBlock() instanceof com.goldskinmc.pocketglobes.common.room.RoomShellBlock);
			}
			int texel = frame ? frameTexel(level, pos, state, lx, ly, lz) : floorTexel(joined, lx, ly, lz);
			return scaled(texel);
		} catch (RuntimeException e) {
			return color(state);
		}
	}

	/**
	 * The texel a floor block's middle falls on, in its section: the base's art over the section's 16 blocks. Where the
	 * section joins another (no wall above the cube's edge), the base's rim would draw a stripe across one room: the two
	 * blocks either side of the join and the one past them take boards instead (a seam, two board columns, a seam).
	 */
	/** Whether room-local (x, y, z) is open room, not shell. */
	interface Joined {
		boolean room(int x, int y, int z);
	}

	static int floorTexel(Joined shape, int lx, int ly, int lz) {
		int[] sheet = sheet();
		if (sheet == null) {
			return FLOOR_DEFAULT;
		}
		int cx = Math.floorDiv(lx + 1, 16) * 16 - 1, cz = Math.floorDiv(lz + 1, 16) * 16 - 1;
		int u = cell(lx), v = cell(lz);
		int ix = lx - cx, iz = lz - cz;
		if (ix <= 1 && shape.room(cx, ly + 1, lz) || ix >= 14 && shape.room(cx + 15, ly + 1, lz)) {
			u = switch (ix) {
				case 15 -> 10;
				case 0 -> 11;
				default -> 12;   // 1 and 14: the seam either side
			};
		}
		if (iz <= 1 && shape.room(lx, ly + 1, cz) || iz >= 14 && shape.room(lx, ly + 1, cz + 15)) {
			v = switch (iz) {
				case 15 -> 6;
				case 0 -> 7;
				case 1 -> 8;
				default -> 5;
			};
		}
		return sheet[(FLOOR_V + v) * 64 + FLOOR_U + u] & 0xFFFFFF;
	}

	/** A lone room's floor block at room-local (x, z), as it is tinted in the room (for a lone globe's miniature floor). */
	static int loneFloor(int x, int z) {
		return FLOOR.scaled(floorTexel((a, b, c) -> false, x, -1, z));
	}

	/** The art's texel (0-13) over the 16 blocks of a section's cube that a block's middle falls on. */
	private static int cell(int l) {
		int inCube = Math.floorMod(l + 1, 16);   // the cube runs from the shell (-1) to the far shell (14)
		return Math.clamp((int) Math.floor((inCube + 0.5) * ART / 16.0), 0, ART - 1);
	}

	/** A frame block's texel: where it is along its post or rail, in its section's cube (as the globe's shell draws them). */
	private static int frameTexel(BlockAndTintGetter level, BlockPos pos, BlockState state, int lx, int ly, int lz) {
		int[] sheet = sheet();
		if (sheet == null) {
			return FRAME_DEFAULT;
		}
		var block = state.getBlock();
		int cy = Math.floorDiv(ly + 1, 16) * 16 - 1, cx = Math.floorDiv(lx + 1, 16) * 16 - 1, cz = Math.floorDiv(lz + 1, 16) * 16 - 1;
		boolean post = is(level, pos, 0, -1, 0, block) && ly - 1 >= cy || is(level, pos, 0, 1, 0, block) && ly + 1 <= cy + 15;
		if (post) {
			int below = 0, above = 0;
			while (ly - below - 1 >= cy && is(level, pos, 0, -below - 1, 0, block)) {
				below++;
			}
			while (ly + above + 1 <= cy + 15 && is(level, pos, 0, above + 1, 0, block)) {
				above++;
			}
			int n = below + above + 1;
			int fromBottom = Math.min(POST_LEN - 1, (int) ((below + 0.5) / n * POST_LEN));
			return sheet[(POST_V + POST_LEN - 1 - fromBottom) * 64 + POST_U] & 0xFFFFFF;   // the strip's top is the post's top
		}
		boolean alongX = rail(level, pos, -1, 0, block) || rail(level, pos, 1, 0, block);
		int dx = alongX ? 1 : 0, dz = alongX ? 0 : 1;
		int low = alongX ? cx : cz, at = alongX ? lx : lz;
		int before = 0, after = 0;
		while (at - before - 1 >= low && rail(level, pos, -dx * (before + 1), -dz * (before + 1), block)) {
			before++;
		}
		while (at + after + 1 <= low + 15 && rail(level, pos, dx * (after + 1), dz * (after + 1), block)) {
			after++;
		}
		int n = before + after + 1;
		if (n == 1) {
			return sheet[END_V * 64 + END_U] & 0xFFFFFF;
		}
		int along = Math.min(RAIL_LEN - 1, (int) ((before + 0.5) / n * RAIL_LEN));
		return sheet[RAIL_V * 64 + RAIL_U + along] & 0xFFFFFF;
	}

	private static boolean is(BlockAndTintGetter level, BlockPos pos, int dx, int dy, int dz, net.minecraft.world.level.block.Block block) {
		return level.getBlockState(pos.offset(dx, dy, dz)).is(block);
	}

	/** A frame block along a rail: frame, and not part of a post (a post takes the corner). */
	private static boolean rail(BlockAndTintGetter level, BlockPos pos, int dx, int dz, net.minecraft.world.level.block.Block block) {
		BlockPos p = pos.offset(dx, 0, dz);
		return level.getBlockState(p).is(block) && !level.getBlockState(p.below()).is(block) && !level.getBlockState(p.above()).is(block);
	}

	/** The colour that, over the block's pale grain, averages to {@code texel}. */
	private int scaled(int texel) {
		Loaded l = load();
		float[] mean = l == null ? new float[] {0.9F, 0.9F, 0.9F} : frame ? l.frameMean : l.floorMean;
		int r = Math.min(255, Math.round(((texel >> 16) & 0xFF) / mean[0]));
		int g = Math.min(255, Math.round(((texel >> 8) & 0xFF) / mean[1]));
		int b = Math.min(255, Math.round((texel & 0xFF) / mean[2]));
		return 0xFF000000 | r << 16 | g << 8 | b;
	}

	private static int @Nullable [] sheet() {
		Loaded l = load();
		return l == null ? null : l.sheet;
	}

	private static @Nullable Loaded load() {
		Minecraft mc = Minecraft.getInstance();
		ResourceManager rm = mc == null ? null : mc.getResourceManager();
		Loaded l = loaded;
		if (rm == null || l != null && l.from == rm) {
			return l;
		}
		synchronized (ShellTint.class) {
			l = loaded;
			if (l != null && l.from == rm) {
				return l;
			}
			try {
				int[] sheet = new int[64 * 64];
				try (var in = rm.open(SHEET); NativeImage img = NativeImage.read(in)) {
					for (int y = 0; y < 64; y++) {
						for (int x = 0; x < 64; x++) {
							sheet[y * 64 + x] = img.getPixel(x, y);
						}
					}
				}
				l = new Loaded(rm, sheet, mean(rm, FLOOR_TEXTURE), mean(rm, FRAME_TEXTURE));
			} catch (Exception e) {
				PocketGlobes.LOG.warn("the room's floor and frame tints could not read the globe's art; plain colours instead", e);
				l = new Loaded(rm, null, new float[] {0.9F, 0.9F, 0.9F}, new float[] {0.9F, 0.9F, 0.9F});
			}
			loaded = l;
			return l;
		}
	}

	/** A texture's mean colour, each channel 0-1. */
	private static float[] mean(ResourceManager rm, Identifier id) throws java.io.IOException {
		try (var in = rm.open(id); NativeImage img = NativeImage.read(in)) {
			double r = 0, g = 0, b = 0;
			int n = img.getWidth() * img.getHeight();
			for (int y = 0; y < img.getHeight(); y++) {
				for (int x = 0; x < img.getWidth(); x++) {
					int c = img.getPixel(x, y);
					r += (c >> 16) & 0xFF;
					g += (c >> 8) & 0xFF;
					b += c & 0xFF;
				}
			}
			return new float[] {(float) (r / n / 255), (float) (g / n / 255), (float) (b / n / 255)};
		}
	}
}
