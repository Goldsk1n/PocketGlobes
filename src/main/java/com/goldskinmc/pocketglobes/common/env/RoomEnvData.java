package com.goldskinmc.pocketglobes.common.env;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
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
			Codec.INT.listOf().optionalFieldOf("own_sky", List.of()).forGetter(d -> List.copyOf(d.ownSky)),
			Codec.unboundedMap(Codec.STRING, ResourceKey.codec(Registries.BIOME)).optionalFieldOf("biomes", Map.of())
					.forGetter(RoomEnvData::biomesByName),
			Codec.INT.listOf().optionalFieldOf("biome_unsettled", List.of()).forGetter(d -> List.copyOf(d.unsettled)),
			Codec.INT.listOf().optionalFieldOf("biome_follows", List.of()).forGetter(d -> List.copyOf(d.follows))).apply(i, RoomEnvData::new));
	// As RoomData: saved data of a mod has no fixer of its own
	public static final SavedDataType<RoomEnvData> TYPE = new SavedDataType<>(PocketGlobes.id("room_env"), RoomEnvData::new, CODEC,
			DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

	private final Map<Integer, Entry> rooms = new TreeMap<>();
	private final java.util.Set<Integer> ownSky = new java.util.TreeSet<>();
	/** Rooms given a biome other than plains. */
	private final Map<Integer, ResourceKey<Biome>> biomes = new TreeMap<>();
	/** Rooms whose biome is still to come from where their globe is first set down (made by {@code give}). */
	private final java.util.Set<Integer> unsettled = new java.util.TreeSet<>();
	/**
	 * Rooms whose biome follows where their globe stands, taken again each time it is set down (owner, Dec 17); the others
	 * hold theirs. Rooms made before then hold the biome they had.
	 */
	private final java.util.Set<Integer> follows = new java.util.TreeSet<>();

	public RoomEnvData() {
	}

	private RoomEnvData(List<Entry> entries, List<Integer> ownSky, Map<String, ResourceKey<Biome>> biomes, List<Integer> unsettled, List<Integer> follows) {
		entries.forEach(e -> rooms.put(e.room, e));
		this.follows.addAll(follows);
		this.ownSky.addAll(ownSky);
		this.unsettled.addAll(unsettled);
		biomes.forEach((room, biome) -> this.biomes.put(Integer.parseInt(room), biome));
	}

	private Map<String, ResourceKey<Biome>> biomesByName() {
		Map<String, ResourceKey<Biome>> out = new TreeMap<>();
		biomes.forEach((room, biome) -> out.put(Integer.toString(room), biome));
		return out;
	}

	/** The room's biome: plains unless one was set. */
	public ResourceKey<Biome> biome(int room) {
		return biomes.getOrDefault(room, Biomes.PLAINS);
	}

	/** Whether the room's biome waits for its globe to be set down. */
	public boolean unsettled(int room) {
		return unsettled.contains(room);
	}

	/** Whether the room's biome follows where its globe is set down (else it holds the biome it has). */
	public boolean biomeFollows(int room) {
		return follows.contains(room);
	}

	public void setBiomeFollows(int room, boolean follow) {
		if (follow ? follows.add(room) : follows.remove(room)) {
			setDirty();
		}
	}

	public void markUnsettled(int room) {
		if (unsettled.add(room)) {
			setDirty();
		}
	}

	public void setBiome(int room, ResourceKey<Biome> biome) {
		unsettled.remove(room);
		if (biome.equals(Biomes.PLAINS)) {
			biomes.remove(room);
		} else {
			biomes.put(room, biome);
		}
		setDirty();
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
