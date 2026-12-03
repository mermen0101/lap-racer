package dev.laprace;

import dev.laprace.gfx.Labels;
import dev.laprace.ui.El;
import dev.laprace.ui.Ui;
import dev.laprace.ui.UiScreen;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.Supplier;

/**
 * Lap Race settings (from Mod Menu): the sections on the left, the section's settings on the right as switches, sliders
 * and choices; what the one under the mouse does is said at the bottom. Every change takes at once; saved on closing.
 */
public final class SettingsScreen extends UiScreen {
	private static final float ROW = 24, CTRL_W = 150;

	record Row(String key, El el) {
	}

	private record Section(String key, List<Row> rows) {
	}

	private static int open;

	/**
	 * The tour (the mod's training): every section in turn - a word on it, then each of its settings lit up with what it
	 * does, to try at once. Enter / -> on, <- back, Esc out. Done once: not offered again by itself.
	 */
	private static boolean tour;
	private static int tourStep;
	/** The tour's steps now: {section, row} (row -1: the section's own word). */
	private final List<int[]> steps = new ArrayList<>();

	private final Screen parent;
	private final List<Section> sections = new ArrayList<>();
	private final int oldSectors = LapConfig.INSTANCE.sectors;
	private float px, py, pw, ph, listX, listW;
	private float scroll, scrollTo;
	private final List<Float> baseY = new ArrayList<>();
	private final List<El> rowEls = new ArrayList<>();
	private String hoverKey;

	public SettingsScreen(Screen parent) {
		super(Component.translatable("laprace.config.title"));
		this.parent = parent;
	}

	/** The settings with the tour on, from its first step. */
	public static void startTour(Screen parent) {
		tour = true;
		tourStep = 0;
		net.minecraft.client.Minecraft.getInstance().gui.setScreen(new SettingsScreen(parent));
	}

	private int[] step() {
		return tour && !steps.isEmpty() ? steps.get(Math.clamp(tourStep, 0, steps.size() - 1)) : null;
	}

	/** On (+1) or back (-1) in the tour; past the last: done. */
	private void go(int d) {
		int was = open;
		tourStep += d;
		if (tourStep >= steps.size()) {
			endTour(true);
			return;
		}
		tourStep = Math.max(0, tourStep);
		int[] s = steps.get(tourStep);
		if (s[0] != was) {
			open = s[0];
			scroll = scrollTo = 0;
		}
		rebuildWidgets();
	}

	private void endTour(boolean finished) {
		tour = false;
		LapConfig.INSTANCE.tourDone = true;
		LapConfig.save();
		if (finished) {
			Notify.show(minecraft, Component.translatable("laprace.tour.done"));
		}
		rebuildWidgets();
	}

	static String t(String key) {
		return I18n.get("laprace.config." + key);
	}

	// ------------------------------------------------------------------ what there is

	private List<Section> build() {
		LapConfig c = LapConfig.INSTANCE;
		RaceSession session = RaceSession.INSTANCE;
		List<Section> out = new ArrayList<>();

		// the screen first (what people change most), then the look, the helpers, the drive, sound, the server; the
		// admin's own tools last, for the admin only. A row that does nothing now (its feature off) is not shown.
		List<Row> hud = new ArrayList<>();
		hud.add(toggle("show_hud", () -> c.showHud, v -> c.showHud = v));
		// what is on the screen: full, the least, or one's own pick (its switches shown then only)
		hud.add(choice("hud_preset", LapConfig.HudPreset.values(), () -> c.hudPreset, v -> {
			c.hudPreset = v;
			c.applyHudPreset();
			rebuildWidgets();
		}));
		if (c.hudPreset == LapConfig.HudPreset.CUSTOM) {
			hud.add(toggle("show_board", () -> c.showBoard, v -> c.showBoard = v));
			hud.add(toggle("show_timing", () -> c.showTiming, v -> c.showTiming = v));
			hud.add(toggle("show_map", () -> c.showMap, v -> c.showMap = v));
			hud.add(toggle("show_lap_list", () -> c.showLapList, v -> c.showLapList = v));
			hud.add(toggle("show_popups", () -> c.showPopups, v -> c.showPopups = v));
		}
		hud.add(slider("hud_scale", 50, 200, () -> (int) Math.round(c.hudScale * 100), v -> c.hudScale = v / 100.0, v -> v + "%"));
		hud.add(new Row("gap_to_leader", new El.Segments(new String[] {t("gap_to_leader.ahead"), t("gap_to_leader.leader")},
				() -> c.gapToLeader ? 1 : 0, i -> c.gapToLeader = i == 1)));
		hud.add(toggle("show_speedo", () -> c.showSpeedo, v -> {
			c.showSpeedo = v;
			rebuildWidgets();
		}));
		if (c.showSpeedo) {
			hud.add(choice("unit", LapConfig.SpeedUnit.values(), () -> c.speedUnit, v -> c.speedUnit = v));
			hud.add(slider("speedo_max", 50, 400, () -> c.speedoMaxKmh, v -> c.speedoMaxKmh = v, v -> v + " " + I18n.get("laprace.unit.kmh")));
			hud.add(toggle("show_inputs", () -> c.showInputs, v -> c.showInputs = v));
		}
		out.add(new Section("cat.hud", hud));

		List<Row> look = new ArrayList<>();
		look.add(new Row("ui_theme", new El.Stepper(() -> t("ui_theme." + Ui.THEMES[Math.clamp(c.uiTheme, 0, Ui.THEMES.length - 1)].key()),
				d -> c.uiTheme = Math.floorMod(c.uiTheme + d, Ui.THEMES.length))));
		look.add(toggle("gt_fonts", () -> c.gtFonts, v -> c.gtFonts = v));
		look.add(toggle("car_model", () -> c.carModel, v -> {
			c.carModel = v;
			rebuildWidgets();
		}));
		if (c.carModel) {
			// the liveries: in the garage, each as the car in it
			look.add(new Row("garage", new El.Button(() -> I18n.get("laprace.garage.open"), El.Style.GHOST,
					() -> minecraft.gui.setScreen(new GarageScreen(this)))));
			look.add(slider("car_camera", -90, 50, () -> c.carCamera, v -> c.carCamera = v, v -> String.format(Locale.ROOT, "%+.2f", v / 100.0)));
		}
		out.add(new Section("cat.look", look));

		// the helpers: the ghost to race against and the racing line on the ice
		List<Row> help = new ArrayList<>();
		help.add(choice("ghost_with", LapConfig.GhostWith.values(), () -> c.ghostWith, v -> {
			c.ghostWith = v;
			rebuildWidgets();
		}));
		if (session.track != null && c.ghostWith == LapConfig.GhostWith.RECORD) {
			// whose lap: the track record or anyone's best from the track's table (asked from the server)
			help.add(new Row("ghost_lap", new El.Stepper(() -> {
				long id = Ghost.chosen(session.track);
				if (id == 0) {
					return t("ghost_lap.record");
				}
				for (Ghost.Pick p : Ghost.board(session.track)) {
					if (p.id() == id) {
						return p.rank() + ". " + p.name() + " · " + Fmt.time(p.timeMs() / 1000.0);
					}
				}
				return "…";
			}, d -> {
				List<Ghost.Pick> b = Ghost.board(session.track);
				List<Long> ids = new ArrayList<>();
				ids.add(0L);
				b.forEach(p -> ids.add(p.id()));
				int i = Math.max(0, ids.indexOf(Ghost.chosen(session.track)));
				Ghost.choose(session.track, ids.get(Math.floorMod(i + d, ids.size())));
			})));
		}
		if (c.ghostWith != LapConfig.GhostWith.OFF) {
			help.add(slider("ghost_opacity", 15, 90, () -> c.ghostOpacity, v -> c.ghostOpacity = v, v -> v + "%"));
		}
		help.add(choice("line_mode", LapConfig.LineMode.values(), () -> c.lineMode, v -> {
			c.lineMode = v;
			rebuildWidgets();
		}));
		if (c.lineMode != LapConfig.LineMode.OFF) {
			help.add(choice("line_style", LapConfig.LineStyle.values(), () -> c.lineStyle, v -> c.lineStyle = v));
			help.add(choice("line_reach", LapConfig.LineReach.values(), () -> c.lineReach, v -> c.lineReach = v));
			help.add(choice("line_color", LapConfig.LineColor.values(), () -> c.lineColor, v -> c.lineColor = v));
		}
		out.add(new Section("cat.helpers", help));

		List<Row> race = new ArrayList<>();
		if (!session.tracks.isEmpty()) {
			race.add(new Row("track", new El.Stepper(() -> session.track == null ? "—" : session.track.displayName(), d -> {
				List<Track> ts = new ArrayList<>(session.tracks);
				int i = Math.max(0, ts.indexOf(session.track));
				session.setTrack(ts.get(Math.floorMod(i + d, ts.size())));
			})));
		}
		race.add(choice("pit_mode", LapConfig.PitMode.values(), () -> c.pitMode, v -> c.pitMode = v));
		race.add(toggle("fuel", () -> c.fuel, v -> {
			c.fuel = v;
			rebuildWidgets();
		}));
		if (c.fuel) {
			race.add(slider("fuel_rate", 1, 20, () -> (int) Math.round(c.fuelRate * 4), v -> c.fuelRate = v / 4.0,
					v -> "×" + (v % 4 == 0 ? Integer.toString(v / 4) : String.format(Locale.ROOT, "%.2f", v / 4.0).replaceAll("0$", ""))));
		}
		out.add(new Section("cat.race", race));

		List<Row> sound = new ArrayList<>();
		sound.add(toggle("sounds", () -> c.sounds, v -> c.sounds = v));
		sound.add(toggle("engine_sound", () -> c.engineSound, v -> {
			c.engineSound = v;
			rebuildWidgets();
		}));
		if (c.engineSound) {
			// each change heard at once: the engine plays a few seconds after the volume, pitch or model is touched
			sound.add(slider("engine_volume", 0, 100, () -> c.engineVolume, v -> {
				c.engineVolume = v;
				EngineSound.listen(2500, false);
			}, v -> v + "%"));
			if (!dev.laprace.sound.EngineDefs.LOOPS.equals(c.engineModel)) {
				sound.add(slider("engine_pitch", -12, 12, () -> c.enginePitch, v -> {
					c.enginePitch = v;
					EngineSound.listen(2500, false);
				}, v -> (v > 0 ? "+" : v < 0 ? "−" : "") + Math.abs(v)));
			}
			// the engine heard: ours, any of engine-sim's (live), or the old recorded loops
			java.util.List<String> engines = dev.laprace.sound.EngineDefs.choices();
			sound.add(new Row("engine_model", new El.Stepper(() -> engineName(c.engineModel), d -> {
				int i = Math.max(0, engines.indexOf(c.engineModel));
				c.engineModel = engines.get(Math.floorMod(i + d, engines.size()));
				EngineSound.listen(4000, true);
				rebuildWidgets(); // (the pitch row comes and goes with the loops)
			})));
			// the whole run once: idle, flat out through a shift, off the throttle
			sound.add(new Row("engine_listen", new El.Button(() -> t(EngineSound.listening() ? "engine_listen.on" : "engine_listen.play"),
					El.Style.GHOST, () -> EngineSound.listen(7000, true))));
		}
		out.add(new Section("cat.sound", sound));

		List<Row> online = new ArrayList<>();
		online.add(toggle("online", () -> c.online, v -> {
			c.online = v;
			c.onlineAsked = true; // (chosen here: an answer too)
			rebuildWidgets();
		}));
		if (c.online) {
			online.add(choice("proxy", LapConfig.ProxyMode.values(), () -> c.proxy, v -> {
				c.proxy = v;
				rebuildWidgets();
			}));
			if (c.proxy == LapConfig.ProxyMode.MANUAL) { // (the address matters only for one's own proxy)
				online.add(text("proxy_address", () -> c.proxyAddress, v -> c.proxyAddress = v.trim()));
			}
		}
		out.add(new Section("cat.online", online));

		// the admin's tools: never shown to anyone else
		List<Row> admin = new ArrayList<>();
		if (dev.laprace.net.Backend.admin()) {
			// a debug tool: what each part of the mod costs, in the corner (until the game closes)
			admin.add(toggle("perf_overlay", () -> Perf.overlay, Perf::setOverlay));
		}
		Extra.get().settingsRows(this, admin); // (a build's extras, if any)
		if (!admin.isEmpty()) {
			out.add(new Section("cat.admin", admin));
		}
		return out;
	}

	static Row toggle(String key, java.util.function.BooleanSupplier get, Consumer<Boolean> set) {
		return new Row(key, new El.Toggle(get, set, () -> I18n.get(get.getAsBoolean() ? "laprace.ui.on" : "laprace.ui.off")));
	}

	static Row slider(String key, int min, int max, java.util.function.IntSupplier get, java.util.function.IntConsumer set, IntFunction<String> text) {
		return new Row(key, new El.Slider(min, max, get, set, text));
	}

	/** Opens a folder in the system's file manager. */
	private static void openFolder(java.nio.file.Path dir) {
		String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		String[] cmd = os.contains("win") ? new String[] {"explorer", dir.toAbsolutePath().toString()}
				: os.contains("mac") ? new String[] {"open", dir.toAbsolutePath().toString()} : new String[] {"xdg-open", dir.toAbsolutePath().toString()};
		try {
			new ProcessBuilder(cmd).start();
		} catch (Exception e) {
			dev.laprace.LapRaceClient.LOG.warn("open folder: {}", e.toString());
		}
	}

	/** An engine's name for the settings: ours and the loops by our own words, engine-sim's by theirs. */
	private static String engineName(String key) {
		if (dev.laprace.sound.EngineDefs.LOOPS.equals(key) || dev.laprace.sound.EngineDefs.OURS.equals(key)) {
			return t("engine_model." + key);
		}
		dev.laprace.sound.EngineDefs.Def d = dev.laprace.sound.EngineDefs.all().get(key);
		return d == null ? key : d.name();
	}

	/** An enum: a segmented choice if it has few values, otherwise ‹ value ›. */
	private static <E extends Enum<E>> Row choice(String key, E[] values, Supplier<E> get, Consumer<E> set) {
		String[] names = new String[values.length];
		for (int i = 0; i < values.length; i++) {
			names[i] = t(key + "." + values[i].name().toLowerCase(Locale.ROOT));
		}
		if (values.length <= 3) {
			return new Row(key, new El.Segments(names, () -> get.get().ordinal(), i -> set.accept(values[i])));
		}
		return new Row(key, new El.Stepper(() -> names[get.get().ordinal()], d -> set.accept(values[Math.floorMod(get.get().ordinal() + d, values.length)])));
	}

	private Row text(String key, Supplier<String> get, Consumer<String> set) {
		EditBox box = new EditBox(font, 0, 0, 100, 10, Component.literal(""));
		box.setMaxLength(200);
		box.setValue(get.get());
		box.setResponder(set);
		addWidget(box);
		return new Row(key, new El.Text(box));
	}

	/** Development: the tour moved on (or back) by d steps. */
	public void devTour(int d) {
		go(d);
	}

	/** Development: scrolled to f (0 top .. 1 bottom); whether there is anything to scroll. */
	public boolean devScroll(float f) {
		scroll = scrollTo = maxScroll() * f;
		return maxScroll() > 0;
	}

	/** Development: show section n; the first text field there (its control), or null. */
	public El.Text devSection(int n) {
		open = n;
		rebuildWidgets();
		for (El e : els) {
			if (e instanceof El.Text t) {
				return t;
			}
		}
		return null;
	}

	/** Laid out anew (a row shown or hidden). */
	void rebuild() {
		rebuildWidgets();
	}

	// ------------------------------------------------------------------ layout

	@Override
	protected void layout() {
		sections.clear();
		sections.addAll(build());
		steps.clear();
		for (int si = 0; si < sections.size(); si++) {
			steps.add(new int[] {si, -1});
			for (int ri = 0; ri < sections.get(si).rows().size(); ri++) {
				steps.add(new int[] {si, ri});
			}
		}
		if (tour) {
			tourStep = Math.clamp(tourStep, 0, steps.size() - 1);
			open = steps.get(tourStep)[0];
		}
		open = Math.clamp(open, 0, sections.size() - 1);
		pw = Math.min(width - 20, 470);
		ph = Math.min(height - 20, 300);
		px = (width - pw) / 2f;
		py = (height - ph) / 2f;
		float side = 112;
		float step = Math.min(19, (ph - 40 - 56) / sections.size()); // (under the tabs: the training and done buttons)
		for (int i = 0; i < sections.size(); i++) {
			int n = i;
			add(new El.Tab(t(sections.get(i).key()), () -> open == n, () -> {
				if (open != n) {
					open = n;
					scroll = scrollTo = 0;
					rebuildWidgets();
				}
			}), px + 8, py + 40 + i * step, side - 12, step - 2);
		}
		add(new El.Button(() -> I18n.get("gui.done"), El.Style.PRIMARY, this::onClose), px + 8, py + ph - 28, side - 12, 20);
		// the training: through every setting from the start (or out of it)
		add(new El.Button(() -> I18n.get(tour ? "laprace.tour.stop" : "laprace.tour.start"), El.Style.GHOST, () -> {
			if (tour) {
				endTour(false);
			} else {
				tour = true;
				tourStep = 0;
				scroll = scrollTo = 0;
				rebuildWidgets();
			}
		}), px + 8, py + ph - 50, side - 12, 18);
		listX = px + side + 8;
		listW = pw - side - 8 - 14;
		clipY0 = py + 40;
		clipY1 = py + ph - (tour ? 78 : 34);
		baseY.clear();
		rowEls.clear();
		float y = clipY0 + 2;
		for (Row r : sections.get(open).rows()) {
			El e = r.el();
			e.clip = true;
			float ch = e instanceof El.Toggle ? 14 : 18;
			float cw = e instanceof El.Toggle ? CTRL_W : e instanceof El.Button ? 90 : CTRL_W;
			add(e, listX + listW - cw - 6, y + (ROW - ch) / 2, cw, ch);
			baseY.add(y + (ROW - ch) / 2);
			rowEls.add(e);
			y += ROW;
		}
		// the tour's row in sight
		int[] st = step();
		if (st != null && st[1] >= 0) {
			float band = clipY1 - clipY0;
			scrollTo = Math.clamp(st[1] * ROW - (band - ROW) / 2, 0, maxScroll());
		}
	}

	private float maxScroll() {
		return Math.max(0, sections.get(open).rows().size() * ROW + 4 - (clipY1 - clipY0));
	}

	@Override
	protected void place() {
		scroll = Ui.ease(scroll, scrollTo);
		for (int i = 0; i < rowEls.size(); i++) {
			rowEls.get(i).y = baseY.get(i) - scroll;
		}
	}

	@Override
	public boolean mouseScrolled(double mx, double my, double dx, double dy) {
		if (mx >= listX && mx < listX + listW && my >= clipY0 && my < clipY1) {
			scrollTo = Math.clamp(scrollTo - (float) dy * ROW, 0, maxScroll());
			return true;
		}
		return super.mouseScrolled(mx, my, dx, dy);
	}

	// ------------------------------------------------------------------ drawing

	@Override
	protected void back(GuiGraphicsExtractor g, double mx, double my, double k) {
		Ui.card(g, px, py, pw, ph, k);
		// the side column, a shade darker
		g.fill(Math.round(px + 112), Math.round(py + 8), Math.round(px + 112) + 1, Math.round(py + ph - 8), Ui.LINE);
		Ui.title(g, I18n.get("laprace.ui.settings"), Labels.BOLD, 6.4, px + 12, py + 16, -1, Ui.FG, k);
		Section s = sections.get(open);
		Ui.title(g, t(s.key()), Labels.BOLD, 7, listX, py + 16, -1, Ui.FG, k);

		hoverKey = null;
		g.enableScissor(0, Math.round(clipY0), width, Math.round(clipY1));
		float y = clipY0 + 2 - scroll;
		int[] st = step();
		int ri = -1;
		for (Row r : s.rows()) {
			ri++;
			if (st != null && st[1] == ri) {
				// the tour's setting: lit up
				Ui.fill(g, listX - 4, y, listW + 4, ROW, 5, Ui.ACCENT & 0x00FFFFFF | 0x38000000, k);
				Ui.ring(g, listX - 4, y, listW + 4, ROW, 5, 0.8f, Ui.ACCENT, k);
			}
			if (r.el() != null && !fits(r.el().y, r.el().h)) {
				y += ROW;
				continue;
			}
			boolean hov = mx >= listX && mx < listX + listW && my >= y && my < y + ROW && my >= clipY0 && my < clipY1;
			if (hov) {
				hoverKey = r.key();
				Ui.fill(g, listX - 4, y, listW + 4, ROW, 5, Ui.CARD3 & 0x00FFFFFF | 0x90000000, k);
			}
			Ui.text(g, t(r.key()), Labels.UI, 4.4, listX + 4, y + (ROW - 4.4f) / 2, -1, hov ? Ui.FG : Ui.mix(Ui.FG, Ui.MUTED, 0.25f), k);
			y += ROW;
		}
		g.disableScissor();
		// a scroll bar when it does not all fit
		float max = maxScroll();
		if (max > 0) {
			float band = clipY1 - clipY0, bh = band * band / (band + max);
			Ui.fill(g, px + pw - 9, clipY0 + (band - bh) * scroll / max, 3, bh, 1.5f, Ui.CARD3, k);
		}
	}

	@Override
	protected void front(GuiGraphicsExtractor g, double mx, double my, double k) {
		int[] st = step();
		if (st != null) {
			tourPanel(g, st, k);
			return;
		}
		// what the setting under the mouse does
		String tip = hoverKey == null ? null : "laprace.config." + hoverKey + ".tip";
		if (hoverKey != null && hoverKey.equals("replace_boathud") && !BoatData.BOATHUD) {
			tip = "laprace.config.replace_boathud.missing";
		}
		float y0 = clipY1 + 4;
		g.fill(Math.round(listX), Math.round(y0) - 2, Math.round(listX + listW), Math.round(y0) - 1, Ui.LINE);
		if (tip != null && !I18n.get(tip).equals(tip)) {
			float y = y0 + 3;
			for (String line : wrap(I18n.get(tip), listW - 8, k)) {
				if (y > py + ph - 8) {
					break;
				}
				Ui.text(g, line, Labels.UI, 3.8, listX + 4, y, -1, Ui.MUTED, k);
				y += 6.5f;
			}
		}
	}

	/** Under the list in the tour: which step, the setting (or section), what it does, the keys. */
	private void tourPanel(GuiGraphicsExtractor g, int[] st, double k) {
		float y0 = clipY1 + 4, x = listX + 4, w = listW - 8;
		g.fill(Math.round(listX), Math.round(y0) - 2, Math.round(listX + listW), Math.round(y0) - 1, Ui.ACCENT);
		Section s = sections.get(st[0]);
		String name = st[1] < 0 ? t(s.key()) : t(s.rows().get(st[1]).key());
		String body = st[1] < 0 ? I18n.get("laprace.tour." + s.key()) : I18n.get("laprace.config." + s.rows().get(st[1]).key() + ".tip");
		String head = I18n.get("laprace.tour.kicker", tourStep + 1, steps.size()).toUpperCase(Locale.ROOT);
		Ui.text(g, head, Labels.BOLD, 3.4, x, y0 + 3, -1, Ui.ACCENT, k);
		Ui.text(g, name, Labels.BOLD, 5, x, y0 + 10, -1, Ui.FG, k);
		float y = y0 + 19;
		for (String line : wrap(body, w, k)) {
			if (y > py + ph - 16) {
				break;
			}
			Ui.text(g, line, Labels.UI, 3.8, x, y, -1, Ui.mix(Ui.FG, Ui.MUTED, 0.3f), k);
			y += 6.5f;
		}
		Ui.text(g, I18n.get("laprace.tour.keys"), Labels.UI, 3.4, listX + listW - 4, py + ph - 12, 1, Ui.MUTED, k);
	}

	@Override
	public boolean keyPressed(net.minecraft.client.input.KeyEvent e) {
		if (tour && !(getFocused() instanceof EditBox)) {
			switch (e.key()) {
				case com.mojang.blaze3d.platform.InputConstants.KEY_RIGHT, com.mojang.blaze3d.platform.InputConstants.KEY_RETURN,
						com.mojang.blaze3d.platform.InputConstants.KEY_NUMPADENTER -> {
					go(1);
					return true;
				}
				case com.mojang.blaze3d.platform.InputConstants.KEY_LEFT -> {
					go(-1);
					return true;
				}
				case com.mojang.blaze3d.platform.InputConstants.KEY_ESCAPE -> {
					endTour(false);
					return true;
				}
				default -> {
				}
			}
		}
		return super.keyPressed(e);
	}

	private static List<String> wrap(String s, float w, double k) {
		List<String> out = new ArrayList<>();
		StringBuilder line = new StringBuilder();
		for (String word : s.split(" ")) {
			String next = line.isEmpty() ? word : line + " " + word;
			if (!line.isEmpty() && Ui.width(next, Labels.UI, 3.8, k) > w) {
				out.add(line.toString());
				line = new StringBuilder(word);
			} else {
				line = new StringBuilder(next);
			}
		}
		if (!line.isEmpty()) {
			out.add(line.toString());
		}
		return out;
	}

	@Override
	public void onClose() {
		LapConfig.save();
		RaceSession session = RaceSession.INSTANCE;
		if (LapConfig.INSTANCE.sectors != oldSectors) {
			Track keep = session.track;
			session.setTrack(null);
			session.setTrack(keep);
		}
		minecraft.gui.setScreen(parent);
	}
}
