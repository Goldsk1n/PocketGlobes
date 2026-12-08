package com.goldskinmc.pocketglobes.common.sync;

import java.util.List;
import java.util.UUID;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

/**
 * One entity in a room, as its miniature draws it: where it is in room-local blocks, which way it faces, and for a player who
 * it is (so the miniature wears their skin). Sent every tick for the rooms a player can see. {@code equipment}, what it holds
 * and wears in {@link #SLOTS} order, comes only when it changed since that player was last sent it; null keeps the last.
 */
public record EntitySnap(int id, EntityType<?> type, float x, float y, float z, float yRot, float xRot, float headYaw, float bodyYaw,
		byte flags, @Nullable UUID player, @Nullable String name, @Nullable List<ItemStack> equipment,
		@Nullable List<net.minecraft.network.syncher.SynchedEntityData.DataValue<?>> data) {
	/** The slots equipment is sent for, in order. */
	public static final EquipmentSlot[] SLOTS = {EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND, EquipmentSlot.FEET, EquipmentSlot.LEGS,
			EquipmentSlot.CHEST, EquipmentSlot.HEAD};

	public static final byte ON_GROUND = 1;
	public static final byte CROUCHING = 2;
	public static final byte SWINGING = 4;
	/** An armour stand showing its arms (without them its stand-in holds nothing). */
	public static final byte ARMS = 8;
	private static final StreamCodec<RegistryFriendlyByteBuf, EntityType<?>> TYPE = ByteBufCodecs.registry(Registries.ENTITY_TYPE);

	/** An entity as seen from {@code origin}: its place in blocks from there, its facing, and who it is when a player. */
	public static EntitySnap of(net.minecraft.world.entity.Entity e, net.minecraft.core.BlockPos origin) {
		byte flags = 0;
		if (e.onGround()) {
			flags |= ON_GROUND;
		}
		if (e.isCrouching()) {
			flags |= CROUCHING;
		}
		float body = e instanceof net.minecraft.world.entity.LivingEntity living ? living.yBodyRot : e.getYRot();
		if (e instanceof net.minecraft.world.entity.LivingEntity living && living.isSwinging()) {
			flags |= SWINGING;
		}
		if (e instanceof net.minecraft.world.entity.decoration.ArmorStand stand && stand.showArms()) {
			flags |= ARMS;
		}
		net.minecraft.world.entity.player.Player player = e instanceof net.minecraft.world.entity.player.Player p ? p : null;
		return new EntitySnap(e.getId(), e.getType(), (float) (e.getX() - origin.getX()), (float) (e.getY() - origin.getY()),
				(float) (e.getZ() - origin.getZ()), e.getYRot(), e.getXRot(), e.getYHeadRot(), body, flags, player == null ? null : player.getUUID(),
				player == null ? null : player.getGameProfile().name(), null, null);
	}

	public EntitySnap withEquipment(List<ItemStack> stacks) {
		return new EntitySnap(id, type, x, y, z, yRot, xRot, headYaw, bodyYaw, flags, player, name, stacks, data);
	}

	/**
	 * With the creature's synced data: what the game sends a client about it beyond its place (a villager's biome and job, a
	 * sheep's colour, being a baby, a cat's or wolf's variant, a pose, a mod's own values), the values not at their defaults.
	 */
	public EntitySnap withData(List<net.minecraft.network.syncher.SynchedEntityData.DataValue<?>> values) {
		return new EntitySnap(id, type, x, y, z, yRot, xRot, headYaw, bodyYaw, flags, player, name, equipment, values);
	}

	public static final StreamCodec<RegistryFriendlyByteBuf, EntitySnap> CODEC = StreamCodec.of((buf, s) -> {
		ByteBufCodecs.VAR_INT.encode(buf, s.id);
		TYPE.encode(buf, s.type);
		buf.writeFloat(s.x);
		buf.writeFloat(s.y);
		buf.writeFloat(s.z);
		buf.writeFloat(s.yRot);
		buf.writeFloat(s.xRot);
		buf.writeFloat(s.headYaw);
		buf.writeFloat(s.bodyYaw);
		buf.writeByte(s.flags);
		buf.writeBoolean(s.player != null);
		if (s.player != null) {
			buf.writeUUID(s.player);
			buf.writeUtf(s.name == null ? "" : s.name, 16);
		}
		buf.writeBoolean(s.equipment != null);
		if (s.equipment != null) {
			for (int i = 0; i < SLOTS.length; i++) {
				ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, i < s.equipment.size() ? s.equipment.get(i) : ItemStack.EMPTY);
			}
		}
		buf.writeBoolean(s.data != null);
		if (s.data != null) {   // as the game's own entity data packet: each value, then 255
			for (var value : s.data) {
				value.write(buf);
			}
			buf.writeByte(255);
		}
	}, buf -> {
		int id = ByteBufCodecs.VAR_INT.decode(buf);
		EntityType<?> type = TYPE.decode(buf);
		float x = buf.readFloat(), y = buf.readFloat(), z = buf.readFloat();
		float yRot = buf.readFloat(), xRot = buf.readFloat(), headYaw = buf.readFloat(), bodyYaw = buf.readFloat();
		byte flags = buf.readByte();
		UUID player = null;
		String name = null;
		if (buf.readBoolean()) {
			player = buf.readUUID();
			name = buf.readUtf(16);
		}
		List<ItemStack> equipment = null;
		if (buf.readBoolean()) {
			equipment = new java.util.ArrayList<>(SLOTS.length);
			for (int i = 0; i < SLOTS.length; i++) {
				equipment.add(ItemStack.OPTIONAL_STREAM_CODEC.decode(buf));
			}
		}
		List<net.minecraft.network.syncher.SynchedEntityData.DataValue<?>> data = null;
		if (buf.readBoolean()) {
			data = new java.util.ArrayList<>();
			int key;
			while ((key = buf.readUnsignedByte()) != 255) {
				data.add(net.minecraft.network.syncher.SynchedEntityData.DataValue.read(buf, key));
			}
		}
		return new EntitySnap(id, type, x, y, z, yRot, xRot, headYaw, bodyYaw, flags, player, name, equipment, data);
	});

	public static final StreamCodec<RegistryFriendlyByteBuf, List<EntitySnap>> LIST = CODEC.apply(ByteBufCodecs.list(256));

	public boolean has(byte flag) {
		return (flags & flag) != 0;
	}
}
