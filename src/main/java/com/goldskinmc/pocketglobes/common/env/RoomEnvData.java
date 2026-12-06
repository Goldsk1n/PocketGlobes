package com.goldskinmc.pocketglobes.common.env;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.jspecify.annotations.Nullable;

/** Every room's clock and weather, saved with the world. Kept apart from the room data on purpose. */
public final class RoomEnvData extends SavedData {
	/** One room's saved state; the clock and weather are the live objects the room's {@link RoomEnv} uses. */
	public record Entry(int room, RoomClock clock, RoomWeather weather) {
		static final Codec<Entry> CODEC = RecordCodecBuilder.create(i -> i.group(
				Codec.INT.fieldOf("room").forGetter(Entry::room),
				RoomClock.CODEC.fieldOf("clock").forGetter(Entry::clock),
				RoomWeather.CODEC.fieldOf("weather").forGetter(Entry::weather)).apply(i, Entry::new));
	}

	public static final Codec<RoomEnvData> CODEC = RecordCodecBuilder.create(i -> i.group(
			Entry.CODEC.listOf().fieldOf("rooms").forGetter(d -> List.copyOf(d.rooms.values())),
			Codec.INT.listOf().optionalFieldOf("own_sky", List.of()).forGetter(d -> List.copyOf(d.ownSky))).apply(i, RoomEnvData::new));
	// As RoomData: saved data of a mod has no fixer of its own
	public static final SavedDataType<RoomEnvData> TYPE = new SavedDataType<>(PocketGlobes.id("room_env"), RoomEnvData::new, CODEC,
			DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

	private final Map<Integer, Entry> rooms = new TreeMap<>();
	private final java.util.Set<Integer> ownSky = new java.util.TreeSet<>();

	public RoomEnvData() {
	}

	private RoomEnvData(List<Entry> entries, List<Integer> ownSky) {
		entries.forEach(e -> rooms.put(e.room, e));
		this.ownSky.addAll(ownSky);
	}

	/**
	 * Whether the player gave the room a sky of its own (set its time or weather, or shook it). Without one a room's clock and
	 * weather follow the world its globe stands in, so the sky inside is the sky outside and the glass shows the world.
	 */
	public boolean ownSky(int room) {
		return ownSky.contains(room);
	}

	public void setOwnSky(int room, boolean own) {
		if (own ? ownSky.add(room) : ownSky.remove(room)) {
			setDirty();
		}
	}

	public static RoomEnvData get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	public @Nullable Entry get(int room) {
		return rooms.get(room);
	}

	/** A new room's state: the given time, clear. */
	public Entry create(int room, long totalTicks) {
		Entry entry = new Entry(room, new RoomClock(totalTicks, 1.0F, false), new RoomWeather());
		rooms.put(room, entry);
		setDirty();
		return entry;
	}

	public Collection<Entry> all() {
		return rooms.values();
	}

	public void changed() {
		setDirty();
	}
}
