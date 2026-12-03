package dev.laprace.replay;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.laprace.PitLane;
import dev.laprace.RaceSession;
import dev.laprace.Track;
import dev.laprace.gfx.Baked;
import dev.laprace.gfx.Canvas;
import dev.laprace.gfx.Labels;
import dev.laprace.ui.Ui;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.language.I18n;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The live map of the race (judges, pit crews), in the style of a Formula 1 broadcast: the track a light ribbon on a
 * dark edge, the pit lane dashed, the start line, the sectors marked; each car a dot in its team's colour with its
 * place and three-letter code; for the judges the incidents where they happened (a click: their replay). Cars glide
 * between the server's answers ({@link MapFeed}).
 */
public final class LiveMap {
	private static final Baked BASE = new Baked("ui_livemap");
	/** Colours for cars of no team (by place). */
	private static final int[] PALETTE = {0xFFE8302A, 0xFF2FA8FF, 0xFFFFC21A, 0xFF3FB950, 0xFFB061FF, 0xFFFF7A1A, 0xFF1AD1C8, 0xFFFF5FA8,
			0xFFB8C2CC, 0xFF8BC34A};

	/** What the pointer is over: a car (uuid) or an incident (card id); both null: nothing. */
	public record Hover(String car, long mark) {
		static final Hover NONE = new Hover(null, 0);
	}

	private LiveMap() {
	}

	private static Track trackOf(String name) {
		if (name == null) {
			return null;
		}
		for (Track t : RaceSession.INSTANCE.tracks) {
			if (t.name.equals(name)) {
				return t;
			}
		}
		return null;
	}

	/** The colour of a car: its team's (#rrggbb), else one by its place. */
	public static int color(JsonObject c) {
		if (c.has("color")) {
			try {
				return 0xFF000000 | Integer.parseInt(c.get("color").getAsString().replace("#", ""), 16);
			} catch (NumberFormatException ignored) {
			}
		}
		int p = c.has("pos") ? c.get("pos").getAsInt() : 1;
		return PALETTE[Math.floorMod(p - 1, PALETTE.length)];
	}

	/**
	 * The map in (x, y, w, h): returns what the pointer is over. selected: a car drawn ringed (uuid, or null); marks:
	 * the incidents shown (judges).
	 */
	public static Hover draw(GuiGraphicsExtractor g, float x, float y, float w, float h, double k, double mx, double my, String selected, boolean marks) {
		MapFeed.want();
		Track t = trackOf(MapFeed.track());
		if (t == null) {
			String msg = MapFeed.error() != null ? I18n.get("laprace.replay.error", MapFeed.error()) : MapFeed.data() == null
					? I18n.get("laprace.replay.loading") : MapFeed.track() == null ? I18n.get("laprace.ctl.none") : I18n.get("laprace.map.no_track");
			Ui.text(g, msg, Labels.UI, 4, x + w / 2, y + h / 2, 0, Ui.MUTED, k);
			return Hover.NONE;
		}
		PitLane lane = PitLane.of(t);
		// the frame: the track and its pit lane, north up, fitted with a margin
		double minX = t.minX, maxX = t.maxX, minZ = t.minZ, maxZ = t.maxZ;
		if (lane != null) {
			for (double[] p : lane.pts) {
				minX = Math.min(minX, p[0]);
				maxX = Math.max(maxX, p[0]);
				minZ = Math.min(minZ, p[2]);
				maxZ = Math.max(maxZ, p[2]);
			}
		}
		float pad = 16;
		double s = Math.min((w - 2 * pad) / Math.max(1, maxX - minX), (h - 2 * pad) / Math.max(1, maxZ - minZ));
		float dw = (float) ((maxX - minX) * s + 2 * pad), dh = (float) ((maxZ - minZ) * s + 2 * pad);
		float ox = x + (w - dw) / 2, oy = y + (h - dh) / 2;
		final double fMinX = minX, fMinZ = minZ;
		float base = (float) Math.max(2.2, Math.min(dw, dh) / 120);
		int pw = Math.max(1, Math.round((float) (dw * k))), ph = Math.max(1, Math.round((float) (dh * k)));
		BASE.ensure(List.of(t.name, pw, ph), () -> paint(t, lane, s * k, pad * k, fMinX, fMinZ, base * k, pw, ph));
		BASE.draw(g, ox, oy, dw, dh);
		// the sectors: their marks along the lap
		int n = RaceSession.INSTANCE.sectorCount();
		for (int i = 1; i < n; i++) {
			int idx = indexAt(t, t.length * i / n);
			float sx = (float) (ox + pad + (t.x[idx] - minX) * s), sy = (float) (oy + pad + (t.z[idx] - minZ) * s);
			Ui.fill(g, sx - 1.6f, sy - 1.6f, 3.2f, 3.2f, 1.6f, 0xFFFFC21A, k);
			Ui.text(g, "S" + (i + 1), Labels.BOLD, 3.2, sx + 3, sy - 6, -1, 0xFFFFC21A, k);
		}
		Ui.text(g, "S1", Labels.BOLD, 3.2, (float) (ox + pad + (t.x[0] - minX) * s) + 3, (float) (oy + pad + (t.z[0] - minZ) * s) - 6, -1, 0xFFFFC21A, k);
		Hover hover = Hover.NONE;
		double best = 7 * 7;
		// the incidents (judges): a small square in the colour of where it stands
		if (marks) {
			for (JsonElement e : MapFeed.marks()) {
				JsonObject m = e.getAsJsonObject();
				float px = (float) (ox + pad + (m.get("x").getAsDouble() - minX) * s), py = (float) (oy + pad + (m.get("z").getAsDouble() - minZ) * s);
				String st = m.get("status").getAsString();
				int col = "appealed".equals(st) ? Ui.GOLD : "cancelled".equals(st) ? 0xFF6B7280 : "review".equals(st) ? 0xFF6FA8FF : 0xFFFF5A3A;
				Ui.fill(g, px - 2.8f, py - 2.8f, 5.6f, 5.6f, 1.2f, 0xFF0B0C0E, k);
				Ui.fill(g, px - 2.1f, py - 2.1f, 4.2f, 4.2f, 0.8f, col, k);
				double d = (px - mx) * (px - mx) + (py - my) * (py - my);
				if (d < best) {
					best = d;
					hover = new Hover(null, m.get("id").getAsLong());
				}
			}
		}
		// the cars: the leader drawn last (on top)
		List<JsonObject> cars = new ArrayList<>();
		for (JsonElement e : MapFeed.cars()) {
			cars.add(e.getAsJsonObject());
		}
		for (int i = cars.size() - 1; i >= 0; i--) {
			JsonObject c = cars.get(i);
			String u = c.get("uuid").getAsString();
			double[] at = MapFeed.at(u);
			if (at == null || !c.has("x")) {
				continue;
			}
			float px = (float) (ox + pad + (at[0] - minX) * s), py = (float) (oy + pad + (at[1] - minZ) * s);
			boolean out = c.has("out"), off = c.has("offline");
			int col = out ? 0xFF4A4F57 : color(c);
			boolean sel = u.equals(selected);
			if (sel) {
				Ui.dot(g, px, py, 6.2f, 0x80FFFFFF, k);
			}
			Ui.dot(g, px, py, 4.4f, 0xFF0B0C0E, k);
			Ui.dot(g, px, py, 3.4f, off ? 0xFF0B0C0E : col, k);
			if (off) {
				Ui.ring(g, px - 3.4f, py - 3.4f, 6.8f, 6.8f, 3.4f, 1.0f, col, k);
			}
			// the label: place and code, a tag (BOX, DT) after
			String code = c.get("code").getAsString();
			String pos = String.valueOf(c.get("pos").getAsInt());
			String tag = c.has("stop") ? "BOX" : c.has("dt") ? "DT" : out ? "OUT" : null;
			float lw = (float) (Ui.width(pos, Labels.BOLD, 3.4, k) + Ui.width(code, Labels.BOLD, 3.6, k)) + 10 + (tag != null ? (float) Ui.width(tag, Labels.BOLD, 3.0, k) + 6 : 0);
			float lx = px + 6, ly = py - 5;
			Ui.fill(g, lx, ly, lw, 10, 2, sel ? 0xF0FFFFFF : 0xE6101215, k);
			Ui.fill(g, lx, ly, 2, 10, 1, col, k);
			float tx = lx + 4;
			Ui.text(g, pos, Labels.BOLD, 3.4, tx, ly + 3.2f, -1, sel ? 0xFF101215 : 0xFF9AA1AB, k);
			tx += (float) Ui.width(pos, Labels.BOLD, 3.4, k) + 3;
			Ui.text(g, code, Labels.BOLD, 3.6, tx, ly + 3.0f, -1, sel ? 0xFF101215 : 0xFFFFFFFF, k);
			if (tag != null) {
				tx += (float) Ui.width(code, Labels.BOLD, 3.6, k) + 4;
				Ui.text(g, tag, Labels.BOLD, 3.0, tx, ly + 3.5f, -1, "DT".equals(tag) ? 0xFFFF8A60 : 0xFFFFC21A, k);
			}
			double d = (px - mx) * (px - mx) + (py - my) * (py - my);
			if (d < best || mx >= lx && mx < lx + lw && my >= ly && my < ly + 10) {
				best = Math.min(best, d);
				hover = new Hover(u, 0);
			}
		}
		// what the pointer is over, told
		if (hover.car() != null || hover.mark() != 0) {
			tip(g, hover, mx, my, x + w, k);
		}
		return hover;
	}

	private static void tip(GuiGraphicsExtractor g, Hover hv, double mx, double my, float right, double k) {
		List<String> lines = new ArrayList<>();
		if (hv.car() != null) {
			for (JsonElement e : MapFeed.cars()) {
				JsonObject c = e.getAsJsonObject();
				if (c.get("uuid").getAsString().equals(hv.car())) {
					lines.add("P" + c.get("pos").getAsInt() + "  " + c.get("name").getAsString() + (c.has("team") && !c.get("team").getAsString().isEmpty() ? " · " + c.get("team").getAsString() : ""));
					lines.add(I18n.get("laprace.map.laps", c.get("laps").getAsInt()) + (c.has("gap") ? "  " + gap(c.get("gap").getAsLong()) : ""));
					if (c.has("penSec")) {
						lines.add(I18n.get("laprace.map.pen", c.get("penSec").getAsInt()));
					}
					if (c.has("dt")) {
						lines.add(I18n.get("laprace.map.dt", c.get("dt").getAsInt()));
					}
				}
			}
		} else {
			for (JsonElement e : MapFeed.marks()) {
				JsonObject m = e.getAsJsonObject();
				if (m.get("id").getAsLong() == hv.mark()) {
					lines.add(m.get("name").getAsString() + " · " + ReplayScreen.kindName(m.get("kind").getAsString()));
					String st = ReplayScreen.statusName(m.get("status").getAsString());
					int pts = m.get("points").getAsInt();
					lines.add(I18n.get("laprace.replay.lap", m.get("lap").getAsInt()) + (pts > 0 ? " · +" + pts : "") + (st.isEmpty() ? "" : " · " + st));
					lines.add(I18n.get("laprace.map.click_replay"));
				}
			}
		}
		if (lines.isEmpty()) {
			return;
		}
		float w = 0;
		for (String l : lines) {
			w = Math.max(w, (float) Ui.width(l, Labels.UI, 3.8, k));
		}
		w += 12;
		float h = lines.size() * 10 + 6;
		float x = (float) Math.min(mx + 10, right - w - 4), y = (float) my + 10;
		Ui.fill(g, x, y, w, h, 3, 0xF2101215, k);
		for (int i = 0; i < lines.size(); i++) {
			Ui.text(g, lines.get(i), i == 0 ? Labels.BOLD : Labels.UI, 3.8, x + 6, y + 5 + i * 10, -1, i == 0 ? 0xFFFFFFFF : 0xFFB8BEC6, k);
		}
	}

	/** A gap: "+1,234" (s), "+1 кр." (laps down). */
	public static String gap(long g) {
		if (g < 0) {
			return "+" + (-g) + " " + I18n.get("laprace.map.lap_short");
		}
		return "+" + String.format(Locale.ROOT, "%.3f", g / 1000.0).replace('.', ',');
	}

	private static int indexAt(Track t, double s) {
		int lo = 0, hi = t.size() - 1;
		while (lo < hi) {
			int mid = (lo + hi) / 2;
			if (t.s[mid] < s) {
				lo = mid + 1;
			} else {
				hi = mid;
			}
		}
		return lo;
	}

	/** The still part: the track (a light ribbon on a dark edge), the pit lane dashed, the start line chequered. */
	private static Canvas paint(Track t, PitLane lane, double q, double pad, double minX, double minZ, double base, int pw, int ph) {
		Canvas c = new Canvas(pw, ph);
		int n = t.size();
		int step = Math.max(1, (int) (0.6 / q));
		// the pit lane under the track
		if (lane != null) {
			List<double[]> p = lane.pts;
			for (int i = 0; i + 1 < p.size(); i++) {
				if ((i / 3) % 2 == 0) {
					c.line(pad + (p.get(i)[0] - minX) * q, pad + (p.get(i)[2] - minZ) * q, pad + (p.get(i + 1)[0] - minX) * q,
							pad + (p.get(i + 1)[2] - minZ) * q, base * 0.55, 0xFF7A818B);
				}
			}
		}
		for (int pass = 0; pass < 2; pass++) {
			for (int i = 0; i < n; i += step) {
				int j = i + step >= n ? 0 : i + step;
				c.line(pad + (t.x[i] - minX) * q, pad + (t.z[i] - minZ) * q, pad + (t.x[j] - minX) * q, pad + (t.z[j] - minZ) * q,
						pass == 0 ? base * 1.9 : base * 1.05, pass == 0 ? 0xFF050607 : 0xFFD9DDE3);
			}
		}
		// the start line: across the track, black and white
		int j = Math.min(n - 1, 3);
		double dx = t.x[j] - t.x[0], dz = t.z[j] - t.z[0], l = Math.max(1e-6, Math.hypot(dx, dz));
		double nx = -dz / l, nz = dx / l;
		double cx = pad + (t.x[0] - minX) * q, cz = pad + (t.z[0] - minZ) * q, half = base * 1.6;
		for (int i = -2; i < 2; i++) {
			double a = i * half / 2, b = (i + 1) * half / 2;
			c.line(cx + nx * a, cz + nz * a, cx + nx * b, cz + nz * b, base * 0.9, (i & 1) == 0 ? 0xFFFFFFFF : 0xFF000000);
		}
		return c;
	}
}
