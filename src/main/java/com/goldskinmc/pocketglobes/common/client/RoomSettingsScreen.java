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
import net.minecraft.client.gui.layouts.GridLayout;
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
 * A room's settings screen (owner, Dec 7): name, sky, time presets and stopping the clock, weather, biome, rate. Each
 * button sends its change at once ({@link Payloads.SettingsChange}) and the server answers with the room as it now is,
 * which the screen shows. Without leave to change, everything is shown and nothing can be pressed but Done.
 */
public final class RoomSettingsScreen extends Screen {
	private static final String K = "pocketglobes.settings.";
	private static final String[] TIME_NAMES = {"day", "noon", "sunset", "night", "midnight"};

	/** Built again on every init: a rebuild after the server's answer must not add a second set of rows to the old one. */
	private HeaderAndFooterLayout layout = new HeaderAndFooterLayout(this, 40, 33);
	private Payloads.Settings state;
	private @Nullable EditBox nameBox;
	private String typedName;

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

	@Override
	protected void init() {
		layout = new HeaderAndFooterLayout(this, 40, 33);
		boolean edit = state.canEdit();
		LinearLayout header = layout.addToHeader(LinearLayout.vertical().spacing(4));
		header.defaultCellSetting().alignHorizontallyCenter();
		Component title = state.name().isEmpty() ? getTitle() : Component.translatable(K + "title_named", state.name());
		header.addChild(new StringWidget(title, font));
		Component sub = Component.translatable(K + "room", state.room(), state.size());
		if (!edit) {
			sub = Component.translatable(K + "look_only", sub);
		}
		header.addChild(new StringWidget(sub, font));

		GridLayout grid = new GridLayout().columnSpacing(8).rowSpacing(4);
		int row = 0;
		// name
		grid.addChild(label("name"), row, 0);
		LinearLayout nameRow = LinearLayout.horizontal().spacing(4);
		nameBox = nameRow.addChild(new EditBox(font, 226, 20, Component.translatable(K + "name")));
		nameBox.setMaxLength(RoomSettings.NAME_LENGTH);
		nameBox.setValue(typedName);
		nameBox.setResponder(v -> typedName = v);
		nameBox.setHint(Component.translatable(K + "name_hint"));
		nameBox.active = edit;
		nameBox.setEditable(edit);
		Button set = nameRow.addChild(Button.builder(Component.translatable(K + "set"), b -> send("name", nameBox.getValue())).width(60).build());
		set.active = edit;
		grid.addChild(nameRow, row++, 1);
		// sky
		grid.addChild(label("sky"), row, 0);
		Component follows = Component.translatable(K + "sky.follows", state.follows().isEmpty() ? Component.translatable(K + "sky.outside") : Component.literal(state.follows()));
		CycleButton<Boolean> sky = CycleButton.<Boolean>builder(own -> own ? Component.translatable(K + "sky.own") : follows, state.ownSky())
				.withValues(true, false).displayOnlyValue().create(0, 0, 290, 20, Component.translatable(K + "sky"), (b, own) -> send("sky", own ? "own" : "follow"));
		sky.active = edit;
		grid.addChild(sky, row++, 1);
		// time
		grid.addChild(label("time"), row, 0);
		LinearLayout timeRow = LinearLayout.horizontal().spacing(2);
		for (int i = 0; i < RoomSettings.TIMES.length; i++) {
			int t = RoomSettings.TIMES[i];
			Button b = timeRow.addChild(Button.builder(Component.translatable(K + "time." + TIME_NAMES[i]), x -> send("time", String.valueOf(t))).width(46).build());
			b.active = edit;
		}
		CycleButton<Boolean> stopped = CycleButton.<Boolean>builder(v -> Component.translatable(K + (v ? "stopped" : "running")), state.stopped())
				.withValues(false, true).displayOnlyValue().create(0, 0, 50, 20, Component.translatable(K + "stopped"), (b, v) -> send("stopped", String.valueOf(v)));
		stopped.active = edit;
		timeRow.addChild(stopped);
		grid.addChild(timeRow, row++, 1);
		// weather
		grid.addChild(label("weather"), row, 0);
		LinearLayout weatherRow = LinearLayout.horizontal().spacing(2);
		String rainKind = state.weather().equals("snow") ? "snow" : "rain";
		for (String w : new String[] {"clear", "rain", "thunder"}) {
			String shown = w.equals("rain") ? rainKind : w;
			Button b = weatherRow.addChild(Button.builder(Component.translatable(K + "weather." + shown), x -> send("weather", w)).width(95).build());
			boolean current = state.weather().equals(w) || w.equals("rain") && state.weather().equals("snow");
			b.active = edit && !current;   // the weather it has shows pressed
		}
		grid.addChild(weatherRow, row++, 1);
		// biome
		grid.addChild(label("biome"), row, 0);
		LinearLayout biomeRow = LinearLayout.horizontal().spacing(4);
		biomeRow.addChild(new StringWidget(84, 20, biomeName(state.biome()), font));
		Button here = biomeRow.addChild(Button.builder(Component.translatable(K + "biome.here"), b -> send("biome", "here")).width(138).build());
		here.active = edit && state.biomeHere();
		Button choose = biomeRow.addChild(Button.builder(Component.translatable(K + "biome.choose"), b -> minecraft.gui.setScreen(new BiomeScreen(this))).width(60).build());
		choose.active = edit;
		grid.addChild(biomeRow, row++, 1);
		// rate
		grid.addChild(label("rate"), row, 0);
		LinearLayout rateRow = LinearLayout.horizontal().spacing(6);
		List<Rate> rates = new ArrayList<>();
		Rate max = Rate.byId(state.maxRate()).orElse(Rate.QUADRUPLE);
		Rate now = Rate.byId(state.rate()).orElse(Rate.NORMAL);
		for (Rate r : Rate.values()) {
			if (r.quarters <= max.quarters || r == now) {
				rates.add(r);
			}
		}
		CycleButton<Rate> rate = CycleButton.<Rate>builder(r -> Component.translatable(K + "rate." + r.id()), now).withValues(rates)
				.create(0, 0, 120, 20, Component.translatable(K + "rate"), (b, r) -> send("rate", r.id()));
		rate.active = edit;
		rateRow.addChild(rate);
		rateRow.addChild(new StringWidget(164, 20, state.achieved().isEmpty() ? Component.translatable(K + "rate.not_loaded")
				: Component.translatable(K + "rate.ran", state.achieved()), font));
		grid.addChild(rateRow, row++, 1);
		layout.addToContents(grid);

		layout.addToFooter(Button.builder(CommonComponents.GUI_DONE, b -> onClose()).width(200).build());
		layout.visitWidgets(this::addRenderableWidget);
		repositionElements();
	}

	private StringWidget label(String key) {
		return new StringWidget(48, 20, Component.translatable(K + key), font);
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
		layout.arrangeElements();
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
