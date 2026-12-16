package com.goldskinmc.pocketglobes.fabric;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.client.ClientRoomEnvs;
import com.goldskinmc.pocketglobes.common.client.ClientRooms;
import com.goldskinmc.pocketglobes.common.client.RoomHolderItemRenderer;
import com.goldskinmc.pocketglobes.common.client.RoomHolderRenderer;
import com.goldskinmc.pocketglobes.common.client.MiniatureFeatureRenderer;
import com.goldskinmc.pocketglobes.common.client.MiniatureGpu;
import com.goldskinmc.pocketglobes.common.client.GlobeZoom;
import com.goldskinmc.pocketglobes.common.client.OutsideView;
import com.goldskinmc.pocketglobes.common.client.SwapAnimations;
import com.goldskinmc.pocketglobes.common.env.RoomEnvSync;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
import com.goldskinmc.pocketglobes.common.time.ClientRoomRates;
import com.goldskinmc.pocketglobes.common.time.RoomRates;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.FeatureRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.SubmitRenderPhases;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderers;
import net.minecraft.client.renderer.special.SpecialModelRenderers;

/** Fabric's client layer: the globe's renderers (placed and held, and the miniatures' feature renderer), the room packets, the stand-ins' ticks. */
public final class PocketGlobesFabricClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		net.fabricmc.fabric.api.client.rendering.v1.BlockColorRegistry.register(java.util.List.of(com.goldskinmc.pocketglobes.common.client.ShellTint.FLOOR),
				PocketGlobes.ROOM_FLOOR.get());
		net.fabricmc.fabric.api.client.rendering.v1.BlockColorRegistry.register(java.util.List.of(com.goldskinmc.pocketglobes.common.client.ShellTint.FRAME),
				PocketGlobes.ROOM_FRAME.get());
		BlockEntityRenderers.register(PocketGlobes.GLOBE_ENTITY.get(), RoomHolderRenderer::new);
		if (com.goldskinmc.pocketglobes.common.client.MeshedMiniatures.ENABLED) {   // spike, Dec 14
			net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin.register(ctx -> ctx.modifyBlockModelAfterBake().register(
					(model, c) -> c.state().is(PocketGlobes.GLOBE.get()) ? new MeshedGlobeModel(model) : model));
		}
		BlockEntityRenderers.register(PocketGlobes.GLOBE_EXTENSION_ENTITY.get(), com.goldskinmc.pocketglobes.common.client.AssemblyRenderer::new);
		BlockEntityRenderers.register(PocketGlobes.PORTAL_GLOBE_ENTITY.get(), com.goldskinmc.pocketglobes.common.client.PortalGlobeRenderer::new);
		// Fabric API has no event for this; its transitive access widener opens vanilla's map
		SpecialModelRenderers.ID_MAPPER.put(RoomHolderItemRenderer.ID, RoomHolderItemRenderer.Unbaked.MAP_CODEC);
		Payloads.onSnapshot = ClientRooms::onSnapshot;
		Payloads.onEntities = ClientRooms::onEntities;
		Payloads.onSwapEffect = SwapAnimations::onEffect;
		Payloads.onStrike = com.goldskinmc.pocketglobes.common.client.MiniatureSky::strike;
		Payloads.onOutside = OutsideView::onOutside;
		Payloads.onOutsideMove = OutsideView::onMove;
		Payloads.onOutsideDiff = OutsideView::onDiff;
		Payloads.onOutsideBeyond = OutsideView::onBeyond;
		Payloads.onZoom = GlobeZoom::onZoom;
		Payloads.onZoomOut = GlobeZoom::onZoomOut;
		Payloads.onOutsideEntities = OutsideView::onEntities;
		Payloads.onRules = p -> com.goldskinmc.pocketglobes.common.room.RoomShellBlock.clientWalkOut = p.walkOut();
		Payloads.toServer = ClientPlayNetworking::send;
		Payloads.onSettings = com.goldskinmc.pocketglobes.common.client.RoomSettingsScreen::onSettings;
		ClientPlayNetworking.registerGlobalReceiver(Payloads.Settings.TYPE, (payload, context) -> Payloads.onSettings.accept(payload));
		Payloads.onPortalInfo = com.goldskinmc.pocketglobes.common.client.PortalGlobeScreen::onInfo;
		ClientPlayNetworking.registerGlobalReceiver(Payloads.PortalInfo.TYPE, (payload, context) -> Payloads.onPortalInfo.accept(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.Rules.TYPE, (payload, context) -> Payloads.onRules.accept(payload));
		net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper.registerKeyMapping(com.goldskinmc.pocketglobes.common.client.LeaveHold.KEY);
		ClientPlayNetworking.registerGlobalReceiver(Payloads.Snapshot.TYPE, (payload, context) -> Payloads.onSnapshot.accept(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.Entities.TYPE, (payload, context) -> Payloads.onEntities.accept(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.SwapEffect.TYPE, (payload, context) -> Payloads.onSwapEffect.accept(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.Strike.TYPE, (payload, context) -> Payloads.onStrike.accept(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.Outside.TYPE, (payload, context) -> Payloads.onOutside.accept(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.OutsideMove.TYPE, (payload, context) -> Payloads.onOutsideMove.accept(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.OutsideDiff.TYPE, (payload, context) -> Payloads.onOutsideDiff.accept(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.OutsideBeyond.TYPE, (payload, context) -> Payloads.onOutsideBeyond.accept(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.Zoom.TYPE, (payload, context) -> Payloads.onZoom.accept(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.ZoomOut.TYPE, (payload, context) -> Payloads.onZoomOut.accept(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.OutsideEntities.TYPE, (payload, context) -> Payloads.onOutsideEntities.accept(payload));
		// A swap's two sides shrinking into and growing out of the globe; the world round a room's globe, seen from inside
		LevelRenderEvents.COLLECT_SUBMITS.register(context -> {
			SwapAnimations.submit(context.poseStack(), context.submitNodeCollector(), context.levelState().cameraRenderState);
			OutsideView.submit(context.poseStack(), context.submitNodeCollector(), context.levelState().cameraRenderState);
			com.goldskinmc.pocketglobes.common.client.RoomGlass.submit(context.poseStack(), context.submitNodeCollector(), context.levelState().cameraRenderState);
			GlobeZoom.submit(context.poseStack(), context.submitNodeCollector(), context.levelState().cameraRenderState);
			com.goldskinmc.pocketglobes.common.client.GhostOutline.submit(context.poseStack(), context.submitNodeCollector(), context.levelState().cameraRenderState);
		});
		RoomEnvSync.onClient = ClientRoomEnvs::onState;
		ClientPlayNetworking.registerGlobalReceiver(RoomEnvSync.State.TYPE, (payload, context) -> RoomEnvSync.onClient.accept(payload));
		RoomRates.onRates = ClientRoomRates::accept;
		ClientPlayNetworking.registerGlobalReceiver(RoomRates.TYPE, (payload, context) -> RoomRates.onRates.accept(payload));
		ClientTickEvents.END_CLIENT_TICK.register(client -> ClientRooms.tick());
		// Rooms' blocks drawn from buffers on the graphics card
		FeatureRendererRegistry.register(MiniatureFeatureRenderer.TYPE, MiniatureFeatureRenderer::new);
		MiniatureGpu.submitter = (collector, node, phase) -> {
			switch (phase) {
				case 1 -> collector.submitCustom(SubmitRenderPhases.TRANSLUCENT_BLOCKS_AND_ITEMS, node);
				case 2 -> collector.submitCustom(SubmitRenderPhases.AFTER_TERRAIN, node);
				case 3 -> collector.submitCustom(SubmitRenderPhases.SHADOWS, node);
				default -> collector.submitCustom(SubmitRenderPhases.SOLID, node);
			}
		};
	}
}
