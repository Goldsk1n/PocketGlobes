package com.goldskinmc.pocketglobes.common.settings;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.time.Rate;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;

/**
 * The server's settings for Pocket Globes, in {@code config/pocketglobes-server.properties}: who may change a room's
 * settings from its settings screen, and the fastest rate that screen offers. Written with its defaults the first time a
 * server starts; read again when the file changes (looked at once a second at most), so a server owner can edit it while
 * the server runs. Commands are for operators and are not limited by it.
 */
public final class ServerConfig {
	/** Who may change a room's settings: anyone (the default, owner Dec 7), its owner and operators, or operators only. */
	public enum Editors {
		EVERYONE, OWNER, OPERATORS
	}

	public static final String FILE = "pocketglobes-server.properties";

	private static volatile Editors editors = Editors.EVERYONE;
	private static volatile Rate maxRate = Rate.QUADRUPLE;
	private static long checkedAt;
	private static long modified = -1;

	public static Editors editors() {
		refresh();
		return editors;
	}

	public static Rate maxRate() {
		refresh();
		return maxRate;
	}

	/** For tests: set the values as if read from the file (the file is not touched). */
	public static void set(Editors who, Rate cap) {
		editors = who;
		maxRate = cap;
		checkedAt = System.currentTimeMillis() + 1_000_000_000L;   // the file is not read again until reset
	}

	/** For tests: read the file again from now on. */
	public static void reset() {
		checkedAt = 0;
		modified = -1;
	}

	private static synchronized void refresh() {
		long now = System.currentTimeMillis();
		if (now - checkedAt < 1000) {
			return;
		}
		checkedAt = now;
		Path file = PocketGlobes.platform.configDir().resolve(FILE);
		try {
			if (!Files.exists(file)) {
				write(file);
			}
			long m = Files.getLastModifiedTime(file).toMillis();
			if (m == modified) {
				return;
			}
			modified = m;
			Properties p = new Properties();
			try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
				p.load(in);
			}
			editors = parse(p.getProperty("settings_editors", "everyone"));
			maxRate = Rate.byId(p.getProperty("max_rate", "quadruple").trim().toLowerCase(Locale.ROOT)).orElse(Rate.QUADRUPLE);
			PocketGlobes.LOG.info("server config: room settings changed by {}, rates up to {}", editors.name().toLowerCase(Locale.ROOT), maxRate.id());
		} catch (IOException e) {
			PocketGlobes.LOG.warn("could not read {}: {}", file, e.toString());
		}
	}

	private static Editors parse(String value) {
		for (Editors e : Editors.values()) {
			if (e.name().equalsIgnoreCase(value.trim())) {
				return e;
			}
		}
		return Editors.EVERYONE;
	}

	private static void write(Path file) throws IOException {
		Files.createDirectories(file.getParent());
		try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
			out.write("""
					# Pocket Globes server settings. Read again while the server runs, about a second after a change.

					# Who may change a room's settings from its settings screen (sneak + use with an empty hand on its globe or,
					# inside, on its glass): everyone, owner (the player who first set its globe down, and operators) or operators.
					# Anyone may look at them. Where a claim or protection mod refuses a player the use of the globe's block, they
					# may not change it either.
					settings_editors=everyone

					# The fastest rate the settings screen offers: frozen, quarter, half, normal, double or quadruple.
					# Operators' commands are not limited by it.
					max_rate=quadruple
					""");
		}
	}

	private ServerConfig() {
	}
}
