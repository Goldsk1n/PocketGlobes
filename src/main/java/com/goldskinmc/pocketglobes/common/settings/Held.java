package com.goldskinmc.pocketglobes.common.settings;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;

/**
 * What a picked-up globe's room holds, for its tooltip (owner, Dec 17): the sky ({@code time} of day, -1 for none, its
 * {@code weather}, {@code running} when its own clock runs) and the biome ({@code biome}, empty while it follows).
 */
public record Held(int time, String weather, boolean running, String biome) {
	public static final Codec<Held> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.INT.optionalFieldOf("time", -1).forGetter(Held::time),
			Codec.STRING.optionalFieldOf("weather", "").forGetter(Held::weather),
			Codec.BOOL.optionalFieldOf("running", false).forGetter(Held::running),
			Codec.STRING.optionalFieldOf("biome", "").forGetter(Held::biome)).apply(i, Held::new));
	public static final StreamCodec<ByteBuf, Held> STREAM_CODEC = StreamCodec.composite(ByteBufCodecs.INT, Held::time, ByteBufCodecs.STRING_UTF8,
			Held::weather, ByteBufCodecs.BOOL, Held::running, ByteBufCodecs.STRING_UTF8, Held::biome, Held::new);
}
