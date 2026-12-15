package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.sync.Payloads;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;

/**
 * A portal globe's screen (Dec 15; sneak + use with an empty hand): its name, who made the pair, where the partner stands, and
 * Unlink, pressed twice (the second press says what it does: both globes become plain globes, the Link is not returned).
 */
public final class PortalGlobeScreen extends Screen {
	private static final String K = "pocketglobes.portal_screen.";
	private static final int W = 220, H = 16;

	private final Payloads.PortalInfo info;
	private boolean armed;
	private @Nullable LinearLayout root;

	public PortalGlobeScreen(Payloads.PortalInfo info) {
		super(Component.literal(info.name()));
		this.info = info;
	}

	public static void onInfo(Payloads.PortalInfo info) {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> mc.gui.setScreen(new PortalGlobeScreen(info)));
	}

	/** The shown texts and the Unlink button's state, for tests. */
	public String texts() {
		StringBuilder b = new StringBuilder();
		if (root != null) {
			root.visitWidgets(w -> b.append('[').append(w.getMessage().getString()).append(w.active ? "" : " (off)").append(']'));
		}
		return b.toString();
	}

	/** Presses Unlink, as a click does (for tests). */
	public void pressUnlink() {
		if (info.canUnlink()) {
			if (armed) {
				unlink();
			} else {
				armed = true;
				rebuildWidgets();
			}
		}
	}

	private void unlink() {
		Payloads.toServer.accept(new Payloads.Unlink(info.pos()));
		onClose();
	}

	@Override
	protected void init() {
		LinearLayout panel = LinearLayout.vertical().spacing(4);
		panel.addChild(new StringWidget(W, 9, getTitle(), font));
		if (!info.owner().isEmpty()) {
			panel.addChild(new StringWidget(W, 9, Component.translatable(K + "owner", info.owner()).withStyle(ChatFormatting.GRAY), font));
		}
		Component partner = info.partner().isEmpty() ? Component.translatable(K + "partner.away") : Component.translatable(K + "partner", info.partner());
		panel.addChild(new MultiLineTextWidget(partner.copy().withStyle(ChatFormatting.GRAY), font).setMaxWidth(W));
		Button unlink = Button.builder(Component.translatable(armed ? K + "unlink.sure" : K + "unlink"), b -> pressUnlink()).size(W, H).build();
		unlink.active = info.canUnlink();
		if (!info.canUnlink() && !info.why().isEmpty()) {
			unlink.setTooltip(Tooltip.create(Component.translatable(info.why())));
		}
		panel.addChild(unlink);
		panel.addChild(new MultiLineTextWidget(Component.translatable(armed ? K + "unlink.warning" : K + "unlink.what").withStyle(ChatFormatting.GRAY), font)
				.setMaxWidth(W));
		panel.addChild(Button.builder(CommonComponents.GUI_DONE, b -> onClose()).size(W, H).build());
		root = panel;
		panel.visitWidgets(this::addRenderableWidget);
		repositionElements();
	}

	@Override
	protected void repositionElements() {
		if (root != null) {
			root.arrangeElements();
			root.setPosition((width - W) / 2, Math.max(4, (height - root.getHeight()) / 2));
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}
