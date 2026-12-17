package com.goldskinmc.pocketglobes.neoforge;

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
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterFeatureRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterSpecialModelRendererEvent;
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent;
import net.neoforged.neoforge.client.submit.RenderPhaseKeys;
import net.neoforged.neoforge.common.NeoForge;

/** NeoForge's client layer: the globe's renderers (placed and held, and the miniatures' feature renderer), the room packets, the stand-ins' ticks. */
@Mod(value = PocketGlobes.ID, dist = Dist.CLIENT)
public final class PocketGlobesNeoForgeClient {
	public PocketGlobesNeoForgeClient(IEventBus modBus) {
		com.goldskinmc.pocketglobes.common.globe.GlobeItem.clientPlayer = () -> net.minecraft.client.Minecraft.getInstance().player;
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
		Payloads.toServer = p -> net.neoforged.neoforge.client.network.ClientPacketDistributor.sendToServer(p);
		Payloads.onSettings = com.goldskinmc.pocketglobes.common.client.RoomSettingsScreen::onSettings;
		Payloads.onPortalInfo = com.goldskinmc.pocketglobes.common.client.PortalGlobeScreen::onInfo;
		modBus.addListener(net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent.class,
				event -> event.register(com.goldskinmc.pocketglobes.common.client.LeaveHold.KEY));
		// A swap's two sides shrinking into and growing out of the globe; the world round a room's globe, seen from inside
		NeoForge.EVENT_BUS.addListener(SubmitCustomGeometryEvent.class, event -> {
			SwapAnimations.submit(event.getPoseStack(), event.getSubmitNodeCollector(), event.getLevelRenderState().cameraRenderState);
			OutsideView.submit(event.getPoseStack(), event.getSubmitNodeCollector(), event.getLevelRenderState().cameraRenderState);
			com.goldskinmc.pocketglobes.common.client.RoomGlass.submit(event.getPoseStack(), event.getSubmitNodeCollector(), event.getLevelRenderState().cameraRenderState);
			GlobeZoom.submit(event.getPoseStack(), event.getSubmitNodeCollector(), event.getLevelRenderState().cameraRenderState);
			com.goldskinmc.pocketglobes.common.client.GhostOutline.submit(event.getPoseStack(), event.getSubmitNodeCollector(), event.getLevelRenderState().cameraRenderState);
		});
		RoomEnvSync.onClient = ClientRoomEnvs::onState;
		RoomRates.onRates = ClientRoomRates::accept;
		modBus.addListener(net.neoforged.neoforge.client.event.RegisterColorHandlersEvent.BlockTintSources.class, event -> {
			event.register(java.util.List.of(com.goldskinmc.pocketglobes.common.client.ShellTint.FLOOR), PocketGlobes.ROOM_FLOOR.get());
			event.register(java.util.List.of(com.goldskinmc.pocketglobes.common.client.ShellTint.FRAME), PocketGlobes.ROOM_FRAME.get());
		});
		modBus.addListener(EntityRenderersEvent.RegisterRenderers.class,
				event -> {
					event.registerBlockEntityRenderer(PocketGlobes.GLOBE_ENTITY.get(), RoomHolderRenderer::new);
					event.registerBlockEntityRenderer(PocketGlobes.GLOBE_EXTENSION_ENTITY.get(), com.goldskinmc.pocketglobes.common.client.AssemblyRenderer::new);
					event.registerBlockEntityRenderer(PocketGlobes.PORTAL_GLOBE_ENTITY.get(), com.goldskinmc.pocketglobes.common.client.PortalGlobeRenderer::new);
				});
		modBus.addListener(RegisterSpecialModelRendererEvent.class,
				event -> event.register(RoomHolderItemRenderer.ID, RoomHolderItemRenderer.Unbaked.MAP_CODEC));
		NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> ClientRooms.tick());
		// Rooms' blocks drawn from buffers on the graphics card: a renderer for each dispatcher that asks
		NeoForge.EVENT_BUS.addListener(RegisterFeatureRenderersEvent.class,
				event -> event.register(MiniatureFeatureRenderer.TYPE, new MiniatureFeatureRenderer()));
		MiniatureGpu.submitter = (collector, node, phase) -> {
			switch (phase) {
				case 1 -> collector.submitSpecial(RenderPhaseKeys.TRANSLUCENT_BLOCKS_AND_ITEMS, node);
				case 2 -> collector.submitSpecial(RenderPhaseKeys.AFTER_TERRAIN, node);
				case 3 -> collector.submitSpecial(RenderPhaseKeys.SHADOWS, node);
				default -> collector.submitSpecial(RenderPhaseKeys.SOLID, node);
			}
		};
	}
}
