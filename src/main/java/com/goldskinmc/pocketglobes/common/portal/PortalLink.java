package com.goldskinmc.pocketglobes.common.portal;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * Which end of which pair a portal globe is (Dec 11, portal globes' first slice): made two at a time ({@code /pocketglobes
 * portal}), {@code side} 0 and 1 of {@code pair}. Each shows the place round the other and leads there.
 */
public record PortalLink(int pair, int side) {
	public static final Codec<PortalLink> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.INT.fieldOf("pair").forGetter(PortalLink::pair),
			Codec.INT.fieldOf("side").forGetter(PortalLink::side)).apply(i, PortalLink::new));
	public static final StreamCodec<ByteBuf, PortalLink> STREAM_CODEC = StreamCodec.composite(
			ByteBufCodecs.VAR_INT, PortalLink::pair, ByteBufCodecs.VAR_INT, PortalLink::side, PortalLink::new);

	/** The other end of the pair. */
	public PortalLink partner() {
		return new PortalLink(pair, 1 - side);
	}

	/**
	 * The id this end's view goes under on the client, as a room's would: what it shows is the place round its partner. Never a
	 * room (rooms count up from 0; the outside's looks are at -1,000,000 and below, creatures' stand-ins at -3,000,000).
	 */
	public int view() {
		return viewOf(pair, side);
	}

	public static int viewOf(int pair, int side) {
		return -2_000_000 - (pair * 2 + side);
	}

	/** Whether an id is a portal end's view. */
	public static boolean isView(int id) {
		return id <= -2_000_000 && id > -3_000_000;
	}

	/** The end whose view has this id ({@link #isView} first). */
	public static PortalLink ofView(int view) {
		int n = -2_000_000 - view;
		return new PortalLink(n / 2, n % 2);
	}
}
