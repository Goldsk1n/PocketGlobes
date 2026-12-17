package com.goldskinmc.pocketglobes.common.sync;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * The mod's packets. All go server to client but {@link Leave}, {@link TransitionChoice}, {@link TurnFolded} and {@link GlassTool}. Each loader
 * registers them and hands them on ({@code ClientRooms}, {@code Rooms.leaveBy}, {@code RoomSettings}).
 */
public final class Payloads {
	/** Set by the client's entry point; a dedicated server never receives these packets, so they stay no-ops there. */
	public static java.util.function.Consumer<Snapshot> onSnapshot = p -> {
	};
	public static java.util.function.Consumer<Entities> onEntities = p -> {
	};
	public static java.util.function.Consumer<SwapEffect> onSwapEffect = p -> {
	};
	public static java.util.function.Consumer<Strike> onStrike = p -> {
	};
	public static java.util.function.Consumer<Outside> onOutside = p -> {
	};
	public static java.util.function.Consumer<OutsideMove> onOutsideMove = p -> {
	};
	public static java.util.function.Consumer<OutsideDiff> onOutsideDiff = p -> {
	};
	public static java.util.function.Consumer<OutsideBeyond> onOutsideBeyond = p -> {
	};
	public static java.util.function.Consumer<OutsideEntities> onOutsideEntities = p -> {
	};
	public static java.util.function.Consumer<Zoom> onZoom = p -> {
	};
	public static java.util.function.Consumer<ZoomOut> onZoomOut = p -> {
	};
	/** Sends a packet to the server; set by the client's entry point. */
	public static java.util.function.Consumer<CustomPacketPayload> toServer = p -> {
	};

	/** Client to server: the player asks to leave the room they are in by a side (a {@code Direction}'s 3D data value). */
	public record Leave(int side, int section) implements CustomPacketPayload {
		public static final Type<Leave> TYPE = new Type<>(PocketGlobes.id("leave"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Leave> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Leave::side,
				ByteBufCodecs.VAR_INT, Leave::section, Leave::new);

		/** By the leave key: out of the section the player stands in. */
		public Leave(int side) {
			this(side, -1);
		}

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	/** Client to server: the player's transitions option ({@code Transitions}' ordinal), on joining and when it changes. */
	public record TransitionChoice(int mode) implements CustomPacketPayload {
		public static final Type<TransitionChoice> TYPE = new Type<>(PocketGlobes.id("transitions"));
		public static final StreamCodec<RegistryFriendlyByteBuf, TransitionChoice> CODEC = ByteBufCodecs.VAR_INT.<RegistryFriendlyByteBuf>cast()
				.map(TransitionChoice::new, TransitionChoice::mode);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	/** Client to server: the quarter turns (0 to 3) to set the folded globe in the player's hand down with (scroll, Dec 14). */
	public record TurnFolded(int quarters) implements CustomPacketPayload {
		public static final Type<TurnFolded> TYPE = new Type<>(PocketGlobes.id("turn_folded"));
		public static final StreamCodec<RegistryFriendlyByteBuf, TurnFolded> CODEC = ByteBufCodecs.VAR_INT.<RegistryFriendlyByteBuf>cast()
				.map(TurnFolded::new, TurnFolded::quarters);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	/** Client to server: a clock or compass used on the glass of the room the player stands in (holds its sky or biome). */
	public record GlassTool(int room) implements CustomPacketPayload {
		public static final Type<GlassTool> TYPE = new Type<>(PocketGlobes.id("glass_tool"));
		public static final StreamCodec<RegistryFriendlyByteBuf, GlassTool> CODEC = ByteBufCodecs.VAR_INT.<RegistryFriendlyByteBuf>cast()
				.map(GlassTool::new, GlassTool::room);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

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
	/**
	 * A room's creatures that changed this tick ({@code entities}) and the ids that left it ({@code gone}); when {@code full},
	 * the whole list, and the client drops every stand-in not in it.
	 */
	public record Entities(int room, int tick, List<EntitySnap> entities, List<Integer> gone, boolean full) implements CustomPacketPayload {
		public static final Type<Entities> TYPE = new Type<>(PocketGlobes.id("room_entities"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Entities> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, Entities::room, ByteBufCodecs.VAR_INT, Entities::tick, EntitySnap.LIST, Entities::entities,
				ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list(256)), Entities::gone, ByteBufCodecs.BOOL, Entities::full, Entities::new);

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
	/** Lightning struck in {@code room} at room-local {@code (x, y, z)}: its miniature flashes and shows the bolt (Dec 16). */
	public record Strike(int room, int x, int y, int z) implements CustomPacketPayload {
		public static final Type<Strike> TYPE = new Type<>(PocketGlobes.id("strike"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Strike> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT, Strike::room,
				ByteBufCodecs.VAR_INT, Strike::x, ByteBufCodecs.VAR_INT, Strike::y, ByteBufCodecs.VAR_INT, Strike::z, Strike::new);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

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
	 * corner is {@code min}, round the globe ({@code OutsideWatch}). A {@code held} globe stands in no block of its own (in a
	 * hand, a minecart, a hopper, lying on the ground) and may move: where it is comes in {@link OutsideMove}s; the area reaches
	 * a margin further and is moved on, by an {@link OutsideDiff}, only when the globe leaves the margin.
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
	/**
	 * Going into a placed globe: the camera flies into its miniature over {@code ticks} ticks, to where the player will stand
	 * in the room ({@code arrival}, the feet, in the room's blocks from its corner) facing {@code yaw}; the server moves them in
	 * as it ends. {@code ticks} 0 calls a flight off (the player walked away, the globe went).
	 */
	public record Zoom(int room, BlockPos globe, double ax, double ay, double az, float yaw, int ticks, java.util.Optional<Dest> dest)
			implements CustomPacketPayload {
		public static final Type<Zoom> TYPE = new Type<>(PocketGlobes.id("zoom"));
		public static final StreamCodec<RegistryFriendlyByteBuf, Zoom> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, Zoom::room, BlockPos.STREAM_CODEC, Zoom::globe, ByteBufCodecs.DOUBLE, Zoom::ax, ByteBufCodecs.DOUBLE, Zoom::ay,
				ByteBufCodecs.DOUBLE, Zoom::az, ByteBufCodecs.FLOAT, Zoom::yaw, ByteBufCodecs.VAR_INT, Zoom::ticks,
				ByteBufCodecs.optional(Dest.CODEC), Zoom::dest, Zoom::new);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	/**
	 * Where a flight into a portal globe lands (Dec 11): the partner's level, and the lowest corner of the cube its miniature
	 * shows there ({@code ax, ay, az} of the {@link Zoom} are from it). A room's flight has none: its room is the place.
	 */
	public record Dest(net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension, BlockPos origin) {
		public static final StreamCodec<io.netty.buffer.ByteBuf, Dest> CODEC = StreamCodec.composite(
				net.minecraft.resources.ResourceKey.streamCodec(net.minecraft.core.registries.Registries.DIMENSION), Dest::dimension,
				BlockPos.STREAM_CODEC, Dest::origin, Dest::new);
	}

	/**
	 * Leaving a room by a placed globe, sent just before the move: the camera starts in the globe's miniature where the player
	 * stood in the room ({@code from}, the feet, in the room's blocks from its corner) and flies out to where they stand
	 * beside it ({@code to}, the feet, in the world), over {@code ticks}. {@code holder} is the globe's block, for its frame.
	 */
	public record ZoomOut(int room, BlockPos globe, net.minecraft.world.level.block.state.BlockState holder, net.minecraft.world.phys.Vec3 from,
			net.minecraft.world.phys.Vec3 to, int ticks) implements CustomPacketPayload {
		public static final Type<ZoomOut> TYPE = new Type<>(PocketGlobes.id("zoom_out"));
		public static final StreamCodec<RegistryFriendlyByteBuf, ZoomOut> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, ZoomOut::room, BlockPos.STREAM_CODEC, ZoomOut::globe,
				ByteBufCodecs.idMapper(net.minecraft.world.level.block.Block.BLOCK_STATE_REGISTRY), ZoomOut::holder,
				net.minecraft.world.phys.Vec3.STREAM_CODEC, ZoomOut::from, net.minecraft.world.phys.Vec3.STREAM_CODEC, ZoomOut::to,
				ByteBufCodecs.VAR_INT, ZoomOut::ticks, ZoomOut::new);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	/**
	 * For a player in {@code room} whose globe stands in another room: the world round that room's globe ({@code outside},
	 * a small area, its {@code room} the other room), or empty when the globe stands in no room. The client paints its look
	 * behind everything, so beyond the other room's glass there is that world, not empty sky (owner, Dec 10).
	 */
	public record OutsideBeyond(int room, java.util.Optional<Outside> outside) implements CustomPacketPayload {
		public static final Type<OutsideBeyond> TYPE = new Type<>(PocketGlobes.id("outside_beyond"));
		public static final StreamCodec<RegistryFriendlyByteBuf, OutsideBeyond> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, OutsideBeyond::room, ByteBufCodecs.optional(Outside.CODEC), OutsideBeyond::outside, OutsideBeyond::new);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	/** The outside area of {@code room} changed or moved on: what turns the one the player has into the new one. */
	public record OutsideDiff(int room, AreaDiff diff) implements CustomPacketPayload {
		public static final Type<OutsideDiff> TYPE = new Type<>(PocketGlobes.id("outside_diff"));
		public static final StreamCodec<RegistryFriendlyByteBuf, OutsideDiff> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, OutsideDiff::room, AreaDiff.CODEC, OutsideDiff::diff, OutsideDiff::new);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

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
	/** The creatures round the globe that changed, as {@link Entities}, placed from {@code origin}. */
	public record OutsideEntities(int room, BlockPos origin, int tick, List<EntitySnap> entities, List<Integer> gone, boolean full)
			implements CustomPacketPayload {
		public static final Type<OutsideEntities> TYPE = new Type<>(PocketGlobes.id("outside_entities"));
		public static final StreamCodec<RegistryFriendlyByteBuf, OutsideEntities> CODEC = StreamCodec.composite(
				ByteBufCodecs.VAR_INT, OutsideEntities::room, BlockPos.STREAM_CODEC, OutsideEntities::origin, ByteBufCodecs.VAR_INT,
				OutsideEntities::tick, EntitySnap.LIST, OutsideEntities::entities, ByteBufCodecs.VAR_INT.apply(ByteBufCodecs.list(256)),
				OutsideEntities::gone, ByteBufCodecs.BOOL, OutsideEntities::full, OutsideEntities::new);

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	private Payloads() {
	}
}
