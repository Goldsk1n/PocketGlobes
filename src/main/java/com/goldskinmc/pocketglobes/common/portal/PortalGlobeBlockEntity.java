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

	private @Nullable PortalLink link;
	private boolean partnerPlaced;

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

	/** Whether the partner is set down somewhere (the client draws the place round it only then). */
	public boolean partnerPlaced() {
		return partnerPlaced;
	}

	public void setPartnerPlaced(boolean placed) {
		if (placed != partnerPlaced) {
			partnerPlaced = placed;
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
		}
	}

	@Override
	protected void loadAdditional(ValueInput input) {
		super.loadAdditional(input);
		link = input.read("portal", PortalLink.CODEC).orElse(null);
		partnerPlaced = input.getBooleanOr("partner_placed", false);
	}

	@Override
	protected void saveAdditional(ValueOutput output) {
		super.saveAdditional(output);
		if (link != null) {
			output.store("portal", PortalLink.CODEC, link);
		}
		output.putBoolean("partner_placed", partnerPlaced);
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
