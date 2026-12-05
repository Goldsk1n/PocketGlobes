package com.goldskinmc.pocketglobes.common.env;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.world.clock.ClockInstance;

/**
 * A room's own clock, ticked by us each server tick (and each client tick between syncs), as vanilla's server clocks are.
 * Vanilla timelines read it through {@link RoomEnv}'s clock manager, so the room's sky, light and day/night rules follow it.
 */
public final class RoomClock implements ClockInstance {
	public static final int DAY = 24000;
	public static final Codec<RoomClock> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.LONG.fieldOf("ticks").forGetter(RoomClock::totalTicks),
			Codec.FLOAT.optionalFieldOf("rate", 1.0F).forGetter(RoomClock::rate),
			Codec.BOOL.optionalFieldOf("paused", false).forGetter(RoomClock::isPaused)).apply(i, RoomClock::new));

	private long totalTicks;
	private float partialTick;
	private float rate;
	private boolean paused;

	public RoomClock(long totalTicks, float rate, boolean paused) {
		this.totalTicks = totalTicks;
		this.rate = rate;
		this.paused = paused;
	}

	/** One tick; {@code advance} is the game rule advance_time. */
	public void tick(boolean advance) {
		if (advance && !paused) {
			partialTick += rate;
			int whole = (int) Math.floor(partialTick);
			partialTick -= whole;
			totalTicks += whole;
		}
	}

	public void set(long totalTicks) {
		this.totalTicks = totalTicks;
		this.partialTick = 0;
	}

	public void setRate(float rate) {
		this.rate = rate;
	}

	public void setPaused(boolean paused) {
		this.paused = paused;
	}

	/** The time of day, 0..23999. */
	public int dayTime() {
		return (int) Math.floorMod(totalTicks, (long) DAY);
	}

	@Override
	public long totalTicks() {
		return totalTicks;
	}

	@Override
	public float partialTick() {
		return partialTick;
	}

	@Override
	public float rate() {
		return rate;
	}

	@Override
	public boolean isPaused() {
		return paused;
	}
}
