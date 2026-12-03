package dev.laprace.gfx;

import java.util.Set;

/**
 * The pit crew's pictures as pixel art, in the game's own look: a small grid of texels (one texel = two GUI units) in
 * the palette of iron, copper, redstone and gold, a dark outline round each part, lit from the top left, then blown up
 * with hard edges. The V8 seen from above with its heads off - the block, the two decks with their head bolts, the
 * bores with copper fire rings and the pistons going in, the fuel rails, the red intake, the timing cover and the
 * copper headers - and the refuel: the red rig with its gauge on a striped base, the hose, the nozzle on the cell's
 * filler, the riveted cell filling up behind its glass.
 */
public final class PitArt {
	/** The engine picture's size and each cylinder's bore (units): bank A (1-4) on top, bank B (5-8) below. */
	public static final float ENGINE_W = 140, ENGINE_H = 84, BORE_R = 10.5f;
	/** The fuel picture's size; the fuel cell inside it (units). */
	public static final float FUEL_W = 150, FUEL_H = 66;
	public static final float CELL_X0 = 60, CELL_Y0 = 20, CELL_X1 = 146, CELL_Y1 = 62;
	/** Where the fuel runs out of the nozzle into the cell (units). */
	public static final float NOZZLE_X = 71, NOZZLE_Y = 22;

	// the palette: iron (light to dark), the outline, copper, redstone, gold, lapis, the fuel
	private static final int I1 = 0xFFF2F2F2, I2 = 0xFFD2D2D2, I3 = 0xFFAFAFAF, I4 = 0xFF888888, I5 = 0xFF5E5E5E, OUT = 0xFF262626,
			HOLE = 0xFF141414, WALL = 0xFF3C3C3C, C1 = 0xFFF09A6E, C2 = 0xFFD2693F, C3 = 0xFF96452A, R1 = 0xFFFF6B5E, R2 = 0xFFD8262A,
			R3 = 0xFF931618, G1 = 0xFFFFF27A, G2 = 0xFFF2C21A, G3 = 0xFFB0800E, BL1 = 0xFF6F9BEA, BL2 = 0xFF2E58B8, F0 = 0xFFFFE28E,
			F1 = 0xFFFFAE2E, F2 = 0xFFE5801A, F3 = 0xFFB0580C, LOW0 = 0xFFFF9C8E, LOW1 = 0xFFE8302A, LOW2 = 0xFFB01C1E, LOW3 = 0xFF7A1214,
			GLASS = 0xFF1C2127, GLASS_TOP = 0xFF283038, BLACK = 0xFF2A2A2A, WHITE = 0xFFFFFFFF;

	/** 3x5 digits for the pistons. */
	private static final String[] DIGITS = {"111101101101111", "010110010010111", "111001111100111", "111001111001111", "101101111001001",
			"111100111001111", "111100111101111", "111001010010010", "111101111101111", "111101111001111"};

	private PitArt() {
	}

	/** Cylinder c's centre in the engine picture (units). */
	public static float boreX(int c) {
		return 33 + ((c - 1) % 4) * 30;
	}

	public static float boreY(int c) {
		return c <= 4 ? 23 : 61;
	}

	/** The engine's texel grid: 70 x 42. Bore c's centre texel. */
	private static int tx(int c) {
		return 16 + ((c - 1) % 4) * 15;
	}

	private static int ty(int c) {
		return c <= 4 ? 11 : 30;
	}

	/** A grid of texels, drawn on with hard edges. */
	private static final class Pix {
		final int w, h;
		final int[] p;

		Pix(int w, int h) {
			this.w = w;
			this.h = h;
			this.p = new int[w * h];
		}

		int get(int x, int y) {
			return x < 0 || y < 0 || x >= w || y >= h ? 0 : p[y * w + x];
		}

		/** Sets a texel; a translucent colour is laid over what is there. */
		void set(int x, int y, int c) {
			if (x < 0 || y < 0 || x >= w || y >= h || (c >>> 24) == 0) {
				return;
			}
			int a = c >>> 24;
			if (a == 255) {
				p[y * w + x] = c;
			} else {
				int d = p[y * w + x];
				p[y * w + x] = Canvas.lerp(d | 0xFF000000, c | 0xFF000000, a / 255.0) & 0x00FFFFFF | Math.max(a, d >>> 24) << 24;
			}
		}

		void rect(int x0, int y0, int x1, int y1, int c) {
			for (int y = y0; y <= y1; y++) {
				for (int x = x0; x <= x1; x++) {
					set(x, y, c);
				}
			}
		}

		/** A box: filled, a dark outline, lit along its top and left, shaded along its bottom and right. */
		void box(int x0, int y0, int x1, int y1, int fill, int lit, int dark, boolean outline) {
			rect(x0, y0, x1, y1, fill);
			int o = outline ? 1 : 0;
			rect(x0 + o, y0 + o, x1 - o, y0 + o, lit);
			rect(x0 + o, y0 + o, x0 + o, y1 - o, lit);
			rect(x0 + o, y1 - o, x1 - o, y1 - o, dark);
			rect(x1 - o, y0 + o + 1, x1 - o, y1 - o, dark);
			if (outline) {
				rect(x0 + 1, y0, x1 - 1, y0, OUT);
				rect(x0 + 1, y1, x1 - 1, y1, OUT);
				rect(x0, y0 + 1, x0, y1 - 1, OUT);
				rect(x1, y0 + 1, x1, y1 - 1, OUT);
			}
		}

		/** Is (dx, dy) inside a pixel circle of radius r round a texel? */
		static boolean in(int dx, int dy, double r) {
			return dx * dx + dy * dy <= r * r + r * 0.8;
		}

		void disc(int cx, int cy, double r, int c) {
			int ri = (int) Math.ceil(r);
			for (int dy = -ri; dy <= ri; dy++) {
				for (int dx = -ri; dx <= ri; dx++) {
					if (in(dx, dy, r)) {
						set(cx + dx, cy + dy, c);
					}
				}
			}
		}

		/** A disc lit from the top left: light texels on that side, dark on the other, base between. */
		void ball(int cx, int cy, double r, int lit, int base, int dark) {
			int ri = (int) Math.ceil(r);
			for (int dy = -ri; dy <= ri; dy++) {
				for (int dx = -ri; dx <= ri; dx++) {
					if (in(dx, dy, r)) {
						boolean edge = !in(dx + 1, dy, r) || !in(dx, dy + 1, r) || !in(dx - 1, dy, r) || !in(dx, dy - 1, r);
						int s = dx + dy;
						set(cx + dx, cy + dy, s <= -r * 0.9 || (edge && s < 0) ? lit : s >= r * 0.9 || (edge && s > 0) ? dark : base);
					}
				}
			}
		}

		void digit(int d, int x, int y, int c) {
			String g = DIGITS[d];
			for (int i = 0; i < 15; i++) {
				if (g.charAt(i) == '1') {
					set(x + i % 3, y + i / 3, c);
				}
			}
		}

		/** Speckles: a share of the texels in the box that hold `on` turned to c (the grain of a block's texture). */
		void grain(int x0, int y0, int x1, int y1, int on, int c, double share, int seed) {
			for (int y = y0; y <= y1; y++) {
				for (int x = x0; x <= x1; x++) {
					if (get(x, y) == on && Canvas.hash(x * 73 + y * 977 + seed) < share) {
						set(x, y, c);
					}
				}
			}
		}

		/** Blown up f times, hard edges. */
		Canvas canvas(int f) {
			Canvas c = new Canvas(w * f, h * f);
			for (int y = 0; y < h; y++) {
				for (int x = 0; x < w; x++) {
					int v = p[y * w + x];
					if ((v >>> 24) != 0) {
						for (int yy = 0; yy < f; yy++) {
							for (int xx = 0; xx < f; xx++) {
								c.set(x * f + xx, y * f + yy, v);
							}
						}
					}
				}
			}
			return c;
		}
	}

	/** How many screen pixels a texel takes (two GUI units each). */
	private static int factor(double k) {
		return Math.max(1, (int) Math.round(2 * k));
	}

	/**
	 * The engine: the pistons placed in their bores, the one under the mouse lit, a red rim on every bore while a wrong
	 * one costs time.
	 */
	public static Canvas engine(double k, Set<Integer> placed, int hover, boolean locked) {
		Pix p = new Pix(70, 42);
		// the headers: copper pipes from each bore out to a collector along the top and the bottom
		for (int bank = 0; bank < 2; bank++) {
			int run = bank == 0 ? 0 : 41, stub = bank == 0 ? 1 : 40;
			p.rect(14, run, 69, run, C2);
			p.rect(14, run, 69, run, bank == 0 ? C1 : C3);
			for (int i = 1; i <= 4; i++) {
				int x = tx(i);
				p.rect(x - 1, stub, x + 1, stub, C2);
				p.set(x - 1, stub, C1);
				p.set(x + 1, stub, C3);
			}
		}
		// the block: iron, grainy, outlined
		p.box(7, 2, 68, 39, I3, I2, I4, true);
		p.grain(8, 3, 67, 38, I3, I4, 0.09, 1);
		p.grain(8, 3, 67, 38, I3, I2, 0.05, 2);
		// the decks: lighter faces, a step down to them (shaded on the far side)
		for (int bank = 0; bank < 2; bank++) {
			int y0 = bank == 0 ? 4 : 24, y1 = bank == 0 ? 17 : 37;
			p.rect(9, y0, 66, y1, I2);
			p.rect(9, y0, 66, y0, I1);
			p.rect(9, y0, 9, y1, I1);
			p.rect(10, y1, 66, y1, I4);
			p.rect(66, y0 + 1, 66, y1, I4);
			p.grain(10, y0 + 1, 65, y1 - 1, I2, I3, 0.05, 3 + bank);
			// the head bolts between the bores, along both edges
			for (int i = 0; i < 3; i++) {
				int x = 23 + i * 15;
				for (int y : new int[] {y0 + 1, y1 - 2}) {
					p.set(x, y, I1);
					p.set(x + 1, y, I4);
					p.set(x, y + 1, I4);
					p.set(x + 1, y + 1, I5);
				}
			}
		}
		// the fuel rails, an injector (lapis) at each bore
		for (int y : new int[] {18, 23}) {
			p.rect(10, y, 65, y, I1);
			for (int i = 1; i <= 4; i++) {
				p.set(tx(i), y, BL2);
				p.set(tx(i) - 1, y, BL1);
			}
		}
		// the intake in the valley: redstone red, runner joints at the bores; the throttle body at the front
		p.rect(12, 19, 64, 22, R2);
		p.rect(12, 19, 64, 19, R1);
		p.rect(12, 22, 64, 22, R3);
		p.rect(11, 19, 11, 22, OUT);
		p.rect(65, 19, 65, 22, OUT);
		for (int i = 1; i <= 4; i++) {
			p.rect(tx(i) + 7, 20, tx(i) + 7, 21, R3);
		}
		p.rect(8, 19, 10, 22, I2);
		p.set(9, 20, HOLE);
		p.set(9, 21, HOLE);
		p.set(8, 19, I1);
		p.set(10, 22, I4);
		// the front: the timing cover and its three pulleys, the belt round them
		p.box(1, 4, 6, 37, I4, I3, I5, true);
		p.rect(2, 7, 2, 34, BLACK);
		p.rect(5, 7, 5, 34, BLACK);
		for (int y : new int[] {8, 20, 33}) {
			p.disc(3, y, 1.6, BLACK);
			p.set(3, y, I2);
			p.set(4, y, I3);
			p.set(3, y + 1, I4);
			p.set(4, y + 1, I3);
		}
		// the bores: a copper fire ring, the dark hole with its far wall lit; the pistons in them
		for (int i = 1; i <= 8; i++) {
			int x = tx(i), y = ty(i);
			int r1 = locked ? R1 : i == hover ? WHITE : C1, r2 = locked ? R2 : i == hover ? I1 : C2, r3 = locked ? R3 : i == hover ? I3 : C3;
			p.ball(x, y, 5, r1, r2, r3);
			for (int dy = -4; dy <= 4; dy++) {
				for (int dx = -4; dx <= 4; dx++) {
					if (Pix.in(dx, dy, 4)) {
						boolean wall = !Pix.in(dx + 1, dy + 1, 4) || !Pix.in(dx + 2, dy + 2, 4);
						p.set(x + dx, y + dy, wall && dx + dy > 0 ? WALL : HOLE);
					}
				}
			}
			if (placed.contains(i)) {
				p.ball(x, y, 3.6, I1, I2, I4);
				p.rect(x - 2, y - 3, x - 2, y - 3, WHITE);
				p.digit(i, x - 1, y - 2, 0xFF2E7D32);
			} else {
				p.digit(i, x - 1, y - 2, i == hover ? WHITE : I3);
			}
		}
		return p.canvas(factor(k));
	}

	/** The refuel: the rig on the left, its hose to the nozzle in the cell's filler, the cell filled to fuel (%). */
	public static Canvas fuel(double k, int fuel) {
		Pix p = new Pix(75, 33);
		// the base: hazard stripes, outlined
		for (int y = 29; y <= 32; y++) {
			for (int x = 1; x <= 17; x++) {
				p.set(x, y, ((x + y) / 2) % 2 == 0 ? G2 : BLACK);
			}
		}
		p.rect(1, 29, 17, 29, OUT);
		p.rect(1, 32, 17, 32, OUT);
		p.rect(1, 29, 1, 32, OUT);
		p.rect(17, 29, 17, 32, OUT);
		// the tank: a red cylinder (its columns from lit to shaded), a white band, a cap and a valve wheel on top
		int[] red = {OUT, R2, R1, R1, R2, R2, R2, R2, R2, R3, R3, R3, OUT};
		int[] white = {OUT, I3, WHITE, WHITE, I1, I1, I1, I1, I2, I2, I3, I3, OUT};
		for (int i = 0; i < 13; i++) {
			int x = 3 + i;
			p.rect(x, 6, x, 28, red[i]);
			p.rect(x, 19, x, 22, white[i]);
		}
		p.rect(4, 5, 14, 5, OUT);
		p.set(3, 6, 0);
		p.set(15, 6, 0);
		p.set(4, 6, OUT);
		p.set(14, 6, OUT);
		p.rect(4, 7, 13, 7, R1);
		// the drop on the band
		p.set(9, 19, BLACK);
		p.rect(8, 20, 10, 21, BLACK);
		p.set(9, 22, BLACK);
		p.set(8, 20, 0xFF4A4A4A);
		p.box(6, 3, 12, 5, I3, I2, I4, true);
		p.rect(9, 1, 9, 2, I4);
		p.rect(7, 0, 11, 0, R2);
		p.rect(7, 0, 8, 0, R1);
		// the gauge: an iron rim, a white face, the red needle
		p.disc(9, 12, 3.2, OUT);
		p.disc(9, 12, 2.4, WHITE);
		p.set(8, 11, I1);
		p.set(9, 12, BLACK);
		p.set(10, 11, R2);
		p.set(11, 10, R2);
		p.set(7, 14, I3);
		p.set(11, 14, I3);
		// the hose: black rubber up from the tank and over to the nozzle, a light streak along it
		int[][] hose = {{16, 9}, {17, 8}, {18, 6}, {19, 5}, {20, 4}, {21, 3}, {22, 2}, {23, 2}, {24, 1}, {25, 1}, {26, 1}, {27, 1}, {28, 2},
				{29, 2}, {30, 3}, {31, 3}};
		for (int[] h : hose) {
			p.set(h[0], h[1], BLACK);
			p.set(h[0], h[1] + 1, OUT);
			p.set(h[0], h[1] + 2, 0xFF1A1A1A);
		}
		for (int[] h : hose) {
			if (h[0] % 2 == 0) {
				p.set(h[0], h[1], 0xFF555555);
			}
		}
		p.rect(15, 9, 16, 11, I3);
		p.set(15, 9, I1);
		// the cell: outlined, an iron frame with rivets, the glass, the fuel behind it
		int x0 = 30, y0 = 10, x1 = 72, y1 = 30;
		p.box(x0, y0, x1, y1, I3, I2, I4, true);
		p.set(x0, y0, 0);
		p.set(x1, y0, 0);
		p.set(x0, y1, 0);
		p.set(x1, y1, 0);
		p.set(x0 + 1, y0 + 1, OUT);
		p.set(x1 - 1, y0 + 1, OUT);
		p.set(x0 + 1, y1 - 1, OUT);
		p.set(x1 - 1, y1 - 1, OUT);
		int gx0 = x0 + 3, gy0 = y0 + 3, gx1 = x1 - 3, gy1 = y1 - 3;
		p.rect(gx0 - 1, gy0 - 1, gx1 + 1, gy0 - 1, OUT);
		p.rect(gx0 - 1, gy1 + 1, gx1 + 1, gy1 + 1, I2);
		p.rect(gx0 - 1, gy0, gx0 - 1, gy1, OUT);
		p.rect(gx1 + 1, gy0, gx1 + 1, gy1, I2);
		p.rect(gx0, gy0, gx1, gy1, GLASS);
		p.rect(gx0, gy0, gx1, gy0, GLASS_TOP);
		for (int x = x0 + 4; x <= x1 - 4; x += 6) {
			for (int y : new int[] {y0 + 1, y1 - 1}) {
				p.set(x, y, I1);
				p.set(x + 1, y, I5);
			}
		}
		// the fuel: up to the level (as the window's drops reckon it), a light top, deeper below, a few bubbles
		double f = Math.clamp(fuel / 100.0, 0, 1);
		int level = (int) Math.round((CELL_Y1 - 1.5 - (CELL_Y1 - CELL_Y0 - 3) * f) / 2);
		if (fuel > 0) {
			boolean low = fuel < 20;
			int c0 = low ? LOW0 : F0, c1 = low ? LOW1 : F1, c2 = low ? LOW2 : F2, c3 = low ? LOW3 : F3;
			int top = Math.max(gy0, level), span = Math.max(1, gy1 - top);
			for (int y = top; y <= gy1; y++) {
				double t = (y - top) / (double) span;
				int c = y == top ? c0 : t < 0.45 ? c1 : t < 0.85 ? c2 : c3;
				p.rect(gx0, y, gx1, y, c);
			}
			for (int b = 0; b < 9; b++) {
				int bx = gx0 + 2 + (int) (Canvas.hash(b * 7 + 1) * (gx1 - gx0 - 4));
				int by = top + 2 + (int) (Canvas.hash(b * 13 + 5) * Math.max(1, gy1 - top - 3));
				if (by < gy1 && by > top + 1) {
					p.set(bx, by, c0);
				}
			}
		}
		// the glass: a shine down its left side and a glint at the top
		for (int y = gy0 + 1; y <= gy1 - 2; y++) {
			p.set(gx0 + 1, y, 0x40FFFFFF);
		}
		p.rect(gx0 + 3, gy0 + 1, gx0 + 8, gy0 + 1, 0x30FFFFFF);
		// the marks at a quarter, half and three quarters
		for (int q = 1; q <= 3; q++) {
			int my = (int) Math.round((CELL_Y1 - 1.5 - (CELL_Y1 - CELL_Y0 - 3) * q / 4.0) / 2);
			p.rect(gx1 - (q == 2 ? 3 : 1), my, gx1, my, 0xB0FFFFFF);
		}
		// the filler: the iron neck into the cell, a gold collar, the nozzle on it, its black grip
		p.box(34, 7, 37, 10, I3, I2, I4, false);
		p.rect(33, 7, 33, 9, OUT);
		p.rect(38, 7, 38, 9, OUT);
		p.rect(33, 6, 38, 6, G2);
		p.set(33, 6, G1);
		p.set(38, 6, G3);
		p.box(32, 2, 39, 5, I2, I1, I4, true);
		p.rect(40, 1, 44, 2, BLACK);
		p.rect(40, 1, 44, 1, 0xFF4A4A4A);
		p.rect(40, 3, 41, 4, I4);
		p.set(45, 1, OUT);
		return p.canvas(factor(k));
	}
}
