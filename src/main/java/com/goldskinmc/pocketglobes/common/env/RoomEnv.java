package com.goldskinmc.pocketglobes.common.env;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import java.util.Set;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeMap;
import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.attribute.WeatherAttributes;
import net.minecraft.world.clock.ClockManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.timeline.Timeline;
import org.jspecify.annotations.Nullable;

/**
 * One room's environment on one side: its clock, its weather, and a full vanilla attribute system built from the pocket's
 * dimension type, the plains biome (every room's), the dimension's timelines read through a clock manager that answers every
 * clock with the room's clock, and vanilla's weather layers read from the room's weather. Reads in the room are sent here
 * (H1), so sky, fog, light, burning, beds, villager schedules and the rest follow the room.
 */
public final class RoomEnv {
	public static final ResourceKey<DimensionType> POCKET_TYPE = ResourceKey.create(Registries.DIMENSION_TYPE, PocketGlobes.id("pocket"));

	public final int room;
	public int size;
	public final RoomClock clock;
	public final RoomWeather weather;
	/** Sky darkening for this tick, as vanilla's {@code Level.skyDarken}: 0 at noon, 11 at midnight. */
	public volatile int darken;
	/**
	 * Whether the room has a sky of its own (set by its player, or a time rate other than 1): then its miniature draws it.
	 * Otherwise the room's clock and weather follow the world round its globe, and the glass shows that world.
	 */
	public volatile boolean ownSky;
	/**
	 * For a room that follows a world with no night (the Nether, the End: its beds never sleep): that world's dimension type
	 * and the biome round its globe. Its sky then stands still ({@link Look}), as its beds refuse: no night outside, none in
	 * here. Null otherwise.
	 */
	public volatile @Nullable FixedSky fixed;
	/** Counts refreshes, so client caches know when values moved. */
	public int ticks;
	private volatile @Nullable EnvironmentAttributeSystem system;
	private @Nullable RegistryAccess builtWith;
	private @Nullable FixedSky builtFixed;
	private @Nullable Look builtLook;

	/** The world whose look a fixed sky takes: its dimension type and the biome where the globe stands. */
	public record FixedSky(ResourceKey<DimensionType> dimension, ResourceKey<Biome> biome) {
	}

	/**
	 * What a fixed sky looks like (being chosen, Dec 6; {@link #look}): the room's own sky held at noon; the world's own sky
	 * and light (the Nether's haze in its biome's colour, dim; the End's sky); or the world's sky with daylight, so plants
	 * still grow. Every look holds the room's day-dependent rules (villagers, burning, bees) at noon.
	 */
	public enum Look {
		NOON, WORLD, WORLD_LIT
	}

	public static volatile Look look = Look.WORLD_LIT;

	/** A clock standing at noon, which fixed skies read their timelines through. */
	private static final RoomClock NOON = new RoomClock(6000, 0, true);

	/** What the world's look sets in a fixed sky: its colours, and (in {@link Look#WORLD}) its light. */
	private static final Set<EnvironmentAttribute<?>> COLOURS = Set.of(EnvironmentAttributes.FOG_COLOR, EnvironmentAttributes.FOG_START_DISTANCE,
			EnvironmentAttributes.FOG_END_DISTANCE, EnvironmentAttributes.SKY_FOG_END_DISTANCE, EnvironmentAttributes.SKY_COLOR,
			EnvironmentAttributes.SUNRISE_SUNSET_COLOR, EnvironmentAttributes.CLOUD_COLOR, EnvironmentAttributes.CLOUD_HEIGHT,
			EnvironmentAttributes.STAR_BRIGHTNESS);
	private static final Set<EnvironmentAttribute<?>> LIGHT = Set.of(EnvironmentAttributes.SKY_LIGHT_COLOR, EnvironmentAttributes.SKY_LIGHT_FACTOR,
			EnvironmentAttributes.SKY_LIGHT_LEVEL, EnvironmentAttributes.AMBIENT_LIGHT_COLOR);

	public RoomEnv(int room, int size, RoomClock clock, RoomWeather weather) {
		this.room = room;
		this.size = size;
		this.clock = clock;
		this.weather = weather;
	}

	/** The built system, or null until {@link #build} ran. */
	public @Nullable EnvironmentAttributeSystem system() {
		return system;
	}

	/** Builds the system, again when the registries changed (a new connection or server). */
	public void build(RegistryAccess registries) {
		FixedSky f = fixed;
		Look l = look;
		if (system != null && builtWith == registries && java.util.Objects.equals(builtFixed, f) && (f == null || builtLook == l)) {
			return;
		}
		EnvironmentAttributeSystem.Builder builder = EnvironmentAttributeSystem.builder();
		var type = registries.lookupOrThrow(Registries.DIMENSION_TYPE).get(POCKET_TYPE);
		if (type.isEmpty()) {
			return;   // the pocket's data pack is missing: reads stay vanilla
		}
		DimensionType dimension = type.get().value();
		builder.addConstantLayer(dimension.attributes());
		registries.lookupOrThrow(Registries.BIOME).get(Biomes.PLAINS).ifPresent(plains -> builder.addConstantLayer(plains.value().getAttributes()));
		ClockManager clocks = f == null ? definition -> clock : definition -> NOON;
		for (Holder<Timeline> timeline : dimension.timelines()) {
			builder.addTimelineLayer(timeline, clocks);
		}
		if (f != null && l != Look.NOON) {
			registries.lookupOrThrow(Registries.DIMENSION_TYPE).get(f.dimension()).ifPresent(t -> addLook(builder, t.value().attributes(), l, true));
			registries.lookupOrThrow(Registries.BIOME).get(f.biome()).ifPresent(b -> addLook(builder, b.value().getAttributes(), l, false));
		}
		WeatherAttributes.addBuiltinLayers(builder, new WeatherAttributes.WeatherAccess() {
			@Override
			public float rainLevel() {
				return weather.rainLevel(1.0F);
			}

			@Override
			public float thunderLevel() {
				return 0;
			}
		});
		builtWith = registries;
		builtFixed = f;
		builtLook = l;
		system = builder.build();
		refresh();
	}

	/**
	 * The world's colours (and in {@link Look#WORLD} its light) over the room's noon. For the world's dimension
	 * ({@code whole}) what it leaves unset goes back to the game's default, as in that world (the End has no clouds); a
	 * biome only adds what it sets.
	 */
	private static void addLook(EnvironmentAttributeSystem.Builder builder, EnvironmentAttributeMap map, Look look, boolean whole) {
		for (EnvironmentAttribute<?> attribute : COLOURS) {
			addOne(builder, attribute, map, whole);
		}
		if (look == Look.WORLD) {
			for (EnvironmentAttribute<?> attribute : LIGHT) {
				addOne(builder, attribute, map, whole);
			}
		}
	}

	private static <V> void addOne(EnvironmentAttributeSystem.Builder builder, EnvironmentAttribute<V> attribute, EnvironmentAttributeMap map, boolean whole) {
		if (map.contains(attribute)) {
			builder.addConstantLayer(attribute, value -> map.applyModifier(attribute, value));
		} else if (whole) {
			builder.addConstantLayer(attribute, value -> attribute.defaultValue());
		}
	}

	/** After the clock or weather moved: drops cached values and works out the darkening. */
	public void refresh() {
		EnvironmentAttributeSystem s = system;
		if (s != null) {
			s.invalidateTickCache();
			darken = (int) (15.0F - s.getDimensionValue(EnvironmentAttributes.SKY_LIGHT_LEVEL));
		}
		ticks++;
	}

	/** A value at the room's middle (the system has no positional layers, so anywhere in the room reads the same). */
	public <V> V get(EnvironmentAttribute<V> attribute) {
		EnvironmentAttributeSystem s = system;
		return s == null ? attribute.defaultValue() : s.getValue(attribute, centre(), null);
	}

	public Vec3 centre() {
		return new Vec3(RoomLayout.originX(room) + size / 2.0, RoomLayout.FLOOR_Y + size / 2.0, RoomLayout.originZ(room) + size / 2.0);
	}

	/** True when this x/z is inside the room's interior, or {@code margin} blocks round it. */
	public boolean covers(int x, int z, int margin) {
		int lx = x - RoomLayout.originX(room), lz = z - RoomLayout.originZ(room);
		return lx >= -margin && lz >= -margin && lx < size + margin && lz < size + margin;
	}
}
