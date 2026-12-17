package com.goldskinmc.pocketglobes.common.client;

import com.goldskinmc.pocketglobes.common.settings.RoomSettings;
import com.goldskinmc.pocketglobes.common.sync.Payloads;
import com.goldskinmc.pocketglobes.common.time.Rate;
import com.ibm.icu.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.biome.Biome;
import org.jspecify.annotations.Nullable;

/**
 * A room's settings screen (owner, Dec 7): name, sky, time presets and stopping the clock, weather, biome, time running or frozen. A panel on
 * the left, with no blur, so the room shows round it and its changes can be seen as they happen. Each button sends its
 * change at once ({@link Payloads.SettingsChange}) and the server answers with the room as it now is, which the screen
 * shows; the name is sent on Enter and on Done. Each row says what is in force. Without leave to change, everything is
 * shown and nothing can be pressed but Done.
 */
public final class RoomSettingsScreen extends Screen {
	private static final String K = "pocketglobes.settings.";
	private static final String[] TIME_NAMES = {"day", "noon", "sunset", "night", "midnight"};
	/** The panel's width, and its buttons' height. */
	private static final int W = 220, H = 16;

	private Payloads.Settings state;
	private @Nullable EditBox nameBox;
	private String typedName;
	private @Nullable StringWidget timeNow;
	private @Nullable LinearLayout root;

	public RoomSettingsScreen(Payloads.Settings state) {
		super(Component.translatable(K + "title"));
		this.state = state;
		this.typedName = state.name();
	}

	/** The server's answer: opens the screen when asked, else updates it if it shows that room. */
	public static void onSettings(Payloads.Settings s) {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> {
			Screen open = mc.gui.screen();
			if (s.open()) {
				mc.gui.setScreen(new RoomSettingsScreen(s));
			} else if (open instanceof RoomSettingsScreen screen && screen.state.room() == s.room()) {
				screen.update(s);
			} else if (open instanceof BiomeScreen biomes && biomes.parent.state.room() == s.room()) {
				biomes.parent.state = s;
			}
		});
	}

	/** The room shown now, for tests. */
	public Payloads.Settings state() {
		return state;
	}

	/** The rows' texts as shown, for tests: [line], <button> or <button|off>. */
	public String texts() {
		StringBuilder b = new StringBuilder();
		if (root != null) {
			root.visitWidgets(w -> {
				if (w instanceof net.minecraft.client.gui.components.AbstractStringWidget t) {
					b.append('[').append(t.getMessage().getString()).append(']');
				} else if (w instanceof net.minecraft.client.gui.components.AbstractButton button) {
					b.append('<').append(button.getMessage().getString()).append(button.active ? "" : "|off").append('>');
				}
			});
		}
		return b.toString();
	}

	private void update(Payloads.Settings s) {
		if (!s.name().equals(state.name())) {
			typedName = s.name();   // renamed: the box shows the new name; otherwise it keeps what is being typed
		}
		state = s;
		rebuildWidgets();
	}

	private void send(String key, String value) {
		Payloads.toServer.accept(new Payloads.SettingsChange(state.room(), key, value));
	}

	/** The name typed, sent if it differs from the room's. */
	private void sendName() {
		if (nameBox != null && state.canEdit() && !nameBox.getValue().strip().equals(state.name())) {
			send("name", nameBox.getValue());
		}
	}

	@Override
	protected void init() {
		boolean edit = state.canEdit();
		// one column, each part a line saying what is in force over its buttons: it fits a 240-high screen (GUI scale 3 at 720)
		LinearLayout panel = LinearLayout.vertical().spacing(3);
		Component name = state.name().isEmpty() ? getTitle() : Component.literal(state.name());
		// the name (or the screen's title), then the room's number and size on a line of their own: a joined room's size cut the
		// one-line header short
		panel.addChild(new StringWidget(W, 9, name, font));
		panel.addChild(new StringWidget(W, 9, Component.translatable(K + "room", state.room(), sizeText()).withStyle(net.minecraft.ChatFormatting.GRAY), font));
		if (!edit) {
			panel.addChild(new StringWidget(W, 9, Component.translatable(K + "look_only"), font));
		}
		// name: applied on Enter and on Done
		nameBox = new EditBox(font, W, H, Component.translatable(K + "name"));
		nameBox.setMaxLength(RoomSettings.NAME_LENGTH);
		nameBox.setValue(typedName);
		nameBox.setResponder(v -> typedName = v);
		nameBox.setHint(Component.translatable(K + "name_hint"));
		nameBox.active = edit;
		nameBox.setEditable(edit);
		panel.addChild(nameBox);
		// sky
		Component follows = Component.translatable(K + "sky.follows", state.follows().isEmpty() ? Component.translatable(K + "sky.outside") : Component.literal(state.follows()));
		CycleButton<Boolean> sky = CycleButton.<Boolean>builder(own -> own ? Component.translatable(K + "sky.own") : follows, state.ownSky())
				.withValues(true, false).create(0, 0, W, H, Component.translatable(K + "sky"), (b, own) -> send("sky", own ? "own" : "follow"));
		sky.active = edit;
		panel.addChild(sky);
		// time: what it is now, the presets
		timeNow = panel.addChild(new StringWidget(W, 9, row("time", timeText()), font));
		LinearLayout presets = LinearLayout.horizontal().spacing(2);
		int presetWidth = (W - 2 * (RoomSettings.TIMES.length - 1)) / RoomSettings.TIMES.length;
		for (int i = 0; i < RoomSettings.TIMES.length; i++) {
			int t = RoomSettings.TIMES[i];
			Button b = presets.addChild(Button.builder(Component.translatable(K + "time." + TIME_NAMES[i]), x -> send("time", String.valueOf(t))).size(presetWidth, H).build());
			b.active = edit;
		}
		panel.addChild(presets);
		// time in the room, one button (owner, Dec 17): running, the sun stopped while the room runs, or frozen (nothing moves)
		Flow now = Rate.byId(state.rate()).orElse(Rate.NORMAL) == Rate.FROZEN ? Flow.FROZEN : state.stopped() ? Flow.SUN_STOPPED : Flow.RUNNING;
		CycleButton<Flow> flow = CycleButton.<Flow>builder(f -> Component.translatable(K + "flow." + f.id()), now).withValues(Flow.values())
				.create(0, 0, W, H, Component.translatable(K + "rate"), (b, f) -> {
					send("rate", f == Flow.FROZEN ? "frozen" : "normal");
					if (f != Flow.FROZEN) {
						send("stopped", String.valueOf(f == Flow.SUN_STOPPED));
					}
				});
		flow.active = edit;
		flow.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable(K + "flow." + now.id() + ".tip")));
		panel.addChild(flow);
		// weather: what it is now, then the three, all always pressable
		panel.addChild(new StringWidget(W, 9, row("weather", Component.translatable(K + "weather." + state.weather())), font));
		LinearLayout kinds = LinearLayout.horizontal().spacing(2);
		String[] weathers = {"clear", "rain", "thunder"};
		int[] widths = {(W - 4) * 3 / 11, (W - 4) * 3 / 11, 0};   // the storm's word is the longest
		widths[2] = W - 4 - widths[0] - widths[1];
		for (int i = 0; i < weathers.length; i++) {
			String w = weathers[i];
			// rain is named for what the biome lets fall (vanilla: snow where it is cold, nothing in a desert)
			String shown = w.equals("rain") && state.falls().equals("snow") ? "snow" : w;
			Button b = kinds.addChild(Button.builder(Component.translatable(K + "weather." + shown), x -> send("weather", w)).size(widths[i], H).build());
			b.active = edit && !(w.equals("rain") && state.falls().equals("none"));
			if (w.equals("rain") && state.falls().equals("none")) {
				b.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable(K + "weather.none_falls")));
			}
		}
		panel.addChild(kinds);
		// biome: which is in force and why, then the two ways to change it
		panel.addChild(new StringWidget(W, 9, row("biome", Component.translatable(K + "biome.from." + state.biomeFrom(), biomeName(state.biome()))), font));
		LinearLayout biomeButtons = LinearLayout.horizontal().spacing(2);
		Button here = biomeButtons.addChild(Button.builder(Component.translatable(K + "biome.here"), b -> send("biome", "here")).size(136, H).build());
		here.active = edit && state.biomeHere();
		Button choose = biomeButtons.addChild(Button.builder(Component.translatable(K + "biome.choose"), b -> minecraft.gui.setScreen(new BiomeScreen(this))).size(W - 138, H).build());
		choose.active = edit;
		panel.addChild(biomeButtons);
		panel.addChild(Button.builder(CommonComponents.GUI_DONE, b -> onClose()).size(W, H).build());
		root = panel;
		panel.visitWidgets(this::addRenderableWidget);
		repositionElements();
	}

	/** How time goes in the room: the room's rate and its clock, as one choice. */
	private enum Flow {
		RUNNING, SUN_STOPPED, FROZEN;

		String id() {
			return name().toLowerCase(java.util.Locale.ROOT);
		}
	}

	/** The room's size in blocks: its box (sections of 14 joined without walls between), and its sections when several. */
	private Component sizeText() {
		int x = 16 * state.spanX() - 2, y = 16 * state.spanY() - 2, z = 16 * state.spanZ() - 2;
		if (state.sections() <= 1) {
			return Component.translatable(K + "size.one", x, y, z);
		}
		boolean box = state.sections() == state.spanX() * state.spanY() * state.spanZ();
		return Component.translatable(K + (box ? "size.box" : "size.shaped"), x, y, z, state.sections());
	}

	/** A part's line: its name, then what is in force. */
	private static Component row(String key, Component value) {
		return Component.translatable(K + "row", Component.translatable(K + key).withStyle(net.minecraft.ChatFormatting.GRAY), value);
	}

	/** The room's time of day as a clock and a word, and whether its clock is stopped as the server last said. */
	private Component timeText() {
		// the client's copy of the room's clock while it agrees with the server's answer (it can lag a change by a moment)
		var env = ClientRoomEnvs.get(state.room());
		boolean stopped = state.stopped();
		long t = env != null && env.clock.isPaused() == stopped ? env.clock.dayTime() : state.timeOfDay();
		int d = (int) Math.floorMod(t, 24000L);
		int hours = (d / 1000 + 6) % 24, minutes = d % 1000 * 60 / 1000;
		String part = d < 12000 ? "day" : d < 13000 ? "sunset" : d < 23000 ? "night" : "sunrise";
		boolean frozen = Rate.byId(state.rate()).orElse(Rate.NORMAL) == Rate.FROZEN;
		return Component.translatable(K + (frozen ? "time.now_frozen" : stopped ? "time.now_stopped" : "time.now"), String.format(Locale.ROOT, "%02d:%02d", hours, minutes),
				Component.translatable(K + "time.part." + part));
	}

	@Override
	public void tick() {
		super.tick();
		if (timeNow != null) {
			timeNow.setMessage(row("time", timeText()));
		}
	}

	@Override
	public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
		if ((event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_RETURN || event.key() == com.mojang.blaze3d.platform.InputConstants.KEY_NUMPADENTER)
				&& nameBox != null && nameBox.isFocused()) {
			sendName();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public void onClose() {
		sendName();
		super.onClose();
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
		// no blur: an opaque panel of one even tint (at 70% and even at 94% the sky, the ground and the globes behind showed
		// through as bands, owner Dec 7), the room seen beside it
		if (root != null) {
			graphics.fill(0, 0, root.getX() + root.getWidth() + 10, height, 0xFF141418);
		}
	}

	static Component biomeName(String id) {
		Identifier rl = Identifier.tryParse(id);
		if (rl == null) {
			return Component.literal(id);
		}
		String key = rl.toLanguageKey("biome");
		return Language.getInstance().has(key) ? Component.translatable(key) : Component.literal(id);
	}

	@Override
	protected void repositionElements() {
		if (root != null) {
			root.arrangeElements();
			root.setPosition(10, Math.max(4, (height - root.getHeight()) / 2));
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	/** Every biome the game knows, searchable; Done sends the picked one. */
	public static final class BiomeScreen extends Screen {
		final RoomSettingsScreen parent;
		private final HeaderAndFooterLayout layout = new HeaderAndFooterLayout(this, 13 + 9 + 3 + 15, 33);
		private @Nullable BiomeList list;
		private @Nullable Button done;
		private @Nullable String picked;

		public BiomeScreen(RoomSettingsScreen parent) {
			super(Component.translatable(K + "biome.title"));
			this.parent = parent;
			this.picked = parent.state.biome();
		}

		@Override
		public void onClose() {
			minecraft.gui.setScreen(parent);
		}

		@Override
		protected void init() {
			LinearLayout header = layout.addToHeader(LinearLayout.vertical().spacing(3));
			header.defaultCellSetting().alignHorizontallyCenter();
			header.addChild(new StringWidget(getTitle(), font));
			EditBox search = header.addChild(new EditBox(font, 200, 15, Component.empty()));
			search.setHint(Component.translatable("createWorld.customize.buffet.search").withStyle(EditBox.SEARCH_HINT_STYLE));
			list = layout.addToContents(new BiomeList());
			search.setResponder(list::filter);
			LinearLayout footer = layout.addToFooter(LinearLayout.horizontal().spacing(8));
			done = footer.addChild(Button.builder(CommonComponents.GUI_DONE, b -> {
				if (picked != null) {
					parent.send("biome", picked);
				}
				onClose();
			}).build());
			footer.addChild(Button.builder(CommonComponents.GUI_CANCEL, b -> onClose()).build());
			list.setSelected(list.children().stream().filter(e -> e.id.equals(picked)).findFirst().orElse(null));
			layout.visitWidgets(this::addRenderableWidget);
			repositionElements();
		}

		@Override
		protected void repositionElements() {
			layout.arrangeElements();
			if (list != null) {
				list.updateSize(width, layout);
			}
		}

		@Override
		public boolean isPauseScreen() {
			return false;
		}

		/** Picks a biome by id, as a click on it would: for tests. */
		public void pick(String id) {
			if (list != null) {
				list.setSelected(list.children().stream().filter(e -> e.id.equals(id)).findFirst().orElse(null));
			}
		}

		private final class BiomeList extends ObjectSelectionList<BiomeList.Entry> {
			BiomeList() {
				super(BiomeScreen.this.minecraft, BiomeScreen.this.width, BiomeScreen.this.layout.getContentHeight(), BiomeScreen.this.layout.getHeaderHeight(), 15);
				filter("");
			}

			void filter(String filter) {
				Collator collator = Collator.getInstance(Locale.getDefault());
				String f = filter.toLowerCase(Locale.ROOT);
				var biomes = Minecraft.getInstance().level == null ? null : Minecraft.getInstance().level.registryAccess().lookupOrThrow(Registries.BIOME);
				List<Entry> entries = biomes == null ? List.of() : biomes.listElements().map(Entry::new)
						.sorted(Comparator.comparing(e -> e.name.getString(), collator))
						.filter(e -> f.isEmpty() || e.name.getString().toLowerCase(Locale.ROOT).contains(f) || e.id.contains(f)).toList();
				replaceEntries(entries);
				refreshScrollAmount();
			}

			@Override
			public void setSelected(@Nullable Entry selected) {
				super.setSelected(selected);
				if (selected != null) {
					picked = selected.id;
				}
				if (done != null) {
					done.active = picked != null;
				}
			}

			private final class Entry extends ObjectSelectionList.Entry<Entry> {
				final String id;
				final Component name;

				Entry(Holder.Reference<Biome> biome) {
					this.id = biome.key().identifier().toString();
					this.name = biomeName(id);
				}

				@Override
				public Component getNarration() {
					return Component.translatable("narrator.select", name);
				}

				@Override
				public void extractContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY, boolean hovered, float a) {
					graphics.text(BiomeScreen.this.font, name, getContentX() + 5, getContentY() + 2, -1);
				}

				@Override
				public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
					BiomeList.this.setSelected(this);
					return super.mouseClicked(event, doubleClick);
				}
			}
		}
	}
}
