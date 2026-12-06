package com.goldskinmc.pocketglobes.common.env;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.attribute.WeatherAttributes;
import net.minecraft.world.clock.ClockManager;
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
	/** Counts refreshes, so client caches know when values moved. */
	public int ticks;
	private volatile @Nullable EnvironmentAttributeSystem system;
	private @Nullable RegistryAccess builtWith;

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
		if (system != null && builtWith == registries) {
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
		ClockManager clocks = definition -> clock;
		for (Holder<Timeline> timeline : dimension.timelines()) {
			builder.addTimelineLayer(timeline, clocks);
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
		system = builder.build();
		refresh();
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
