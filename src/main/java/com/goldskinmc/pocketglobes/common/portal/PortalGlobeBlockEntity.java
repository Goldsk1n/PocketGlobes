package com.goldskinmc.pocketglobes.common.portal;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentGetter;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jspecify.annotations.Nullable;

/**
 * A set-down portal globe: which end of which pair it is, and (sent to clients) whether its partner is set down anywhere, the
 * client drawing the place round it only then. The server keeps every loaded end in {@link #LOADED}; {@code PortalWatch}
 * records where they stand.
 */
public final class PortalGlobeBlockEntity extends BlockEntity {
	/** The ends loaded on the server, in any level. */
	public static final Set<PortalGlobeBlockEntity> LOADED = ConcurrentHashMap.newKeySet();

	/** Where the partner is: not found anywhere, set down, carried in a hand, or put away (a pack, a chest, the ground). */
	public static final int GONE = 0, PLACED = 1, HELD = 2, AWAY = 3;

	private @Nullable PortalLink link;
	private int partner;
	/** The way a carrier of the partner faces, as {@code Direction.get2DDataValue} (south 0, west 1, north 2, east 3). */
	private int facing;
	/** The stamp this end was set down with ({@link PortalData#place}): only the newest set down of an end's copies works. */
	private int stamp;

	public PortalGlobeBlockEntity(BlockPos pos, BlockState state) {
		super(PocketGlobes.PORTAL_GLOBE_ENTITY.get(), pos, state);
	}

	public @Nullable PortalLink link() {
		return link;
	}

	public void setLink(@Nullable PortalLink link) {
		this.link = link;
		setChanged();
		sync();
	}

	/** Whether the partner is set down somewhere or carried in a hand: the client draws the place round it only then. */
	public boolean partnerPlaced() {
		return partner == PLACED || partner == HELD;
	}

	/** {@link #GONE}, {@link #PLACED}, {@link #HELD} or {@link #AWAY}. */
	public int partner() {
		return partner;
	}

	public int facing() {
		return facing;
	}

	public int stamp() {
		return stamp;
	}

	public void setStamp(int stamp) {
		this.stamp = stamp;
		setChanged();
	}

	public void setPartner(int state, int facing) {
		int f = state == HELD ? facing : 0;
		if (state != partner || f != this.facing) {
			partner = state;
			this.facing = f;
			sync();
		}
	}

	private void sync() {
		if (level != null && !level.isClientSide()) {
			level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
		}
	}

	@Override
	public void setLevel(Level level) {
		super.setLevel(level);
		if (level instanceof ServerLevel) {
			LOADED.add(this);
		}
	}

	@Override
	public void clearRemoved() {
		super.clearRemoved();
		if (level instanceof ServerLevel) {
			LOADED.add(this);
		}
	}

	@Override
	public void setRemoved() {
		super.setRemoved();
		LOADED.remove(this);
	}

	/** Broken or replaced (not unloaded): the pair no longer has this end set down here. */
	@Override
	public void preRemoveSideEffects(BlockPos pos, BlockState state) {
		super.preRemoveSideEffects(pos, state);
		if (level instanceof ServerLevel server && link != null) {
			PortalData.get(server.getServer()).clearEnd(link, GlobalPos.of(server.dimension(), pos));
			PortalFinder.removedAt(link, GlobalPos.of(server.dimension(), pos));
		}
	}

	@Override
	protected void loadAdditional(ValueInput input) {
		super.loadAdditional(input);
		link = input.read("portal", PortalLink.CODEC).orElse(null);
		partner = input.getIntOr("partner", GONE);
		facing = input.getIntOr("facing", 0);
		stamp = input.getIntOr("stamp", 0);
	}

	@Override
	protected void saveAdditional(ValueOutput output) {
		super.saveAdditional(output);
		if (link != null) {
			output.store("portal", PortalLink.CODEC, link);
		}
		output.putInt("partner", partner);
		output.putInt("facing", facing);
		output.putInt("stamp", stamp);
	}

	@Override
	protected void applyImplicitComponents(DataComponentGetter components) {
		super.applyImplicitComponents(components);
		link = components.get(PocketGlobes.PORTAL.get());
	}

	@Override
	protected void collectImplicitComponents(DataComponentMap.Builder components) {
		super.collectImplicitComponents(components);
		if (link != null) {
			components.set(PocketGlobes.PORTAL.get(), link);
		}
	}

	@Override
	public void removeComponentsFromTag(ValueOutput output) {
		output.discard("portal");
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
