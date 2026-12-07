package com.goldskinmc.pocketglobes.common.env;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.util.Mth;
import net.minecraft.world.level.biome.Biome;

/**
 * A room's weather: rain or snow for a number of ticks, faded in and out at a ramp per tick (vanilla fades 0.01 a tick; a
 * shaken globe 0.05), and a storm with it or not: thunder fades in and out at vanilla's 0.01 a tick, and its level is
 * read, as vanilla's, times the rain level. There is no random cycle: weather only comes from commands, shaking and
 * sleeping it off, or the world round the globe. The same steps run on the server and, between syncs, on the client.
 */
public final class RoomWeather {
	public static final float VANILLA_RAMP = 0.01F;
	public static final Codec<RoomWeather> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.FLOAT.fieldOf("rain").forGetter(w -> w.rain),
			Biome.Precipitation.CODEC.fieldOf("precipitation").forGetter(w -> w.precipitation),
			Codec.INT.fieldOf("ticks_left").forGetter(w -> w.ticksLeft),
			Codec.FLOAT.fieldOf("ramp").forGetter(w -> w.ramp),
			Codec.FLOAT.optionalFieldOf("thunder", 0.0F).forGetter(w -> w.thunder),
			Codec.BOOL.optionalFieldOf("storm", false).forGetter(w -> w.storm)).apply(i, RoomWeather::new));

	private float rain, oRain;
	private Biome.Precipitation precipitation;
	/** Ticks of weather left; -1 for no end. At 0 it fades out. */
	private int ticksLeft;
	private float ramp;
	/** Thunder, 0..1, not yet times the rain level. */
	private float thunder, oThunder;
	/** Whether the weather is a storm: thunder rises while it lasts. */
	private boolean storm;

	public RoomWeather() {
		this(0, Biome.Precipitation.NONE, 0, VANILLA_RAMP, 0, false);
	}

	public RoomWeather(float rain, Biome.Precipitation precipitation, int ticksLeft, float ramp, float thunder, boolean storm) {
		this.rain = this.oRain = rain;
		this.precipitation = precipitation;
		this.ticksLeft = ticksLeft;
		this.ramp = ramp;
		this.thunder = this.oThunder = thunder;
		this.storm = storm;
	}

	public void tick() {
		oRain = rain;
		oThunder = thunder;
		if (ticksLeft > 0) {
			ticksLeft--;
		}
		boolean on = ticksLeft != 0 && precipitation != Biome.Precipitation.NONE;
		rain = on ? Math.min(1, rain + ramp) : Math.max(0, rain - ramp);
		thunder = on && storm ? Math.min(1, thunder + VANILLA_RAMP) : Math.max(0, thunder - VANILLA_RAMP);
		if (!on && rain <= 0) {
			precipitation = Biome.Precipitation.NONE;
			storm = false;
		}
	}

	/** Rain or snow for {@code ticks} (-1 for no end), a storm or not, faded at {@code ramp} a tick. NONE clears. */
	public void start(Biome.Precipitation precipitation, int ticks, float ramp, boolean storm) {
		this.ramp = ramp;
		if (precipitation == Biome.Precipitation.NONE) {
			ticksLeft = 0;
		} else {
			this.precipitation = precipitation;
			ticksLeft = ticks;
			this.storm = storm;
		}
	}

	/**
	 * Follows weather outside: its rain and thunder levels as they are now (thunder before the rain level multiplies it), and
	 * on or off as they are going, so the client's steps between syncs fade the same way vanilla's do.
	 */
	public void follow(float rain, boolean raining, Biome.Precipitation kind, float thunder, boolean thundering) {
		this.oRain = this.rain;
		this.rain = rain;
		this.oThunder = this.thunder;
		this.thunder = thunder;
		this.precipitation = rain > 0 || raining ? kind : Biome.Precipitation.NONE;
		this.ticksLeft = raining && kind != Biome.Precipitation.NONE ? -1 : 0;
		this.storm = thundering;
		this.ramp = VANILLA_RAMP;
	}

	/** Copies a synced state (the client side). */
	public void set(float rain, Biome.Precipitation precipitation, int ticksLeft, float ramp, float thunder, boolean storm) {
		this.oRain = this.rain;   // from where the client had it, so a sync never jumps within a frame
		this.rain = rain;
		this.precipitation = precipitation;
		this.ticksLeft = ticksLeft;
		this.ramp = ramp;
		this.oThunder = this.thunder;
		this.thunder = thunder;
		this.storm = storm;
	}

	public float rainLevel(float partialTick) {
		return Mth.lerp(partialTick, oRain, rain);
	}

	/** The thunder level as vanilla's {@code Level.getThunderLevel}: thunder times the rain level. */
	public float thunderLevel(float partialTick) {
		return Mth.lerp(partialTick, oThunder, thunder) * rainLevel(partialTick);
	}

	/** Thunder alone, before the rain level multiplies it (what syncs and follows carry). */
	public float thunder() {
		return thunder;
	}

	/** As vanilla's {@code isThundering}: the thunder level past 0.9; lightning strikes then. */
	public boolean thundering() {
		return thunderLevel(1.0F) > 0.9F;
	}

	public boolean storm() {
		return storm;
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
