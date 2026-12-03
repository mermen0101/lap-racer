package dev.laprace.gfx;

import java.awt.Font;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/** Our TTF files loaded into AWT, for text baked into textures (dial numbers, labels). */
final class AwtFonts {
	private static final Map<String, Font> FONTS = new HashMap<>();

	private AwtFonts() {
	}

	/**
	 * At the game's start, off the render thread: our fonts loaded and Java2D's text drawing woken once (the first
	 * text it draws costs ~140 ms: it was the HUD's first frame, a freeze when getting into a boat).
	 */
	static void warmUp(String... files) {
		Thread t = new Thread(() -> {
			long t0 = System.nanoTime();
			try {
				java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(64, 32, java.awt.image.BufferedImage.TYPE_INT_ARGB);
				java.awt.Graphics2D g = img.createGraphics();
				g.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
				java.awt.font.FontRenderContext frc = new java.awt.font.FontRenderContext(null, true, true);
				for (String f : files) {
					Font font = get(f, 20f);
					g.fill(font.createGlyphVector(frc, "0123456789 HЙ:.").getOutline(2, 24));
				}
				g.dispose();
				dev.laprace.LapRaceClient.LOG.info("fonts ready in {} ms", Math.round((System.nanoTime() - t0) / 1e6));
			} catch (RuntimeException | Error e) {
				dev.laprace.LapRaceClient.LOG.warn("fonts warm-up: {}", e.toString());
			}
		}, "laprace-fonts");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		t.start();
	}

	static synchronized Font get(String file, float px) {
		Font base = FONTS.computeIfAbsent(file, f -> {
			long t0 = System.nanoTime();
			try (InputStream in = AwtFonts.class.getResourceAsStream("/assets/laprace/font/" + f)) {
				if (in != null) {
					Font font = Font.createFont(Font.TRUETYPE_FONT, in);
					dev.laprace.Perf.add("font load", System.nanoTime() - t0);
					return font;
				}
			} catch (Exception e) {
				// fall through to a system font
			}
			return new Font(Font.SANS_SERIF, Font.PLAIN, 12);
		});
		return base.deriveFont(px);
	}
}
