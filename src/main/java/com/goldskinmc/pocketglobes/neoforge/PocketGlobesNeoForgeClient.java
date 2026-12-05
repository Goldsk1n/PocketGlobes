package com.goldskinmc.pocketglobes.neoforge;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.client.ClientRoomEnvs;
import com.goldskinmc.pocketglobes.common.client.ClientRooms;
import com.goldskinmc.pocketglobes.common.client.GlobeItemRenderer;
import com.goldskinmc.pocketglobes.common.client.GlobeRenderer;
import com.goldskinmc.pocketglobes.common.env.RoomEnvSync;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
import com.goldskinmc.pocketglobes.common.time.ClientRoomRates;
import com.goldskinmc.pocketglobes.common.time.RoomRates;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterSpecialModelRendererEvent;
import net.neoforged.neoforge.common.NeoForge;

/** NeoForge's client layer: the globe's renderers (placed and held), the room packets, the stand-ins' ticks. */
@Mod(value = PocketGlobes.ID, dist = Dist.CLIENT)
public final class PocketGlobesNeoForgeClient {
	public PocketGlobesNeoForgeClient(IEventBus modBus) {
		Payloads.onSnapshot = ClientRooms::onSnapshot;
		Payloads.onEntities = ClientRooms::onEntities;
		RoomEnvSync.onClient = ClientRoomEnvs::onState;
		RoomRates.onRates = ClientRoomRates::accept;
		modBus.addListener(EntityRenderersEvent.RegisterRenderers.class,
				event -> event.registerBlockEntityRenderer(PocketGlobes.GLOBE_ENTITY.get(), GlobeRenderer::new));
		modBus.addListener(RegisterSpecialModelRendererEvent.class,
				event -> event.register(GlobeItemRenderer.ID, GlobeItemRenderer.Unbaked.MAP_CODEC));
		NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> ClientRooms.tick());
	}
}
