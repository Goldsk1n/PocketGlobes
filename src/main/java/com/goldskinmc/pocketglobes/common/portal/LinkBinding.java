package com.goldskinmc.pocketglobes.common.portal;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * The first globe a Globe Link was used on (Dec 15): where it stands, the room it opens (0 for a globe holding none) and that
 * room's name when bound, for the tooltip and messages.
 */
public record LinkBinding(GlobalPos pos, int room, String name) {
	public static final Codec<LinkBinding> CODEC = RecordCodecBuilder.create(i -> i.group(
			GlobalPos.CODEC.fieldOf("pos").forGetter(LinkBinding::pos),
			Codec.INT.fieldOf("room").forGetter(LinkBinding::room),
			Codec.STRING.optionalFieldOf("name", "").forGetter(LinkBinding::name)).apply(i, LinkBinding::new));
	public static final StreamCodec<ByteBuf, LinkBinding> STREAM_CODEC = StreamCodec.composite(
			GlobalPos.STREAM_CODEC, LinkBinding::pos, ByteBufCodecs.VAR_INT, LinkBinding::room, ByteBufCodecs.STRING_UTF8, LinkBinding::name,
			LinkBinding::new);

	/** The globe as players read it: its room's name, else where it stands. */
	public Component label() {
		return label(name, pos);
	}

	public static Component label(String name, GlobalPos pos) {
		return name.isEmpty()
				? Component.translatable("pocketglobes.link.globe_at", pos.pos().getX(), pos.pos().getY(), pos.pos().getZ())
				: Component.literal(name);
	}
}
