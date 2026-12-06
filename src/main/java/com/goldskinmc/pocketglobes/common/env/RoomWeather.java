package com.goldskinmc.pocketglobes.common.env;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.util.Mth;
import net.minecraft.world.level.biome.Biome;

/**
 * A room's weather: rain or snow for a number of ticks, faded in and out at a ramp per tick (vanilla fades 0.01 a tick; a
 * shaken globe 0.05). No thunder. There is no random cycle: weather only comes from commands, shaking and sleeping it off.
 * The same steps run on the server and, between syncs, on the client.
 */
public final class RoomWeather {
	public static final float VANILLA_RAMP = 0.01F;
	public static final Codec<RoomWeather> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.FLOAT.fieldOf("rain").forGetter(w -> w.rain),
			Biome.Precipitation.CODEC.fieldOf("precipitation").forGetter(w -> w.precipitation),
			Codec.INT.fieldOf("ticks_left").forGetter(w -> w.ticksLeft),
			Codec.FLOAT.fieldOf("ramp").forGetter(w -> w.ramp)).apply(i, RoomWeather::new));

	private float rain, oRain;
	private Biome.Precipitation precipitation;
	/** Ticks of weather left; -1 for no end. At 0 it fades out. */
	private int ticksLeft;
	private float ramp;

	public RoomWeather() {
		this(0, Biome.Precipitation.NONE, 0, VANILLA_RAMP);
	}

	public RoomWeather(float rain, Biome.Precipitation precipitation, int ticksLeft, float ramp) {
		this.rain = this.oRain = rain;
		this.precipitation = precipitation;
		this.ticksLeft = ticksLeft;
		this.ramp = ramp;
	}

	public void tick() {
		oRain = rain;
		if (ticksLeft > 0) {
			ticksLeft--;
		}
		boolean on = ticksLeft != 0 && precipitation != Biome.Precipitation.NONE;
		rain = on ? Math.min(1, rain + ramp) : Math.max(0, rain - ramp);
		if (!on && rain <= 0) {
			precipitation = Biome.Precipitation.NONE;
		}
	}

	/** Rain or snow for {@code ticks} (-1 for no end), faded at {@code ramp} a tick. NONE clears. */
	public void start(Biome.Precipitation precipitation, int ticks, float ramp) {
		this.ramp = ramp;
		if (precipitation == Biome.Precipitation.NONE) {
			ticksLeft = 0;
		} else {
			this.precipitation = precipitation;
			ticksLeft = ticks;
		}
	}

	/**
	 * Follows weather outside: its rain level as it is now, and on or off as it is going, so the client's steps between syncs
	 * fade the same way vanilla's do.
	 */
	public void follow(float rain, boolean raining, Biome.Precipitation kind) {
		this.oRain = this.rain;
		this.rain = rain;
		this.precipitation = rain > 0 || raining ? kind : Biome.Precipitation.NONE;
		this.ticksLeft = raining && kind != Biome.Precipitation.NONE ? -1 : 0;
		this.ramp = VANILLA_RAMP;
	}

	/** Copies a synced state (the client side). */
	public void set(float rain, Biome.Precipitation precipitation, int ticksLeft, float ramp) {
		this.oRain = this.rain;   // from where the client had it, so a sync never jumps within a frame
		this.rain = rain;
		this.precipitation = precipitation;
		this.ticksLeft = ticksLeft;
		this.ramp = ramp;
	}

	public float rainLevel(float partialTick) {
		return Mth.lerp(partialTick, oRain, rain);
	}

	public Biome.Precipitation precipitation() {
		return precipitation;
	}

	/** The precipitation that falls now: none until the rain level passes vanilla's 0.2. */
	public Biome.Precipitation falling() {
		return rain > 0.2F ? precipitation : Biome.Precipitation.NONE;
	}

	public int ticksLeft() {
		return ticksLeft;
	}

	public float ramp() {
		return ramp;
	}
}
