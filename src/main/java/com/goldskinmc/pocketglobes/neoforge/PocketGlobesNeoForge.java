package com.goldskinmc.pocketglobes.neoforge;

import com.goldskinmc.pocketglobes.common.Platform;
import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.PocketGlobesCommands;
import com.goldskinmc.pocketglobes.common.PocketGlobesServer;
import com.goldskinmc.pocketglobes.common.env.RoomEnvSync;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
import com.goldskinmc.pocketglobes.common.time.RoomRates;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

/** NeoForge's layer: registration in each registry's event, packets, ticks, commands. */
@Mod(PocketGlobes.ID)
public final class PocketGlobesNeoForge implements Platform {
	private record Pending(ResourceKey<? extends Registry<?>> registry, Identifier id, Supplier<?> value) {
	}

	public PocketGlobesNeoForge(IEventBus modBus) {
		PocketGlobes.platform = this;
		List<Pending> pending = new ArrayList<>();
		PocketGlobes.register(new PocketGlobes.Registrar() {
			@Override
			public <T> void register(ResourceKey<? extends Registry<T>> registry, Identifier id, Supplier<T> value) {
				pending.add(new Pending(registry, id, value));
			}
		});
		modBus.addListener(RegisterEvent.class, event -> {
			for (Pending p : pending) {
				if (p.registry.equals(event.getRegistryKey())) {
					registerRaw(event, p);
				}
			}
		});
		modBus.addListener(RegisterPayloadHandlersEvent.class, event -> event.registrar("1")
				.playToClient(Payloads.Snapshot.TYPE, Payloads.Snapshot.CODEC, (payload, context) -> Payloads.onSnapshot.accept(payload))
				.playToClient(Payloads.Entities.TYPE, Payloads.Entities.CODEC, (payload, context) -> Payloads.onEntities.accept(payload))
				.playToClient(Payloads.SwapEffect.TYPE, Payloads.SwapEffect.CODEC, (payload, context) -> Payloads.onSwapEffect.accept(payload))
				.playToClient(Payloads.Strike.TYPE, Payloads.Strike.CODEC, (payload, context) -> Payloads.onStrike.accept(payload))
				.playToClient(Payloads.Outside.TYPE, Payloads.Outside.CODEC, (payload, context) -> Payloads.onOutside.accept(payload))
				.playToClient(Payloads.OutsideMove.TYPE, Payloads.OutsideMove.CODEC, (payload, context) -> Payloads.onOutsideMove.accept(payload))
				.playToClient(Payloads.OutsideDiff.TYPE, Payloads.OutsideDiff.CODEC, (payload, context) -> Payloads.onOutsideDiff.accept(payload))
				.playToClient(Payloads.OutsideBeyond.TYPE, Payloads.OutsideBeyond.CODEC, (payload, context) -> Payloads.onOutsideBeyond.accept(payload))
				.playToClient(Payloads.Zoom.TYPE, Payloads.Zoom.CODEC, (payload, context) -> Payloads.onZoom.accept(payload))
				.playToClient(Payloads.ZoomOut.TYPE, Payloads.ZoomOut.CODEC, (payload, context) -> Payloads.onZoomOut.accept(payload))
				.playToClient(Payloads.OutsideEntities.TYPE, Payloads.OutsideEntities.CODEC, (payload, context) -> Payloads.onOutsideEntities.accept(payload))
				.playToClient(RoomEnvSync.State.TYPE, RoomEnvSync.State.CODEC, (payload, context) -> RoomEnvSync.onClient.accept(payload))
				.playToClient(RoomRates.TYPE, RoomRates.CODEC, (payload, context) -> RoomRates.onRates.accept(payload))
				.playToClient(Payloads.Rules.TYPE, Payloads.Rules.CODEC, (payload, context) -> Payloads.onRules.accept(payload))
				.playToClient(Payloads.Settings.TYPE, Payloads.Settings.CODEC, (payload, context) -> Payloads.onSettings.accept(payload))
				.playToClient(Payloads.PortalInfo.TYPE, Payloads.PortalInfo.CODEC, (payload, context) -> Payloads.onPortalInfo.accept(payload))
				.playToServer(Payloads.Unlink.TYPE, Payloads.Unlink.CODEC, (payload, context) -> {
					if (context.player() instanceof ServerPlayer player) {
						com.goldskinmc.pocketglobes.common.portal.Unlinking.unlink(player, payload.pos());
					}
				})
				.playToServer(Payloads.OpenSettings.TYPE, Payloads.OpenSettings.CODEC, (payload, context) -> {
					if (context.player() instanceof ServerPlayer player) {
						com.goldskinmc.pocketglobes.common.settings.RoomSettings.openFromInside(player, payload.room());
					}
				})
				.playToServer(Payloads.SettingsChange.TYPE, Payloads.SettingsChange.CODEC, (payload, context) -> {
					if (context.player() instanceof ServerPlayer player) {
						com.goldskinmc.pocketglobes.common.settings.RoomSettings.change(player, payload);
					}
				})
				.playToServer(Payloads.TransitionChoice.TYPE, Payloads.TransitionChoice.CODEC, (payload, context) -> {
					if (context.player() instanceof ServerPlayer player) {
						com.goldskinmc.pocketglobes.common.room.Transitions.choose(player, payload.mode());
					}
				})
				.playToServer(Payloads.TurnFolded.TYPE, Payloads.TurnFolded.CODEC, (payload, context) -> {
					if (context.player() instanceof ServerPlayer player) {
						com.goldskinmc.pocketglobes.common.globe.GlobeItem.turnHeld(player, payload.quarters());
					}
				})
				.playToServer(Payloads.Leave.TYPE, Payloads.Leave.CODEC, (payload, context) -> {
					if (context.player() instanceof ServerPlayer player) {
						com.goldskinmc.pocketglobes.common.room.Rooms.leaveBy(player, payload.side(), payload.section());
					}
				}));
		NeoForge.EVENT_BUS.addListener(ServerTickEvent.Post.class, event -> PocketGlobesServer.tick(event.getServer()));
		NeoForge.EVENT_BUS.addListener(ServerStoppingEvent.class, event -> PocketGlobesServer.stopping(event.getServer()));
		NeoForge.EVENT_BUS.addListener(ServerStoppedEvent.class, event -> PocketGlobesServer.stopped());
		NeoForge.EVENT_BUS.addListener(RegisterCommandsEvent.class, event -> PocketGlobesCommands.register(event.getDispatcher()));
	}

	@SuppressWarnings({"unchecked", "rawtypes"})
	private static void registerRaw(RegisterEvent event, Pending p) {
		event.register((ResourceKey) p.registry, p.id, (Supplier) p.value);
	}

	@Override
	public void send(ServerPlayer player, CustomPacketPayload payload) {
		PacketDistributor.sendToPlayer(player, payload);
	}

	@Override
	public java.nio.file.Path configDir() {
		return net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get();
	}

	@Override
	public boolean isModLoaded(String id) {
		return ModList.get().isLoaded(id);
	}

	@Override
	public boolean mayBreak(ServerPlayer player, ServerLevel level, BlockPos pos, BlockState state) {
		return !CommonHooks.fireBlockBreak(level, player.gameMode.getGameModeForPlayer(), player, pos, state).isCanceled();
	}

	@Override
	public net.minecraft.world.item.CreativeModeTab.Builder creativeTab() {
		return net.minecraft.world.item.CreativeModeTab.builder();
	}

	@Override
	public boolean mayUse(ServerPlayer player, ServerLevel level, BlockPos pos) {
		var hit = new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(pos), net.minecraft.core.Direction.UP, pos, false);
		return !CommonHooks.onRightClickBlock(player, net.minecraft.world.InteractionHand.MAIN_HAND, pos, hit).isCanceled();
	}
}
