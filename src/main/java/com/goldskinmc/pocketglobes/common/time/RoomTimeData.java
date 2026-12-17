package com.goldskinmc.pocketglobes.common.time;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * Each room's rate and its own clock, saved with the world. Kept apart from the rooms themselves ({@code RoomData}). A room
 * (any grid cell of the pocket dimension that ticks) gets an entry the first time its time is asked for: normal rate, its
 * clock starting at the server's game time.
 */
public final class RoomTimeData extends SavedData {
	/** One room's time: its rate in quarters and its clock, which moves one tick per pass. */
	public static final class Entry {
		int quarters;
		long time;

		Entry(int quarters, long time) {
			this.quarters = quarters;
			this.time = time;
		}

		public Rate rate() {
			return Rate.byQuarters(quarters);
		}

		public long time() {
			return time;
		}
	}

	private record Saved(int id, int quarters, long time) {
		static final Codec<Saved> CODEC = RecordCodecBuilder.create(i -> i.group(
				Codec.INT.fieldOf("id").forGetter(Saved::id),
				Codec.INT.fieldOf("quarters").forGetter(Saved::quarters),
				Codec.LONG.fieldOf("time").forGetter(Saved::time)).apply(i, Saved::new));
	}

	public static final Codec<RoomTimeData> CODEC = Saved.CODEC.listOf().fieldOf("rooms").codec()
			.xmap(RoomTimeData::new, RoomTimeData::saved);

	public static final SavedDataType<RoomTimeData> TYPE = new SavedDataType<>(PocketGlobes.id("room_times"), RoomTimeData::new, CODEC,
			DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

	private final Int2ObjectMap<Entry> rooms = new Int2ObjectOpenHashMap<>();

	public RoomTimeData() {
	}

	private RoomTimeData(List<Saved> saved) {
		saved.forEach(s -> {
			int quarters = s.quarters;
			if (quarters != Rate.NORMAL.quarters && quarters != Rate.FROZEN.quarters) {
				com.goldskinmc.pocketglobes.common.PocketGlobes.LOG.info("room {} ran at {}x, a rate no longer offered: it runs at normal now", s.id, quarters / 4.0);
				quarters = Rate.NORMAL.quarters;
				setDirty();
			}
			rooms.put(s.id, new Entry(quarters, s.time));
		});
	}

	private List<Saved> saved() {
		List<Saved> out = new ArrayList<>(rooms.size());
		for (Int2ObjectMap.Entry<Entry> e : rooms.int2ObjectEntrySet()) {
			out.add(new Saved(e.getIntKey(), e.getValue().quarters, e.getValue().time));
		}
		return out;
	}

	public static RoomTimeData get(MinecraftServer server) {
		return server.getDataStorage().computeIfAbsent(TYPE);
	}

	/** The room's entry, made at normal rate with the server's time if it has none. */
	public Entry entry(int room, long serverTime) {
		Entry e = rooms.get(room);
		if (e == null) {
			e = new Entry(Rate.NORMAL.quarters, serverTime);
			rooms.put(room, e);
			setDirty();
		}
		return e;
	}

	public Rate rate(int room) {
		Entry e = rooms.get(room);
		return e == null ? Rate.NORMAL : e.rate();
	}

	/** Every room whose rate is not normal, room id to quarters. */
	public Map<Integer, Integer> unusualRates() {
		Map<Integer, Integer> out = new HashMap<>();
		for (Int2ObjectMap.Entry<Entry> e : rooms.int2ObjectEntrySet()) {
			if (e.getValue().quarters != Rate.NORMAL.quarters) {
				out.put(e.getIntKey(), e.getValue().quarters);
			}
		}
		return out;
	}

	void setRate(int room, Rate rate, long serverTime) {
		Entry e = entry(room, serverTime);
		if (e.quarters != rate.quarters) {
			e.quarters = rate.quarters;
			setDirty();
		}
	}

	/** Moves the room's clock on one tick and gives the new time. */
	long advance(Entry e) {
		e.time++;
		setDirty();
		return e.time;
	}
}
