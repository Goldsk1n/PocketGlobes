package com.goldskinmc.pocketglobes.common.room;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;

/**
 * Where a globe is: placed as a block ({@code placed}, any {@link com.goldskinmc.pocketglobes.common.holder.RoomHolder}), or
 * carried by an entity ({@code holder}). A player's way back out of a room is the globe they went in through, found again by
 * this.
 */
public record GlobeRef(Optional<GlobalPos> placed, Optional<UUID> holder) {
	public static final Codec<GlobeRef> CODEC = RecordCodecBuilder.create(i -> i.group(
			GlobalPos.CODEC.optionalFieldOf("placed").forGetter(GlobeRef::placed),
			UUIDUtil.CODEC.optionalFieldOf("holder").forGetter(GlobeRef::holder)).apply(i, GlobeRef::new));

	public static GlobeRef placed(GlobalPos pos) {
		return new GlobeRef(Optional.of(pos), Optional.empty());
	}

	public static GlobeRef held(UUID holder) {
		return new GlobeRef(Optional.empty(), Optional.of(holder));
	}

	@Override
	public String toString() {
		return placed.map(p -> p.dimension().identifier() + " " + p.pos().toShortString()).orElseGet(() -> "held by " + holder.orElse(null));
	}
}
