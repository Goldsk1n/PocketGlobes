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
	public static java.util.function.Consumer<Outside> onOutside = p -> {
	};
	public static java.util.function.Consumer<OutsideMove> onOutsideMove = p -> {
	};
	public static java.util.function.Consumer<OutsideEntities> onOutsideEntities = p -> {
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

	/**
	 * The world round the globe of {@code room} (of {@code size}³), for a player inside it: the cube {@code area} whose lowest
	 * corner is {@code min}, centred on the globe ({@code OutsideWatch}). A {@code held} globe moves with its holder: where it
	 * is comes in {@link OutsideMove}s, and the area is taken again round them as they walk.
	 */
	public record Outside(int room, int size, BlockPos min, RoomSnapshot area, boolean held) implements CustomPacketPayload {
		public static final Type<Outside> TYPE = new Type<>(PocketGlobes.id("outside"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Outside> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, Outside::room, ByteBufCodecs.VAR_INT, Outside::size, BlockPos.STREAM_CODEC, Outside::min, RoomSnapshot.CODEC,
				Outside::area, ByteBufCodecs.BOOL, Outside::held, Outside::new);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	/**
	 * Where a held globe of {@code room} is this tick: the lowest corner of the block it would fill if it were placed there, in
	 * its holder's world, and how far it is turned ({@code yaw}, the holder's body's, 0 facing south). Sent every tick it moved
	 * or turned to the players inside, who draw the outside following it.
	 */
	public record OutsideMove(int room, double x, double y, double z, float yaw) implements CustomPacketPayload {
		public static final Type<OutsideMove> TYPE = new Type<>(PocketGlobes.id("outside_move"));
		public static final StreamCodec<RegistryFriendlyByteBuf, OutsideMove> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, OutsideMove::room, ByteBufCodecs.DOUBLE, OutsideMove::x, ByteBufCodecs.DOUBLE, OutsideMove::y,
				ByteBufCodecs.DOUBLE, OutsideMove::z, ByteBufCodecs.FLOAT, OutsideMove::yaw, OutsideMove::new);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	/**
	 * The creatures round the globe of {@code room}, for a player inside it, every tick: places in blocks from {@code origin},
	 * which stays the same for as long as the player is in the room (a held globe's area moves, its creatures must not jump).
	 */
	public record OutsideEntities(int room, BlockPos origin, int tick, List<EntitySnap> entities) implements CustomPacketPayload {
		public static final Type<OutsideEntities> TYPE = new Type<>(PocketGlobes.id("outside_entities"));
		public static final StreamCodec<RegistryFriendlyByteBuf, OutsideEntities> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, OutsideEntities::room, BlockPos.STREAM_CODEC, OutsideEntities::origin, ByteBufCodecs.VAR_INT,
				OutsideEntities::tick, EntitySnap.LIST, OutsideEntities::entities, OutsideEntities::new);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	private Payloads() {
	}
}
