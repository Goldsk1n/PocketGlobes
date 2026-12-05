package com.goldskinmc.pocketglobes.common.sync;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** The mod's packets, all server to client. Each loader registers them and hands them to {@code ClientRooms}. */
public final class Payloads {
	/** Set by the client's entry point; a dedicated server never receives these packets, so they stay no-ops there. */
	public static java.util.function.Consumer<Snapshot> onSnapshot = p -> {
	};
	public static java.util.function.Consumer<Entities> onEntities = p -> {
	};
	public static java.util.function.Consumer<SwapEffect> onSwapEffect = p -> {
	};

	/** A room's blocks and light, whole, when it changed. */
	public record Snapshot(RoomSnapshot snapshot) implements CustomPacketPayload {
		public static final Type<Snapshot> TYPE = new Type<>(PocketGlobes.id("room_snapshot"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Snapshot> CODEC = RoomSnapshot.CODEC.map(Snapshot::new, Snapshot::snapshot);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	/** The entities in a room this tick. */
	public record Entities(int room, int tick, List<EntitySnap> entities) implements CustomPacketPayload {
		public static final Type<Entities> TYPE = new Type<>(PocketGlobes.id("room_entities"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Entities> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, Entities::room, ByteBufCodecs.VAR_INT, Entities::tick, EntitySnap.LIST, Entities::entities, Entities::new);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	/**
	 * A swap seen: the box's contents ({@code in}, as they stood) shrink into the globe held by entity {@code holder}, and the
	 * room's ({@code out}, turned as they will be placed) grow out of it into the box whose lowest corner is {@code min}. Sent
	 * before the swap's block changes, so it arrives first.
	 */
	public record SwapEffect(int holder, BlockPos min, RoomSnapshot in, RoomSnapshot out) implements CustomPacketPayload {
		public static final Type<SwapEffect> TYPE = new Type<>(PocketGlobes.id("swap_effect"));
		public static final StreamCodec<RegistryFriendlyByteBuf, SwapEffect> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, SwapEffect::holder, BlockPos.STREAM_CODEC, SwapEffect::min, RoomSnapshot.CODEC, SwapEffect::in,
				RoomSnapshot.CODEC, SwapEffect::out, SwapEffect::new);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	private Payloads() {
	}
}
