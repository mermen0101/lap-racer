package dev.laprace.replay;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.InputConstants;
import dev.laprace.LapRaceClient;
import dev.laprace.gfx.Labels;
import dev.laprace.ui.Ui;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The judges' replay window, over the world (no dimming: the picture is the point). Without a replay loaded it lists
 * the latest race's penalty cards to pick one; with one: the card on top, the cars on the left (click: follow, right
 * click: the second car whose inputs are shown), the inputs bottom right, the time line at the bottom with the card's
 * moment marked, the views and the speed under it. Keys: Space pause, arrows back/on 1 s (Shift 5 s), Up/Down speed,
 * 1-4 the views, Tab the next car, Backspace the list.
 */
public final class ReplayScreen extends Screen {
	/** A card from the server, or a replay saved as a file (config/laprace/replays/*.json: file set, id 0). */
	private record CardRow(long id, String name, String kind, int points, int lap, String status, java.nio.file.Path file) {
	}

	/** Replays saved as files: config/laprace/replays/*.json (shown first, to anyone with one). */
	public static List<java.nio.file.Path> files() {
		java.nio.file.Path dir = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("laprace").resolve("replays");
		try (var st = java.nio.file.Files.list(dir)) {
			return st.filter(f -> f.getFileName().toString().endsWith(".json")).sorted().toList();
		} catch (java.io.IOException e) {
			return List.of();
		}
	}

	private static List<CardRow> rows = List.of();
	/** The journal of refused messages (judges): one row, the newest first; a click opens its moment's replay. */
	private record SusRow(long id, long at, String name, String type, String reason, boolean race, int lap, long repeats) {
	}

	private static List<SusRow> susRows = List.of();
	private static volatile boolean susLoading;
	private static String susError;
	/** The third tab: the journal of refused messages. */
	private static boolean susTab;
	private final List<float[]> susHits = new ArrayList<>();
	private static volatile boolean rowsLoading;
	private static String rowsError;

	/** Race control (the judges): the tab shown, the server's view of the race under way, when it was asked. */
	private static boolean controlTab = true;
	/** The buttons drawn this frame: a decision on a card {x, y, w, h} -> what it does. */
	private final List<float[]> btnHits = new ArrayList<>();
	private final List<Runnable> btnDo = new ArrayList<>();
	private final float[][] tabHits = new float[3][];
	/** Judges: the right-hand column beside the live map (x, width); the map's hover; the car ringed on it. */
	private float colX, colW;
	private LiveMap.Hover mapHover = LiveMap.Hover.NONE;
	private String mapSelected;
	private float[] flagBtn;

	private final List<float[]> carHits = new ArrayList<>();
	private final List<float[]> rowHits = new ArrayList<>();
	private final float[][] viewHits = new float[4][];
	private float[] bar, playBtn, speedBar, listBtn;
	private boolean speedDrag;
	private boolean seeking, dragging;
	private double lastX, lastY;

	public ReplayScreen() {
		super(Component.translatable("laprace.replay.title"));
	}

	/** Opens the window (judges): the replay if one is loaded, else the cards to pick from. */
	public static void show(net.minecraft.client.Minecraft mc) {
		if (dev.laprace.net.Backend.admin()) {
			loadControl();
		}
		if (cardsWanted()) {
			loadRows();
		}
		Replay.open(mc);
		mc.gui.setScreen(new ReplayScreen());
	}

	private static boolean cardsWanted() {
		return Replay.cars.isEmpty();
	}

	private static void loadRows() {
		if (rowsLoading) {
			return;
		}
		List<CardRow> local = new ArrayList<>();
		for (java.nio.file.Path f : files()) {
			String n = f.getFileName().toString();
			local.add(new CardRow(0, n.substring(0, n.length() - 5), "file", 0, 0, "", f));
		}
		rows = local;
		rowsError = null;
		if (!dev.laprace.net.Backend.admin()) {
			return; // (the server's cards: judges only)
		}
		rowsLoading = true;
		java.util.concurrent.CompletableFuture.runAsync(() -> {
			try {
				byte[] b = dev.laprace.net.Backend.fetchSigned("/api/judge/penalties");
				JsonArray a = JsonParser.parseString(new String(b, StandardCharsets.UTF_8)).getAsJsonArray();
				List<CardRow> out = new ArrayList<>();
				for (JsonElement e : a) {
					JsonObject o = e.getAsJsonObject();
					out.add(new CardRow(o.get("id").getAsLong(), s(o, "name"), s(o, "kind"), i(o, "points"), i(o, "lap"), s(o, "status"), null));
				}
				java.util.Collections.reverse(out); // newest first
				List<CardRow> all = new ArrayList<>(local);
				all.addAll(out);
				rows = all;
			} catch (Exception e) {
				rowsError = e.getMessage();
				LapRaceClient.LOG.warn("judge cards: {}", e.toString());
			} finally {
				rowsLoading = false;
			}
		});
	}

	private static void loadSus() {
		if (susLoading || !dev.laprace.net.Backend.admin()) {
			return;
		}
		susLoading = true;
		susError = null;
		java.util.concurrent.CompletableFuture.runAsync(() -> {
			try {
				byte[] b = dev.laprace.net.Backend.fetchSigned("/api/judge/suspicious");
				List<SusRow> out = new ArrayList<>();
				for (JsonElement e : JsonParser.parseString(new String(b, StandardCharsets.UTF_8)).getAsJsonArray()) {
					JsonObject o = e.getAsJsonObject();
					out.add(new SusRow(o.get("id").getAsLong(), o.get("at").getAsLong(), s(o, "name"), s(o, "type"), s(o, "reason"),
							o.has("race") && !o.get("race").isJsonNull(), i(o, "lap"), o.has("repeats") ? o.get("repeats").getAsLong() : 0));
				}
				susRows = out;
			} catch (Exception e) {
				susError = e.getMessage();
				LapRaceClient.LOG.warn("judge journal: {}", e.toString());
			} finally {
				susLoading = false;
			}
		});
	}

	/** The journal tab (dev demo). */
	public static void tabSuspicious() {
		controlTab = false;
		susTab = true;
		loadSus();
	}

	/** The newest journal entry in a race (0: none) - for the dev demo. */
	public static long firstSusId() {
		for (SusRow r : susRows) {
			if (r.race()) {
				return r.id();
			}
		}
		return 0;
	}

	/** Which tab the window shows: race control or the cards (dev demo). */
	public static void tab(boolean race) {
		controlTab = race;
		susTab = false;
		if (!race) {
			loadRows();
		}
	}

	/** Race control: asked again at once (the shared feed, JudgeFeed). */
	private static void loadControl() {
		JudgeFeed.poke();
	}

	/** The cards asked again (a decision sent). */
	static void reloadCards() {
		net.minecraft.client.Minecraft.getInstance().execute(ReplayScreen::loadRows);
	}

	/** The newest card in the list (0: none yet) - for the dev demo. */
	public static long firstCardId() {
		for (CardRow r : rows) {
			if (r.file() == null) {
				return r.id();
			}
		}
		return 0;
	}

	private static String s(JsonObject o, String k) {
		return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
	}

	private static int i(JsonObject o, String k) {
		return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsInt() : 0;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
		// nothing: the world is the picture
	}

	@Override
	public void removed() {
		Replay.close(minecraft);
	}

	static String kindName(String kind) {
		String key = "laprace.pen." + kind;
		return net.minecraft.locale.Language.getInstance().has(key) ? I18n.get(key) : kind;
	}

	static String statusName(String st) {
		String key = "laprace.pen.status." + st;
		return net.minecraft.locale.Language.getInstance().has(key) ? I18n.get(key) : "";
	}

	/** Seconds from the card's moment: "−3,2 с" / "+1,0 с". */
	private static String rel(double ms) {
		double s = (ms - Replay.focusAt) / 1000.0;
		return (s < 0 ? "−" : "+") + String.format(Locale.ROOT, "%.1f", Math.abs(s)).replace('.', ',') + " с";
	}

	private static boolean in(float[] r, double x, double y) {
		return r != null && x >= r[0] && x < r[0] + r[2] && y >= r[1] && y < r[1] + r[3];
	}

	// ------------------------------------------------------------------ drawing

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
		Ui.sync();
		double k = minecraft.getWindow().getGuiScale();
		carHits.clear();
		rowHits.clear();
		susHits.clear();
		btnHits.clear();
		btnDo.clear();
		bar = playBtn = speedBar = listBtn = flagBtn = null;
		java.util.Arrays.fill(viewHits, null);
		java.util.Arrays.fill(tabHits, null);
		mapHover = LiveMap.Hover.NONE;
		if (Replay.cars.isEmpty()) {
			if (dev.laprace.net.Backend.admin()) {
				// the whole screen: the live map with the incidents on the left, race control / the cards on the right
				Ui.fill(g, 0, 0, width, height, 0, 0xE60A0B0D, k);
				float mapW = Math.max(160, width * 0.5f);
				colX = mapW + 14;
				colW = width - colX - 8;
				mapHover = LiveMap.draw(g, 6, 22, mapW, height - 28, k, mx, my, mapSelected, true);
				Ui.text(g, I18n.get("laprace.map.judge_hint"), Labels.UI, 3.4, 12, height - 9, -1, 0xFF6B7280, k);
				tabs(g, mx, my, k);
			} else {
				colW = Math.min(320, width - 32);
				colX = (width - colW) / 2;
			}
			if (controlTab && dev.laprace.net.Backend.admin()) {
				drawControl(g, mx, my, k);
			} else if (susTab && dev.laprace.net.Backend.admin()) {
				drawSus(g, mx, my, k);
			} else {
				drawList(g, mx, my, k);
			}
		} else {
			drawReplay(g, mx, my, k, partial);
		}
	}

	/** A small button: drawn, and what a click on it does. */
	private void button(GuiGraphicsExtractor g, String label, float x, float y, int base, int mx, int my, double k, Runnable does) {
		float w = (float) Ui.width(label, Labels.BOLD, 3.6, k) + 10;
		float[] r = {x, y, w, 12};
		Ui.fill(g, x, y, w, 12, 2, in(r, mx, my) ? Ui.mix(base, 0xFFFFFFFF, 0.25f) : base, k);
		Ui.text(g, label, Labels.BOLD, 3.6, x + w / 2, y + 4.2f, 0, 0xFFFFFFFF, k);
		btnHits.add(r);
		btnDo.add(does);
	}

	private static float bw(String label, double k) {
		return (float) Ui.width(label, Labels.BOLD, 3.6, k) + 10;
	}

	/** The tabs above the window: race control, the cards, the journal of refused messages. */
	private void tabs(GuiGraphicsExtractor g, int mx, int my, double k) {
		String[] names = {I18n.get("laprace.ctl.tab"), I18n.get("laprace.replay.cards"), I18n.get("laprace.replay.sus")};
		float total = -4;
		for (String n : names) {
			total += (float) Ui.width(n, Labels.BOLD, 4, k) + 16 + 4;
		}
		float tx = colX + (colW - total) / 2f;
		for (int i = 0; i < 3; i++) {
			float w = (float) Ui.width(names[i], Labels.BOLD, 4, k) + 16;
			tabHits[i] = new float[] {tx, 4, w, 13};
			boolean on = i == 0 ? controlTab : i == 2 ? !controlTab && susTab : !controlTab && !susTab;
			Ui.fill(g, tx, 4, w, 13, 3, on ? Ui.ACCENT : in(tabHits[i], mx, my) ? Ui.CARD3 : Ui.CARD, k);
			Ui.text(g, names[i], Labels.BOLD, 4, tx + w / 2, 8.5f, 0, on ? 0xFFFFFFFF : Ui.FG, k);
			tx += w + 4;
		}
	}

	/** The journal of refused messages: who, what, why, when; a row in a race opens the replay of its moment. */
	private void drawSus(GuiGraphicsExtractor g, int mx, int my, double k) {
		float w = colW, x = colX, y = 22;
		int n = Math.max(1, Math.min(susRows.size(), (int) ((height - 90) / 16)));
		float h = 46 + n * 16;
		Ui.card(g, x, y, w, h, k);
		Ui.title(g, I18n.get("laprace.replay.sus"), Labels.BOLD, 6, x + 12, y + 10, -1, Ui.FG, k);
		float ry = y + 34;
		String msg = Replay.loading != null || susLoading && susRows.isEmpty() ? I18n.get("laprace.replay.loading")
				: Replay.error != null ? I18n.get("laprace.replay.error", Replay.error)
				: susError != null && susRows.isEmpty() ? I18n.get("laprace.replay.error", susError)
				: susRows.isEmpty() ? I18n.get("laprace.replay.no_sus") : null;
		if (msg != null) {
			Ui.text(g, msg, Labels.UI, 4, x + 12, ry + 2, -1, Ui.MUTED, k);
			return;
		}
		long now = System.currentTimeMillis();
		for (int r = 0; r < n; r++) {
			SusRow c = susRows.get(r);
			float[] hit = {x + 6, ry - 3, w - 12, 15};
			susHits.add(hit);
			if (c.race() && in(hit, mx, my)) {
				Ui.fill(g, hit[0], hit[1], hit[2], hit[3], 2, Ui.CARD3, k);
			}
			int fg = c.race() ? Ui.FG : Ui.DIM;
			Ui.text(g, fit(c.name(), Labels.BOLD, 4, 74, k), Labels.BOLD, 4, x + 12, ry + 2, -1, fg, k);
			String when = c.race() ? ago(now - c.at()) : I18n.get("laprace.replay.sus_no_race");
			float whenW = (float) Ui.width(when, Labels.UI, 3.6, k);
			String what = susName(c.reason()) + (c.repeats() > 1 ? " ×" + c.repeats() : "") + " · " + c.type()
					+ (c.lap() > 0 ? " · " + I18n.get("laprace.replay.lap", c.lap()) : "");
			Ui.text(g, fit(what, Labels.UI, 4, w - 12 - whenW - 8 - 90, k), Labels.UI, 4, x + 90, ry + 2, -1, c.race() ? Ui.MUTED : Ui.DIM, k);
			Ui.text(g, when, Labels.UI, 3.6, x + w - 12, ry + 2, 1, Ui.DIM, k);
			ry += 16;
		}
	}

	/** A journal reason in words (its code if there are none). */
	public static String susName(String reason) {
		String key = "laprace.sus." + reason;
		return net.minecraft.locale.Language.getInstance().has(key) ? I18n.get(key) : reason;
	}

	/** The text cut to a width (with "…"). */
	private static String fit(String t, String font, double cap, double maxW, double k) {
		if (Ui.width(t, font, cap, k) <= maxW) {
			return t;
		}
		while (t.length() > 1 && Ui.width(t + "…", font, cap, k) > maxW) {
			t = t.substring(0, t.length() - 1);
		}
		return t + "…";
	}

	/** "5 мин" / "2 ч" / "3 дн." ago. */
	private static String ago(long ms) {
		long m = ms / 60000;
		return m < 60 ? I18n.get("laprace.replay.ago_min", Math.max(0, m)) : m < 60 * 48 ? I18n.get("laprace.replay.ago_h", m / 60)
				: I18n.get("laprace.replay.ago_d", m / 1440);
	}

	private static String js(JsonObject o, String key) {
		return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : null;
	}

	private static String clock(long ms) {
		long s = Math.max(0, ms / 1000);
		return s / 60 + ":" + String.format(Locale.ROOT, "%02d", s % 60);
	}

	private static String tr(String key, Object... a) {
		return net.minecraft.locale.Language.getInstance().has(key) ? I18n.get(key, a) : null;
	}

	/**
	 * Race control: every car of the race under way (place, laps, penalty points of this race, appeals waiting, engine
	 * damage, a failure on now, in the box, gone from the game), the red flag (out: the button to go on) and the race's
	 * protocol.
	 */
	private void drawControl(GuiGraphicsExtractor g, int mx, int my, double k) {
		JsonObject c = JudgeFeed.data();
		float w = colW, x = colX, y = 22;
		JsonObject race = c != null && c.has("race") && c.get("race").isJsonObject() ? c.getAsJsonObject("race") : null;
		JsonArray ds = race != null ? race.getAsJsonArray("drivers") : new JsonArray();
		JsonArray ev = c != null && c.has("events") ? c.getAsJsonArray("events") : new JsonArray();
		int nEv = Math.min(ev.size(), 6);
		JsonObject black = race != null && race.has("black") && race.get("black").isJsonObject() ? race.getAsJsonObject("black") : null;
		float h = 50 + Math.max(1, ds.size()) * 24 + (nEv > 0 ? 16 + nEv * 10 : 0) + (race != null ? 22 : 0) + (black != null ? 44 : 0);
		h = Math.min(h, height - y - 6);
		Ui.card(g, x, y, w, h, k);
		if (race == null) {
			Ui.title(g, I18n.get("laprace.ctl.tab"), Labels.BOLD, 6, x + 12, y + 10, -1, Ui.FG, k);
			String msg = c == null ? (JudgeFeed.error() != null ? I18n.get("laprace.replay.error", JudgeFeed.error()) : I18n.get("laprace.replay.loading")) : I18n.get("laprace.ctl.none");
			Ui.text(g, msg, Labels.UI, 4, x + 12, y + 32, -1, Ui.MUTED, k);
			return;
		}
		boolean red = race.has("red") && race.get("red").getAsBoolean();
		String status = js(race, "status");
		String st = tr("laprace.ctl.status." + status);
		String head = dev.laprace.Track.displayName(js(race, "track")) + " · " + (st != null ? st : status);
		Ui.title(g, head, Labels.BOLD, 6, x + 12, y + 10, -1, Ui.FG, k);
		if (red) {
			long since = race.has("redFor") ? race.get("redFor").getAsLong() + (System.currentTimeMillis() - (c.has("gotAt") ? c.get("gotAt").getAsLong() : System.currentTimeMillis())) : 0;
			Ui.text(g, I18n.get("laprace.ctl.red_for", clock(since)), Labels.BOLD, 4, x + w - 12, y + 12, 1, 0xFFFF4A40, k);
		}
		// the columns
		float ry = y + 30;
		float cPos = x + 12, cName = x + 26, cLaps = x + w * 0.42f, cPts = x + w * 0.54f, cDmg = x + w * 0.7f, cState = x + 26;
		Ui.text(g, I18n.get("laprace.ctl.col.laps"), Labels.UI, 3.4, cLaps, ry, -1, Ui.DIM, k);
		Ui.text(g, I18n.get("laprace.ctl.col.points"), Labels.UI, 3.4, cPts, ry, -1, Ui.DIM, k);
		Ui.text(g, I18n.get("laprace.ctl.col.dmg"), Labels.UI, 3.4, cDmg, ry, -1, Ui.DIM, k);
		ry += 10;
		for (var e : ds) {
			JsonObject d = e.getAsJsonObject();
			if (ry > y + h - 40) {
				break;
			}
			String out = js(d, "out");
			int col = out != null ? Ui.DIM : Ui.FG;
			Ui.text(g, String.valueOf(d.get("pos").getAsInt()), Labels.BOLD, 4, cPos, ry, -1, col, k);
			Ui.text(g, d.get("name").getAsString(), Labels.BOLD, 4, cName, ry, -1, col, k);
			Ui.text(g, String.valueOf(d.get("laps").getAsInt()), Labels.UI, 4, cLaps, ry, -1, col, k);
			int pts = d.has("points") ? d.get("points").getAsInt() : 0;
			int ap = d.has("appeals") ? d.get("appeals").getAsInt() : 0;
			Ui.text(g, (pts > 0 ? "+" + pts : "0") + (ap > 0 ? " · " + I18n.get("laprace.judge.ap_short") + " " + ap : ""), Labels.UI, 4, cPts, ry, -1, ap > 0 ? Ui.GOLD : pts > 0 ? 0xFFFF8A60 : col, k);
			double dmg = d.has("dmg") ? d.get("dmg").getAsDouble() : 0;
			Ui.text(g, dmg > 0 ? String.format(Locale.ROOT, "%.1f %%", dmg).replace('.', ',') : "—", Labels.UI, 4, cDmg, ry, -1, dmg >= 5 ? 0xFFFF8A60 : col, k);
			// the state: out, gone from the game, a failure, in the box
			List<String> tags = new ArrayList<>();
			int tagCol = Ui.MUTED;
			if (out != null) {
				tags.add(I18n.get("left".equals(out) ? "laprace.ctl.left" : "executed".equals(out) ? "laprace.ctl.executed" : "laprace.ctl.killed"));
			} else {
				if (d.has("offline")) {
					tags.add(I18n.get("laprace.ctl.offline", d.get("offline").getAsInt()));
					tagCol = 0xFFFF4A40;
				}
				String f = js(d, "fault");
				if (f != null) {
					tags.add(I18n.get("laprace.ctl.fault." + f));
					tagCol = tagCol == Ui.MUTED ? Ui.GOLD : tagCol;
				}
				if (d.has("stop") && d.get("stop").getAsBoolean()) {
					tags.add(I18n.get("laprace.ctl.stop"));
				}
				if (d.get("finished").getAsBoolean()) {
					tags.add(I18n.get("laprace.ctl.finished"));
				}
				if (d.has("penSec")) {
					tags.add("+" + d.get("penSec").getAsInt() + " " + I18n.get("laprace.map.sec_short"));
					tagCol = tagCol == Ui.MUTED ? 0xFFFF8A60 : tagCol;
				}
				if (d.has("dt")) {
					tags.add(I18n.get("laprace.map.dt", d.get("dt").getAsInt()));
					tagCol = tagCol == Ui.MUTED ? 0xFFFF8A60 : tagCol;
				}
			}
			Ui.text(g, String.join(" · ", tags), Labels.UI, 3.6, cState, ry + 11, -1, tagCol, k);
			// by hand (the judges): points +5 / +10; seconds +5 / +10; a drive-through
			if (out == null) {
				String uuid = d.get("uuid").getAsString();
				String s5 = "+5 " + I18n.get("laprace.map.sec_short"), s10 = "+10 " + I18n.get("laprace.map.sec_short");
				String[] ls = {"+5", "+10", s5, s10, "DT"};
				Runnable[] dos = {() -> JudgeFeed.give(uuid, 5), () -> JudgeFeed.give(uuid, 10), () -> JudgeFeed.time(uuid, 5), () -> JudgeFeed.time(uuid, 10),
						() -> JudgeFeed.driveThrough(uuid)};
				int[] cols = {0xFF8A3A1E, 0xFF8A3A1E, 0xFF2D4F86, 0xFF2D4F86, 0xFF2D4F86};
				float bx = x + w - 10;
				for (int b = ls.length - 1; b >= 0; b--) {
					bx -= bw(ls[b], k) + (b == ls.length - 1 ? 0 : 3);
					button(g, ls[b], bx, ry + 8, cols[b], mx, my, k, dos[b]);
				}
				// 500 all-time points: the black flag (a public execution); none while one is on
				int all = d.has("allTime") ? d.get("allTime").getAsInt() : 0;
				if (all >= 500 && black == null && "running".equals(status)) {
					String lb = I18n.get("laprace.ctl.black_btn", all);
					bx -= bw(lb, k) + 6;
					button(g, lb, bx, ry + 8, 0xFF16161A, mx, my, k, () -> {
						dev.laprace.ServerRace.black(uuid);
						JudgeFeed.poke();
					});
				}
			}
			ry += 24;
		}
		// the black flag on: whom, the votes so far; the judge pulls the lever in the world, then says it is held
		if (black != null) {
			ry += 4;
			Ui.fill(g, x + 8, ry - 3, w - 16, 38, 4, 0xFF101014, k);
			Ui.text(g, I18n.get("laprace.ctl.black_on", js(black, "name")), Labels.BOLD, 4.4, x + 14, ry + 2, -1, 0xFFFFFFFF, k);
			JsonObject vs = black.getAsJsonObject("votes");
			List<String> parts = new ArrayList<>();
			for (String way : new String[] {"zombie", "lava", "tnt"}) {
				parts.add(I18n.get("laprace.vote." + way) + " " + (vs.has(way) ? vs.get(way).getAsInt() : 0));
			}
			int voted = black.getAsJsonArray("voted").size(), voters = black.getAsJsonArray("voters").size();
			Ui.text(g, String.join(" · ", parts) + "   " + I18n.get("laprace.ctl.black_voted", voted, voters), Labels.UI, 3.8, x + 14, ry + 13, -1, 0xFFD8D8D8, k);
			String done = I18n.get("laprace.ctl.black_done"), off = I18n.get("laprace.ctl.black_cancel");
			float bx = x + 14;
			button(g, done, bx, ry + 22, 0xFF8A1E1E, mx, my, k, () -> {
				dev.laprace.ServerRace.simple("black-done");
				JudgeFeed.poke();
			});
			bx += bw(done, k) + 4;
			button(g, off, bx, ry + 22, 0xFF3A3A44, mx, my, k, () -> {
				dev.laprace.ServerRace.simple("black-cancel");
				JudgeFeed.poke();
			});
			Ui.text(g, I18n.get("laprace.ctl.black_hint"), Labels.UI, 3.4, bx + bw(off, k) + 8, ry + 26, -1, Ui.MUTED, k);
			ry += 40;
		}
		// the flag button
		ry += 4;
		boolean canRed = "running".equals(status) && !red;
		if (black == null && (red || canRed)) {
			String label = I18n.get(red ? "laprace.ctl.resume" : "laprace.ctl.red");
			float bw = (float) Ui.width(label, Labels.BOLD, 4.4, k) + 24;
			flagBtn = new float[] {x + 12, ry, bw, 16};
			int base = red ? Ui.GREEN : 0xFFD8231E;
			Ui.fill(g, flagBtn[0], ry, bw, 16, 3, in(flagBtn, mx, my) ? Ui.mix(base, 0xFFFFFFFF, 0.2f) : base, k);
			Ui.text(g, label, Labels.BOLD, 4.4, flagBtn[0] + bw / 2, ry + 5.5f, 0, 0xFFFFFFFF, k);
			Ui.text(g, I18n.get(red ? "laprace.ctl.resume_hint" : "laprace.ctl.red_hint"), Labels.UI, 3.6, x + 20 + bw, ry + 6, -1, Ui.MUTED, k);
		}
		if (black != null) {
			flagBtn = null; // (no restart until the execution is held or called off)
		}
		ry += 22;
		// the protocol, newest last
		if (nEv > 0) {
			Ui.text(g, I18n.get("laprace.ctl.events"), Labels.BOLD, 3.8, x + 12, ry, -1, Ui.MUTED, k);
			ry += 11;
			for (int i = ev.size() - nEv; i < ev.size(); i++) {
				JsonObject o = ev.get(i).getAsJsonObject();
				String kind = js(o, "kind");
				String name = tr("laprace.ev." + kind);
				java.time.LocalTime at = java.time.Instant.ofEpochMilli(o.get("at").getAsLong()).atZone(java.time.ZoneId.systemDefault()).toLocalTime();
				String line = String.format(Locale.ROOT, "%02d:%02d:%02d", at.getHour(), at.getMinute(), at.getSecond()) + "  "
						+ (js(o, "name") != null ? js(o, "name") + " · " : "") + (name != null ? name : kind);
				Ui.text(g, line, Labels.UI, 3.6, x + 12, ry, -1, "red".equals(kind) ? 0xFFFF4A40 : "black".equals(kind) || "executed".equals(kind) ? 0xFFB0B0B8 : Ui.FG, k);
				ry += 10;
			}
		}
	}

	/** No replay yet: the cards of the latest race. */
	private void drawList(GuiGraphicsExtractor g, int mx, int my, double k) {
		boolean judge = dev.laprace.net.Backend.admin();
		float w = colW, x = colX, y = 22;
		int n = Math.max(1, Math.min(rows.size(), (int) ((height - 90) / 16)));
		float h = 46 + n * 16;
		Ui.card(g, x, y, w, h, k);
		Ui.title(g, I18n.get("laprace.replay.cards"), Labels.BOLD, 6, x + 12, y + 10, -1, Ui.FG, k);
		float ry = y + 34;
		String msg = Replay.loading != null || rowsLoading ? I18n.get("laprace.replay.loading")
				: Replay.error != null ? I18n.get("laprace.replay.error", Replay.error)
				: rowsError != null && rows.isEmpty() ? I18n.get("laprace.replay.error", rowsError)
				: rows.isEmpty() ? I18n.get("laprace.replay.no_cards") : null;
		if (msg != null) {
			Ui.text(g, msg, Labels.UI, 4, x + 12, ry + 2, -1, Ui.MUTED, k);
			return;
		}
		for (int r = 0; r < n; r++) {
			CardRow c = rows.get(r);
			// the decisions on a card of the server: keep / cancel, points down / up
			float btnX = x + w - 12;
			boolean decides = judge && c.file() == null && c.points() >= 0 && !"info".equals(c.status());
			if (decides) {
				long id = c.id();
				int pts = c.points();
				String[] ls = {I18n.get("laprace.judge.keep"), I18n.get("laprace.judge.cancel"), "−5", "+5"};
				float bx = btnX;
				float[] xs = new float[4];
				for (int b = 3; b >= 0; b--) {
					bx -= bw(ls[b], k) + (b == 3 ? 0 : 3);
					xs[b] = bx;
				}
				button(g, ls[0], xs[0], ry - 1, "upheld".equals(c.status()) ? 0xFF2E7D3A : 0xFF3A4048, mx, my, k, () -> JudgeFeed.decide(id, "upheld"));
				button(g, ls[1], xs[1], ry - 1, "cancelled".equals(c.status()) ? 0xFF8A2A24 : 0xFF3A4048, mx, my, k, () -> JudgeFeed.decide(id, "cancelled"));
				button(g, ls[2], xs[2], ry - 1, 0xFF3A4048, mx, my, k, () -> JudgeFeed.points(id, pts - 5));
				button(g, ls[3], xs[3], ry - 1, 0xFF3A4048, mx, my, k, () -> JudgeFeed.points(id, pts + 5));
				btnX = xs[0] - 8;
			}
			float[] hit = {x + 6, ry - 3, btnX - x - 6, 15};
			rowHits.add(hit);
			if (in(hit, mx, my)) {
				Ui.fill(g, hit[0], hit[1], hit[2], hit[3], 2, Ui.CARD3, k);
			}
			Ui.text(g, c.name(), Labels.BOLD, 4, x + 12, ry + 2, -1, Ui.FG, k);
			Ui.text(g, c.file() != null ? I18n.get("laprace.replay.file") : kindName(c.kind()) + (c.lap() > 0 ? " · " + I18n.get("laprace.replay.lap", c.lap()) : ""), Labels.UI, 4, x + 110, ry + 2, -1, Ui.MUTED, k);
			String right = (c.points() > 0 ? "+" + c.points() + "  " : "") + statusName(c.status());
			Ui.text(g, right, Labels.UI, 4, btnX, ry + 2, 1, "appealed".equals(c.status()) ? Ui.GOLD : Ui.MUTED, k);
			ry += 16;
		}
	}

	/**
	 * The decisions over a replay of a card (the judges): keep / cancel, its points −5 / +5 (the card as the server has
	 * it now), and for its driver seconds +5 / +10 or a drive-through (while the race is on). The bottom of the card.
	 */
	private float decisions(GuiGraphicsExtractor g, Replay.Card c, float x, float y, int mx, int my, double k) {
		String status = c.status();
		int pts = c.points();
		for (var e : JudgeFeed.cards()) {
			JsonObject o = e.getAsJsonObject();
			if (o.has("id") && o.get("id").getAsLong() == c.id()) {
				status = js(o, "status");
				pts = o.has("points") ? o.get("points").getAsInt() : pts;
			}
		}
		String uuid = null;
		JsonObject race = JudgeFeed.race();
		if (race != null && race.has("drivers")) {
			for (var e : race.getAsJsonArray("drivers")) {
				JsonObject d = e.getAsJsonObject();
				if (d.get("name").getAsString().equalsIgnoreCase(c.name()) && !d.has("out")) {
					uuid = d.get("uuid").getAsString();
				}
			}
		}
		long id = c.id();
		int p0 = pts;
		String sec = I18n.get("laprace.map.sec_short");
		String[] ls = {I18n.get("laprace.judge.keep"), I18n.get("laprace.judge.cancel"), "−5", "+5"};
		float w = 0;
		for (String l : ls) {
			w += bw(l, k) + 3;
		}
		String[] ts = {"+5 " + sec, "+10 " + sec, "DT"};
		float w2 = 0;
		for (String l : ts) {
			w2 += bw(l, k) + 3;
		}
		float cw = Math.max(Math.max(w, w2), (float) Ui.width(I18n.get("laprace.judge.decide_time"), Labels.UI, 3.4, k)) + 20;
		float h = uuid != null ? 50 : 30;
		Ui.card(g, x, y, cw, h, k);
		Ui.text(g, I18n.get("laprace.judge.decide") + " · " + (pts > 0 ? "+" + pts + " · " : "") + statusName(status), Labels.BOLD, 3.6, x + 10, y + 6, -1,
				"cancelled".equals(status) ? 0xFFFF8A60 : "upheld".equals(status) ? 0xFF6BD07A : Ui.MUTED, k);
		float bx = x + 10, by = y + 15;
		String st = status;
		button(g, ls[0], bx, by, "upheld".equals(st) ? 0xFF2E7D3A : 0xFF3A4048, mx, my, k, () -> JudgeFeed.decide(id, "upheld"));
		bx += bw(ls[0], k) + 3;
		button(g, ls[1], bx, by, "cancelled".equals(st) ? 0xFF8A2A24 : 0xFF3A4048, mx, my, k, () -> JudgeFeed.decide(id, "cancelled"));
		bx += bw(ls[1], k) + 3;
		button(g, ls[2], bx, by, 0xFF3A4048, mx, my, k, () -> JudgeFeed.points(id, p0 - 5));
		bx += bw(ls[2], k) + 3;
		button(g, ls[3], bx, by, 0xFF3A4048, mx, my, k, () -> JudgeFeed.points(id, p0 + 5));
		if (uuid != null) {
			String u = uuid;
			Ui.text(g, I18n.get("laprace.judge.decide_time"), Labels.UI, 3.4, x + 10, by + 17, -1, Ui.DIM, k);
			bx = x + 10;
			Runnable[] dos = {() -> JudgeFeed.time(u, 5), () -> JudgeFeed.time(u, 10), () -> JudgeFeed.driveThrough(u)};
			for (int i = 0; i < ts.length; i++) {
				button(g, ts[i], bx, by + 23, 0xFF2D4F86, mx, my, k, dos[i]);
				bx += bw(ts[i], k) + 3;
			}
		}
		return y + h;
	}

	private void drawReplay(GuiGraphicsExtractor g, int mx, int my, double k, float partial) {
		double now = Replay.frameTime(partial);
		nameChips(g, now, partial, k);
		// the card, top left
		Replay.Card c = Replay.card;
		float x = 10, y = 10;
		String head = c != null ? c.name() + " · " + kindName(c.kind()) + (c.points() > 0 ? " · +" + c.points() : "") : I18n.get("laprace.replay.title");
		String sub = "";
		if (c != null) {
			// the lap, the status, the detail: those there are, between dots
			List<String> parts = new ArrayList<>();
			if (c.lap() > 0) {
				parts.add(I18n.get("laprace.replay.lap", c.lap()));
			}
			if (!statusName(c.status()).isEmpty()) {
				parts.add(statusName(c.status()));
			}
			if (c.detail() != null && !c.detail().isEmpty()) {
				parts.add("sus".equals(c.kind()) ? susName(c.detail()) : c.detail());
			}
			sub = String.join(" · ", parts);
		}
		double hw = Math.max(Ui.width(head, Labels.BOLD, 5, k), Ui.width(sub, Labels.UI, 3.8, k)) + 24;
		Ui.card(g, x, y, (float) hw, sub.isEmpty() ? 22 : 32, k);
		Ui.text(g, head, Labels.BOLD, 5, x + 12, y + 8, -1, Ui.FG, k);
		if (!sub.isEmpty()) {
			Ui.text(g, sub, Labels.UI, 3.8, x + 12, y + 20, -1, Ui.MUTED, k);
		}

		// the judges' decisions on the card watched: keep / cancel, its points; time penalties for its driver
		float ly = y + 42, lw = 130;
		if (c != null && c.id() > 0 && dev.laprace.net.Backend.admin()) {
			ly = decisions(g, c, x, y + 36, mx, my, k) + 6;
		}
		// the cars, left
		int shown = Math.min(Replay.cars.size(), (int) ((height - ly - 80) / 13));
		Ui.card(g, x, ly, lw, 14 + shown * 13, k);
		for (int i = 0; i < shown; i++) {
			Replay.Car car = Replay.cars.get(i);
			Replay.Pt p = Replay.at(car, now);
			float ry = ly + 7 + i * 13;
			float[] hit = {x + 3, ry - 2, lw - 6, 13};
			carHits.add(hit);
			int col = i == Replay.follow ? Ui.ACCENT : i == Replay.second ? Ui.GOLD : 0;
			if (col != 0) {
				Ui.fill(g, x + 4, ry, 2.5f, 9, 1, col, k);
			} else if (in(hit, mx, my)) {
				Ui.fill(g, hit[0], hit[1], hit[2], hit[3], 2, Ui.CARD3, k);
			}
			Ui.text(g, car.name(), i == Replay.follow ? Labels.BOLD : Labels.UI, 3.8, x + 10, ry + 2, -1, p == null ? Ui.DIM : Ui.FG, k);
			Ui.text(g, p == null ? "—" : Math.round(p.speed() * 3.6) + "", Labels.UI, 3.8, x + lw - 8, ry + 2, 1, Ui.MUTED, k);
		}

		// the inputs, bottom right: the followed car and the second
		float iw = 170, ih = 30;
		float iy = height - 72 - ih * (Replay.second >= 0 ? 2 : 1) - 4;
		inputs(g, Replay.cars.get(Replay.follow), now, width - iw - 10, iy, iw, ih, Ui.ACCENT, k);
		if (Replay.second >= 0) {
			inputs(g, Replay.cars.get(Replay.second), now, width - iw - 10, iy + ih + 4, iw, ih, Ui.GOLD, k);
		}

		// the time line and the buttons, bottom
		float bx = 10, bw = width - 20, by = height - 64;
		Ui.card(g, bx, by, bw, 56, k);
		float tx = bx + 12, tw = bw - 24, ty = by + 10;
		bar = new float[] {tx, ty - 4, tw, 12};
		Ui.fill(g, tx, ty, tw, 4, 2, Ui.CARD3, k);
		float f = Replay.length <= 0 ? 0 : (float) (now / Replay.length);
		Ui.fill(g, tx, ty, tw * f, 4, 2, Ui.FG, k);
		if (Replay.card != null) {
			float fx = tx + tw * Replay.focusAt / Math.max(1, Replay.length);
			Ui.fill(g, fx - 1, ty - 3, 2, 10, 1, Ui.ACCENT, k);
		}
		Ui.dot(g, tx + tw * f, ty + 2, 3.5f, Ui.FG, k);
		float rowY = by + 24;
		playBtn = button(g, Replay.playing ? I18n.get("laprace.replay.pause") : I18n.get("laprace.replay.play"), tx, rowY, mx, my, false, k);
		// the speed: a slider, x0.1..x4 on a log scale (x1 in its middle-ish), its value beside it
		float sx = playBtn[0] + playBtn[2] + 10, sw = 90;
		speedBar = new float[] {sx, rowY, sw, 13};
		Ui.fill(g, sx, rowY + 5.5f, sw, 2, 1, Ui.CARD3, k);
		float sf = speedFrac(Replay.speed);
		Ui.fill(g, sx, rowY + 5.5f, sw * sf, 2, 1, Ui.FG, k);
		float onePos = sx + sw * speedFrac(1f);
		Ui.fill(g, onePos - 0.5f, rowY + 3, 1, 7, 0.5f, Ui.MUTED, k);
		Ui.dot(g, sx + sw * sf, rowY + 6.5f, 3.5f, in(speedBar, mx, my) || speedDrag ? Ui.ACCENT_HI : Ui.FG, k);
		String sp = "×" + fmtSpeed(Replay.speed);
		Ui.text(g, sp, Labels.BOLD, 3.8, sx + sw + 6, rowY + 4.4f, -1, Ui.FG, k);
		float vx = sx + sw + 6 + (float) Ui.width("×0,00", Labels.BOLD, 3.8, k) + 12;
		String[] views = {"laprace.replay.view.chase", "laprace.replay.view.tv", "laprace.replay.view.top", "laprace.replay.view.free"};
		for (int v = 0; v < 4; v++) {
			viewHits[v] = button(g, (v + 1) + " " + I18n.get(views[v]), vx, rowY, mx, my, Replay.view.ordinal() == v, k);
			vx = viewHits[v][0] + viewHits[v][2] + 4;
		}
		listBtn = button(g, I18n.get("laprace.replay.list"), vx + 10, rowY, mx, my, false, k);
		Ui.text(g, (Replay.card != null ? rel(now) : String.format(Locale.ROOT, "%.1f с", now / 1000).replace('.', ',')), Labels.BOLD, 4.2,
				tx + tw, rowY + 3, 1, Ui.FG, k);
		String hint = Replay.view == Replay.View.FREE ? I18n.get("laprace.replay.hint_free") : I18n.get("laprace.replay.hint");
		Ui.text(g, hint, Labels.UI, 3.4, tx, by + 45, -1, Ui.MUTED, k);
		if (Replay.loading != null) {
			Ui.text(g, I18n.get("laprace.replay.loading"), Labels.UI, 4, width / 2f, 16, 0, Ui.FG, k);
		} else if (ChunkSwap.missing() > 0) {
			// far from us and never seen here: no map to show round the cars
			String m = I18n.get("laprace.replay.no_map");
			float mw = (float) Ui.width(m, Labels.BOLD, 4, k) + 20;
			Ui.fill(g, width / 2f - mw / 2, 12, mw, 14, 3, 0xE0201010, k);
			Ui.text(g, m, Labels.BOLD, 4, width / 2f, 17, 0, Ui.GOLD, k);
		}
	}

	/**
	 * The drivers' names over their cars (the cars all look alike): projected with the camera this frame - red the
	 * followed one, gold the second, the rest grey.
	 */
	private void nameChips(GuiGraphicsExtractor g, double now, float partial, double k) {
		// the replay's own camera at this frame's time (the world's camera was set at another moment of the frame: the
		// names slid off the cars at speed)
		var cam = minecraft.gameRenderer.mainCamera();
		double[] c = Replay.camera(partial);
		if (c == null) {
			return;
		}
		net.minecraft.world.phys.Vec3 cp = new net.minecraft.world.phys.Vec3(c[0], c[1], c[2]);
		double yaw = Math.toRadians(c[3]), pitch = Math.toRadians(c[4]);
		double fx = -Math.sin(yaw) * Math.cos(pitch), fy = -Math.sin(pitch), fz = Math.cos(yaw) * Math.cos(pitch);
		double rx = -Math.cos(yaw), rz = -Math.sin(yaw);
		double ux = -rz * fy, uy = rz * fx - rx * fz, uz = rx * fy; // right x forward
		double f = (height / 2.0) / Math.tan(Math.toRadians(cam.getFov()) / 2);
		for (int i = 0; i < Replay.cars.size(); i++) {
			Replay.Pt p = Replay.at(Replay.cars.get(i), now);
			if (p == null) {
				continue;
			}
			net.minecraft.world.phys.Vec3 bp = new net.minecraft.world.phys.Vec3(p.x(), Replay.y(p), p.z());
			double dx = bp.x - cp.x, dy = bp.y + 1.7 - cp.y, dz = bp.z - cp.z;
			double z = dx * fx + dy * fy + dz * fz;
			if (z < 0.5) {
				continue;
			}
			float sx = (float) (width / 2.0 + (dx * rx + dz * rz) / z * f), sy = (float) (height / 2.0 - (dx * ux + dy * uy + dz * uz) / z * f);
			if (sx < -50 || sx > width + 50 || sy < -20 || sy > height + 20) {
				continue;
			}
			String name = Replay.cars.get(i).name();
			int col = i == Replay.follow ? Ui.ACCENT : i == Replay.second ? Ui.GOLD : 0xCC2A2E35;
			float w = (float) Ui.width(name, Labels.BOLD, 3.6, k) + 10;
			Ui.fill(g, sx - w / 2, sy - 11, w, 10, 2.5f, col, k);
			Ui.fill(g, sx - 1, sy - 1, 2, 3, 0.5f, col, k);
			Ui.text(g, name, Labels.BOLD, 3.6, sx, sy - 7.6f, 0, i == Replay.second ? 0xFF15171A : 0xFFFFFFFF, k);
		}
	}

	private static String fmtSpeed(float s) {
		String t = String.format(Locale.ROOT, s < 1 ? "%.2f" : "%.1f", s);
		t = t.contains(".") ? t.replaceAll("0+$", "").replaceAll("[.]$", "") : t;
		return t.replace('.', ',');
	}

	private static float speedFrac(float v) {
		return (float) (Math.log(v / Replay.MIN_SPEED) / Math.log(Replay.MAX_SPEED / Replay.MIN_SPEED));
	}

	private void speedTo(double x) {
		double f = Math.clamp((x - speedBar[0]) / speedBar[2], 0, 1);
		float v = (float) (Replay.MIN_SPEED * Math.pow(Replay.MAX_SPEED / Replay.MIN_SPEED, f));
		Replay.speed = Math.abs(v - 1) < 0.06f ? 1f : Math.round(v * 100) / 100f; // (snaps to x1)
	}

	private float[] button(GuiGraphicsExtractor g, String label, float x, float y, int mx, int my, boolean on, double k) {
		float w = (float) Ui.width(label, Labels.BOLD, 3.8, k) + 14, h = 13;
		float[] r = {x, y, w, h};
		Ui.fill(g, x, y, w, h, 2.5f, on ? Ui.ACCENT : in(r, mx, my) ? Ui.CARD3 : Ui.CARD2, k);
		Ui.text(g, label, Labels.BOLD, 3.8, x + w / 2, y + 4.4f, 0, Ui.FG, k);
		return r;
	}

	/** One car's inputs: name, speed, gear, and throttle / brake over the last 3 s (a strip of ticks, now on the right). */
	private void inputs(GuiGraphicsExtractor g, Replay.Car car, double now, float x, float y, float w, float h, int tag, double k) {
		Ui.card(g, x, y, w, h, k);
		Ui.fill(g, x + 4, y + 5, 2.5f, h - 10, 1, tag, k);
		Replay.Pt p = Replay.at(car, now);
		Ui.text(g, car.name(), Labels.BOLD, 3.8, x + 11, y + 6, -1, Ui.FG, k);
		String sp = p == null ? "—" : Math.round(p.speed() * 3.6) + " " + I18n.get("laprace.replay.kmh") + "  " + (p.gear() == 0 ? "N" : p.gear());
		Ui.text(g, sp, Labels.BOLD, 3.8, x + w - 8, y + 6, 1, Ui.FG, k);
		int cells = 30;
		float cw = (w - 52) / cells, sx = x + 44;
		Ui.text(g, I18n.get("laprace.replay.throttle"), Labels.UI, 3.2, x + 11, y + 16, -1, Ui.MUTED, k);
		Ui.text(g, I18n.get("laprace.replay.brake"), Labels.UI, 3.2, x + 11, y + 23, -1, Ui.MUTED, k);
		for (int i = 0; i < cells; i++) {
			double t = now - (cells - 1 - i) * 100.0;
			Replay.Pt q = Replay.at(car, t);
			float cx = sx + i * cw;
			Ui.fill(g, cx, y + 15, cw - 0.6f, 4, 0.5f, q != null && q.throttle() ? Ui.GREEN : Ui.CARD3, k);
			Ui.fill(g, cx, y + 22, cw - 0.6f, 4, 0.5f, q != null && q.brake() ? Ui.ACCENT : Ui.CARD3, k);
		}
	}

	// ------------------------------------------------------------------ input

	@Override
	public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
		double x = e.x(), y = e.y();
		lastX = x;
		lastY = y;
		for (int b = 0; b < btnHits.size(); b++) {
			if (in(btnHits.get(b), x, y)) {
				btnDo.get(b).run(); // (the list's decisions, race control, the decisions over a replay)
				return true;
			}
		}
		if (Replay.cars.isEmpty()) {
			if (mapHover.mark() != 0) {
				Replay.loadCard(mapHover.mark());
				return true;
			}
			if (mapHover.car() != null) {
				mapSelected = mapHover.car().equals(mapSelected) ? null : mapHover.car();
				return true;
			}
			for (int i = 0; i < 3; i++) {
				if (in(tabHits[i], x, y)) {
					controlTab = i == 0;
					susTab = i == 2;
					if (controlTab) {
						loadControl();
					} else if (susTab) {
						loadSus();
					} else {
						loadRows();
					}
					return true;
				}
			}
			if (susTab && !controlTab) {
				for (int r = 0; r < susHits.size(); r++) {
					if (in(susHits.get(r), x, y) && susRows.get(r).race()) {
						Replay.loadSuspicious(susRows.get(r).id());
						return true;
					}
				}
				return super.mouseClicked(e, doubleClick);
			}
			if (controlTab && in(flagBtn, x, y)) {
				JsonObject race = JudgeFeed.race();
				boolean red = race != null && race.has("red") && race.get("red").getAsBoolean();
				dev.laprace.ServerRace.simple(red ? "resume" : "red");
				JudgeFeed.poke();
				return true;
			}
			if (controlTab && dev.laprace.net.Backend.admin()) {
				return super.mouseClicked(e, doubleClick);
			}
			for (int r = 0; r < rowHits.size(); r++) {
				if (in(rowHits.get(r), x, y)) {
					CardRow c = rows.get(r);
					if (c.file() != null) {
						try {
							Replay.loadFile(c.file());
						} catch (Exception ex) {
							Replay.error = ex.getMessage();
						}
					} else {
						Replay.loadCard(c.id());
					}
					return true;
				}
			}
			return super.mouseClicked(e, doubleClick);
		}
		for (int i = 0; i < carHits.size(); i++) {
			if (in(carHits.get(i), x, y)) {
				if (e.button() == 1) {
					Replay.second = Replay.second == i || i == Replay.follow ? -1 : i;
				} else {
					if (Replay.second == i) {
						Replay.second = Replay.follow;
					}
					Replay.follow = i;
				}
				return true;
			}
		}
		if (in(bar, x, y)) {
			seeking = true;
			seekTo(x);
			return true;
		}
		if (in(playBtn, x, y)) {
			togglePlay();
		} else if (in(speedBar, x, y)) {
			speedDrag = true;
			speedTo(x);
		} else if (in(listBtn, x, y)) {
			toList();
		} else {
			for (int v = 0; v < 4; v++) {
				if (in(viewHits[v], x, y)) {
					Replay.setView(Replay.View.values()[v]);
					return true;
				}
			}
			dragging = true; // over the picture: turn the camera
		}
		return true;
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent e, double dx, double dy) {
		if (seeking) {
			seekTo(e.x());
			return true;
		}
		if (speedDrag) {
			speedTo(e.x());
			return true;
		}
		if (dragging) {
			Replay.drag(e.x() - lastX, e.y() - lastY);
			lastX = e.x();
			lastY = e.y();
			return true;
		}
		return super.mouseDragged(e, dx, dy);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent e) {
		seeking = dragging = speedDrag = false;
		return super.mouseReleased(e);
	}

	private void seekTo(double x) {
		if (bar != null) {
			Replay.seek(Math.clamp((x - bar[0]) / bar[2], 0, 1) * Replay.length);
		}
	}

	private void togglePlay() {
		if (!Replay.playing && Replay.t >= Replay.length) {
			Replay.seek(0);
		}
		Replay.playing = !Replay.playing;
	}

	private void toList() {
		Replay.close(minecraft);
		Replay.cars = List.of();
		Replay.card = null;
		loadRows();
		Replay.open(minecraft);
	}

	@Override
	public boolean keyPressed(KeyEvent e) {
		int key = e.key();
		if (Replay.cars.isEmpty()) {
			return super.keyPressed(e);
		}
		double step = e.hasShiftDown() ? 5000 : 1000;
		switch (key) {
			case InputConstants.KEY_SPACE -> {
				if (Replay.view != Replay.View.FREE) {
					togglePlay();
				}
			}
			case InputConstants.KEY_P -> togglePlay();
			case InputConstants.KEY_LEFT -> Replay.seek(Replay.t - step);
			case InputConstants.KEY_RIGHT -> Replay.seek(Replay.t + step);
			case InputConstants.KEY_UP -> Replay.speed = Math.min(Replay.MAX_SPEED, Math.round(Replay.speed * 125) / 100f);
			case InputConstants.KEY_DOWN -> Replay.speed = Math.max(Replay.MIN_SPEED, Math.round(Replay.speed * 80) / 100f);
			case InputConstants.KEY_1, InputConstants.KEY_2, InputConstants.KEY_3, InputConstants.KEY_4 ->
					Replay.setView(Replay.View.values()[key - InputConstants.KEY_1]);
			case InputConstants.KEY_TAB -> {
				int n = Replay.cars.size();
				Replay.follow = (Replay.follow + (e.hasShiftDown() ? n - 1 : 1)) % n;
				if (Replay.second == Replay.follow) {
					Replay.second = -1;
				}
			}
			case InputConstants.KEY_BACKSPACE -> toList();
			default -> {
				return super.keyPressed(e);
			}
		}
		return true;
	}

	@Override
	public void tick() {
	}
}
