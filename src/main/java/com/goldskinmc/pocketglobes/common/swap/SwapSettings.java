package com.goldskinmc.pocketglobes.common.swap;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * Who may swap, per world, set by {@code /pocketglobes swaps on|off|operators} (the walk-out rule saved here before Dec 17
 * was removed; an old {@code walk_out} key is ignored). Our own saved data rather than game rules:
 * a game rule saved by a mod is an unknown key, and an error, in a world opened without it.
 */
public final class SwapSettings extends SavedData {
	public enum Mode {
		ON, OFF, OPERATORS
	}

	public static final Codec<SwapSettings> CODEC = RecordCodecBuilder.create(i -> i.group(
			Codec.STRING.optionalFieldOf("swaps", "ON").forGetter(s -> s.mode.name())).apply(i, SwapSettings::new));
	public static final SavedDataType<SwapSettings> TYPE = new SavedDataType<>(PocketGlobes.id("settings"), SwapSettings::new, CODEC,
			DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

	private Mode mode;

	public SwapSettings() {
		mode = Mode.ON;
	}

	private SwapSettings(String mode) {
		Mode parsed = Mode.ON;
		for (Mode m : Mode.values()) {
			if (m.name().equals(mode)) {
				parsed = m;
			}
		}
		this.mode = parsed;
	}

	public static SwapSettings get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	public Mode mode() {
		return mode;
	}

	public void setMode(Mode mode) {
		if (this.mode != mode) {
			this.mode = mode;
			setDirty();
		}
	}
}
