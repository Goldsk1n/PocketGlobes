package com.goldskinmc.pocketglobes.common.settings;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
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
	private static volatile boolean outsideSimulation = true;
	/** Whether everyone gets a room's settings screen from a clock; else only players in creative and operators. */
	private static volatile boolean screenForEveryone = false;
	/** The default for {@link #roomsRunFromInside}. */
	public static final int ROOMS_RUN_FROM_INSIDE = 8;
	private static volatile int roomsRunFromInside = ROOMS_RUN_FROM_INSIDE;
	/** The default for {@link #sectionsPerRoom}, and the most it may be set to. */
	public static final int SECTIONS_PER_ROOM = 27, MAX_SECTIONS_PER_ROOM = 64;
	private static volatile int sectionsPerRoom = SECTIONS_PER_ROOM;
	private static volatile boolean portalViewsOwnerOnly;
	private static volatile boolean portalViewsRun = true;
	/** No limit (owner, Dec 16): -1. */
	public static final int PORTAL_PAIRS_PER_PLAYER = -1;
	private static volatile int portalPairsPerPlayer = PORTAL_PAIRS_PER_PLAYER;
	private static long checkedAt;
	private static long modified = -1;

	public static Editors editors() {
		refresh();
		return editors;
	}

	/** {@code settings_screen=everyone}: every player gets the settings screen; else creative players and operators only. */
	public static boolean screenForEveryone() {
		refresh();
		return screenForEveryone;
	}

	/** For tests: as {@link #set(Editors)}, until reset. */
	public static void setScreenForEveryone(boolean everyone) {
		screenForEveryone = everyone;
		checkedAt = System.currentTimeMillis() + 1_000_000_000L;
	}

	/** The most portal pairs one player may make with Globe Links (Dec 15); below 0, no limit (the default since Dec 16). */
	public static int portalPairsPerPlayer() {
		refresh();
		return portalPairsPerPlayer;
	}

	/** Whether the world round a globe runs while someone is inside its room (on by default, owner Dec 8). */
	public static boolean outsideSimulation() {
		refresh();
		return outsideSimulation;
	}

	/**
	 * The most rooms one player inside a room keeps running through the globes there (standing in it or carried), nearest
	 * first; their own room is not counted (owner, Dec 10). 0: none.
	 */
	public static int roomsRunFromInside() {
		refresh();
		return roomsRunFromInside;
	}

	/**
	 * The most chunk sections one room may have: its globe's and one for each Globe Extension joined to it (Dec 12; 27 by
	 * default, 1 to 64; 1 allows no extensions).
	 */
	public static int sectionsPerRoom() {
		refresh();
		return sectionsPerRoom;
	}

	/** For tests: as if the file said so (the file is not touched; {@link #reset} reads it again). */
	public static void setSectionsPerRoom(int n) {
		refresh();
		sectionsPerRoom = n;
		checkedAt = System.currentTimeMillis() + 1_000_000_000L;
	}

	/** Whether only a portal pair's owner sees through its globes and goes through them (Dec 11; off by default: everyone). */
	public static boolean portalViewsOwnerOnly() {
		refresh();
		return portalViewsOwnerOnly;
	}

	/**
	 * Whether a portal globe's view keeps the place round its partner running while someone stands near it (Dec 11; on by
	 * default). Off: the view shows the place as it is while someone else has it loaded, and the last view otherwise.
	 */
	public static boolean portalViewsRun() {
		refresh();
		return portalViewsRun;
	}

	/** For tests: as if the file said so (the file is not touched; {@link #reset} reads it again). */
	public static void setPortalViews(boolean ownerOnly, boolean run) {
		refresh();
		portalViewsOwnerOnly = ownerOnly;
		portalViewsRun = run;
		checkedAt = System.currentTimeMillis() + 1_000_000_000L;
	}

	/** For tests: as if the file said so (the file is not touched; {@link #reset} reads it again). */
	public static void setRoomsRunFromInside(int n) {
		refresh();
		roomsRunFromInside = n;
		checkedAt = System.currentTimeMillis() + 1_000_000_000L;
	}

	/** For tests: as if the file said so (the file is not touched; {@link #reset} reads it again). */
	public static void setOutsideSimulation(boolean on) {
		refresh();
		outsideSimulation = on;
		checkedAt = System.currentTimeMillis() + 1_000_000_000L;
	}

	/** For tests: set the values as if read from the file (the file is not touched). */
	public static void set(Editors who) {
		editors = who;
		checkedAt = System.currentTimeMillis() + 1_000_000_000L;   // the file is not read again until reset
	}

	/** For tests: the pair limit as if read from the file (the file is not read again until {@link #reset}). */
	public static void setPortalPairsPerPlayer(int most) {
		refresh();
		portalPairsPerPlayer = most;
		checkedAt = System.currentTimeMillis() + 1_000_000_000L;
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
			screenForEveryone = p.getProperty("settings_screen", "creative").trim().equalsIgnoreCase("everyone");
			outsideSimulation = !p.getProperty("outside_simulation", "true").trim().equalsIgnoreCase("false");
			try {
				roomsRunFromInside = Math.max(0, Integer.parseInt(p.getProperty("rooms_run_from_inside", "" + ROOMS_RUN_FROM_INSIDE).trim()));
			} catch (NumberFormatException e) {
				roomsRunFromInside = ROOMS_RUN_FROM_INSIDE;
			}
			try {
				sectionsPerRoom = Math.clamp(Integer.parseInt(p.getProperty("sections_per_room", "" + SECTIONS_PER_ROOM).trim()), 1, MAX_SECTIONS_PER_ROOM);
			} catch (NumberFormatException e) {
				sectionsPerRoom = SECTIONS_PER_ROOM;
			}
			portalViewsOwnerOnly = p.getProperty("portal_views", "everyone").trim().equalsIgnoreCase("owner");
			portalViewsRun = !p.getProperty("portal_views_run", "true").trim().equalsIgnoreCase("false");
			try {
				portalPairsPerPlayer = Math.clamp(Integer.parseInt(p.getProperty("portal_pairs_per_player", "" + PORTAL_PAIRS_PER_PLAYER).trim()), -1, 10_000);
			} catch (NumberFormatException e) {
				portalPairsPerPlayer = PORTAL_PAIRS_PER_PLAYER;
			}
			PocketGlobes.LOG.info("server config: room settings changed by {}, outside simulation {}, rooms run from inside {}, "
					+ "sections per room {}, portal views for {}, portal views run {}, portal pairs per player {}", editors.name().toLowerCase(Locale.ROOT),
					outsideSimulation ? "on" : "off", roomsRunFromInside, sectionsPerRoom, portalViewsOwnerOnly ? "owner" : "everyone", portalViewsRun ? "on" : "off",
					portalPairsPerPlayer < 0 ? "no limit" : portalPairsPerPlayer);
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

					# Who gets a room's settings screen from a clock used on its globe (or, inside, on its glass): creative (players
					# in creative mode and operators) or everyone. Others use a clock to hold the sky as it is where the globe
					# stands, and a compass to hold its biome; used again, either lets go.
					settings_screen=creative

					# Who may change a room's settings (from its screen, or with a clock or compass): everyone, owner (the player
					# who first set its globe down, and operators) or operators. Anyone may look at them. Where a claim or
					# protection mod refuses a player the use of the globe's block, they may not change it either.
					settings_editors=everyone

					# Whether the world round a globe keeps running while someone is inside its room, as it would with a player
					# standing at the globe: creatures move, crops grow, furnaces smelt, water flows. Only the few chunks seen from
					# inside run, and nothing spawns there. With false they stand still until someone comes out.
					outside_simulation=true

					# The most rooms one player inside a room keeps running through the globes in it (standing there or carried),
					# nearest first. Their own room always runs; the rooms inside those globes' rooms do not. 0: none.
					rooms_run_from_inside=8

					# The most chunk sections one room may have: its globe's and one for each Globe Extension joined to it,
					# 1 to 64 (1 allows no extensions).
					sections_per_room=27

					# Who may use portal globes: everyone, or owner (only the player who made the pair). Others see empty glass
					# and cannot go through. Going through also needs leave to use blocks where the partner is.
					portal_views=everyone

					# Whether a portal globe's view keeps the place round its partner running while someone stands within 16
					# blocks of the globe (at most 2 views a player and 16 on the server). With false the view shows that place
					# only as it is while someone else has it loaded, and its last look otherwise.
					portal_views_run=true

					# The most portal pairs one player may make with Globe Links. Unlinked pairs do not count. -1: no limit,
					# 0: none.
					portal_pairs_per_player=-1
					""");
		}
	}

	private ServerConfig() {
	}
}
