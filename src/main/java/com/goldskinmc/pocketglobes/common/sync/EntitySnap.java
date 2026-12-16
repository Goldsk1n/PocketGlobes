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
 * it is (so the miniature wears their skin; only in a {@link #FULL} snap, which also makes a missing stand-in). Sent only when
 * it changed ({@link ViewTracker}); its angles go as the game sends them, a byte each. {@code equipment}, what it holds and
 * wears in {@link #SLOTS} order, comes only when it changed since that player was last sent it; null keeps the last.
 */
public record EntitySnap(int id, @Nullable EntityType<?> type, float x, float y, float z, float yRot, float xRot, float headYaw, float bodyYaw,
		byte flags, @Nullable UUID player, @Nullable String name, @Nullable List<ItemStack> equipment,
		@Nullable List<net.minecraft.network.syncher.SynchedEntityData.DataValue<?>> data, int leash) {
	/** {@link #leash}: not sent (the last one stands); otherwise the id of the entity holding its lead, 0 for none. */
	public static final int LEASH_KEPT = -1;
	/** The slots equipment is sent for, in order. */
	public static final EquipmentSlot[] SLOTS = {EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND, EquipmentSlot.FEET, EquipmentSlot.LEGS,
			EquipmentSlot.CHEST, EquipmentSlot.HEAD, EquipmentSlot.BODY, EquipmentSlot.SADDLE};

	public static final byte ON_GROUND = 1;
	public static final byte CROUCHING = 2;
	public static final byte SWINGING = 4;
	/** An armour stand showing its arms (without them its stand-in holds nothing). */
	public static final byte ARMS = 8;
	/** Everything about it: a client without its stand-in makes one only from such a snap. */
	public static final byte FULL = 16;
	/** Hurt in the last half second: its stand-in flashes red as the creature does (owner, Dec 16: a burning zombie). */
	public static final byte HURT = 32;
	private static final StreamCodec<RegistryFriendlyByteBuf, EntityType<?>> TYPE = ByteBufCodecs.registry(Registries.ENTITY_TYPE);

	/** An entity as seen from {@code origin}: its place in blocks from there, its facing, and who it is when a player. */
	public static EntitySnap of(net.minecraft.world.entity.Entity e, net.minecraft.core.BlockPos origin) {
		return of(e, origin, true);
	}

	/** As {@link #of(net.minecraft.world.entity.Entity, net.minecraft.core.BlockPos)}; who a player is only when {@code full}. */
	public static EntitySnap of(net.minecraft.world.entity.Entity e, net.minecraft.core.BlockPos origin, boolean full) {
		byte flags = full ? FULL : 0;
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
		if (e instanceof net.minecraft.world.entity.LivingEntity living && living.hurtTime > 0) {
			flags |= HURT;
		}
		if (e instanceof net.minecraft.world.entity.decoration.ArmorStand stand && stand.showArms()) {
			flags |= ARMS;
		}
		net.minecraft.world.entity.player.Player player = full && e instanceof net.minecraft.world.entity.player.Player p ? p : null;
		return new EntitySnap(e.getId(), e.getType(), (float) (e.getX() - origin.getX()), (float) (e.getY() - origin.getY()),
				(float) (e.getZ() - origin.getZ()), e.getYRot(), e.getXRot(), e.getYHeadRot(), body, flags, player == null ? null : player.getUUID(),
				player == null ? null : player.getGameProfile().name(), null, null, LEASH_KEPT);
	}

	/** The same creature at another pose (its flags without {@link #FULL} kept as this snap's). */
	public EntitySnap at(float x, float y, float z, float yRot, float xRot, float headYaw, float bodyYaw, byte poseFlags) {
		return new EntitySnap(id, type, x, y, z, yRot, xRot, headYaw, bodyYaw, (byte) (poseFlags & ~FULL | flags & FULL), player, name, equipment, data, leash);
	}

	/** Marked whole again, with who a player is (two lists in one client tick: the first was whole). */
	public EntitySnap asFull(@Nullable EntityType<?> type, @Nullable UUID player, @Nullable String name) {
		return new EntitySnap(id, type, x, y, z, yRot, xRot, headYaw, bodyYaw, (byte) (flags | FULL), player, name, equipment, data, leash);
	}

	public EntitySnap withEquipment(List<ItemStack> stacks) {
		return new EntitySnap(id, type, x, y, z, yRot, xRot, headYaw, bodyYaw, flags, player, name, stacks, data, leash);
	}

	/**
	 * With the creature's synced data: what the game sends a client about it beyond its place (a villager's biome and job, a
	 * sheep's colour, being a baby, a cat's or wolf's variant, a pose, a mod's own values), the values not at their defaults.
	 */
	public EntitySnap withData(List<net.minecraft.network.syncher.SynchedEntityData.DataValue<?>> values) {
		return new EntitySnap(id, type, x, y, z, yRot, xRot, headYaw, bodyYaw, flags, player, name, equipment, values, leash);
	}

	/** With who holds its lead (Dec 11, owner: leads were not drawn in miniatures): an entity id, 0 for none. */
	public EntitySnap withLeash(int holder) {
		return new EntitySnap(id, type, x, y, z, yRot, xRot, headYaw, bodyYaw, flags, player, name, equipment, data, holder);
	}

	// what follows the id on the wire, one bit each (the codec's own: not the snap's flags)
	private static final int W_TYPE = 1, W_PLAYER = 2, W_EQUIPMENT = 4, W_DATA = 8, W_WIDE = 16, W_LEASH = 32;
	/** Places are sent in 256ths of a block as shorts (as the game sends moves, if coarser), floats past 127 blocks. */
	private static final float STEP = 256.0F, NARROW = 127.0F;

	/**
	 * About 14 bytes for a creature that moved (id, place in shorts, four angles in bytes, flags); its type only in a whole
	 * snap, a player's name and id, equipment and data only when they come.
	 */
	public static final StreamCodec<RegistryFriendlyByteBuf, EntitySnap> CODEC = StreamCodec.of((buf, s) -> {
		boolean wide = Math.abs(s.x) >= NARROW || Math.abs(s.y) >= NARROW || Math.abs(s.z) >= NARROW;
		int wire = (s.has(FULL) && s.type != null ? W_TYPE : 0) | (s.player != null ? W_PLAYER : 0) | (s.equipment != null ? W_EQUIPMENT : 0)
				| (s.data != null ? W_DATA : 0) | (wide ? W_WIDE : 0) | (s.leash != LEASH_KEPT ? W_LEASH : 0);
		ByteBufCodecs.VAR_INT.encode(buf, s.id);
		buf.writeByte(wire);
		if ((wire & W_TYPE) != 0) {
			TYPE.encode(buf, s.type);
		}
		if (wide) {
			buf.writeFloat(s.x);
			buf.writeFloat(s.y);
			buf.writeFloat(s.z);
		} else {
			buf.writeShort(Math.round(s.x * STEP));
			buf.writeShort(Math.round(s.y * STEP));
			buf.writeShort(Math.round(s.z * STEP));
		}
		buf.writeByte(net.minecraft.util.Mth.packDegrees(s.yRot));
		buf.writeByte(net.minecraft.util.Mth.packDegrees(s.xRot));
		buf.writeByte(net.minecraft.util.Mth.packDegrees(s.headYaw));
		buf.writeByte(net.minecraft.util.Mth.packDegrees(s.bodyYaw));
		buf.writeByte(s.flags);
		if (s.player != null) {
			buf.writeUUID(s.player);
			buf.writeUtf(s.name == null ? "" : s.name, 16);
		}
		if (s.equipment != null) {
			for (int i = 0; i < SLOTS.length; i++) {
				ItemStack.OPTIONAL_STREAM_CODEC.encode(buf, i < s.equipment.size() ? s.equipment.get(i) : ItemStack.EMPTY);
			}
		}
		if (s.data != null) {   // as the game's own entity data packet: each value, then 255
			for (var value : s.data) {
				value.write(buf);
			}
			buf.writeByte(255);
		}
		if (s.leash != LEASH_KEPT) {
			ByteBufCodecs.VAR_INT.encode(buf, s.leash);
		}
	}, buf -> {
		int id = ByteBufCodecs.VAR_INT.decode(buf);
		int wire = buf.readUnsignedByte();
		EntityType<?> type = (wire & W_TYPE) != 0 ? TYPE.decode(buf) : null;
		float x, y, z;
		if ((wire & W_WIDE) != 0) {
			x = buf.readFloat();
			y = buf.readFloat();
			z = buf.readFloat();
		} else {
			x = buf.readShort() / STEP;
			y = buf.readShort() / STEP;
			z = buf.readShort() / STEP;
		}
		float yRot = net.minecraft.util.Mth.unpackDegrees(buf.readByte()), xRot = net.minecraft.util.Mth.unpackDegrees(buf.readByte()),
				headYaw = net.minecraft.util.Mth.unpackDegrees(buf.readByte()), bodyYaw = net.minecraft.util.Mth.unpackDegrees(buf.readByte());
		byte flags = buf.readByte();
		UUID player = null;
		String name = null;
		if ((wire & W_PLAYER) != 0) {
			player = buf.readUUID();
			name = buf.readUtf(16);
		}
		List<ItemStack> equipment = null;
		if ((wire & W_EQUIPMENT) != 0) {
			equipment = new java.util.ArrayList<>(SLOTS.length);
			for (int i = 0; i < SLOTS.length; i++) {
				equipment.add(ItemStack.OPTIONAL_STREAM_CODEC.decode(buf));
			}
		}
		List<net.minecraft.network.syncher.SynchedEntityData.DataValue<?>> data = null;
		if ((wire & W_DATA) != 0) {
			data = new java.util.ArrayList<>();
			int key;
			while ((key = buf.readUnsignedByte()) != 255) {
				data.add(net.minecraft.network.syncher.SynchedEntityData.DataValue.read(buf, key));
			}
		}
		int leash = (wire & W_LEASH) != 0 ? ByteBufCodecs.VAR_INT.decode(buf) : LEASH_KEPT;
		return new EntitySnap(id, type, x, y, z, yRot, xRot, headYaw, bodyYaw, flags, player, name, equipment, data, leash);
	});

	public static final StreamCodec<RegistryFriendlyByteBuf, List<EntitySnap>> LIST = CODEC.apply(ByteBufCodecs.list(256));

	public boolean has(byte flag) {
		return (flags & flag) != 0;
	}
}
