package com.goldskinmc.pocketglobes.fabric;

import com.goldskinmc.pocketglobes.common.Platform;
import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.PocketGlobesCommands;
import com.goldskinmc.pocketglobes.common.PocketGlobesServer;
import com.goldskinmc.pocketglobes.common.env.RoomEnvSync;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
import com.goldskinmc.pocketglobes.common.time.RoomRates;
import java.util.function.Supplier;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;

/** Fabric's layer: registration in order, packets, ticks, commands. */
public final class PocketGlobesFabric implements ModInitializer, Platform {
	@Override
	@SuppressWarnings("unchecked")
	public void onInitialize() {
		PocketGlobes.platform = this;
		PocketGlobes.register(new PocketGlobes.Registrar() {
			@Override
			public <T> void register(ResourceKey<? extends Registry<T>> registry, Identifier id, Supplier<T> value) {
				Registry.register((Registry<T>) BuiltInRegistries.REGISTRY.getValue(registry.identifier()), id, value.get());
			}
		});
		PayloadTypeRegistry.clientboundPlay().register(Payloads.Snapshot.TYPE, Payloads.Snapshot.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Payloads.Entities.TYPE, Payloads.Entities.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Payloads.SwapEffect.TYPE, Payloads.SwapEffect.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Payloads.Strike.TYPE, Payloads.Strike.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Payloads.Outside.TYPE, Payloads.Outside.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Payloads.OutsideMove.TYPE, Payloads.OutsideMove.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Payloads.OutsideDiff.TYPE, Payloads.OutsideDiff.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Payloads.OutsideBeyond.TYPE, Payloads.OutsideBeyond.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Payloads.Zoom.TYPE, Payloads.Zoom.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Payloads.ZoomOut.TYPE, Payloads.ZoomOut.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Payloads.OutsideEntities.TYPE, Payloads.OutsideEntities.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(RoomEnvSync.State.TYPE, RoomEnvSync.State.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(RoomRates.TYPE, RoomRates.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Payloads.Rules.TYPE, Payloads.Rules.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(Payloads.Leave.TYPE, Payloads.Leave.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(Payloads.TransitionChoice.TYPE, Payloads.TransitionChoice.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(Payloads.TurnFolded.TYPE, Payloads.TurnFolded.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Payloads.Settings.TYPE, Payloads.Settings.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(Payloads.OpenSettings.TYPE, Payloads.OpenSettings.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(Payloads.SettingsChange.TYPE, Payloads.SettingsChange.CODEC);
		PayloadTypeRegistry.clientboundPlay().register(Payloads.PortalInfo.TYPE, Payloads.PortalInfo.CODEC);
		PayloadTypeRegistry.serverboundPlay().register(Payloads.Unlink.TYPE, Payloads.Unlink.CODEC);
		ServerPlayNetworking.registerGlobalReceiver(Payloads.Unlink.TYPE, (payload, context) -> com.goldskinmc.pocketglobes.common.portal.Unlinking.unlink(context.player(), payload.pos()));
		ServerPlayNetworking.registerGlobalReceiver(Payloads.OpenSettings.TYPE, (payload, context) -> com.goldskinmc.pocketglobes.common.settings.RoomSettings.openFromInside(context.player(), payload.room()));
		ServerPlayNetworking.registerGlobalReceiver(Payloads.SettingsChange.TYPE, (payload, context) -> com.goldskinmc.pocketglobes.common.settings.RoomSettings.change(context.player(), payload));
		ServerPlayNetworking.registerGlobalReceiver(Payloads.TransitionChoice.TYPE,
				(payload, context) -> com.goldskinmc.pocketglobes.common.room.Transitions.choose(context.player(), payload.mode()));
		ServerPlayNetworking.registerGlobalReceiver(Payloads.TurnFolded.TYPE,
				(payload, context) -> com.goldskinmc.pocketglobes.common.globe.GlobeItem.turnHeld(context.player(), payload.quarters()));
		ServerPlayNetworking.registerGlobalReceiver(Payloads.Leave.TYPE,
				(payload, context) -> com.goldskinmc.pocketglobes.common.room.Rooms.leaveBy(context.player(), payload.side(), payload.section()));
		ServerTickEvents.END_SERVER_TICK.register(PocketGlobesServer::tick);
		ServerLifecycleEvents.SERVER_STOPPING.register(PocketGlobesServer::stopping);
		ServerLifecycleEvents.SERVER_STOPPED.register(server -> PocketGlobesServer.stopped());
		CommandRegistrationCallback.EVENT.register((dispatcher, context, selection) -> PocketGlobesCommands.register(dispatcher));
	}

	@Override
	public void send(ServerPlayer player, CustomPacketPayload payload) {
		ServerPlayNetworking.send(player, payload);
	}

	@Override
	public java.nio.file.Path configDir() {
		return net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir();
	}

	@Override
	public boolean isModLoaded(String id) {
		return FabricLoader.getInstance().isModLoaded(id);
	}

	@Override
	public boolean mayBreak(ServerPlayer player, ServerLevel level, BlockPos pos, BlockState state) {
		return !player.blockActionRestricted(level, pos, player.gameMode.getGameModeForPlayer())
				&& PlayerBlockBreakEvents.BEFORE.invoker().beforeBlockBreak(level, player, pos, state, level.getBlockEntity(pos));
	}

	@Override
	public net.minecraft.world.item.CreativeModeTab.Builder creativeTab() {
		return net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab.builder();
	}

	@Override
	public boolean mayUse(ServerPlayer player, ServerLevel level, BlockPos pos) {
		var hit = new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(pos), net.minecraft.core.Direction.UP, pos, false);
		var result = net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.invoker()
				.interact(player, level, net.minecraft.world.InteractionHand.MAIN_HAND, hit);
		return !(result instanceof net.minecraft.world.InteractionResult.Fail);
	}
}
