package com.goldskinmc.pocketglobes.fabric;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.client.ClientRooms;
import com.goldskinmc.pocketglobes.common.client.GlobeRenderer;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
import com.goldskinmc.pocketglobes.common.time.ClientRoomRates;
import com.goldskinmc.pocketglobes.common.time.RoomRates;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderers;

/** Fabric's client layer: the globe's renderer, the room packets, the stand-ins' ticks. */
public final class PocketGlobesFabricClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		BlockEntityRenderers.register(PocketGlobes.GLOBE_ENTITY.get(), GlobeRenderer::new);
		Payloads.onSnapshot = ClientRooms::onSnapshot;
		Payloads.onEntities = ClientRooms::onEntities;
		ClientPlayNetworking.registerGlobalReceiver(Payloads.Snapshot.TYPE, (payload, context) -> Payloads.onSnapshot.accept(payload));
		ClientPlayNetworking.registerGlobalReceiver(Payloads.Entities.TYPE, (payload, context) -> Payloads.onEntities.accept(payload));
		RoomRates.onRates = ClientRoomRates::accept;
		ClientPlayNetworking.registerGlobalReceiver(RoomRates.TYPE, (payload, context) -> RoomRates.onRates.accept(payload));
		ClientTickEvents.END_CLIENT_TICK.register(client -> ClientRooms.tick());
	}
}
