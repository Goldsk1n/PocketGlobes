package com.goldskinmc.pocketglobes.common.globe;

import com.goldskinmc.pocketglobes.common.room.RoomData;
import com.goldskinmc.pocketglobes.common.room.RoomShape;
import com.goldskinmc.pocketglobes.common.room.Rooms;
import com.goldskinmc.pocketglobes.common.settings.ServerConfig;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;

/**
 * A globe and the Globe Extensions joined to it (Dec 12: rooms of any shape from sections). The globe is the room's core,
 * keeping its name, settings and identity; each extension adds one section beside the block it was set against. The room's
 * shape lives in {@link RoomData}; every block of the assembly keeps a copy for drawing ({@link AssemblyPart}).
 */
public final class Assemblies {
	/** Refused breaks whose block entity goes back to the breaker next tick: {player, level, pos}. */
	private static final java.util.List<Object[]> RESEND = new java.util.ArrayList<>();

	/**
	 * After a refused break the client holds the server's block for that place until the server acknowledges the break, at
	 * the end of the tick; data for a block entity it has not got back yet is dropped. So it goes the tick after (Dec 13,
	 * owner: a refused extension drew nothing afterwards, its room and section lost on the client).
	 */
	public static void resendLater(net.minecraft.server.level.ServerPlayer player, ServerLevel level, BlockPos pos) {
		RESEND.add(new Object[] {player, level, pos.immutable(), new int[1]});
	}

	/** Sends what {@link #resendLater} queued last tick; called once a server tick. */
	public static void tickResends() {
		if (RESEND.isEmpty()) {
			return;
		}
		java.util.List<Object[]> due = new java.util.ArrayList<>();
		RESEND.removeIf(r -> {
			// two ticks on, whichever side of the tick the acknowledgement goes out
			if (++((int[]) r[3])[0] >= 2) {
				due.add(r);
				return true;
			}
			return false;
		});
		for (Object[] r : due) {
			var player = (net.minecraft.server.level.ServerPlayer) r[0];
			var level = (ServerLevel) r[1];
			var pos = (BlockPos) r[2];
			var be = level.getBlockEntity(pos);
			if (!player.hasDisconnected() && be != null && be.getUpdatePacket() != null) {
				player.connection.send(be.getUpdatePacket());
			}
		}
	}

	/** How far sections may reach from the globe's: across, below and above (the pocket dimension's height). */
	public static final int REACH = 6, BELOW = 4, ABOVE = 11;
	/** The most sections the box round a room's shape may hold: its snapshot spans the whole box. */
	public static final int MAX_BOX = 64;

	/** The globe of the assembly a block is part of (itself for a globe), or null when it is not joined to one. */
	public static @Nullable GlobeBlockEntity globeOf(Level level, BlockPos pos) {
		if (!(level.getBlockEntity(pos) instanceof AssemblyPart part)) {
			return null;
		}
		if (part instanceof GlobeBlockEntity globe) {
			return globe;
		}
		if (part.room() <= 0) {
			return null;
		}
		return level.getBlockEntity(part.corePos()) instanceof GlobeBlockEntity globe && globe.room() == part.room() ? globe : null;
	}

	/**
	 * Why an extension cannot be set against this block on this face, or null when it can. On the client from the shape the
	 * blocks were sent; on the server from the room's own, with the section limit.
	 */
	public static @Nullable Component cannotJoin(Level level, BlockPos against, Direction face) {
		if (!(level.getBlockEntity(against) instanceof AssemblyPart part)) {
			return Component.translatable("pocketglobes.extension.refused.no_globe");
		}
		GlobeBlockEntity globe = globeOf(level, against);
		int room = globe == null ? 0 : level instanceof ServerLevel ? globe.check() : globe.room();
		if (room <= 0) {
			return Component.translatable("pocketglobes.extension.refused.no_globe");
		}
		RoomShape shape = level instanceof ServerLevel server ? Rooms.shapeOf(server.getServer(), room) : part.shape();
		int s = part.section();
		int x = RoomShape.x(s) + face.getStepX(), y = RoomShape.y(s) + face.getStepY(), z = RoomShape.z(s) + face.getStepZ();
		if (Math.abs(x) > REACH || Math.abs(z) > REACH || y < -BELOW || y > ABOVE) {
			return Component.translatable("pocketglobes.extension.refused.too_far");
		}
		int section = RoomShape.pack(x, y, z);
		if (shape.has(section)) {
			return Component.translatable("pocketglobes.extension.refused.taken");
		}
		RoomShape next = shape.with(section);
		if (next.boxSections() > MAX_BOX) {
			return Component.translatable("pocketglobes.extension.refused.too_far");
		}
		if (level instanceof ServerLevel && next.count() > ServerConfig.sectionsPerRoom()) {
			return Component.translatable("pocketglobes.extension.refused.limit", ServerConfig.sectionsPerRoom());
		}
		return null;
	}

	/** Joins an extension just placed at {@code pos} to the room of the block it was set against. */
	public static void join(ServerLevel level, BlockPos pos, BlockPos against) {
		GlobeBlockEntity globe = globeOf(level, against);
		if (globe == null || !(level.getBlockEntity(against) instanceof AssemblyPart part)
				|| !(level.getBlockEntity(pos) instanceof GlobeExtensionBlockEntity extension)) {
			return;
		}
		int room = globe.room();
		int s = part.section();
		int section = RoomShape.pack(RoomShape.x(s) + pos.getX() - against.getX(), RoomShape.y(s) + pos.getY() - against.getY(),
				RoomShape.z(s) + pos.getZ() - against.getZ());
		RoomData data = RoomData.get(level.getServer());
		RoomShape before = Rooms.shapeOf(level.getServer(), room), after = before.with(section);
		data.setShape(room, after);
		Rooms.reshape(Rooms.pocket(level.getServer()), room, before, after);
		extension.join(room, section, after);
		sync(level, globe.getBlockPos(), after);
	}

	/** Takes a broken extension's section off its room (only ever empty: {@link #refusal}). */
	public static void detach(ServerLevel level, BlockPos pos) {
		if (!(level.getBlockEntity(pos) instanceof GlobeExtensionBlockEntity extension) || extension.room() <= 0) {
			return;
		}
		int room = extension.room();
		RoomShape before = Rooms.shapeOf(level.getServer(), room);
		if (!before.has(extension.section()) || extension.section() == RoomShape.CORE) {
			return;
		}
		RoomShape after = before.without(extension.section());
		RoomData.get(level.getServer()).setShape(room, after);
		Rooms.reshape(Rooms.pocket(level.getServer()), room, before, after);
		BlockPos core = extension.corePos();
		extension.join(0, RoomShape.CORE, RoomShape.SINGLE);
		if (level.getBlockEntity(core) instanceof GlobeBlockEntity globe && globe.room() == room) {
			sync(level, core, after);
		}
	}

	/** Tells every block of an assembly its room's new shape; the globe's own model goes while extensions are joined. */
	static void sync(ServerLevel level, BlockPos core, RoomShape shape) {
		if (!(level.getBlockEntity(core) instanceof GlobeBlockEntity globe)) {
			return;
		}
		int room = globe.room();
		globe.setShape(shape);
		BlockState state = level.getBlockState(core);
		if (state.hasProperty(GlobeBlock.JOINED) && state.getValue(GlobeBlock.JOINED) == shape.single()) {
			level.setBlock(core, state.setValue(GlobeBlock.JOINED, !shape.single()), 3);
		}
		for (int s : shape.sections()) {
			if (s != RoomShape.CORE && level.getBlockEntity(core.offset(RoomShape.x(s), RoomShape.y(s), RoomShape.z(s)))
					instanceof GlobeExtensionBlockEntity extension && extension.room() == room) {
				extension.setShape(shape);
			}
		}
	}

	/**
	 * Why a player may not break this block, or null: a globe with extensions joined keeps them (no folding yet), and an
	 * extension goes only while taking its section off leaves the room in one piece and loses nothing: every block that
	 * stops being room (its section, and the open shell between it and its neighbours) holds air, and nothing at all is there.
	 */
	public static @Nullable Component refusal(ServerLevel level, BlockPos pos) {
		var be = level.getBlockEntity(pos);
		if (be instanceof GlobeBlockEntity globe) {
			return globe.shape().single() ? null : Component.translatable("pocketglobes.extension.refused.globe_joined");
		}
		if (!(be instanceof GlobeExtensionBlockEntity extension) || extension.room() <= 0) {
			return null;
		}
		int room = extension.room(), s = extension.section();
		RoomShape before = Rooms.shapeOf(level.getServer(), room);
		if (!before.has(s) || s == RoomShape.CORE) {
			return null;   // not part of the room after all: goes freely
		}
		RoomShape after = before.without(s);
		if (!after.connected()) {
			return Component.translatable("pocketglobes.extension.refused.split");
		}
		ServerLevel pocket = Rooms.pocket(level.getServer());
		BlockPos o = Rooms.origin(room);
		int x0 = 16 * RoomShape.x(s) - 2, y0 = 16 * RoomShape.y(s) - 2, z0 = 16 * RoomShape.z(s) - 2;
		AABB area = new AABB(o.getX() + x0, o.getY() + y0, o.getZ() + z0, o.getX() + x0 + 18, o.getY() + y0 + 18, o.getZ() + z0 + 18);
		if (!pocket.getEntities((Entity) null, area, e -> true).isEmpty()) {
			return Component.translatable("pocketglobes.extension.refused.entities");
		}
		BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
		for (int y = y0; y < y0 + 18; y++) {
			for (int z = z0; z < z0 + 18; z++) {
				for (int x = x0; x < x0 + 18; x++) {
					if (before.room(x, y, z) && !after.room(x, y, z) && !pocket.getBlockState(p.set(o.getX() + x, o.getY() + y, o.getZ() + z)).isAir()) {
						return Component.translatable("pocketglobes.extension.refused.blocks");
					}
				}
			}
		}
		return null;
	}

	private Assemblies() {
	}
}
