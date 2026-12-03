package dev.laprace;

import com.mojang.blaze3d.platform.InputConstants;
import dev.laprace.gfx.Baked;
import dev.laprace.gfx.Labels;
import dev.laprace.gfx.PitArt;
import dev.laprace.net.PitStop;
import dev.laprace.ui.Ui;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * The pit crew's window while their car stands in the box: nearly the whole screen, and each mechanic sees their own
 * job. First the two jobs as big cards to take; then the fuel mechanic gets the refuel - hold to pour (the button, or
 * Space), it stops by itself when full, "Done" whenever (less is a choice) - and the engine mechanic the V8 - the
 * pistons in the order on the card, a click on each bore (or its number key; a wrong one costs half a second). The
 * other job's state stays in a line at the top. The car goes when both are done.
 */
public final class PitCrewScreen extends Screen {
	private static final int OK_GREEN = 0xFF35D07F, RED = 0xFFE8302A, WHITE = 0xFFFFFFFF;
	private static final Baked ENGINE = new Baked("pit_engine");
	private static final Baked FUEL = new Baked("pit_fuel");

	/** The hit areas as drawn last frame: x, y, w, h. */
	private float[] takeFuel, takeEngine, pourBtn, fuelDone, engineDone;
	private final float[][] cyl = new float[9][];
	private boolean pouring;

	public PitCrewScreen() {
		super(Component.translatable("laprace.pit.title"));
	}

	private static String tr(String k, Object... a) {
		return Component.translatable(k, a).getString();
	}

	private static String me() {
		Minecraft mc = Minecraft.getInstance();
		return mc.player == null ? "" : mc.player.getGameProfile().name();
	}

	private static String sec(double ms) {
		return String.format(Locale.ROOT, "%.1f", ms / 1000.0).replace('.', ',');
	}

	/** This stop is our team's and we are its crew. */
	private static boolean ours(PitStop.State st) {
		if (st != null && Trainer.on()) {
			return true; // (the trainer's bot)
		}
		ServerRace r = ServerRace.current();
		ServerRace.Crew c = r == null ? null : r.myCrew();
		return st != null && c != null && c.drivers().contains(st.driver().toLowerCase(Locale.ROOT));
	}

	/** A stop of ours was told: the window opens (if nothing else is open). */
	public static void stopSeen(Minecraft mc) {
		PitStop.State st = PitStop.current();
		if (ours(st) && mc.gui.screen() == null) {
			mc.gui.setScreen(new PitCrewScreen());
		}
	}

	/** B during our stop: the window again (true); otherwise false (the box map). */
	public static boolean reopen(Minecraft mc) {
		if (ours(PitStop.current())) {
			mc.gui.setScreen(new PitCrewScreen());
			return true;
		}
		return false;
	}

	/** The stop is over: the window closes; the crew and the driver are told how long it took. */
	public static void stopDone(Minecraft mc, String driver, long ms) {
		if (mc.gui.screen() instanceof PitCrewScreen s) {
			s.onClose();
		}
		ServerRace r = ServerRace.current();
		ServerRace.Crew c = r == null ? null : r.myCrew();
		boolean crew = c != null && c.drivers().contains(driver.toLowerCase(Locale.ROOT));
		if (crew || driver.equalsIgnoreCase(me())) {
			Notify.show(mc, Component.translatable("laprace.pit.done", driver, sec(ms)));
		}
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor g, int mouseX, int mouseY, float partial) {
		g.fill(0, 0, width, height, 0x66000000); // (a light dim: the box stays in sight round the window)
	}

	@Override
	public void tick() {
		if (PitStop.current() == null) {
			onClose();
		}
	}

	@Override
	public void removed() {
		if (pouring) {
			PitStop.pour(false);
			pouring = false;
		}
	}

	private static boolean in(float[] r, double x, double y) {
		return r != null && x >= r[0] && x < r[0] + r[2] && y >= r[1] && y < r[1] + r[3];
	}

	// ---- the look: a pit-wall telemetry board - dark screens with a faint grid and corner marks, status chips, key caps

	private static final int SCREEN = 0xD80A0D12, GRID = 0x0CFFFFFF, GRID_MAJOR = 0x16FFFFFF;

	/** One pixel in GUI units. */
	private static float px1(double k) {
		return (float) (1 / k);
	}

	/** A dark screen: the grid behind, a hairline round it, marks at its corners, a label tab at its top left. */
	private static void screen(GuiGraphicsExtractor g, float x, float y, float w, float h, String label, int mark, double k) {
		Ui.fill(g, x, y, w, h, 6, SCREEN, k);
		float p = px1(k), step = 12;
		int n = 0;
		for (float gx = x + step; gx < x + w - 2; gx += step, n++) {
			Ui.fill(g, gx, y + 2, p, h - 4, 0, n % 4 == 3 ? GRID_MAJOR : GRID, k);
		}
		n = 0;
		for (float gy = y + step; gy < y + h - 2; gy += step, n++) {
			Ui.fill(g, x + 2, gy, w - 4, p, 0, n % 4 == 3 ? GRID_MAJOR : GRID, k);
		}
		Ui.ring(g, x, y, w, h, 6, 0.6f, 0x24FFFFFF, k);
		// the corner marks
		float L = 8, t = 1.2f, i = 3;
		Ui.fill(g, x + i, y + i, L, t, 0, mark, k);
		Ui.fill(g, x + i, y + i, t, L, 0, mark, k);
		Ui.fill(g, x + w - i - L, y + i, L, t, 0, mark, k);
		Ui.fill(g, x + w - i - t, y + i, t, L, 0, mark, k);
		Ui.fill(g, x + i, y + h - i - t, L, t, 0, mark, k);
		Ui.fill(g, x + i, y + h - i - L, t, L, 0, mark, k);
		Ui.fill(g, x + w - i - L, y + h - i - t, L, t, 0, mark, k);
		Ui.fill(g, x + w - i - t, y + h - i - L, t, L, 0, mark, k);
		if (label != null) {
			Ui.slanted(g, x + 14, y + 10, 3, 4.2f, Ui.ACCENT, k);
			Ui.text(g, label.toUpperCase(Locale.ROOT), Labels.BOLD, 4.2, x + 21, y + 10, -1, Ui.FG, k);
		}
	}

	/** A key cap: the key in a little outlined box; returns its width. */
	private static float keycap(GuiGraphicsExtractor g, String key, float x, float y, int color, double k) {
		double cap = 3.2;
		float w = (float) Math.max(9, Ui.width(key, Labels.BOLD, cap, k) + 6);
		Ui.fill(g, x, y, w, 9, 2, 0x26FFFFFF, k);
		Ui.ring(g, x, y, w, 9, 2, 0.6f, 0x50FFFFFF, k);
		Ui.fill(g, x + 1, y + 8, w - 2, 1, 1, 0x40000000, k);
		Ui.text(g, key, Labels.BOLD, cap, x + w / 2, y + 2.6f, 0, color, k);
		return w;
	}

	/** The footer: key caps with what they do, centred at y. */
	private static void keys(GuiGraphicsExtractor g, float cx, float y, double k, String... pairs) {
		double cap = 3.6;
		float total = 0;
		for (int i = 0; i < pairs.length; i += 2) {
			total += (float) Math.max(9, Ui.width(pairs[i], Labels.BOLD, 3.2, k) + 6) + 4 + (float) Ui.width(pairs[i + 1], Labels.UI, cap, k) + 14;
		}
		float x = cx - (total - 14) / 2;
		for (int i = 0; i < pairs.length; i += 2) {
			x += keycap(g, pairs[i], x, y, Ui.FG, k) + 4;
			x += (float) Ui.text(g, pairs[i + 1], Labels.UI, cap, x, y + 2.4f, -1, Ui.MUTED, k) + 14;
		}
	}

	/** A button: a solid face with a light top edge, its text, a key cap at its right end. */
	private void button(GuiGraphicsExtractor g, float[] r, String text, int color, boolean hover, String key, double k) {
		int face = hover ? Ui.mix(color, WHITE, 0.14f) : color;
		Ui.shadow(g, r[0], r[1] + 1, r[2], r[3], 4, k);
		Ui.fill(g, r[0], r[1], r[2], r[3], 5, face, k);
		Ui.fill(g, r[0] + 3, r[1], r[2] - 6, 0.8f, 0.4f, 0x50FFFFFF, k);
		String t = text.toUpperCase(Locale.ROOT);
		double cap = Math.min(6.4, r[3] * 0.24);
		float tw = (float) Ui.width(t, Labels.BOLD, cap, k);
		float kw = key == null ? 0 : (float) Math.max(9, Ui.width(key, Labels.BOLD, 3.2, k) + 6);
		// the key cap only where it fits beside the text; the text then a little to the left
		boolean withKey = key != null && tw + 2 * (kw + 12) <= r[2];
		Ui.text(g, t, Labels.BOLD, cap, r[0] + r[2] / 2, r[1] + (r[3] - (float) cap) / 2, 0, WHITE, k);
		if (withKey) {
			keycap(g, key, r[0] + r[2] - kw - 8, r[1] + (r[3] - 9) / 2, WHITE, k);
		}
	}

	/** A job's state as a colour: free grey, someone on it gold, done green. */
	private static int stateColor(String by, boolean done) {
		return done ? OK_GREEN : by == null ? 0xFF6B7280 : Ui.GOLD;
	}

	/** A status chip in the header: a dot, the job, its state. Returns its width. */
	private static float chip(GuiGraphicsExtractor g, float x, float y, String job, String state, int color, boolean right, double k) {
		float w = (float) (Math.max(Ui.width(job.toUpperCase(Locale.ROOT), Labels.BOLD, 3.2, k), Ui.width(state, Labels.BOLD, 4.6, k)) + 24);
		float x0 = right ? x - w : x;
		Ui.fill(g, x0, y, w, 22, 5, 0x40000000, k);
		Ui.ring(g, x0, y, w, 22, 5, 0.6f, Ui.mix(color, 0x00000000, 0.4f) & 0x00FFFFFF | 0x90000000, k);
		Ui.dot(g, x0 + 9, y + 11, 3.4f, color & 0x00FFFFFF | 0x40000000, k);
		Ui.dot(g, x0 + 9, y + 11, 2, color, k);
		Ui.text(g, job.toUpperCase(Locale.ROOT), Labels.BOLD, 3.2, x0 + 17, y + 4, -1, Ui.MUTED, k);
		Ui.text(g, state, Labels.BOLD, 4.6, x0 + 17, y + 10.6f, -1, Ui.FG, k);
		return w;
	}

	/** Who does a job, as a line: "you", their name, on its own, done. */
	private static String who(String by, boolean done, String me) {
		if (done) {
			return tr("laprace.pit.job_done");
		}
		if (by == null) {
			return tr("laprace.pit.free");
		}
		if ("auto".equals(by)) {
			return tr("laprace.pit.auto");
		}
		return by.equalsIgnoreCase(me) ? tr("laprace.pit.you") : tr("laprace.pit.by", by);
	}

	/** The engine job in a line (for the fuel mechanic, and on the cards). */
	private static String engineLine(PitStop.State st, String me, long now) {
		if ("none".equals(st.engineBy()) || st.order().length == 0) {
			return tr("laprace.pit.engine_ok");
		}
		if ("auto".equals(st.engineBy()) && !st.engineDone()) {
			return tr("laprace.pit.engine_auto", sec(Math.max(0, st.autoEngineAt() - now)));
		}
		String w = who(st.engineBy(), st.engineDone(), me);
		return st.engineDone() || st.engineBy() == null ? w : w + " · " + st.placed() + "/" + st.order().length;
	}

	/** The fuel job in a line (for the engine mechanic, and on the cards). */
	private static String fuelLine(PitStop.State st, String me) {
		return who(st.fuelBy(), st.fuelDone(), me) + " · " + Math.round(st.fuelNow()) + "%";
	}

	private static boolean engineFine(PitStop.State st) {
		return "none".equals(st.engineBy()) || st.order().length == 0;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
		extractBackground(g, mx, my, partial);
		PitStop.State st = PitStop.current();
		if (st == null) {
			return;
		}
		Ui.sync();
		double k = minecraft.getWindow().getGuiScale();
		String me = me();
		long now = System.currentTimeMillis();
		takeFuel = takeEngine = pourBtn = fuelDone = engineDone = null;
		java.util.Arrays.fill(cyl, null);

		// the panel: the whole screen but a margin (and the hotbar's strip at the bottom)
		float px = 14, py = 12, pw = width - 28, ph = height - 12 - 30;
		Ui.card(g, px, py, pw, ph, k, false);
		boolean fuelMine = st.mine("fuel", me) && !st.fuelDone(), engineMine = st.mine("engine", me) && !st.engineDone()
				&& !engineFine(st);
		boolean anyMine = st.mine("fuel", me) || st.mine("engine", me);

		// the header: the box and the driver on the left, the two jobs in the middle, the clock on the right
		ServerRace r = ServerRace.current();
		ServerRace.Crew crew = r == null ? null : r.myCrew();
		int boxN = crew != null ? crew.box() : Trainer.boxNumber();
		String kicker = (Trainer.on() ? tr("laprace.trainer.kicker") : tr("laprace.pit.kicker")) + (boxN > 0 ? "  ·  " + tr("laprace.pit.box", boxN) : "");
		Ui.text(g, kicker.toUpperCase(Locale.ROOT), Labels.BOLD, 3.8, px + 20, py + 13, -1, Ui.ACCENT, k);
		Ui.title(g, st.driver(), Labels.BOLD, 10, px + 20, py + 21, -1, Ui.FG, k);
		String clock = sec(now - st.startedAt());
		double cw = Ui.text(g, tr("laprace.unit.s"), Labels.BOLD, 5, px + pw - 20, py + 24.6f, 1, Ui.MUTED, k);
		Ui.text(g, clock, Labels.DIGITS, 11, px + pw - 22 - (float) cw, py + 18, 1, WHITE, k);
		boolean engOk = engineFine(st);
		String fState = st.fuelDone() ? tr("laprace.pit.job_done") + " · " + Math.round(st.fuelNow()) + "%" : fuelLine(st, me);
		String eState = engOk ? tr("laprace.pit.engine_ok") : engineLine(st, me, now);
		float chipY = py + 16, mid = px + pw / 2;
		chip(g, mid - 4, chipY, tr("laprace.pit.fuel"), fState, stateColor(st.fuelBy(), st.fuelDone()), true, k);
		chip(g, mid + 4, chipY, tr("laprace.pit.engine"), eState, engOk ? OK_GREEN : stateColor(st.engineBy(), st.engineDone()), false, k);
		Ui.fill(g, px + 20, py + 48, pw - 40, 0.6f, 0, Ui.LINE, k);

		float bx = px + 20, by = py + 58, bw = pw - 40, bh = ph - 58 - 26;
		String hide = tr("laprace.pit.k_hide"), open = tr("laprace.pit.k_open");
		if (fuelMine) {
			keys(g, px + pw / 2, py + ph - 17, k, tr("key.keyboard.space"), tr("laprace.pit.k_pour"), "Enter", tr("laprace.pit.k_done"), "Esc", hide, "B", open);
			fuelView(g, st, bx, by, bw, bh, mx, my, now, k);
		} else if (engineMine) {
			keys(g, px + pw / 2, py + ph - 17, k, "1–8", tr("laprace.pit.k_piston"), "Enter", tr("laprace.pit.k_done"), "Esc", hide, "B", open);
			engineView(g, st, bx, by, bw, bh, mx, my, now, k);
		} else if (anyMine && !(Trainer.on() && (st.fuelBy() == null || st.engineBy() == null && !engOk))) {
			// (the trainer: one mechanic does both jobs - the other one is still there to take)
			keys(g, px + pw / 2, py + ph - 17, k, "Esc", hide, "B", open);
			doneView(g, st, bx, by, bw, bh, me, now, k);
		} else {
			keys(g, px + pw / 2, py + ph - 17, k, tr("laprace.pit.k_click"), tr("laprace.pit.k_take"), "Esc", hide, "B", open);
			choiceView(g, st, bx, by, bw, bh, mx, my, now, me, k);
		}
	}


	/** Our job is done: a big tick and who we wait for on the left, the other job's picture in its screen on the right. */
	private void doneView(GuiGraphicsExtractor g, PitStop.State st, float bx, float by, float bw, float bh, String me, long now, double k) {
		float lw = Math.min(200, bw * 0.36f), gap = 12;
		float cx = bx + lw / 2, cy = by + bh / 2 - 18;
		float pulse = (float) (0.5 + 0.5 * Math.sin(now / 260.0));
		Ui.dot(g, cx, cy, 20 + 3 * pulse, OK_GREEN & 0x00FFFFFF | (int) (0x18 + 0x20 * pulse) << 24, k);
		Ui.dot(g, cx, cy, 16, OK_GREEN, k);
		Ui.text(g, "✓", Labels.BOLD, 14, cx, cy - 7.5f, 0, 0xFF0B2A18, k);
		Ui.text(g, tr("laprace.pit.job_done").toUpperCase(Locale.ROOT), Labels.BOLD, 9, cx, cy + 26, 0, OK_GREEN, k);
		Ui.text(g, tr("laprace.pit.waiting_for"), Labels.UI, 4.6, cx, cy + 40, 0, Ui.MUTED, k);
		float sx = bx + lw + gap, sw = bw - lw - gap;
		boolean engine = st.mine("fuel", me);
		screen(g, sx, by, sw, bh, tr(engine ? "laprace.pit.engine" : "laprace.pit.fuel"), 0x50FFFFFF, k);
		String line = engine ? engineLine(st, me, now) : fuelLine(st, me);
		Ui.text(g, line, Labels.BOLD, 4.2, sx + sw - 14, by + 10, 1, Ui.GOLD, k);
		float in = 22, picH = bh - in - 8, picW = sw - 24;
		if (engine) {
			float s = Math.min(picW / PitArt.ENGINE_W, picH / PitArt.ENGINE_H);
			drawEngine(g, st, sx + (sw - PitArt.ENGINE_W * s) / 2, by + in + (picH - PitArt.ENGINE_H * s) / 2, s, false, -1, now, k);
		} else {
			float s = Math.min(picW / PitArt.FUEL_W, picH / PitArt.FUEL_H);
			drawFuel(g, st, sx + (sw - PitArt.FUEL_W * s) / 2, by + in + (picH - PitArt.FUEL_H * s) / 2, s, now, k);
		}
	}


	/** Not on a job yet: the two jobs as big screens, each with its picture and "take it" (or who has it). */
	private void choiceView(GuiGraphicsExtractor g, PitStop.State st, float bx, float by, float bw, float bh, int mx, int my, long now,
			String me, double k) {
		float gap = 14, tw = (bw - gap) / 2;
		for (int i = 0; i < 2; i++) {
			boolean fuel = i == 0;
			float tx = bx + i * (tw + gap);
			String by_ = fuel ? st.fuelBy() : st.engineBy();
			boolean free = by_ == null, hover = free && mx >= tx && mx < tx + tw && my >= by && my < by + bh;
			int mark = hover ? Ui.ACCENT : free ? 0x60FFFFFF : 0x30FFFFFF;
			screen(g, tx, by, tw, bh, tr(fuel ? "laprace.pit.fuel" : "laprace.pit.engine"), mark, k);
			if (hover) {
				Ui.ring(g, tx, by, tw, bh, 6, 0.9f, Ui.ACCENT & 0x00FFFFFF | 0xA0000000, k);
			}
			int sc = fuel ? stateColor(st.fuelBy(), st.fuelDone()) : engineFine(st) ? OK_GREEN : stateColor(st.engineBy(), st.engineDone());
			String line = fuel ? fuelLine(st, me) : engineLine(st, me, now);
			Ui.dot(g, tx + tw - 16 - (float) Ui.width(line, Labels.BOLD, 4.2, k) - 6, by + 12.1f, 2, sc, k);
			Ui.text(g, line, Labels.BOLD, 4.2, tx + tw - 14, by + 10, 1, Ui.MUTED, k);
			float picTop = by + 22, picH = bh - 22 - (free ? 40 : 8);
			if (fuel) {
				float s = Math.min((tw - 20) / PitArt.FUEL_W, picH / PitArt.FUEL_H);
				drawFuel(g, st, tx + (tw - PitArt.FUEL_W * s) / 2, picTop + (picH - PitArt.FUEL_H * s) / 2, s, now, k);
			} else {
				float s = Math.min((tw - 20) / PitArt.ENGINE_W, picH / PitArt.ENGINE_H);
				drawEngine(g, st, tx + (tw - PitArt.ENGINE_W * s) / 2, picTop + (picH - PitArt.ENGINE_H * s) / 2, s, false, -1, now, k);
			}
			if (free) {
				float[] b = {tx + 12, by + bh - 34, tw - 24, 26};
				button(g, b, tr("laprace.pit.take"), Ui.ACCENT, in(b, mx, my), null, k);
				if (fuel) {
					takeFuel = b;
				} else {
					takeEngine = b;
				}
			}
		}
	}

	/** The fuel mechanic: the refuel big on the left with the hold button under it, the tank gauge and "done" on the right. */
	private void fuelView(GuiGraphicsExtractor g, PitStop.State st, float bx, float by, float bw, float bh, int mx, int my, long now, double k) {
		float btnH = Math.clamp(bh * 0.17f, 24, 40);
		float gw = Math.clamp(bw * 0.24f, 90, 130), gap = 12, lw = bw - gw - gap, sh = bh - btnH - 10;
		double fuel = st.fuelNow();
		boolean live = st.pouring() && fuel < 100;
		screen(g, bx, by, lw, sh, tr("laprace.pit.fuel"), live ? Ui.GOLD : 0x60FFFFFF, k);
		float picH = sh - 28, s = Math.min((lw - 24) / PitArt.FUEL_W, picH / PitArt.FUEL_H);
		drawFuel(g, st, bx + (lw - PitArt.FUEL_W * s) / 2, by + 22 + (picH - PitArt.FUEL_H * s) / 2, s, now, k);

		// the gauge: the level in big digits, the rate while it runs, a bar (tall where there is room, else across)
		float gx = bx + lw + gap;
		screen(g, gx, by, gw, sh, tr("laprace.pit.level"), 0x60FFFFFF, k);
		int pct = (int) Math.round(fuel);
		int col = fuel < 20 ? RED : fuel >= 100 ? OK_GREEN : Ui.GOLD;
		float digits = (float) Ui.width(String.valueOf(pct), Labels.DIGITS, 14, k), pctW = (float) Ui.width("%", Labels.BOLD, 6, k);
		float nx = gx + (gw - digits - pctW - 2) / 2;
		Ui.text(g, String.valueOf(pct), Labels.DIGITS, 14, nx, by + 24, -1, WHITE, k);
		Ui.text(g, "%", Labels.BOLD, 6, nx + digits + 2, by + 32, -1, Ui.MUTED, k);
		String sub = live ? tr("laprace.pit.rate", String.format(Locale.ROOT, "%.1f", st.rate()).replace('.', ','))
				: tr("laprace.pit.was", Math.round(st.fuelFrom()));
		Ui.text(g, sub, Labels.BOLD, 3.8, gx + gw / 2, by + 44, 0, live ? Ui.GOLD : Ui.DIM, k);
		double f = Math.clamp(fuel / 100, 0, 1), from = Math.clamp(st.fuelFrom() / 100, 0, 1);
		float room = sh - 54 - 12;
		if (room >= 60) {
			float barX = gx + gw / 2 - 9, barY = by + 54, barW = 18, barH = room;
			Ui.fill(g, barX, barY, barW, barH, 4, 0x50000000, k);
			Ui.ring(g, barX, barY, barW, barH, 4, 0.6f, 0x40FFFFFF, k);
			float lv = (barH - 3) * (float) f;
			if (lv > 0.5f) {
				Ui.fill(g, barX + 1.5f, barY + barH - 1.5f - lv, barW - 3, lv, 3, col, k);
				Ui.fill(g, barX + 1.5f, barY + barH - 1.5f - lv, barW - 3, Math.min(lv, 1.4f), 0.7f, 0xA0FFFFFF, k);
			}
			float fromY = barY + barH - 1.5f - (barH - 3) * (float) from;
			Ui.fill(g, barX - 5, fromY - 0.4f, 4, 0.8f, 0, Ui.MUTED, k);
			for (int q = 0; q <= 4; q++) {
				float my_ = barY + 1.5f + (barH - 3) * (1 - q / 4f);
				Ui.fill(g, barX + barW + 2, my_ - 0.3f, q % 2 == 0 ? 5 : 3, 0.6f, 0, 0x60FFFFFF, k);
				if (q % 2 == 0) {
					Ui.text(g, String.valueOf(q * 25), Labels.BOLD, 2.8, barX + barW + 9, my_ - 1.4f, -1, Ui.DIM, k);
				}
			}
		} else {
			float barX = gx + 12, barW = gw - 24, barY = by + sh - 18, barH = 7;
			Ui.fill(g, barX, barY, barW, barH, 3, 0x50000000, k);
			Ui.ring(g, barX, barY, barW, barH, 3, 0.6f, 0x40FFFFFF, k);
			float lv = (barW - 2) * (float) f;
			if (lv > 0.5f) {
				Ui.fill(g, barX + 1, barY + 1, lv, barH - 2, 2, col, k);
			}
			Ui.fill(g, barX + 1 + (barW - 2) * (float) from - 0.4f, barY - 2.5f, 0.8f, 2, 0, Ui.MUTED, k);
		}

		// the buttons: hold to pour (filling as the tank does), done
		float rowY = by + bh - btnH;
		pourBtn = new float[] {bx, rowY, lw, btnH};
		boolean hov = in(pourBtn, mx, my);
		Ui.shadow(g, bx, rowY + 1, lw, btnH, 4, k);
		Ui.fill(g, bx, rowY, lw, btnH, 5, pouring ? 0xFF2E2A1E : hov ? 0xFF30343C : 0xFF262A31, k);
		float fw = (float) (lw * f);
		if (fw > 2) {
			Ui.fill(g, bx, rowY, fw, btnH, 5, Ui.GOLD & 0x00FFFFFF | (pouring ? 0x60000000 : 0x26000000), k);
		}
		Ui.ring(g, bx, rowY, lw, btnH, 5, 0.7f, pouring ? Ui.GOLD : 0x40FFFFFF, k);
		String pt = tr(fuel >= 100 ? "laprace.pit.full" : "laprace.pit.pour").toUpperCase(Locale.ROOT);
		double cap = Math.min(6.4, btnH * 0.24);
		Ui.text(g, pt, Labels.BOLD, cap, bx + lw / 2, rowY + (btnH - (float) cap) / 2, 0, WHITE, k);
		float kw = (float) Math.max(9, Ui.width(tr("key.keyboard.space"), Labels.BOLD, 3.2, k) + 6);
		keycap(g, tr("key.keyboard.space"), bx + lw - kw - 8, rowY + (btnH - 9) / 2, WHITE, k);
		fuelDone = new float[] {gx, rowY, gw, btnH};
		button(g, fuelDone, tr("laprace.pit.ready"), OK_GREEN, in(fuelDone, mx, my), "Enter", k);
	}


	/** The engine mechanic: the order strip and the V8 big, "done" once every piston is in. */
	private void engineView(GuiGraphicsExtractor g, PitStop.State st, float bx, float by, float bw, float bh, int mx, int my, long now, double k) {
		int[] o = st.order();
		boolean locked = now < st.lockedUntil();
		boolean all = st.placed() >= o.length;
		// the order: a column of tiles on the left - done ones green, the next one lit, the rest outlined
		float cw = 78, gap = 12, colH = bh - (all ? 48 : 0);
		screen(g, bx, by, cw, colH, null, 0x60FFFFFF, k);
		Ui.text(g, tr("laprace.pit.order").toUpperCase(Locale.ROOT), Labels.BOLD, 3.2, bx + cw / 2, by + 10, 0, Ui.MUTED, k);
		float tile = Math.min(26, (colH - 30) / o.length - 3), tgap = Math.min(10, (colH - 30 - tile * o.length) / Math.max(1, o.length - 1));
		float colTop = by + 22 + (colH - 26 - o.length * tile - (o.length - 1) * tgap) / 2;
		if (all) {
			// every piston in: a tick instead of the list
			float cy = by + 14 + (colH - 14) / 2;
			Ui.dot(g, bx + cw / 2, cy, 13, OK_GREEN & 0x00FFFFFF | 0x30000000, k);
			Ui.dot(g, bx + cw / 2, cy, 10, OK_GREEN, k);
			Ui.text(g, "✓", Labels.BOLD, 9, bx + cw / 2, cy - 4.8f, 0, 0xFF0B2A18, k);
		}
		for (int i = 0; i < (all ? 0 : o.length); i++) {
			float tx = bx + (cw - tile) / 2, ty = colTop + i * (tile + tgap);
			boolean done = i < st.placed(), next = i == st.placed();
			if (next) {
				Ui.dot(g, tx + tile / 2, ty + tile / 2, tile * 0.68f, (locked ? RED : Ui.ACCENT) & 0x00FFFFFF | 0x30000000, k);
				Ui.fill(g, tx, ty, tile, tile, 5, locked ? RED : Ui.ACCENT, k);
			} else if (done) {
				Ui.fill(g, tx, ty, tile, tile, 5, 0xFF143A26, k);
				Ui.ring(g, tx, ty, tile, tile, 5, 0.7f, OK_GREEN, k);
			} else {
				Ui.fill(g, tx, ty, tile, tile, 5, 0x60000000, k);
				Ui.ring(g, tx, ty, tile, tile, 5, 0.7f, 0x50FFFFFF, k);
			}
			double cap = tile * 0.36;
			Ui.text(g, String.valueOf(o[i]), Labels.DIGITS, cap, tx + tile / 2, ty + (tile - (float) cap) / 2, 0, done ? OK_GREEN : WHITE, k);
		}
		if (all) {
			engineDone = new float[] {bx, by + bh - 40, cw, 40};
			button(g, engineDone, tr("laprace.pit.ready"), OK_GREEN, in(engineDone, mx, my), null, k);
		}
		// the engine: the rest of the room
		float ex0 = bx + cw + gap, ew = bw - cw - gap, top = by, sh = bh;
		screen(g, ex0, top, ew, sh, tr("laprace.pit.engine"), locked ? RED : 0x60FFFFFF, k);
		Ui.text(g, st.placed() + " / " + o.length, Labels.DIGITS, 5, ex0 + ew - 14, top + 10, 1, Ui.MUTED, k);
		if (locked) {
			Ui.ring(g, ex0, top, ew, sh, 6, 1.2f, RED, k);
			Ui.text(g, tr("laprace.pit.wrong").toUpperCase(Locale.ROOT), Labels.BOLD, 5, ex0 + ew / 2, top + 10, 0, RED, k);
		}
		float picH = sh - 30;
		float s = Math.min((ew - 24) / PitArt.ENGINE_W, picH / PitArt.ENGINE_H);
		float ex = ex0 + (ew - PitArt.ENGINE_W * s) / 2, ey = top + 22 + (picH - PitArt.ENGINE_H * s) / 2;
		int hover = -1;
		for (int c = 1; c <= 8; c++) {
			float x = ex + PitArt.boreX(c) * s, y = ey + PitArt.boreY(c) * s, rr = PitArt.BORE_R * s;
			cyl[c] = new float[] {x - rr, y - rr, 2 * rr, 2 * rr};
			if (Math.hypot(mx - x, my - y) < rr) {
				hover = c;
			}
		}
		drawEngine(g, st, ex, ey, s, true, hover, now, k);
	}

	/** The refuel picture at scale s (units to GUI), the fuel as it is now, drops while it runs. */
	private static void drawFuel(GuiGraphicsExtractor g, PitStop.State st, float x, float y, float s, long now, double k) {
		double fuel = st.fuelNow();
		int pct = (int) Math.round(fuel);
		double ks = k * s;
		FUEL.ensure(List.of(pct, ks), () -> PitArt.fuel(ks, pct)).draw(g, x, y, PitArt.FUEL_W * s, PitArt.FUEL_H * s);
		if (st.pouring() && fuel < 100) {
			float top = y + PitArt.NOZZLE_Y * s, cellH = (PitArt.CELL_Y1 - PitArt.CELL_Y0 - 3) * s;
			float surface = y + (PitArt.CELL_Y1 - 1.5f) * s - cellH * (float) Math.clamp(fuel / 100, 0, 1);
			// the drops as texels (the picture's pixels: two units each), stepping down the grid
			float tex = 2 * s;
			for (int i = 0; i < 3; i++) {
				float ph = ((now / 9 + i * 33) % 100) / 100f;
				float dy = top + (surface - top) * ph;
				dy = y + Math.round((dy - y) / tex) * tex;
				if (dy < surface - tex) {
					Ui.fill(g, x + (PitArt.NOZZLE_X - 1) * s, dy, tex, tex, 0, i == 0 ? 0xFFFFE28E : 0xFFFFAE2E, k);
				}
			}
		}
	}

	/** The engine picture at scale s: the pistons in except those still to go in, the bore under the mouse lit. */
	private static void drawEngine(GuiGraphicsExtractor g, PitStop.State st, float x, float y, float s, boolean mine, int hover, long now, double k) {
		Set<Integer> placed = new TreeSet<>(List.of(1, 2, 3, 4, 5, 6, 7, 8));
		if (!"none".equals(st.engineBy()) && !st.engineDone()) {
			for (int i = st.placed(); i < st.order().length; i++) {
				placed.remove(st.order()[i]);
			}
		}
		boolean locked = mine && now < st.lockedUntil();
		int hv = mine && !placed.contains(hover) ? hover : -1;
		double ks = k * s;
		// a soft glow under the block
		Ui.shadow(g, x + 16 * s, y + 8 * s, (PitArt.ENGINE_W - 20) * s, (PitArt.ENGINE_H - 16) * s, 10, k);
		ENGINE.ensure(List.of(placed.toString(), hv, locked, ks), () -> PitArt.engine(ks, placed, hv, locked))
				.draw(g, x, y, PitArt.ENGINE_W * s, PitArt.ENGINE_H * s);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
		double x = e.x(), y = e.y();
		if (in(takeFuel, x, y)) {
			PitStop.job("fuel");
		} else if (in(takeEngine, x, y)) {
			PitStop.job("engine");
		} else if (in(pourBtn, x, y)) {
			pouring = true;
			PitStop.pour(true);
		} else if (in(fuelDone, x, y)) {
			PitStop.done("fuel");
		} else if (in(engineDone, x, y)) {
			PitStop.done("engine");
		} else {
			for (int c = 1; c <= 8; c++) {
				if (in(cyl[c], x, y)) {
					PitStop.piston(c);
					return true;
				}
			}
			return super.mouseClicked(e, doubleClick);
		}
		return true;
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent e) {
		if (pouring) {
			pouring = false;
			PitStop.pour(false);
			return true;
		}
		return super.mouseReleased(e);
	}

	@Override
	public boolean keyPressed(KeyEvent e) {
		PitStop.State st = PitStop.current();
		if (st != null && e.key() == InputConstants.KEY_SPACE && st.mine("fuel", me()) && !st.fuelDone()) {
			if (!pouring) {
				pouring = true;
				PitStop.pour(true);
			}
			return true;
		}
		if (st != null && e.key() >= InputConstants.KEY_1 && e.key() <= InputConstants.KEY_8 && st.mine("engine", me())) {
			PitStop.piston(e.key() - InputConstants.KEY_1 + 1);
			return true;
		}
		if (st != null && (e.key() == InputConstants.KEY_RETURN || e.key() == InputConstants.KEY_NUMPADENTER)) {
			if (st.mine("fuel", me()) && !st.fuelDone()) {
				PitStop.done("fuel");
			}
			if (st.mine("engine", me()) && !st.engineDone() && st.placed() >= st.order().length) {
				PitStop.done("engine");
			}
			return true;
		}
		return super.keyPressed(e);
	}

	@Override
	public boolean keyReleased(KeyEvent e) {
		if (e.key() == InputConstants.KEY_SPACE && pouring) {
			pouring = false;
			PitStop.pour(false);
			return true;
		}
		return super.keyReleased(e);
	}
}
