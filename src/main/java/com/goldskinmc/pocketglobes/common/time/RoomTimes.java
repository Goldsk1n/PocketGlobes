package com.goldskinmc.pocketglobes.common.time;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.time.mixin.LevelTicksAccess;
import com.goldskinmc.pocketglobes.common.time.mixin.ServerLevelAccess;
import it.unimi.dsi.fastutil.ints.Int2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Queue;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Util;
import net.minecraft.util.profiling.Profiler;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.ticks.LevelChunkTicks;
import net.minecraft.world.ticks.LevelTicks;
import net.minecraft.world.ticks.ScheduledTick;
import org.jspecify.annotations.Nullable;

/**
 * Time in rooms: every room of the pocket dimension is ticked by this driver, at every rate, 1x included.
 *
 * <p>While the pocket level ticks, the mixins in {@code time/mixin} hold back its rooms' work: random ticks per chunk, block
 * entity tickers and entities go into a bucket per room as vanilla walks them, scheduled ticks and block events wait. When the
 * level's tick ends, each room runs its passes for this tick (0 frozen, 0 or 1 slow, 1 normal, 2 or 4 fast): a pass is a small
 * level tick for that room alone, in vanilla's order (room clock +1, block ticks, fluid ticks, random ticks, block events,
 * entities, block entities). Pass 1 is what vanilla would have spent; the rest are budgeted ({@link PassScheduler}).
 *
 * <p>A room is a grid cell ({@link RoomLayout#roomAt}); its clock ({@link RoomTimeData}) moves only in its passes, its
 * scheduled ticks are kept in that clock, and during a pass the level's game time is the room's. Players, and anything
 * carrying one, stay on the server's own loop at 1x.
 */
public final class RoomTimes {
	/** Extra passes (2 and up) may take this long per room per tick. */
	public static final long ROOM_EXTRA_BUDGET_NS = 2_000_000L;
	/** Extra passes of all rooms together may take this long per tick. */
	public static final long SERVER_EXTRA_BUDGET_NS = 10_000_000L;
	/** Scheduled ticks a pass runs at most, of each kind (vanilla's per-tick cap). */
	private static final int MAX_TICKS = 65536;
	/** Footprint size for a cell with no room on record (the biggest room). */
	private static final int UNKNOWN_SIZE = 32;
	/**
	 * Dev switch for A/B checks: with {@code -Dpocketglobes.roomGameTime=false} the level's game time stays the server's during
	 * passes (slow rooms then lock to one parity of {@code getGameTime() % n} checks).
	 */
	public static final boolean ROOM_GAME_TIME = !"false".equals(System.getProperty("pocketglobes.roomGameTime"));

	/** Told about every pass as it starts, after the room's clock moved on. For clocks that follow rooms (the sky's). */
	@FunctionalInterface
	public interface PassListener {
		void onPass(ServerLevel pocket, int room, long roomTime);

		/** The pass is done (also when it threw). */
		default void onPassEnd(ServerLevel pocket, int room) {
		}
	}

	/** One room's work held back this tick, in vanilla's order. */
	private static final class Bucket {
		final List<LevelChunk> chunks = new ArrayList<>(4);
		final List<Entity> entities = new ArrayList<>();
		final List<TickingBlockEntity> tickers = new ArrayList<>();
	}

	/** In-memory state of a room: its planner, this tick's plan and results, its stats. */
	private static final class RoomState {
		final RatePlanner planner = new RatePlanner();
		final PassScheduler.Slot slot;
		final PassStats stats = new PassStats();
		long[] footprint;
		int planStamp = -1;
		int planned;

		RoomState(int room) {
			slot = new PassScheduler.Slot(room);
		}
	}

	private static final Comparator<LevelChunkTicks<?>> CONTAINER_ORDER = (a, b) -> ScheduledTick.INTRA_TICK_DRAIN_ORDER.compare(a.peek(), b.peek());

	private static @Nullable ServerLevel pocket;
	private static @Nullable LevelTicks<?> blockTicks;
	private static @Nullable LevelTicks<?> fluidTicks;
	private static @Nullable RoomTimeData data;

	private static int passRoom = -1;
	private static long passTime;

	private static int tick;
	private static boolean runs;
	private static final Int2ObjectMap<Bucket> buckets = new Int2ObjectLinkedOpenHashMap<>();
	private static @Nullable Consumer<Entity> entityTick;

	private static final Int2ObjectMap<RoomState> states = new Int2ObjectOpenHashMap<>();
	private static final PassStats serverStats = new PassStats();
	private static final List<PassListener> listeners = new CopyOnWriteArrayList<>();

	/** Bumped on every rate change; players in the pocket dimension get the rates again when theirs is older. */
	private static int ratesVersion;
	private static final Map<UUID, Integer> ratesSent = new HashMap<>();

	// --- public API --------------------------------------------------------------------------------------------------------

	public static Rate rate(MinecraftServer server, int room) {
		return RoomTimeData.get(server).rate(room);
	}

	public static void setRate(MinecraftServer server, int room, Rate rate) {
		RoomTimeData.get(server).setRate(room, rate, server.overworld().getGameTime());
		ratesVersion++;
		PocketGlobes.LOG.info("room {} runs at {}", room, rate.id());
	}

	/** The room's own clock: ticks it has run since it was made (or first ticked). */
	public static long roomTime(MinecraftServer server, int room) {
		return RoomTimeData.get(server).entry(room, server.overworld().getGameTime()).time();
	}

	/** Passes the room ran in the current (or last) server tick; 0 for a room that did not tick. The sky clock can follow this. */
	public static int passesThisTick(int room) {
		RoomState s = states.get(room);
		return s == null || s.planStamp != tick ? 0 : s.slot.run();
	}

	/**
	 * The rate a room ran at over the last minute (passes run per server tick), and over how many ticks; null for a room that
	 * did not tick in the last second (not loaded: nothing in it runs).
	 */
	public static @Nullable Achieved achieved(int room) {
		RoomState s = states.get(room);
		if (s == null || tick - s.planStamp > 20 || s.stats.minuteTicks() == 0) {
			return null;
		}
		return new Achieved(s.stats.minuteRate(), s.stats.minuteTicks());
	}

	/** A rate as run: passes per server tick, over this many ticks. */
	public record Achieved(double factor, int ticks) {
	}

	public static Optional<PassStats> stats(int room) {
		return Optional.ofNullable(states.get(room)).map(s -> s.stats);
	}

	/** All rooms together per tick: planned, run, dropped, ns of first passes, ns of extras. */
	public static PassStats serverStats() {
		return serverStats;
	}

	/** Passes a room dropped since the server started: {late (the server's tick was due), over a budget}. */
	public static long[] dropReasons(int room) {
		RoomState s = states.get(room);
		return s == null ? new long[2] : new long[] {s.slot.droppedLate(), s.slot.droppedBudget()};
	}

	/** Rooms ticked (or held) since the server started. */
	public static List<Integer> knownRooms() {
		return List.copyOf(states.keySet());
	}

	public static void addPassListener(PassListener listener) {
		listeners.add(listener);
	}

	/** The room whose pass is running now, or -1. */
	public static int passRoom() {
		return passRoom;
	}

	/** Once a server tick: sends the rates to players in the pocket dimension who arrived or have an old copy. */
	public static void tick(MinecraftServer server) {
		ServerLevel level = pocket;
		if (level == null) {
			return;
		}
		ratesSent.keySet().removeIf(id -> !(server.getPlayerList().getPlayer(id) instanceof ServerPlayer p) || p.level() != level);
		RoomRates rates = null;
		for (ServerPlayer player : level.players()) {
			Integer sent = ratesSent.get(player.getUUID());
			if (sent == null || sent != ratesVersion) {
				if (rates == null) {
					rates = new RoomRates(data().unusualRates());
				}
				PocketGlobes.platform.send(player, rates);
				ratesSent.put(player.getUUID(), ratesVersion);
			}
		}
	}

	// --- the hooks (called by the mixins) ----------------------------------------------------------------------------------

	public static void levelMade(ServerLevel level) {
		if (level.dimension() == PocketGlobes.POCKET) {
			pocket = level;
			blockTicks = level.getBlockTicks();
			fluidTicks = level.getFluidTicks();
			data = null;
		}
	}

	public static boolean isPocket(Level level) {
		return level == pocket;
	}

	/** H1: a new tick of the pocket level. */
	public static void levelTickStart(ServerLevel level) {
		if (level != pocket) {
			return;
		}
		tick++;
		buckets.clear();
		entityTick = null;
		runs = level.tickRateManager().runsNormally();
	}

	/** H6: rooms' entities go into their buckets; players and what carries them tick now, as vanilla does. */
	public static Consumer<Entity> wrapEntityTick(ServerLevel level, Consumer<Entity> vanilla) {
		if (level != pocket) {
			return vanilla;
		}
		entityTick = vanilla;
		return entity -> {
			int room = entity instanceof Player || entity.countPlayerPassengers() > 0 ? -1 : RoomLayout.roomAt(entity.getBlockX(), entity.getBlockZ());
			if (room < 0) {
				vanilla.accept(entity);
			} else {
				bucket(room).entities.add(entity);
			}
		};
	}

	/** H7: true when a room's block entity ticker was held for its passes. */
	public static boolean holdTicker(Level level, TickingBlockEntity ticker) {
		if (level != pocket || passRoom >= 0) {
			return false;
		}
		BlockPos pos = ticker.getPos();
		int room = RoomLayout.roomAt(pos.getX(), pos.getZ());
		if (room < 0) {
			return false;
		}
		bucket(room).tickers.add(ticker);
		return true;
	}

	/** H4: true when a room's chunk was held for random ticks in its passes. */
	public static boolean holdChunk(ServerLevel level, LevelChunk chunk) {
		if (level != pocket || passRoom >= 0) {
			return false;
		}
		ChunkPos pos = chunk.getPos();
		int room = RoomLayout.roomAt(pos.getMinBlockX(), pos.getMinBlockZ());
		if (room < 0) {
			return false;
		}
		bucket(room).chunks.add(chunk);
		return true;
	}

	/** H5: a room's block events run only in that room's passes. */
	public static boolean blockEventMayRun(ServerLevel level, BlockPos pos, boolean vanilla) {
		if (level != pocket) {
			return vanilla;
		}
		int room = RoomLayout.roomAt(pos.getX(), pos.getZ());
		return room < 0 ? vanilla : vanilla && room == passRoom;
	}

	/** H13: positions in frozen rooms do not count as entity ticking (frozen mobs cannot be pushed). */
	public static boolean frozenAt(ServerLevel level, BlockPos pos) {
		if (level != pocket) {
			return false;
		}
		int room = RoomLayout.roomAt(pos.getX(), pos.getZ());
		return room >= 0 && data().rate(room) == Rate.FROZEN;
	}

	/** H14: no natural spawning in a room that runs no pass this tick. */
	public static boolean spawningHeld(ServerLevel level, ChunkPos pos) {
		if (level != pocket) {
			return false;
		}
		int room = RoomLayout.roomAt(pos.getMinBlockX(), pos.getMinBlockZ());
		return room >= 0 && plan(room) == 0;
	}

	/** H8: a tick scheduled in a room is kept in that room's time. */
	public static <T> ScheduledTick<T> rebase(LevelTicks<?> ticks, ScheduledTick<T> tick) {
		if (pocket == null || (ticks != blockTicks && ticks != fluidTicks)) {
			return tick;
		}
		int room = RoomLayout.roomAt(tick.pos().getX(), tick.pos().getZ());
		if (room < 0) {
			return tick;
		}
		long basis = passRoom >= 0 && ROOM_GAME_TIME ? passTime : pocket.getLevelData().getGameTime();
		long time = entry(room).time();
		if (basis == time) {
			return tick;
		}
		return new ScheduledTick<>(tick.type(), tick.pos(), TickRebase.rebase(tick.triggerTick(), basis, time), tick.priority(), tick.subTickOrder());
	}

	/** H9, H10: a room chunk's ticks are saved and loaded as delays from the room's time. */
	public static long chunkTime(Level level, LevelChunk chunk, long vanilla) {
		if (level != pocket) {
			return vanilla;
		}
		ChunkPos pos = chunk.getPos();
		int room = RoomLayout.roomAt(pos.getMinBlockX(), pos.getMinBlockZ());
		return room < 0 ? vanilla : entry(room).time();
	}

	/** H11: the level's game time during a pass is the room's; {@link Long#MIN_VALUE} otherwise. */
	public static long timeDuringPass(ServerLevel level) {
		return ROOM_GAME_TIME && passRoom >= 0 && level == pocket ? passTime : Long.MIN_VALUE;
	}

	/** H2: the pocket level's tick is done: run every room's passes. */
	public static void levelTickEnd(ServerLevel level) {
		if (level != pocket) {
			return;
		}
		if (buckets.isEmpty()) {
			serverStats.record(0, 0, 0, 0, 0, 0);
			return;
		}
		ProfilerFiller profiler = Profiler.get();
		profiler.push("pocketglobes:rooms");
		List<PassScheduler.Slot> slots = new ArrayList<>(buckets.size());
		for (int room : buckets.keySet()) {
			RoomState s = state(room);
			s.slot.plan(plan(room));
			slots.add(s.slot);
		}
		MinecraftServer server = level.getServer();
		long deadline = server.tickRateManager().isSprinting() ? Long.MAX_VALUE : server.getNextTickTime();
		PassScheduler.Limits limits = new PassScheduler.Limits(ROOM_EXTRA_BUDGET_NS, SERVER_EXTRA_BUDGET_NS, deadline);
		long extras = PassScheduler.run(slots, limits, Util::getNanos, slot -> runPass(level, slot.room), tick);
		int planned = 0, run = 0, dropped = 0;
		long first = 0, max = 0;
		for (PassScheduler.Slot slot : slots) {
			states.get(slot.room).stats.record(slot.planned(), slot.run(), slot.dropped(), slot.firstNs(), slot.extraNs(), slot.maxNs());
			planned += slot.planned();
			run += slot.run();
			dropped += slot.dropped();
			first += slot.firstNs();
			max = Math.max(max, slot.maxNs());
		}
		serverStats.record(planned, run, dropped, first, extras, max);
		profiler.pop();
	}

	public static void serverStopped() {
		pocket = null;
		blockTicks = null;
		fluidTicks = null;
		data = null;
		passRoom = -1;
		buckets.clear();
		entityTick = null;
		states.clear();
		ratesSent.clear();
	}

	// --- passes ------------------------------------------------------------------------------------------------------------

	private static void runPass(ServerLevel level, int room) {
		Bucket bucket = buckets.get(room);
		ServerLevelAccess access = (ServerLevelAccess) level;
		ProfilerFiller profiler = Profiler.get();
		profiler.push("pocketglobes:room");
		passTime = data().advance(entry(room));
		passRoom = room;
		try {
			for (PassListener listener : listeners) {
				listener.onPass(level, room, passTime);
			}
			access.pocketglobes$setHandlingTick(true);
			drain(level, level.getBlockTicks(), room, access::pocketglobes$tickBlock);
			drain(level, level.getFluidTicks(), room, access::pocketglobes$tickFluid);
			int speed = level.getGameRules().get(GameRules.RANDOM_TICK_SPEED);
			for (LevelChunk chunk : bucket.chunks) {
				// the chunk map may have unloaded it after the level's chunk walk; ticking it then would load it again
				ChunkPos pos = chunk.getPos();
				if (level.getChunkSource().getChunkNow(pos.x(), pos.z()) == chunk) {
					level.tickChunk(chunk, speed);
				}
			}
			access.pocketglobes$runBlockEvents();
			access.pocketglobes$setHandlingTick(false);
			Consumer<Entity> tickEntity = entityTick;
			if (tickEntity != null) {
				for (Entity entity : bucket.entities) {
					if (!entity.isRemoved() && entity.level() == level && RoomLayout.roomAt(entity.getBlockX(), entity.getBlockZ()) == room) {
						tickEntity.accept(entity);
					}
				}
			}
			for (TickingBlockEntity ticker : bucket.tickers) {
				if (!ticker.isRemoved()) {
					ticker.tick();
				}
			}
		} finally {
			access.pocketglobes$setHandlingTick(false);
			for (PassListener listener : listeners) {
				listener.onPassEnd(level, room);
			}
			passRoom = -1;
			profiler.pop();
		}
	}

	/**
	 * Runs a room's due scheduled ticks (in room time) through the level's own queue, so {@code willTickThisTick} answers as
	 * in vanilla. The room's chunk containers are merged as vanilla merges a level's.
	 */
	@SuppressWarnings("unchecked")
	private static <T> void drain(ServerLevel level, LevelTicks<T> ticks, int room, BiConsumer<BlockPos, T> output) {
		LevelTicksAccess<T> access = (LevelTicksAccess<T>) ticks;
		Long2ObjectMap<LevelChunkTicks<T>> containers = access.pocketglobes$containers();
		PriorityQueue<LevelChunkTicks<T>> due = null;
		for (long key : footprint(room)) {
			LevelChunkTicks<T> container = containers.get(key);
			if (container != null) {
				ScheduledTick<T> top = container.peek();
				if (top != null && top.triggerTick() <= passTime && level.isPositionTickingWithEntitiesLoaded(key)) {
					if (due == null) {
						due = new PriorityQueue<>(CONTAINER_ORDER);
					}
					due.add(container);
				}
			}
		}
		if (due == null) {
			return;
		}
		Queue<ScheduledTick<T>> toRun = access.pocketglobes$toRunThisTick();
		LevelChunkTicks<T> container;
		while (toRun.size() < MAX_TICKS && (container = due.poll()) != null) {
			toRun.add(container.poll());
			LevelChunkTicks<T> nextContainer = due.peek();
			ScheduledTick<T> nextTop = nextContainer != null ? nextContainer.peek() : null;
			while (toRun.size() < MAX_TICKS) {
				ScheduledTick<T> next = container.peek();
				if (next == null || next.triggerTick() > passTime || nextTop != null && ScheduledTick.INTRA_TICK_DRAIN_ORDER.compare(next, nextTop) > 0) {
					break;
				}
				container.poll();
				toRun.add(next);
			}
			ScheduledTick<T> next = container.peek();
			if (next != null && next.triggerTick() <= passTime) {
				due.add(container);
			}
		}
		access.pocketglobes$runCollectedTicks(output);
		access.pocketglobes$cleanupAfterTick();
	}

	// --- bookkeeping -------------------------------------------------------------------------------------------------------

	private static Bucket bucket(int room) {
		Bucket b = buckets.get(room);
		if (b == null) {
			b = new Bucket();
			buckets.put(room, b);
		}
		return b;
	}

	private static RoomState state(int room) {
		RoomState s = states.get(room);
		if (s == null) {
			s = new RoomState(room);
			states.put(room, s);
		}
		return s;
	}

	/** The room's passes this tick, planned once per tick (asked by the spawning gate before the driver runs). */
	private static int plan(int room) {
		RoomState s = state(room);
		if (s.planStamp != tick) {
			s.planStamp = tick;
			s.planned = runs ? s.planner.plan(data().rate(room).quarters) : 0;
		}
		return s.planned;
	}

	/** The chunks a room's scheduled ticks can be in: its interior and the shell round it. */
	private static long[] footprint(int room) {
		RoomState s = state(room);
		if (s.footprint == null) {
			int size = pocket == null ? UNKNOWN_SIZE : RoomData.get(pocket.getServer()).room(room).map(RoomData.Room::size).orElse(UNKNOWN_SIZE);
			int ox = RoomLayout.originX(room), oz = RoomLayout.originZ(room);
			int x0 = (ox - 1) >> 4, x1 = (ox + size) >> 4, z0 = (oz - 1) >> 4, z1 = (oz + size) >> 4;
			long[] keys = new long[(x1 - x0 + 1) * (z1 - z0 + 1)];
			int i = 0;
			for (int x = x0; x <= x1; x++) {
				for (int z = z0; z <= z1; z++) {
					keys[i++] = ChunkPos.pack(x, z);
				}
			}
			s.footprint = keys;
		}
		return s.footprint;
	}

	private static RoomTimeData data() {
		if (data == null) {
			if (pocket == null) {
				throw new IllegalStateException("no pocket level");
			}
			data = RoomTimeData.get(pocket.getServer());
		}
		return data;
	}

	private static RoomTimeData.Entry entry(int room) {
		return data().entry(room, pocket == null ? 0 : pocket.getLevelData().getGameTime());
	}

	private RoomTimes() {
	}
}
