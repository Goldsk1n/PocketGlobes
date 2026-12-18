package com.goldskinmc.pocketglobes.common.env;

import com.goldskinmc.pocketglobes.common.room.GlobeRef;
import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import com.goldskinmc.pocketglobes.common.sync.RoomWatch;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.entity.animal.equine.SkeletonHorse;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.phys.Vec3;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.attribute.BedRule;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.Heightmap;
import org.jspecify.annotations.Nullable;

/**
 * Room clocks and weather on the server: made for a room the first time it is reached (at the overworld's time, clear),
 * stepped each tick at the start of the pocket's tick (H12), sleeping per room, snow that settles, and the changes commands
 * make. Server thread only.
 */
public final class RoomEnvServer {
	/**
	 * One in this many ticks a storming room is struck, wherever its rain falls: about every 20 s. Vanilla's odds are per
	 * chunk (one in 100000), which in a room one chunk wide is once in 80 minutes, never seen; round a player in the world a
	 * storm strikes somewhere in the loaded chunks about as often as this.
	 */
	public static final int STRIKE_ODDS = 400;

	/** The room's environment, made the first time it is asked for; null when there is no such room. */
	public static @Nullable RoomEnv env(MinecraftServer server, int room) {
		RoomEnv env = RoomEnvs.SERVER.get(room);
		if (env != null) {
			return env;
		}
		Optional<RoomData.Room> info = RoomData.get(server).room(room);
		if (info.isEmpty()) {
			return null;
		}
		RoomEnvData data = RoomEnvData.get(server);
		RoomEnvData.Entry entry = data.get(room);
		if (entry == null) {
			entry = data.create(room, server.overworld().getOverworldClockTime());
		}
		env = new RoomEnv(room, info.get().size(), entry.clock(), entry.weather());
		env.biome = data.biome(room);
		env.ownSky = data.ownSky(room) || com.goldskinmc.pocketglobes.common.time.RoomTimes.rate(server, room).factor() != 1;
		if (!env.ownSky) {
			env.fixed = follow(server, entry);   // from the first frame its world's time and weather (the End's clock, say), not the overworld's
		}
		env.build(server.registryAccess());
		return RoomEnvs.SERVER.add(env);
	}

	/** A new pocket level, so a new server (singleplayer opens one per world): the last one's rooms are dropped. */
	public static void pocketCreated(ServerLevel pocket) {
		RoomEnvs.SERVER.clear();
		RoomEnvs.SERVER.shapes = id -> com.goldskinmc.pocketglobes.common.room.Rooms.shapeOf(pocket.getServer(), id);
		RoomEnvSync.reset();
		((PocketSystem) pocket.environmentAttributes()).pocketglobes$setRooms(RoomEnvs.SERVER);
	}

	/** H12: at the start of the pocket's tick. */
	public static void tick(ServerLevel pocket) {
		MinecraftServer server = pocket.getServer();
		// Rooms someone reaches get an environment (rooms never reached keep the overworld's time until they are)
		Set<Integer> reached = new HashSet<>(Rooms.ticketedRooms());
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			reached.addAll(RoomWatch.watchedBy(player.getUUID()));
		}
		for (ServerPlayer player : pocket.players()) {
			reached.add(RoomLayout.roomAt(player.getBlockX(), player.getBlockZ()));
		}
		for (int room : reached) {
			if (room > 0) {
				env(server, room);
			}
		}
		boolean advance = server.getGlobalGameRules().get(GameRules.ADVANCE_TIME);
		RoomEnvData data = RoomEnvData.get(server);
		// Every saved room's time passes, loaded or not, as the overworld's does
		for (RoomEnvData.Entry entry : data.all()) {
			// the time of day runs at the room's rate (day 4): a frozen room's sun stands still, a 4x room's crosses 4x as fast
			float rate = (float) com.goldskinmc.pocketglobes.common.time.RoomTimes.rate(server, entry.room()).factor();
			boolean own = data.ownSky(entry.room()) || rate != 1;
			RoomEnv env = RoomEnvs.SERVER.get(entry.room());
			if (env != null && env.ownSky != own) {
				env.ownSky = own;
				RoomEnvSync.markDirty(entry.room());
			}
			RoomEnv.FixedSky fixed = null;
			if (own) {
				entry.clock().setRate(rate);
				entry.clock().tick(advance);
				if (rate != 0) {
					entry.weather().tick();   // a frozen room's weather holds as it is (owner, Dec 17)
				}
			} else {
				fixed = follow(server, entry);
			}
			if (env != null && !java.util.Objects.equals(env.fixed, fixed)) {
				env.fixed = fixed;
				env.build(server.registryAccess());
				RoomEnvSync.markDirty(entry.room());
			}
		}
		data.changed();
		for (RoomEnv env : RoomEnvs.SERVER.all()) {
			env.build(server.registryAccess());   // again only when its fixed sky or look changed
			env.refresh();
		}
		sleep(pocket, advance);
		settleSnow(pocket);
		strike(pocket);
		RoomEnvSync.tick(server, pocket, advance);
	}

	/**
	 * The world round a room's globe as a room's state under {@link RoomEnvs#outsideId}: its clock and weather as a room
	 * that follows it would take them, its fixed sky (no night there), and the biome where the globe stands. The client shows
	 * it through the opening a player makes to leave, when the room's own look differs (owner, Dec 7).
	 */
	public static RoomEnvSync.@Nullable State outsideState(MinecraftServer server, int room, boolean advance) {
		if (room <= 0) {
			return null;
		}
		RoomEnvData.Entry scratch = new RoomEnvData.Entry(room, new RoomClock(0, 1.0F, false), new RoomWeather());
		RoomEnv.FixedSky fixed = follow(server, scratch);
		ResourceKey<Biome> biome = net.minecraft.world.level.biome.Biomes.PLAINS;
		GlobeRef home = RoomData.get(server).room(room).flatMap(RoomData.Room::home).orElse(null);
		ServerLevel level = null;
		BlockPos at = null;
		if (home != null && home.placed().isPresent()) {
			level = server.getLevel(home.placed().get().dimension());
			at = home.placed().get().pos();
		} else if (home != null && home.holder().isPresent()) {
			ServerPlayer holder = server.getPlayerList().getPlayer(home.holder().get());
			if (holder != null) {
				level = holder.level();
				at = holder.blockPosition();
			}
		}
		if (level != null && at != null) {
			if (level.dimension() == PocketGlobes.POCKET) {
				RoomEnv parent = RoomEnvs.SERVER.at(at.getX(), at.getZ());
				if (parent != null) {
					biome = parent.biome;
				}
			} else {
				biome = level.getBiome(at).unwrapKey().orElse(biome);
			}
		}
		RoomClock c = scratch.clock();
		RoomWeather w = scratch.weather();
		return new RoomEnvSync.State(RoomEnvs.outsideId(room), 16, c.totalTicks(), c.rate(), c.isPaused() || !advance, w.rainLevel(1.0F),
				w.precipitation(), w.ticksLeft(), w.ramp(), w.thunder(), w.storm(), biome, false, fixed);
	}

	/**
	 * The look of a place, as a room's state under {@code id}, with a sky of its own so the miniature draws it: a portal globe's
	 * view of the place round its partner (Dec 11). That world's clock and the weather where the partner stands, its biome,
	 * its fixed sky where it has no night; inside a room, that room's.
	 */
	public static RoomEnvSync.State placeState(MinecraftServer server, int id, int size, ServerLevel level, BlockPos at) {
		boolean advance = server.getGlobalGameRules().get(GameRules.ADVANCE_TIME);
		RoomEnvData.Entry scratch = new RoomEnvData.Entry(id, new RoomClock(0, 1.0F, false), new RoomWeather());
		RoomEnv.FixedSky fixed;
		ResourceKey<Biome> biome = net.minecraft.world.level.biome.Biomes.PLAINS;
		RoomEnv parent = level.dimension() == PocketGlobes.POCKET ? RoomEnvs.SERVER.at(at.getX(), at.getZ()) : null;
		if (parent != null) {
			scratch.clock().set(parent.clock.totalTicks());
			scratch.clock().setRate(parent.clock.rate());
			scratch.clock().setPaused(parent.clock.isPaused());
			scratch.weather().follow(parent.weather.rainLevel(1.0F), parent.weather.ticksLeft() != 0, parent.weather.precipitation(),
					parent.weather.thunder(), parent.weather.storm());
			fixed = parent.fixed;
			biome = parent.biome;
		} else {
			fixed = followWorld(server, level, at, scratch);
			biome = level.getBiome(at).unwrapKey().orElse(biome);
		}
		RoomClock c = scratch.clock();
		RoomWeather w = scratch.weather();
		return new RoomEnvSync.State(id, size, c.totalTicks(), c.rate(), c.isPaused() || !advance, w.rainLevel(1.0F), w.precipitation(),
				w.ticksLeft(), w.ramp(), w.thunder(), w.storm(), biome, true, fixed);
	}

	/**
	 * A room without a sky of its own takes the time and weather of the world round its globe: that world's clock, the rain
	 * where the globe stands, or, for a globe inside another room, that room's. Gives the fixed sky the room takes when that
	 * world has no night (its beds never sleep: the Nether, the End), or null.
	 */
	private static RoomEnv.@Nullable FixedSky follow(MinecraftServer server, RoomEnvData.Entry entry) {
		GlobeRef home = RoomData.get(server).room(entry.room()).flatMap(RoomData.Room::home).orElse(null);
		ServerLevel level = server.overworld();
		BlockPos at = null;
		if (home != null && home.placed().isPresent()) {
			ServerLevel l = server.getLevel(home.placed().get().dimension());
			if (l != null) {
				level = l;
				at = home.placed().get().pos();
			}
		} else if (home != null && home.holder().isPresent()) {
			ServerPlayer holder = server.getPlayerList().getPlayer(home.holder().get());
			if (holder != null) {
				level = holder.level();
				at = holder.blockPosition();
			}
		}
		if (level.dimension() == PocketGlobes.POCKET && at != null) {
			RoomEnv parent = RoomEnvs.SERVER.at(at.getX(), at.getZ());
			if (parent != null && parent.room != entry.room()) {
				entry.clock().set(parent.clock.totalTicks());
				entry.clock().setRate(parent.clock.rate());
				entry.clock().setPaused(parent.clock.isPaused());
				entry.weather().follow(parent.weather.rainLevel(1.0F), parent.weather.ticksLeft() != 0, parent.weather.precipitation(),
						parent.weather.thunder(), parent.weather.storm());
				return parent.ownSky ? null : parent.fixed;
			}
			level = server.overworld();
			at = null;
		}
		return followWorld(server, level, at, entry);
	}

	/**
	 * The time and weather of a place in a real world, into {@code entry}; the fixed sky that world gives (no night there),
	 * or null.
	 */
	private static RoomEnv.@Nullable FixedSky followWorld(MinecraftServer server, ServerLevel level, @Nullable BlockPos at, RoomEnvData.Entry entry) {
		// the clock of the world round the globe (the End has one of its own; a world with none, the Nether, has the
		// overworld's), as it runs: paused or at another rate (/time pause, /time rate), so clients step the room alike
		var clock = server.clockManager().getInstance(RoomTime.clockOf(level));
		entry.clock().set(clock.totalTicks());
		entry.clock().setRate(clock.rate());
		entry.clock().setPaused(clock.isPaused());
		Biome.Precipitation kind = at == null ? Biome.Precipitation.RAIN : level.getBiome(at).value().getPrecipitationAt(at, level.getSeaLevel());
		float rain = level.getRainLevel(1.0F);
		// vanilla's thunder level is thunder times rain: the room keeps the two apart
		float thunder = rain > 0 ? Math.min(1, level.getThunderLevel(1.0F) / rain) : 0;
		entry.weather().follow(rain, level.isRaining(), kind, thunder, level.canHaveWeather() && level.getWeatherData().isThundering());
		// no night outside, none in here: the same test as the room's beds (RoomSleep.rule)
		if (RoomSleep.bedRule(level, at).canSleep() != BedRule.Rule.NEVER) {
			return null;
		}
		var biome = at == null ? null : level.getBiome(at).unwrapKey().orElse(null);
		var dimension = level.dimensionTypeRegistration().unwrapKey().orElse(null);
		return dimension == null ? null : new RoomEnv.FixedSky(dimension, biome != null ? biome : net.minecraft.world.level.biome.Biomes.THE_VOID);
	}

	/**
	 * Sleeping per room with its own time (vanilla's level-wide skip is off in the pocket, H11; rooms that follow the world
	 * sleep with it, RoomSleep): once enough of the players in such a room sleep, as
	 * players_sleeping_percentage asks, that room's clock moves on to the next morning, its weather clears and they wake.
	 */
	private static void sleep(ServerLevel pocket, boolean advance) {
		int percentage = pocket.getGameRules().get(GameRules.PLAYERS_SLEEPING_PERCENTAGE);
		if (percentage > 100) {
			return;
		}
		for (RoomEnv env : RoomEnvs.SERVER.all()) {
			if (!RoomSleep.ownTime(pocket.getServer(), env.room)) {
				continue;   // its nights are the world's (RoomSleep)
			}
			// its own players and those in following rooms nested in it
			List<ServerPlayer> inside = RoomSleep.sleepersOf(pocket, env.room);
			if (inside.isEmpty()) {
				continue;
			}
			long deep = inside.stream().filter(Player::isSleepingLongEnough).count();
			int needed = Math.max(1, Mth.ceil(inside.size() * percentage / 100.0F));
			if (deep < needed) {
				continue;
			}
			if (advance) {
				env.clock.set(Math.floorDiv(env.clock.totalTicks(), (long) RoomClock.DAY) * RoomClock.DAY + RoomClock.DAY);   // wake_up_from_sleep is 0
			}
			if (env.weather.precipitation() != Biome.Precipitation.NONE) {
				env.weather.start(Biome.Precipitation.NONE, 0, env.weather.ramp(), false);
			}
			inside.stream().filter(LivingEntity::isSleeping).forEach(p -> p.stopSleepInBed(false, true));
			changed(pocket.getServer(), env);
			PocketGlobes.LOG.info("room {} slept through to morning", env.room);
		}
	}

	/**
	 * Vanilla lays snow in one column per chunk about every 16 ticks, so a minute's snow would leave a few flakes. While a room
	 * snows, a column per 256 blocks of floor gets a turn each tick as well.
	 */
	private static void settleSnow(ServerLevel pocket) {
		for (RoomEnv env : RoomEnvs.SERVER.all()) {
			if (env.weather.falling() != Biome.Precipitation.SNOW || frozen(pocket, env.room)) {
				continue;
			}
			float tries = env.size * env.size / 256.0F;
			int n = (int) tries + (pocket.getRandom().nextFloat() < tries - (int) tries ? 1 : 0);
			for (int i = 0; i < n; i++) {
				BlockPos column = new BlockPos(RoomLayout.originX(env.room) + pocket.getRandom().nextInt(env.size), RoomLayout.FLOOR_Y,
						RoomLayout.originZ(env.room) + pocket.getRandom().nextInt(env.size));
				if (pocket.shouldTickBlocksAt(column)) {
					precipitate(pocket, column);
				}
			}
		}
	}

	/**
	 * Lightning in storming rooms, as vanilla's {@code ServerLevel.tickThunder} strikes (its target: a lightning rod in the
	 * room ({@link #rod}), else a creature under open sky near the spot, else the spot; only where rain falls; a skeleton horse trap by the same
	 * odds), but per room, {@link #STRIKE_ODDS}, since the pocket has no weather of its own.
	 */
	/** A frozen room: no snow settles and no lightning strikes there. */
	private static boolean frozen(ServerLevel pocket, int room) {
		return com.goldskinmc.pocketglobes.common.time.RoomTimes.rate(pocket.getServer(), room) == com.goldskinmc.pocketglobes.common.time.Rate.FROZEN;
	}

	private static void strike(ServerLevel pocket) {
		for (RoomEnv env : RoomEnvs.SERVER.all()) {
			if (!env.weather.thundering() || frozen(pocket, env.room) || pocket.getRandom().nextInt(STRIKE_ODDS) != 0) {
				continue;
			}
			// a spot in any of the room's sections (a joined room's storm strikes all of it)
			int[] sections = RoomEnvs.SERVER.shapes.apply(env.room).sections();
			int section = sections[pocket.getRandom().nextInt(sections.length)];
			BlockPos spot = new BlockPos(RoomLayout.originX(env.room) + com.goldskinmc.pocketglobes.common.room.RoomShape.SECTION
					* com.goldskinmc.pocketglobes.common.room.RoomShape.x(section) + pocket.getRandom().nextInt(env.size), RoomLayout.FLOOR_Y,
					RoomLayout.originZ(env.room) + com.goldskinmc.pocketglobes.common.room.RoomShape.SECTION
					* com.goldskinmc.pocketglobes.common.room.RoomShape.z(section) + pocket.getRandom().nextInt(env.size));
			if (!pocket.shouldTickBlocksAt(spot)) {
				continue;   // nobody keeps the room loaded
			}
			BlockPos pos = rod(pocket, env).orElseGet(() -> ((LightningTargets) pocket).pocketglobes$lightningTarget(spot));
			if (!RoomEnvs.SERVER.covers(env, pos.getX(), pos.getZ(), 0) || !pocket.isRainingAt(pos)) {
				continue;
			}
			RoomEnvs.inRoom(pocket, pos.getX(), pos.getZ(), () -> {
				DifficultyInstance difficulty = pocket.getCurrentDifficultyAt(pos);
				boolean trap = pocket.getGameRules().get(GameRules.SPAWN_MOBS)
						&& pocket.getRandom().nextDouble() < difficulty.getEffectiveDifficulty() * 0.01
						&& !pocket.getBlockState(pos.below()).is(BlockTags.LIGHTNING_RODS);
				if (trap) {
					SkeletonHorse horse = EntityTypes.SKELETON_HORSE.create(pocket, EntitySpawnReason.EVENT);
					if (horse != null) {
						horse.setTrap(true);
						horse.setAge(0);
						horse.setPos(pos.getX(), pos.getY(), pos.getZ());
						pocket.addFreshEntity(horse);
					}
				}
				LightningBolt bolt = EntityTypes.LIGHTNING_BOLT.create(pocket, EntitySpawnReason.EVENT);
				if (bolt != null) {
					bolt.snapTo(Vec3.atBottomCenterOf(pos));
					bolt.setVisualOnly(trap);
					pocket.addFreshEntity(bolt);
					com.goldskinmc.pocketglobes.common.sound.GlobeSounds.thunder(pocket, Vec3.atBottomCenterOf(pos));   // a faint rumble by the globe
				}
				strikes++;
				return null;
			});
		}
	}

	/**
	 * A lightning rod in the room with nothing above it, as vanilla's rod search but judged by what blocks motion: vanilla asks
	 * that the rod be the top of its column, and the room's walk-through roof is above every column. The one nearest the
	 * room's middle; the spot above it.
	 */
	private static Optional<BlockPos> rod(ServerLevel pocket, RoomEnv env) {
		BlockPos centre = BlockPos.containing(env.centre());
		return pocket.getPoiManager().findClosest(p -> p.is(PoiTypes.LIGHTNING_ROD),
				rod -> RoomEnvs.SERVER.covers(env, rod.getX(), rod.getZ(), 0)
						&& rod.getY() == pocket.getHeight(Heightmap.Types.MOTION_BLOCKING, rod.getX(), rod.getZ()) - 1,
				centre, env.size + com.goldskinmc.pocketglobes.common.room.RoomShape.SECTION * Math.max(RoomEnvs.SERVER.shapes.apply(env.room).spanX(),
						RoomEnvs.SERVER.shapes.apply(env.room).spanZ()), PoiManager.Occupancy.ANY).map(BlockPos::above);
	}

	/** Strikes since the server started, for tests. */
	public static int strikes;

	/**
	 * H7: a room's snow and rain on one column (snow layers, filled cauldrons), and water freezing where the room's biome is
	 * cold, as vanilla's {@code tickPrecipitation}, in any weather. Nothing outside rooms: the pocket is clear.
	 */
	public static void precipitate(ServerLevel level, BlockPos column) {
		RoomEnv env = RoomEnvs.SERVER.at(column.getX(), column.getZ());
		if (env == null || !RoomEnvs.SERVER.covers(env, column.getX(), column.getZ(), 0)) {
			return;
		}
		BlockPos top = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING, column);
		// the floor counts in the heightmaps since Dec 18 (tags blocks_motion_in_heightmap*); a column of a room saved before,
		// still bare floor, is read as nothing at all until a block in it changes (owner's G7: 163 of 256 columns never snowed)
		if (top.getY() < RoomLayout.FLOOR_Y && level.getBlockState(column.below()).is(com.goldskinmc.pocketglobes.common.PocketGlobes.ROOM_FLOOR.get())) {
			top = column;
		}
		if (top.getY() < RoomLayout.FLOOR_Y || top.getY() >= RoomLayout.FLOOR_Y + env.size) {
			return;
		}
		BlockPos water = top.below();
		if (level.getBiome(water).value().shouldFreeze(level, water)) {
			level.setBlockAndUpdate(water, Blocks.ICE.defaultBlockState());
		}
		Biome.Precipitation falling = env.weather.falling();
		if (falling == Biome.Precipitation.NONE) {
			return;
		}
		if (falling == Biome.Precipitation.SNOW) {
			int max = level.getGameRules().get(GameRules.MAX_SNOW_ACCUMULATION_HEIGHT);
			if (max > 0 && level.getBrightness(LightLayer.BLOCK, top) < 10) {
				BlockState state = level.getBlockState(top);
				if (state.is(Blocks.SNOW)) {
					int layers = state.getValue(SnowLayerBlock.LAYERS);
					if (layers < Math.min(max, 8)) {
						BlockState more = state.setValue(SnowLayerBlock.LAYERS, layers + 1);
						Block.pushEntitiesUp(state, more, level, top);
						level.setBlockAndUpdate(top, more);
					}
				} else if (state.isAir() && Blocks.SNOW.defaultBlockState().canSurvive(level, top)) {
					level.setBlockAndUpdate(top, Blocks.SNOW.defaultBlockState());
				}
			}
		}
		BlockPos below = top.below();
		BlockState belowState = level.getBlockState(below);
		belowState.getBlock().handlePrecipitation(belowState, level, below, falling);
	}

	// Changes from commands

	/** Sets the room's time of day (0..23999), keeping its day count (and so its moon phase). */
	public static boolean setTimeOfDay(MinecraftServer server, int room, int timeOfDay) {
		RoomEnv env = env(server, room);
		if (env == null) {
			return false;
		}
		env.clock.set(Math.floorDiv(env.clock.totalTicks(), (long) RoomClock.DAY) * RoomClock.DAY + Math.floorMod(timeOfDay, RoomClock.DAY));
		ownSky(server, env, true);
		changed(server, env);
		return true;
	}

	/** Sets the room's clock as {@code /time set} does (total ticks, the day count with it); for rooms with a time of their own. */
	public static void setTotalTicks(MinecraftServer server, RoomEnv env, long totalTicks) {
		env.clock.set(Math.max(0, totalTicks));
		ownSky(server, env, true);
		changed(server, env);
	}

	/** Pauses or resumes the room's clock, as {@code /time pause} does the world's. */
	public static void setPaused(MinecraftServer server, RoomEnv env, boolean paused) {
		env.clock.setPaused(paused);
		changed(server, env);
	}

	/** Rain or snow for {@code ticks} (-1 for no end), or NONE to clear, faded at {@code ramp} a tick. */
	public static boolean setWeather(MinecraftServer server, int room, Biome.Precipitation precipitation, int ticks, float ramp) {
		return setWeather(server, room, precipitation, ticks, ramp, false);
	}

	/** As {@link #setWeather(MinecraftServer, int, Biome.Precipitation, int, float)}, a thunderstorm when {@code storm}. */
	public static boolean setWeather(MinecraftServer server, int room, Biome.Precipitation precipitation, int ticks, float ramp, boolean storm) {
		RoomEnv env = env(server, room);
		if (env == null) {
			return false;
		}
		env.weather.start(precipitation, ticks, ramp, storm);
		ownSky(server, env, true);
		changed(server, env);
		return true;
	}

	/**
	 * What rain is in the room's biome, as vanilla's {@code /weather rain} gives: snow where it is cold, rain elsewhere (also
	 * in biomes where none falls: asked for, it falls).
	 */
	public static Biome.Precipitation naturalPrecipitation(MinecraftServer server, RoomEnv env) {
		ServerLevel pocket = server.getLevel(PocketGlobes.POCKET);
		var biome = server.registryAccess().lookupOrThrow(Registries.BIOME).get(env.biome);
		if (pocket == null || biome.isEmpty()) {
			return Biome.Precipitation.RAIN;
		}
		BlockPos floor = BlockPos.containing(env.centre()).atY(RoomLayout.FLOOR_Y + 1);
		Biome.Precipitation kind = biome.get().value().getPrecipitationAt(floor, pocket.getSeaLevel());
		return kind == Biome.Precipitation.NONE ? Biome.Precipitation.RAIN : kind;
	}

	/**
	 * Gives the room a biome: written into the chunks under the room and its shell, so colours, mobs, freezing and every
	 * read of the biome there take it, sent to players who have those chunks, and kept for the room's attribute system.
	 * Loads the chunks if no one holds them.
	 */
	public static boolean setBiome(MinecraftServer server, int room, Holder<Biome> biome) {
		RoomEnv env = env(server, room);
		ServerLevel pocket = server.getLevel(PocketGlobes.POCKET);
		ResourceKey<Biome> key = biome.unwrapKey().orElse(null);
		if (env == null || pocket == null || key == null) {
			return false;
		}
		int x0 = RoomLayout.originX(room), z0 = RoomLayout.originZ(room);
		// every section's chunks, not only the globe's (owner, Dec 15: a thunderstorm fell only in the globe's section of a room
		// with extensions; rain and snow fall where the biome has them)
		com.goldskinmc.pocketglobes.common.room.RoomShape shape = com.goldskinmc.pocketglobes.common.room.Rooms.shapeOf(server, room);
		int bx0 = x0 + 16 * shape.minX - 1, bx1 = x0 + 16 * shape.maxX + env.size, bz0 = z0 + 16 * shape.minZ - 1, bz1 = z0 + 16 * shape.maxZ + env.size;
		List<ChunkAccess> chunks = new java.util.ArrayList<>();
		for (int cz = SectionPos.blockToSectionCoord(bz0); cz <= SectionPos.blockToSectionCoord(bz1); cz++) {
			for (int cx = SectionPos.blockToSectionCoord(bx0); cx <= SectionPos.blockToSectionCoord(bx1); cx++) {
				ChunkAccess chunk = pocket.getChunk(cx, cz);
				chunk.fillBiomesFromNoise((qx, qy, qz) -> biome);
				chunk.markUnsaved();
				chunks.add(chunk);
			}
		}
		pocket.getChunkSource().chunkMap.resendBiomesForChunks(chunks);
		RoomEnvData.get(server).setBiome(room, key);
		env.biome = key;
		env.build(server.registryAccess());
		changed(server, env);
		return true;
	}

	/** Writes the room's biome again into the chunks its sections cover: after a section is added, taken off or turned. */
	public static void coverShape(MinecraftServer server, int room) {
		RoomEnv env = env(server, room);
		if (env == null || env.biome == null) {
			return;
		}
		server.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.BIOME).get(env.biome)
				.ifPresent(biome -> setBiome(server, room, biome));
	}

	/** A new room takes the biome where its globe is set down (or the box it swapped in stood), in that world or room. */
	public static void biomeFrom(MinecraftServer server, int room, net.minecraft.world.level.Level level, BlockPos at) {
		setBiome(server, room, level.getBiome(at));
	}

	/**
	 * Holds the sky as it is now where the room's globe stands (owner, Dec 17): the time of day, stopped, and the weather,
	 * lasting. False where there is no sky to hold (a world with no night, the Nether's fixed sky).
	 */
	public static boolean holdSky(MinecraftServer server, int room) {
		RoomEnv env = env(server, room);
		RoomEnvData.Entry entry = RoomEnvData.get(server).get(room);
		if (env == null || entry == null || follow(server, entry) != null) {
			return false;
		}
		entry.clock().setPaused(true);   // follow copied the weather as lasting while it rains, and none while it does not
		ownSky(server, env, true);
		changed(server, env);
		return true;
	}

	/** Lets a held sky go: the room follows the world round its globe again, its clock running. */
	public static void releaseSky(MinecraftServer server, int room) {
		RoomEnv env = env(server, room);
		if (env == null) {
			return;
		}
		env.clock.setPaused(false);
		ownSky(server, env, false);
		changed(server, env);
	}

	/** Gives the room a sky of its own, or lets it follow the world round its globe again. */
	public static boolean setOwnSky(MinecraftServer server, int room, boolean own) {
		RoomEnv env = env(server, room);
		if (env == null) {
			return false;
		}
		ownSky(server, env, own);
		changed(server, env);
		return true;
	}

	private static void ownSky(MinecraftServer server, RoomEnv env, boolean own) {
		RoomEnvData.get(server).setOwnSky(env.room, own);
		env.ownSky = own || com.goldskinmc.pocketglobes.common.time.RoomTimes.rate(server, env.room).factor() != 1;
	}

	private static void changed(MinecraftServer server, RoomEnv env) {
		env.refresh();
		RoomEnvData.get(server).changed();
		RoomEnvSync.markDirty(env.room);
	}

	private RoomEnvServer() {
	}
}
