package com.goldskinmc.pocketglobes.common.room;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.UUIDUtil;

/**
 * Where a globe is: placed as a block ({@code placed}, any {@link com.goldskinmc.pocketglobes.common.holder.RoomHolder}),
 * carried by an entity ({@code holder}: a creature or player, an item lying on the ground, an item frame, a minecart), or
 * kept in a container block ({@code placed} with {@code stored}). {@code id} is which globe it is, when known: a player's way
 * out of a room is the globe they went in through, followed by its id wherever it is taken ({@link GlobeTrail}).
 */
public record GlobeRef(Optional<GlobalPos> placed, Optional<UUID> holder, Optional<UUID> id, boolean stored) {
	public static final Codec<GlobeRef> CODEC = RecordCodecBuilder.create(i -> i.group(
			GlobalPos.CODEC.optionalFieldOf("placed").forGetter(GlobeRef::placed),
			UUIDUtil.CODEC.optionalFieldOf("holder").forGetter(GlobeRef::holder),
			UUIDUtil.CODEC.optionalFieldOf("id").forGetter(GlobeRef::id),
			Codec.BOOL.optionalFieldOf("stored", false).forGetter(GlobeRef::stored)).apply(i, GlobeRef::new));

	public GlobeRef(Optional<GlobalPos> placed, Optional<UUID> holder) {
		this(placed, holder, Optional.empty(), false);
	}

	public static GlobeRef placed(GlobalPos pos) {
		return new GlobeRef(Optional.of(pos), Optional.empty());
	}

	public static GlobeRef held(UUID holder) {
		return new GlobeRef(Optional.empty(), Optional.of(holder));
	}

	/** In a container block at {@code pos}. */
	public static GlobeRef stored(GlobalPos pos, UUID id) {
		return new GlobeRef(Optional.of(pos), Optional.empty(), Optional.of(id), true);
	}

	public GlobeRef withId(Optional<UUID> globe) {
		return new GlobeRef(placed, holder, globe, stored);
	}

	/** The same place or holder, whatever is known of which globe it is. */
	public boolean samePlace(GlobeRef other) {
		return placed.equals(other.placed) && holder.equals(other.holder) && stored == other.stored;
	}

	@Override
	public String toString() {
		String where = placed.map(p -> (stored ? "in a container at " : "") + p.dimension().identifier() + " " + p.pos().toShortString())
				.orElseGet(() -> "held by " + holder.orElse(null));
		return id.map(g -> where + " (globe " + g.toString().substring(0, 8) + ")").orElse(where);
	}
}
