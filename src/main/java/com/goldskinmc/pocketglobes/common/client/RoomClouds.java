package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.goldskinmc.pocketglobes.common.room.RoomLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/**
 * The world's clouds over a room (owner, Dec 16). The giant view is the world round the globe 16 times larger, seen about
 * the eye; scaled about the eye a picture looks the same, so the giant world's clouds look as the real ones do seen from
 * the matching place beside the globe (the globe's place plus the eye's offset in the room, a sixteenth as far). The game's
 * clouds are drawn from that place, at the world's cloud height and in the room's weather. A room with no giant view drawn,
 * a globe held (its view turns with the holder) or one standing in another room shows none: the pocket's own clouds hung
 * over the room at life size (Dec 7).
 */
public final class RoomClouds {
	private RoomClouds() {
	}

	/** Where the clouds are drawn from for this camera, or null to draw none in a room (or the camera itself outside rooms). */
	public static @Nullable Vec3 camera(Vec3 cam) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.level == null || mc.level.dimension() != PocketGlobes.POCKET) {
			return cam;
		}
		int room = RoomLayout.roomAt(Mth.floor(cam.x), Mth.floor(cam.z));
		OutsideParticles.Placing p = OutsideParticles.placing;
		if (room <= 0 || p == null || p.room() != room || p.turn() != 0 || OutsideView.drawnFor(room) == null || OutsideView.beyond(room) != null) {
			return null;
		}
		return p.back(cam.x, cam.y, cam.z);
	}
}
