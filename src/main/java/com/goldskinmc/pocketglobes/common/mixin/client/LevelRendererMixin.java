package com.goldskinmc.pocketglobes.common.mixin.client;

import com.goldskinmc.pocketglobes.common.room.RoomShellBlock;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/**
 * The outline round the room's glass under the crosshair is the face looked at, lying flat on the glass (owner, Dec 16):
 * the glass is drawn as a surface at the room's edge, and the whole block's box was a wire cube reaching out into the view
 * past it. The floor and frame keep the game's own outline.
 */
@Mixin(LevelRenderer.class)
abstract class LevelRendererMixin {
	/** How thick the flat outline's box is: thin enough to read as one square. */
	private static final double FLAT = 0.002;

	@ModifyArg(method = "submitHitOutline", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/SubmitNodeCollector;submitShapeOutline(Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/client/renderer/rendertype/RenderType;IFZ)V"),
			index = 1, require = 0)
	private VoxelShape pocketglobes$flatGlassOutline(VoxelShape shape) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null || !(mc.hitResult instanceof BlockHitResult hit)
				|| !(mc.level.getBlockState(hit.getBlockPos()).getBlock() instanceof RoomShellBlock shell) || !shell.isGlass()) {
			return shape;
		}
		return face(hit.getDirection());
	}

	/** In a room, the world's clouds from the place beside its globe matching the eye ({@code RoomClouds}). */
	@ModifyArg(method = "prepareTranslucents", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/CloudRenderer;prepare(ILnet/minecraft/client/CloudStatus;FILnet/minecraft/world/phys/Vec3;JF)V"), index = 4)
	private net.minecraft.world.phys.Vec3 pocketglobes$cloudCamera(net.minecraft.world.phys.Vec3 cam) {
		net.minecraft.world.phys.Vec3 at = com.goldskinmc.pocketglobes.common.client.RoomClouds.camera(cam);
		return at == null ? cam : at;
	}

	/** ... and none at all in a room with no giant view to match. */
	@ModifyArg(method = "prepareTranslucents", at = @At(value = "INVOKE",
			target = "Lnet/minecraft/client/renderer/CloudRenderer;prepare(ILnet/minecraft/client/CloudStatus;FILnet/minecraft/world/phys/Vec3;JF)V"), index = 0)
	private int pocketglobes$cloudColour(int colour, net.minecraft.client.CloudStatus status, float bottom, int range, net.minecraft.world.phys.Vec3 cam, long time, float partial) {
		return com.goldskinmc.pocketglobes.common.client.RoomClouds.camera(cam) == null ? 0 : colour;
	}

	/** The block's face on side {@code d}, as a thin box lying on it. */
	private static VoxelShape face(Direction d) {
		double lo = d.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 - FLAT : 0, hi = lo + FLAT;
		return switch (d.getAxis()) {
			case X -> Shapes.box(lo, 0, 0, hi, 1, 1);
			case Y -> Shapes.box(0, lo, 0, 1, hi, 1);
			case Z -> Shapes.box(0, 0, lo, 1, 1, hi);
		};
	}
}
