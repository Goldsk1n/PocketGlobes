package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.sync.RoomSnapshot;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import org.jspecify.annotations.Nullable;

/**
 * A room snapshot as a block getter, in room-local positions, for baking its models: blocks outside the room are air (so
 * the room's outer faces are drawn, a diorama), and light comes from the snapshot, the room's own light, not the light where
 * the globe stands. Outside the room the nearest cell's light is used.
 */
final class SnapshotGetter implements BlockAndTintGetter {
	private final RoomSnapshot snapshot;
	private final @Nullable Biome biome;

	SnapshotGetter(RoomSnapshot snapshot, @Nullable Biome biome) {
		this.snapshot = snapshot;
		this.biome = biome;
	}

	private boolean inside(BlockPos pos) {
		int s = snapshot.size();
		return pos.getX() >= 0 && pos.getY() >= 0 && pos.getZ() >= 0 && pos.getX() < s && pos.getY() < s && pos.getZ() < s;
	}

	@Override
	public BlockState getBlockState(BlockPos pos) {
		return inside(pos) ? snapshot.state(pos.getX(), pos.getY(), pos.getZ()) : Blocks.AIR.defaultBlockState();
	}

	@Override
	public FluidState getFluidState(BlockPos pos) {
		return getBlockState(pos).getFluidState();
	}

	@Override
	public int getBrightness(LightLayer layer, BlockPos pos) {
		int s = snapshot.size() - 1;
		int x = Math.clamp(pos.getX(), 0, s);
		int y = Math.clamp(pos.getY(), 0, s);
		int z = Math.clamp(pos.getZ(), 0, s);
		if (pos.getY() > s) {
			return layer == LightLayer.SKY ? snapshot.skyLight(x, y, z) : snapshot.blockLight(x, y, z);
		}
		return layer == LightLayer.SKY ? snapshot.skyLight(x, y, z) : snapshot.blockLight(x, y, z);
	}

	@Override
	public int getRawBrightness(BlockPos pos, int darkening) {
		return Math.max(getBrightness(LightLayer.BLOCK, pos), getBrightness(LightLayer.SKY, pos) - darkening);
	}

	@Override
	public LevelLightEngine getLightEngine() {
		return LevelLightEngine.EMPTY;
	}

	@Override
	public CardinalLighting cardinalLighting() {
		return CardinalLighting.DEFAULT;
	}

	@Override
	public int getBlockTint(BlockPos pos, ColorResolver color) {
		return biome == null ? -1 : color.getColor(biome, pos.getX(), pos.getZ());
	}

	@Override
	public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
		return null;
	}

	@Override
	public int getHeight() {
		return snapshot.size();
	}

	@Override
	public int getMinY() {
		return 0;
	}
}
