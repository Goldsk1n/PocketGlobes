package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.Transitions;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
import com.mojang.serialization.Codec;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.Properties;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/**
 * The client's own Pocket Globes options, in {@code config/pocketglobes-client.properties}: how going into and out of a globe
 * looks ({@link Transitions}, owner Dec 9). Shown in the game's Accessibility Settings, beside its other motion options.
 */
public final class ClientOptions {
	public static final String FILE = "pocketglobes-client.properties";

	private static @Nullable Transitions transitions;
	private static @Nullable OptionInstance<Transitions> option;
	/** The connection the server was last told the choice on. */
	private static @Nullable ClientPacketListener told;

	public static Transitions transitions() {
		Transitions t = transitions;
		if (t == null) {
			t = transitions = read();
		}
		return t;
	}

	/** Sets it (for tests too), saves it and tells the server. */
	public static void setTransitions(Transitions t) {
		transitions = t;
		write(t);
		told = null;
		tell();
	}

	/** The option for the Accessibility Settings screen. */
	public static OptionInstance<Transitions> option() {
		OptionInstance<Transitions> o = option;
		if (o == null) {
			Codec<Transitions> codec = Codec.INT.xmap(Transitions::byId, Transitions::ordinal);
			o = option = new OptionInstance<>("options.pocketglobes.transitions",
					OptionInstance.cachedConstantTooltip(Component.translatable("options.pocketglobes.transitions.tooltip")),
					(caption, value) -> Component.translatable("options.pocketglobes.transitions." + value.name().toLowerCase(Locale.ROOT)),   // the button adds the caption
					new OptionInstance.Enum<>(Arrays.asList(Transitions.values()), codec), transitions(), ClientOptions::setTransitions);
		}
		o.set(transitions());
		return o;
	}

	/** Each client tick: a new connection is told the choice once. */
	public static void tell() {
		ClientPacketListener connection = Minecraft.getInstance().getConnection();
		if (connection != null && connection != told) {
			told = connection;
			Payloads.toServer.accept(new Payloads.TransitionChoice(transitions().ordinal()));
		}
	}

	private static Transitions read() {
		Path file = PocketGlobes.platform.configDir().resolve(FILE);
		if (!Files.exists(file)) {
			return Transitions.DEFAULT;
		}
		Properties p = new Properties();
		try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
			p.load(in);
		} catch (IOException e) {
			PocketGlobes.LOG.warn("could not read {}: {}", file, e.toString());
			return Transitions.DEFAULT;
		}
		String v = p.getProperty("transitions", "").trim();
		for (Transitions t : Transitions.values()) {
			if (t.name().equalsIgnoreCase(v)) {
				return t;
			}
		}
		return Transitions.DEFAULT;
	}

	private static void write(Transitions t) {
		Path file = PocketGlobes.platform.configDir().resolve(FILE);
		try {
			Files.createDirectories(file.getParent());
			try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
				out.write("# Pocket Globes client settings (also in Options > Accessibility Settings).\n\n"
						+ "# How going into and out of a globe looks: full (the long flights), short (the default) or none (a cut).\n"
						+ "transitions=" + t.name().toLowerCase(Locale.ROOT) + "\n");
			}
		} catch (IOException e) {
			PocketGlobes.LOG.warn("could not write {}: {}", file, e.toString());
		}
	}

	private ClientOptions() {
	}
}
