package com.goldskinmc.pocketglobes.common.sync;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.holder.HolderIndex;
import com.goldskinmc.pocketglobes.common.holder.RoomHolder;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

/**
 * The world round a room's globe, for the players inside the room, who see it giant beyond the room's walls (the client's
 * {@code OutsideView}): the blocks and light within {@link #RADIUS} of a placed globe, as a cube snapshot centred on it,
 * captured every {@link #CAPTURE_TICKS} for rooms someone is in and sent when it changed. While someone is inside, a ticket
 * keeps those chunks loaded (not ticking); chunks not loaded yet count as air. A globe held in a hand has no outside here.
 */
public final class OutsideWatch {
	/** Blocks round the globe; seen from inside a 16³ room each is about 23 blocks, so 12 reaches some 280 blocks out. */
	public static final int RADIUS = 12;
	private static final int CAPTURE_TICKS = 20;

	private record Captured(int tick, BlockPos min, RoomSnapshot area) {
	}

	private static final Map<Integer, Captured> latest = new HashMap<>();
	/** What each player was last sent: room and area. */
	private static final Map<UUID, Payloads.Outside> sent = new HashMap<>();
	public static long captureNanos;

	public static void tick(MinecraftServer server) {
		int now = server.getTickCount();
		if (now % CAPTURE_TICKS != 0) {
			return;
		}
		RoomData data = RoomData.get(server);
		latest.keySet().removeIf(room -> now - latest.get(room).tick > CAPTURE_TICKS * 4);
		Map<Integer, GlobalPos> seen = new HashMap<>();
		for (ServerPlayer player : server.getPlayerList().getPlayers()) {
			if (player.level().dimension() != PocketGlobes.POCKET) {
				sent.remove(player.getUUID());
				continue;
			}
			int room = RoomLayout.roomAt(player.getBlockX(), player.getBlockZ());
			RoomData.Room info = room > 0 ? data.room(room).orElse(null) : null;
			GlobalPos at = info == null ? null : where(server, info);
			ServerLevel level = at == null ? null : server.getLevel(at.dimension());
			if (level == null) {
				continue;
			}
			seen.put(room, at);
			if (!level.isLoaded(at.pos())) {
				continue;   // loading: the ticket below was put on it last time, or is put on it now
			}
			Captured c = latest.get(room);
			if (c == null || c.tick != now) {
				long t0 = System.nanoTime();
				BlockPos min = at.pos().offset(-RADIUS, -RADIUS, -RADIUS);
				c = new Captured(now, min, capture(level, min, room, 2 * RADIUS + 1));
				latest.put(room, c);
				captureNanos = System.nanoTime() - t0;
			}
			Payloads.Outside last = sent.get(player.getUUID());
			if (last == null || last.room() != room || !last.min().equals(c.min) || !last.area().sameContent(c.area)) {
				Payloads.Outside payload = new Payloads.Outside(room, info.size(), c.min, c.area);
				sent.put(player.getUUID(), payload);
				PocketGlobes.platform.send(player, payload);
			}
		}
		sent.keySet().removeIf(id -> server.getPlayerList().getPlayer(id) == null);
		updateTickets(server, seen);
	}

	/** The chunks a ticket keeps loaded round each globe someone is inside of, and where. */
	private record Held(GlobalPos at, List<ChunkPos> chunks) {
	}

	private static final Map<Integer, Held> tickets = new HashMap<>();

	/**
	 * Keeps the chunks round each seen globe loaded but not ticking (the world there stands still, as it does with nobody
	 * near: only its blocks are read), and lets go of the rest.
	 */
	private static void updateTickets(MinecraftServer server, Map<Integer, GlobalPos> seen) {
		tickets.entrySet().removeIf(e -> {
			if (e.getValue().at.equals(seen.get(e.getKey()))) {
				return false;
			}
			ServerLevel level = server.getLevel(e.getValue().at.dimension());
			if (level != null) {
				for (ChunkPos chunk : e.getValue().chunks) {
					level.getChunkSource().removeTicketWithRadius(PocketGlobes.OUTSIDE_TICKET.get(), chunk, 0);
				}
			}
			return true;
		});
		for (Map.Entry<Integer, GlobalPos> e : seen.entrySet()) {
			if (tickets.containsKey(e.getKey())) {
				continue;
			}
			ServerLevel level = server.getLevel(e.getValue().dimension());
			BlockPos p = e.getValue().pos();
			List<ChunkPos> chunks = new ArrayList<>();
			for (int cx = (p.getX() - RADIUS) >> 4; cx <= (p.getX() + RADIUS) >> 4; cx++) {
				for (int cz = (p.getZ() - RADIUS) >> 4; cz <= (p.getZ() + RADIUS) >> 4; cz++) {
					ChunkPos chunk = new ChunkPos(cx, cz);
					level.getChunkSource().addTicketWithRadius(PocketGlobes.OUTSIDE_TICKET.get(), chunk, 0);
					chunks.add(chunk);
				}
			}
			tickets.put(e.getKey(), new Held(e.getValue(), chunks));
		}
	}

	/**
	 * Where the room's globe stands: its home when placed, else a loaded globe holding it (one placed by a command, or whose
	 * home is not recorded yet); null when it is held or nowhere loaded.
	 */
	private static @Nullable GlobalPos where(MinecraftServer server, RoomData.Room room) {
		if (room.home().isPresent()) {
			return room.home().get().placed().orElse(null);
		}
		for (ServerLevel level : server.getAllLevels()) {
			for (RoomHolder holder : HolderIndex.loaded(level)) {
				if (holder.room() == room.id()) {
					return GlobalPos.of(level.dimension(), holder.getBlockPos());
				}
			}
		}
		return null;
	}

	/** The cube of {@code size} from {@code min}, read only from chunks already loaded. */
	private static RoomSnapshot capture(ServerLevel level, BlockPos min, int room, int size) {
		int n = size * size * size;
		int[] cells = new int[n];
		byte[] light = new byte[n];
		List<BlockState> palette = new ArrayList<>();
		Map<BlockState, Integer> ids = new HashMap<>();
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		int i = 0;
		for (int y = 0; y < size; y++) {
			for (int z = 0; z < size; z++) {
				for (int x = 0; x < size; x++, i++) {
					p.set(min.getX() + x, min.getY() + y, min.getZ() + z);
					LevelChunk chunk = chunk(level, p);
					BlockState state = chunk == null || level.isOutsideBuildHeight(p) ? Blocks.AIR.defaultBlockState() : chunk.getBlockState(p);
					Integer id = ids.get(state);
					if (id == null) {
						id = palette.size();
						palette.add(state);
						ids.put(state, id);
					}
					cells[i] = id;
					light[i] = chunk == null ? 15 : (byte) (level.getBrightness(LightLayer.BLOCK, p) << 4 | level.getBrightness(LightLayer.SKY, p));
				}
			}
		}
		return new RoomSnapshot(room, size, 0, palette, cells, light, new int[0], new int[0]);
	}

	private static @Nullable LevelChunk chunk(ServerLevel level, BlockPos p) {
		return level.getChunkSource().getChunkNow(p.getX() >> 4, p.getZ() >> 4);
	}

	public static void serverStopped() {
		tickets.clear();   // never saved: tickets go with the server
		latest.clear();
		sent.clear();
	}

	private OutsideWatch() {
	}
}
