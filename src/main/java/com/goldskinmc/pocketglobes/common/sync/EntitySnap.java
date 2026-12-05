package com.goldskinmc.pocketglobes.common.sync;

import java.util.List;
import java.util.UUID;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.entity.EntityType;
import org.jspecify.annotations.Nullable;

/**
 * One entity in a room, as its miniature draws it: where it is in room-local blocks, which way it faces, and for a player who
 * it is (so the miniature wears their skin). Sent every tick for the rooms a player can see.
 */
public record EntitySnap(int id, EntityType<?> type, float x, float y, float z, float yRot, float xRot, float headYaw, float bodyYaw,
		byte flags, @Nullable UUID player, @Nullable String name) {
	public static final byte ON_GROUND = 1;
	public static final byte CROUCHING = 2;
	public static final byte SWINGING = 4;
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
		net.minecraft.world.entity.player.Player player = e instanceof net.minecraft.world.entity.player.Player p ? p : null;
		return new EntitySnap(e.getId(), e.getType(), (float) (e.getX() - origin.getX()), (float) (e.getY() - origin.getY()),
				(float) (e.getZ() - origin.getZ()), e.getYRot(), e.getXRot(), e.getYHeadRot(), body, flags, player == null ? null : player.getUUID(),
				player == null ? null : player.getGameProfile().name());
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
		return new EntitySnap(id, type, x, y, z, yRot, xRot, headYaw, bodyYaw, flags, player, name);
	});

	public static final StreamCodec<RegistryFriendlyByteBuf, List<EntitySnap>> LIST = CODEC.apply(ByteBufCodecs.list(256));

	public boolean has(byte flag) {
		return (flags & flag) != 0;
	}
}
