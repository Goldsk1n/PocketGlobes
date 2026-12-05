package com.goldskinmc.pocketglobes.common.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.vertex.VertexFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;

/**
 * Rooms' baked meshes uploaded to the graphics card, one vertex buffer per layer and vertex format, drawn by
 * {@link MiniatureFeatureRenderer} at every scale and depth the room shows at. The room's own light is baked into the
 * uploaded colours (as {@link MiniatureSky#relit} does per frame on the old way), so a buffer is uploaded again when the
 * room is baked again or its light changes: the light is quantised to 1/255 and looked at no more than once a second,
 * so a turning sun uploads at most once a second (one room a frame), never every frame.
 *
 * <p>Formats: while a shader pack is on, Iris draws the block pipelines in its own wider vertex format inside the level
 * (not in the GUI), so each format the pipeline asks for gets its own buffers, written through a {@link BufferBuilder}
 * of that format. Buffers that are replaced are closed once the GPU is past the frame that last drew them.
 * Render thread only, outside render passes.
 */
final class GpuRoomMeshes {
	/** A layer on the card; {@code bucketStart} as {@link RoomMesh.Layer#bucketStart}, the quads grouped by facing. */
	record Buffer(GpuBuffer vertices, int indexCount, int[] bucketStart) {
	}

	private static final ChunkSectionLayer[] LAYERS = ChunkSectionLayer.values();
	private static final long LIGHT_CHECK_NANOS = 1_000_000_000L;
	private static final long UNUSED_NANOS = 30_000_000_000L;   // a room not drawn for this long lets its buffers go

	private static final class Room {
		@Nullable RoomMesh mesh;
		byte @Nullable [] light;
		long checked;
		long used;
		final Map<VertexFormat, Buffer[]> uploads = new HashMap<>();
	}

	private static final Map<Integer, Room> ROOMS = new HashMap<>();
	private static final List<GpuBuffer> RETIRED = new ArrayList<>();
	private static long lastSweep;
	private static boolean relitThisFrame;

	/** The layer's buffer in the format, uploaded first if it is not yet; null when the layer is empty. */
	static @Nullable Buffer get(RoomMesh mesh, ChunkSectionLayer layer, VertexFormat format) {
		long now = System.nanoTime();
		Room room = ROOMS.computeIfAbsent(mesh.room, r -> new Room());
		room.used = now;
		if (room.mesh != mesh) {
			retire(room);
			room.mesh = mesh;
			room.light = lightKey(mesh.room);
			room.checked = now;
		} else if (now - room.checked >= LIGHT_CHECK_NANOS && !relitThisFrame) {
			// one room's light uploaded again a frame, so rooms first drawn together do not all upload in the same frame
			room.checked = now;
			byte[] light = lightKey(mesh.room);
			if (!Arrays.equals(light, room.light)) {
				retire(room);
				room.light = light;
				relitThisFrame = true;
			}
		}
		Buffer[] buffers = room.uploads.get(format);
		if (buffers == null) {
			buffers = upload(mesh, format, room.light);
			room.uploads.put(format, buffers);
		}
		return buffers[layer.ordinal()];
	}

	/** The room's light table at 1/255 steps; null while the room's sky is unknown (the mesh keeps its raw light). */
	private static byte @Nullable [] lightKey(int room) {
		float[] table = MiniatureSky.lightTable(room);
		if (table == null) {
			return null;
		}
		byte[] key = new byte[table.length];
		for (int i = 0; i < table.length; i++) {
			key[i] = (byte) Math.round(Mth.clamp(table[i], 0.0F, 1.0F) * 255);
		}
		return key;
	}

	private static Buffer[] upload(RoomMesh mesh, VertexFormat format, byte @Nullable [] light) {
		float[] table = null;
		if (light != null) {
			table = new float[light.length];
			for (int i = 0; i < light.length; i++) {
				table[i] = (light[i] & 0xFF) / 255.0F;
			}
		}
		Buffer[] out = new Buffer[LAYERS.length];
		for (ChunkSectionLayer layer : LAYERS) {
			RoomMesh.Layer data = mesh.layer(layer);
			if (data == null || data.vertices() == 0) {
				continue;
			}
			try (ByteBufferBuilder bytes = new ByteBufferBuilder(data.vertices() * format.getVertexSize())) {
				BufferBuilder builder = new BufferBuilder(bytes, PrimitiveTopology.QUADS, format);
				data.replay(builder, table);
				try (MeshData built = builder.build()) {
					if (built != null) {
						GpuBuffer vertices = RenderSystem.getDevice()
								.createBuffer(() -> "Pocket Globes room " + mesh.room + " " + layer, GpuBuffer.USAGE_VERTEX, built.vertexBuffer());
						int[] starts = new int[RoomMesh.Layer.BUCKETS + 1];
						for (int b = 0; b <= RoomMesh.Layer.BUCKETS; b++) {
							starts[b] = data.bucketStart(b);
						}
						out[layer.ordinal()] = new Buffer(vertices, built.drawState().indexCount(), starts);
					}
				}
			}
		}
		return out;
	}

	private static void retire(Room room) {
		for (Buffer[] buffers : room.uploads.values()) {
			for (Buffer buffer : buffers) {
				if (buffer != null) {
					RETIRED.add(buffer.vertices());
				}
			}
		}
		room.uploads.clear();
	}

	/** After a frame's draws: closes replaced buffers once the GPU is done with them, and lets unused rooms go. */
	static void endFrame() {
		relitThisFrame = false;
		long now = System.nanoTime();
		if (now - lastSweep >= LIGHT_CHECK_NANOS) {
			lastSweep = now;
			for (Iterator<Room> it = ROOMS.values().iterator(); it.hasNext(); ) {
				Room room = it.next();
				if (now - room.used >= UNUSED_NANOS) {
					retire(room);
					it.remove();
				}
			}
		}
		closeRetired();
	}

	private static void closeRetired() {
		if (RETIRED.isEmpty()) {
			return;
		}
		for (GpuBuffer buffer : RETIRED) {
			RenderSystem.queueFencedTask(buffer::close);
		}
		RETIRED.clear();
	}

	/** Lets every room's buffers go (leaving a world, or the GPU way switched off). */
	static void clear() {
		if (ROOMS.isEmpty() && RETIRED.isEmpty()) {
			return;
		}
		for (Room room : ROOMS.values()) {
			retire(room);
		}
		ROOMS.clear();
		if (RenderSystem.tryGetDevice() != null) {
			closeRetired();
		} else {
			RETIRED.clear();
		}
	}

	private GpuRoomMeshes() {
	}
}
