package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.PocketGlobes;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.state.gui.BlitRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.util.ARGB;
import org.joml.Matrix3x2f;
import org.jspecify.annotations.Nullable;

/**
 * A crossfade of the whole screen, for the moments a flight changes what is on it at once (owner, Dec 8: as the flight out
 * began, the HUD, the room's dark corners round the opening and the outside's light in it went in one frame). While a flight
 * is on, every finished frame (world, hand and HUD) is copied; when the flight changes the picture, the last copy is laid over
 * the screen and fades out, so what went fades out and what came fades in. Render thread.
 */
public final class ScreenFade {
	/** How long a fade lasts. */
	public static final long FADE_NANOS = 450_000_000L;

	private static @Nullable TextureTarget copy;
	/** Whether {@link #copy} holds the last frame drawn. */
	private static boolean held;
	/** How far the fade is, on a clock that moves once a frame by at most {@link #LONGEST_STEP} (a stalled frame slows it). */
	private static long fadeNanos, lastFadeFrameNanos;
	private static final long LONGEST_STEP = 50_000_000L;
	/** Frames finished since the game started. */
	private static long frames;
	private static boolean fading;
	/** For tests: fades begun, frames drawn with one, and the last fade's least see-through frame after its first. */
	public static volatile int fades, fadeFrames;

	/** After each frame, with its HUD: copied while a flight is on and no fade runs (a fade keeps the copy it began with). */
	public static void afterFrame() {
		frames++;
		GlobeZoom.afterFrame();
		if (!GlobeZoom.active() || fading) {
			if (!GlobeZoom.active() && !fading) {
				held = false;
			}
			return;
		}
		if (!GlobeZoom.keepsFrame()) {
			return;   // the last frame kept stays the one to fade from
		}
		try {
			RenderTarget main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
			GpuTexture colour = main.getColorTexture();
			if (colour == null) {
				return;
			}
			if (copy == null || copy.width != main.width || copy.height != main.height) {
				if (copy != null) {
					copy.destroyBuffers();
				}
				copy = new TextureTarget("pocketglobes screen fade", main.width, main.height, colour.getFormat(), null);
			}
			copy.copyColorFrom(main);
			held = true;
		} catch (Throwable e) {
			PocketGlobes.LOG.error("copying the screen for a fade failed; fades left out", e);
			held = false;
		}
	}

	/** Lays the last frame over the screen and fades it out from now; nothing when no frame is held or a fade runs. */
	public static void begin() {
		if (held && !fading) {
			fading = true;
			fadeNanos = 0;
			lastFadeFrameNanos = System.nanoTime();
			fades++;
		}
	}

	/** Frames finished since the game started: a frame's own number while it is drawn. */
	public static long frame() {
		return frames;
	}

	/** Whether a frame of the flight is kept to fade from. */
	public static boolean held() {
		return held;
	}

	public static boolean fading() {
		return fading;
	}

	/** Over the GUI, last (a stratum of its own, over the hotbar's items too): the held frame at the fade's strength. */
	public static void extract(GuiRenderState gui) {
		if (!fading) {
			return;
		}
		long now = System.nanoTime();
		if (!GlobeZoom.holdsFade()) {
			fadeNanos += Math.min(now - lastFadeFrameNanos, LONGEST_STEP);
		}
		lastFadeFrameNanos = now;
		float t = fadeNanos / (float) FADE_NANOS;
		TextureTarget c = copy;
		if (t >= 1 || c == null || c.getColorTextureView() == null) {
			fading = false;
			held = false;
			return;
		}
		float alpha = 1 - t * t * (3 - 2 * t);
		Minecraft mc = Minecraft.getInstance();
		int w = mc.getWindow().getGuiScaledWidth(), h = mc.getWindow().getGuiScaledHeight();
		var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
		// a render target's rows run bottom up
		gui.nextStratum();
		gui.addGuiElement(new BlitRenderState(RenderPipelines.GUI_TEXTURED, TextureSetup.singleTexture(c.getColorTextureView(), sampler),
				new Matrix3x2f(), 0, 0, w, h, 0, 1, 1, 0, ARGB.white(alpha), null));
		fadeFrames++;
	}

	private ScreenFade() {
	}
}
