package com.goldskinmc.pocketglobes.common.time;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import io.netty.buffer.ByteBuf;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/**
 * Server to client: every room whose rate is not normal, room id to quarters. Sent whole to players in the pocket
 * dimension when they arrive and whenever a rate changes ({@link RoomTimes#tick}); the client freezes entities in frozen
 * rooms with it ({@link ClientRoomRates}).
 */
public record RoomRates(Map<Integer, Integer> quarters) implements CustomPacketPayload {
	public static final Type<RoomRates> TYPE = new Type<>(PocketGlobes.id("room_rates"));
	public static final StreamCodec<ByteBuf, RoomRates> CODEC = ByteBufCodecs.<ByteBuf, Integer, Integer, Map<Integer, Integer>>map(HashMap::new,
			ByteBufCodecs.VAR_INT, ByteBufCodecs.VAR_INT).map(RoomRates::new, RoomRates::quarters);

	/** Set by the client's entry point; a dedicated server never receives this packet. */
	public static Consumer<RoomRates> onRates = p -> {
	};

	@Override
	public Type<? extends CustomPacketPayload> type() {
		return TYPE;
	}
}
