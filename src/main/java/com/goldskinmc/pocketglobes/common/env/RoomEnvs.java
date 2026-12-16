package com.goldskinmc.pocketglobes.common.env;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.world.attribute.EnvironmentAttributeSystem;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The room environments of one side (the server's, kept in {@link RoomEnvData}, and the client's, synced), and what the
 * mixins ask them. A position outside every known room, or in a room whose system is not built yet, gets vanilla's answer.
 */
public final class RoomEnvs {
	public static final RoomEnvs SERVER = new RoomEnvs();
	public static final RoomEnvs CLIENT = new RoomEnvs();

	/** Each room's shape on this side (Dec 16: rain fell in a joined room's first section only); one section until set. */
	public volatile java.util.function.IntFunction<com.goldskinmc.pocketglobes.common.room.RoomShape> shapes =
			id -> com.goldskinmc.pocketglobes.common.room.RoomShape.SINGLE;

	/**
	 * Whether a column of the pocket is in the room's weather: inside any of its sections or an open join between them
	 * ({@code margin} 0), or also in its shell ({@code margin} 1). A one-section room as {@link RoomEnv#covers}.
	 */
	public boolean covers(RoomEnv env, int x, int z, int margin) {
		var shape = shapes.apply(env.room);
		if (shape.single()) {
			return env.covers(x, z, margin);
		}
		int lx = x - RoomLayout.originX(env.room), lz = z - RoomLayout.originZ(env.room);
		for (int s : shape.sections()) {
			var kind = shape.kind(lx, com.goldskinmc.pocketglobes.common.room.RoomShape.SECTION * com.goldskinmc.pocketglobes.common.room.RoomShape.y(s) + 5, lz);
			if (kind == com.goldskinmc.pocketglobes.common.room.RoomShape.Kind.ROOM
					|| (margin > 0 && kind != com.goldskinmc.pocketglobes.common.room.RoomShape.Kind.NONE)) {
				return true;
			}
		}
		return false;
	}
	/** The client's camera, for client reads with no position (rain level); set by the client mixin. */
	public static volatile Supplier<@Nullable Vec3> camera = () -> null;

	private final Map<Integer, RoomEnv> envs = new ConcurrentHashMap<>();

	private RoomEnvs() {
	}

	/** This level's room environments, or null when it is not the pocket. */
	public static @Nullable RoomEnvs of(Level level) {
		return level.dimension() == PocketGlobes.POCKET ? (level.isClientSide() ? CLIENT : SERVER) : null;
	}

	/**
	 * The id the look of the world round a room's globe goes under, on the client: as a room's state, but never a room
	 * (rooms count up from 0; stand-ins of the outside's creatures are at -3,000,000 and below).
	 */
	public static int outsideId(int room) {
		return -1_000_000 - room;
	}

	public @Nullable RoomEnv get(int room) {
		return envs.get(room);
	}

	/** The built environment of the room whose grid cell holds this x/z. */
	public @Nullable RoomEnv at(double x, double z) {
		int id = RoomLayout.roomAt((int) Math.floor(x), (int) Math.floor(z));
		if (id < 0) {
			return null;
		}
		RoomEnv env = envs.get(id);
		return env != null && env.system() != null ? env : null;
	}

	public RoomEnv add(RoomEnv env) {
		envs.put(env.room, env);
		return env;
	}

	public Collection<RoomEnv> all() {
		return envs.values();
	}

	public void clear() {
		envs.clear();
	}

	// What the mixins ask

	/**
	 * H5: runs a server tick step (an entity, a player, a chunk, a bed) with the pocket's room context set to the room at this
	 * x/z, and puts the old context back after (steps nest: passengers, a player's tick inside the level's).
	 */
	public static <T> T inRoom(Level level, double x, double z, Supplier<T> step) {
		if (level.isClientSide() || level.dimension() != PocketGlobes.POCKET) {
			return step.get();
		}
		RoomContext context = (RoomContext) level;
		int before = context.pocketglobes$room();
		context.pocketglobes$setRoom(RoomLayout.roomAt((int) Math.floor(x), (int) Math.floor(z)));
		try {
			return step.get();
		} finally {
			context.pocketglobes$setRoom(before);
		}
	}

	/** H1: the room system to read at this position instead of the pocket's, or null. */
	public @Nullable EnvironmentAttributeSystem systemAt(@Nullable Vec3 pos) {
		if (pos == null) {
			return null;
		}
		RoomEnv env = at(pos.x, pos.z);
		return env == null ? null : env.system();
	}

	/** H2/H3: the sky darkening at this position in the pocket, or -1 for vanilla's. */
	public static int darkenAt(Level level, BlockPos pos) {
		RoomEnvs envs = of(level);
		RoomEnv env = envs == null ? null : envs.at(pos.getX(), pos.getZ());
		return env == null ? -1 : env.darken;
	}

	/** H4: the darkening of the room being ticked (the level's context), or -1 for vanilla's. */
	public static int contextDarken(Level level) {
		RoomEnvs envs = of(level);
		if (envs == null) {
			return -1;
		}
		int room = ((RoomContext) level).pocketglobes$room();
		RoomEnv env = room < 0 ? null : envs.get(room);
		return env == null || env.system() == null ? -1 : env.darken;
	}

	/**
	 * H6: what falls at this position in the pocket: the room's rain or snow once past 0.2, where the sky is open and nothing
	 * stands above, inside the room and its shell only; NONE elsewhere.
	 */
	public Biome.Precipitation precipitationAt(Level level, BlockPos pos) {
		RoomEnv env = at(pos.getX(), pos.getZ());
		if (env == null || !covers(env, pos.getX(), pos.getZ(), 1)) {
			return Biome.Precipitation.NONE;
		}
		Biome.Precipitation falling = env.weather.falling();
		if (falling == Biome.Precipitation.NONE || !level.canSeeSky(pos)
				|| level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, pos).getY() > pos.getY()) {
			return Biome.Precipitation.NONE;
		}
		return falling;
	}

	/** H9: the rain level the client sees in the pocket: the room at the camera's, 0 between rooms. */
	public static float clientRainLevel(float partialTick) {
		Vec3 cam = camera.get();
		RoomEnv env = cam == null ? null : CLIENT.at(cam.x, cam.z);
		return env == null ? 0 : env.weather.rainLevel(partialTick);
	}

	/** The thunder level the client sees in the pocket (rain sounds, the sky's flash): the room at the camera's, 0 between rooms. */
	public static float clientThunderLevel(float partialTick) {
		Vec3 cam = camera.get();
		RoomEnv env = cam == null ? null : CLIENT.at(cam.x, cam.z);
		return env == null ? 0 : env.weather.thunderLevel(partialTick);
	}

	/** H10: what the client draws falling in this column of the pocket. */
	public static Biome.Precipitation clientPrecipitationAt(BlockPos pos) {
		RoomEnv env = CLIENT.at(pos.getX(), pos.getZ());
		if (env == null || !CLIENT.covers(env, pos.getX(), pos.getZ(), 1)) {
			return Biome.Precipitation.NONE;
		}
		return env.weather.precipitation();
	}
}
