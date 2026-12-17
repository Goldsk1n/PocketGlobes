package com.goldskinmc.pocketglobes.common.globe;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.RoomShape;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jspecify.annotations.Nullable;

/**
 * A placed Globe Extension: the room it adds a section to, which section, and the room's whole shape (for drawing its part
 * of the frame and glass). Room 0 until joined; one that is not joined to anything draws nothing and opens nothing.
 */
public final class GlobeExtensionBlockEntity extends BlockEntity implements AssemblyPart {
	private int room;
	private int section = RoomShape.CORE;
	private RoomShape shape = RoomShape.SINGLE;
	/** Client: whether its own renderer has drawn it yet, and when it was joined ({@code RoomHolderRenderer}). */
	public boolean drawn;
	public long joinedAt;

	public GlobeExtensionBlockEntity(BlockPos pos, BlockState state) {
		super(PocketGlobes.GLOBE_EXTENSION_ENTITY.get(), pos, state);
	}

	@Override
	public int room() {
		return room;
	}

	@Override
	public int section() {
		return section;
	}

	@Override
	public RoomShape shape() {
		return shape;
	}

	/** Joined to a room as its section {@code section}, or (room 0) let go. */
	public void join(int room, int section, RoomShape shape) {
		this.room = room;
		this.section = section;
		this.shape = shape;
		changed();
	}

	public void setShape(RoomShape shape) {
		this.shape = shape;
		changed();
	}

	private void changed() {
		setChanged();
		if (level != null && !level.isClientSide()) {
			level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
		}
	}

	@Override
	protected void loadAdditional(ValueInput input) {
		super.loadAdditional(input);
		int was = room;
		room = input.getIntOr("room", 0);
		if (was == 0 && room > 0) {
			joinedAt = System.nanoTime();
		}
		section = input.getIntOr("section", RoomShape.CORE);
		shape = RoomShape.of(input.getIntArray("shape").orElse(new int[0]));
	}

	@Override
	protected void saveAdditional(ValueOutput output) {
		super.saveAdditional(output);
		if (room != 0) {
			output.putInt("room", room);
			output.putInt("section", section);
			output.putIntArray("shape", shape.sections());
		}
	}

	@Override
	public void removeComponentsFromTag(ValueOutput output) {
		output.discard("room");
		output.discard("section");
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
}
