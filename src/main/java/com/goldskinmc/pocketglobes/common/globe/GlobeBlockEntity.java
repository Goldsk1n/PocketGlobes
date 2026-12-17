package com.goldskinmc.pocketglobes.common.globe;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.holder.HolderIndex;
import com.goldskinmc.pocketglobes.common.holder.RoomHolder;
import com.goldskinmc.pocketglobes.common.room.GlobeCopies;
import com.goldskinmc.pocketglobes.common.room.RoomData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jspecify.annotations.Nullable;

/**
 * A placed globe: only the id of its room (0 until the room is made; below 0 once the room moved to another globe) and which
 * copy of the room's globe it is ({@link GlobeCopies}). The item carries the same as data components, so breaking and placing
 * a globe keeps its room, and no globe ever carries the room's contents.
 */
public final class GlobeBlockEntity extends BlockEntity implements RoomHolder, AssemblyPart {
	private int room;
	private int copy;
	/** Its room's sections when Globe Extensions are joined to it (Dec 12); its own alone otherwise. */
	private com.goldskinmc.pocketglobes.common.room.RoomShape shape = com.goldskinmc.pocketglobes.common.room.RoomShape.SINGLE;
	/** Client: when its first extension was joined ({@code RoomHolderRenderer}). */
	public long joinedAt;
	/** Which globe this is ({@link PocketGlobes#GLOBE_ID}), or null until someone first goes in through it. */
	private java.util.@Nullable UUID globeId;

	public java.util.@Nullable UUID globeId() {
		return globeId;
	}

	/** This globe's id, given now if it has none. */
	public java.util.UUID ensureGlobeId() {
		if (globeId == null) {
			globeId = java.util.UUID.randomUUID();
			setChanged();
		}
		return globeId;
	}

	public GlobeBlockEntity(BlockPos pos, BlockState state) {
		super(PocketGlobes.GLOBE_ENTITY.get(), pos, state);
	}

	@Override
	public int room() {
		return room;
	}

	public int copy() {
		return copy;
	}

	@Override
	public int section() {
		return com.goldskinmc.pocketglobes.common.room.RoomShape.CORE;
	}

	@Override
	public com.goldskinmc.pocketglobes.common.room.RoomShape shape() {
		return shape;
	}

	/** The room's sections changed: kept, and sent to clients. */
	public void setShape(com.goldskinmc.pocketglobes.common.room.RoomShape shape) {
		this.shape = shape;
		setChanged();
		if (level != null && !level.isClientSide()) {
			level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
		}
	}

	public void setRoom(int room) {
		setRoom(room, copy);
	}

	public void setRoom(int room, int copy) {
		this.room = room;
		this.copy = copy;
		setChanged();
		if (level != null && !level.isClientSide()) {
			level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
		}
	}

	@Override
	public void setLevel(Level level) {
		super.setLevel(level);
		HolderIndex.add(this, level);
		// loaded after its room moved or went: brought up to date (worked out again on every load, so nothing is written here,
		// where touching the chunk could wait on the chunk being loaded)
		if (level instanceof ServerLevel server && room > 0 && server.getServer().isSameThread()) {
			int now = GlobeCopies.current(server.getServer(), room, copy);
			if (now != room) {
				room = now;
				copy = now == 0 ? 0 : copy;
			}
		}
	}

	/** Brings the globe up to date once its room moved or went ({@link GlobeCopies}), and gives what it opens now. */
	public int check() {
		if (level instanceof ServerLevel server && room > 0) {
			int now = GlobeCopies.current(server.getServer(), room, copy);
			if (now != room) {
				setRoom(now, now == 0 ? 0 : copy);
			}
		}
		return room;
	}

	@Override
	public void clearRemoved() {
		super.clearRemoved();
		HolderIndex.add(this, level);
	}

	@Override
	public void setRemoved() {
		super.setRemoved();
		HolderIndex.remove(this, level);
	}

	@Override
	protected void loadAdditional(ValueInput input) {
		super.loadAdditional(input);
		room = input.getIntOr("room", 0);
		copy = input.getIntOr("copy", 0);
		globeId = input.read("globe_id", net.minecraft.core.UUIDUtil.CODEC).orElse(null);
		boolean was = shape.single();
		shape = com.goldskinmc.pocketglobes.common.room.RoomShape.of(input.getIntArray("shape").orElse(new int[0]));
		if (was && !shape.single()) {
			joinedAt = System.nanoTime();
		}
	}

	@Override
	protected void saveAdditional(ValueOutput output) {
		super.saveAdditional(output);
		if (room != 0) {
			output.putInt("room", room);
		}
		if (copy > 0) {
			output.putInt("copy", copy);
		}
		if (globeId != null) {
			output.store("globe_id", net.minecraft.core.UUIDUtil.CODEC, globeId);
		}
		if (!shape.single()) {
			output.putIntArray("shape", shape.sections());
		}
	}

	@Override
	protected void applyImplicitComponents(DataComponentGetter components) {
		super.applyImplicitComponents(components);
		Integer id = components.get(PocketGlobes.ROOM.get());
		if (id != null) {
			room = id;
		}
		copy = components.getOrDefault(PocketGlobes.COPY.get(), 0);
		globeId = components.get(PocketGlobes.GLOBE_ID.get());
		components.get(net.minecraft.core.component.DataComponents.ITEM_NAME);   // read, so not kept: the name comes from the room when dropped
		components.get(PocketGlobes.SHAPE.get());   // read, so not kept: the shape comes from the room when placed
		components.get(PocketGlobes.HELD.get());   // read, so not kept: what the room holds is the room's
		components.get(net.minecraft.core.component.DataComponents.CUSTOM_NAME);   // an anvil's name goes to the room when set down
	}

	@Override
	protected void collectImplicitComponents(DataComponentMap.Builder components) {
		super.collectImplicitComponents(components);
		if (globeId != null) {
			components.set(PocketGlobes.GLOBE_ID.get(), globeId);
		}
		if (room < 0) {
			components.set(PocketGlobes.ROOM.get(), room);   // a globe whose room moved stays one, named as it was
			if (copy > 0) {
				components.set(PocketGlobes.COPY.get(), copy);
			}
			if (level instanceof ServerLevel server) {
				RoomData.get(server.getServer()).room(-room).map(RoomData.Room::name).filter(n -> !n.isEmpty()).ifPresent(name ->
						components.set(net.minecraft.core.component.DataComponents.ITEM_NAME, net.minecraft.network.chat.Component.translatable("item.pocketglobes.globe.named", name)));
			}
		}
		if (room > 0) {
			components.set(PocketGlobes.ROOM.get(), room);
			if (!shape().single()) {
				components.set(PocketGlobes.SHAPE.get(), java.util.Arrays.stream(shape().sections()).boxed().toList());
			}
			if (copy > 0) {
				components.set(PocketGlobes.COPY.get(), copy);
			}
			// the room's name on the item (its settings screen names it), and what it holds; only the server knows them
			if (level instanceof net.minecraft.server.level.ServerLevel server) {
				com.goldskinmc.pocketglobes.common.settings.Held held = held(server.getServer(), room);
				if (held != null) {
					components.set(PocketGlobes.HELD.get(), held);
				}
				String name = com.goldskinmc.pocketglobes.common.room.RoomData.get(server.getServer()).room(room)
						.map(com.goldskinmc.pocketglobes.common.room.RoomData.Room::name).orElse("");
				if (!name.isEmpty()) {
					components.set(net.minecraft.core.component.DataComponents.ITEM_NAME,
							net.minecraft.network.chat.Component.translatable("item.pocketglobes.globe.named", name));
				}
			}
		}
	}

	/** What the room holds, for its item's tooltip: its own sky and a held biome; null when it holds neither. */
	private static com.goldskinmc.pocketglobes.common.settings.@org.jspecify.annotations.Nullable Held held(net.minecraft.server.MinecraftServer server, int room) {
		var data = com.goldskinmc.pocketglobes.common.env.RoomEnvData.get(server);
		var env = com.goldskinmc.pocketglobes.common.env.RoomEnvServer.env(server, room);
		int time = -1;
		String weather = "";
		boolean running = false;
		if (data.ownSky(room) && env != null && env.fixed == null) {
			time = (int) Math.floorMod(env.clock.dayTime(), 24000L);
			weather = com.goldskinmc.pocketglobes.common.settings.GlobeCapture.weather(env);
			running = !env.clock.isPaused();
		}
		String biome = data.biomeFollows(room) ? "" : data.biome(room).identifier().toString();
		return time < 0 && biome.isEmpty() ? null : new com.goldskinmc.pocketglobes.common.settings.Held(time, weather, running, biome);
	}

	@Override
	public void removeComponentsFromTag(ValueOutput output) {
		output.discard("room");
		output.discard("copy");
		output.discard("globe_id");
		output.discard("shape");
	}

	@Override
	public @Nullable Packet<ClientGamePacketListener> getUpdatePacket() {
		return ClientboundBlockEntityDataPacket.create(this);
	}

	@Override
	public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
		return saveCustomOnly(registries);
	}

	/** Taken away by any means (broken, exploded, replaced): its extensions fold into it, the room keeps its shape. */
	@Override
	public void preRemoveSideEffects(BlockPos pos, BlockState state) {
		super.preRemoveSideEffects(pos, state);
		if (level instanceof ServerLevel server && room > 0) {
			Assemblies.fold(server, pos, room, shape());
		}
	}
}
