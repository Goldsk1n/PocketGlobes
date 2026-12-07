package com.goldskinmc.pocketglobes.common.globe;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.holder.HolderIndex;
import com.goldskinmc.pocketglobes.common.holder.RoomHolder;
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
 * A placed globe: only the id of its room (0 until the room is made). The item carries the same id as a data component, so
 * breaking and placing a globe keeps its room, and no globe ever carries the room's contents.
 */
public final class GlobeBlockEntity extends BlockEntity implements RoomHolder {
	private int room;

	public GlobeBlockEntity(BlockPos pos, BlockState state) {
		super(PocketGlobes.GLOBE_ENTITY.get(), pos, state);
	}

	@Override
	public int room() {
		return room;
	}

	public void setRoom(int room) {
		this.room = room;
		setChanged();
		if (level != null && !level.isClientSide()) {
			level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
		}
	}

	@Override
	public void setLevel(Level level) {
		super.setLevel(level);
		HolderIndex.add(this, level);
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
	}

	@Override
	protected void saveAdditional(ValueOutput output) {
		super.saveAdditional(output);
		if (room > 0) {
			output.putInt("room", room);
		}
	}

	@Override
	protected void applyImplicitComponents(DataComponentGetter components) {
		super.applyImplicitComponents(components);
		Integer id = components.get(PocketGlobes.ROOM.get());
		if (id != null) {
			room = id;
		}
		components.get(net.minecraft.core.component.DataComponents.ITEM_NAME);   // read, so not kept: the name comes from the room when dropped
	}

	@Override
	protected void collectImplicitComponents(DataComponentMap.Builder components) {
		super.collectImplicitComponents(components);
		if (room > 0) {
			components.set(PocketGlobes.ROOM.get(), room);
			// the room's name on the item (its settings screen names it); only the server knows it
			if (level instanceof net.minecraft.server.level.ServerLevel server) {
				String name = com.goldskinmc.pocketglobes.common.room.RoomData.get(server.getServer()).room(room)
						.map(com.goldskinmc.pocketglobes.common.room.RoomData.Room::name).orElse("");
				if (!name.isEmpty()) {
					components.set(net.minecraft.core.component.DataComponents.ITEM_NAME,
							net.minecraft.network.chat.Component.translatable("item.pocketglobes.globe.named", name));
				}
			}
		}
	}

	@Override
	public void removeComponentsFromTag(ValueOutput output) {
		output.discard("room");
	}

	@Override
	public @Nullable Packet<ClientGamePacketListener> getUpdatePacket() {
		return ClientboundBlockEntityDataPacket.create(this);
	}

	@Override
	public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
		return saveCustomOnly(registries);
	}
}
