package dev.laprace;

import dev.laprace.gfx.Labels;
import dev.laprace.ui.El;
import dev.laprace.ui.Ui;
import dev.laprace.ui.UiScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * The first time in a world: may the mod go online? Told as PepeLand's guideline for third-party tools asks (what is
 * only passed on, what is kept and why, how long, who sees it), before anything is sent. Off until the player agrees;
 * closed without an answer: still off, asked again next game.
 *
 * <p>The text is one translation key, a line each: "# " a heading, "- " a list item, "? " the question, else plain.
 */
public final class ConsentScreen extends UiScreen {
	private static final float PAD = 14, CAP = 3.6f, LINE = 7.5f, GAP = 3;
	private static boolean offered;

	private record Line(char kind, String text) {
	}

	private float W, H, cx0, cy0, s = 1;
	private List<Line> lines = List.of();

	public ConsentScreen() {
		super(Component.translatable("laprace.consent.title"));
	}

	/** Each tick: not asked yet, offered once a game (before the welcome). */
	public static void tick(Minecraft mc) {
		if (offered || LapConfig.INSTANCE.onlineAsked || mc.player == null || mc.gui.screen() != null || mc.player.tickCount < 40) {
			return;
		}
		offered = true;
		if (!JudgeBot.ON && System.getenv("LAPRACE_DEMO") == null) { // (test runs: not asked, stays offline)
			mc.gui.setScreen(new ConsentScreen());
		}
	}

	/** Asked (or skipped) this game already: the welcome may come after it. */
	public static boolean offeredThisGame() {
		return offered;
	}

	private static String tr(String key) {
		return Component.translatable(key).getString();
	}

	private void answer(boolean yes) {
		LapConfig.INSTANCE.online = yes;
		LapConfig.INSTANCE.onlineAsked = true;
		LapConfig.save();
		onClose();
	}

	@Override
	protected void layout() {
		W = Math.min(width - 16, 400);
		// fitted to the screen: a small window shrinks the text rather than cut it
		s = 1;
		for (int i = 0; i < 6; i++) {
			lines = wrap(tr("laprace.consent.body"), W - 2 * PAD, s);
			H = 34 + height(lines, s) + 34;
			if (H <= height - 12) {
				break;
			}
			s *= 0.9f;
		}
		cx0 = (width - W) / 2f;
		cy0 = Math.max(6, (height - H) / 2f);
		float bw = (W - 2 * PAD - 8) / 2;
		add(new El.Button(() -> tr("laprace.consent.no"), El.Style.PRIMARY, () -> answer(false)), cx0 + PAD, cy0 + H - 28, bw, 20);
		add(new El.Button(() -> tr("laprace.consent.yes"), El.Style.GHOST, () -> answer(true)), cx0 + PAD + bw + 8, cy0 + H - 28, bw, 20);
	}

	private static float height(List<Line> ls, float s) {
		float h = 0;
		for (int i = 0; i < ls.size(); i++) {
			boolean newBlock = i > 0 && ls.get(i).kind() != ls.get(i - 1).kind() && ls.get(i).kind() != ' ';
			h += (newBlock ? GAP * s : 0) + LINE * s;
		}
		return h;
	}

	private static String font(char kind) {
		return kind == '#' || kind == '?' ? Labels.BOLD : Labels.UI;
	}

	/** The text broken into lines that fit; a list item's next lines kept under its text (kind ' '). */
	private static List<Line> wrap(String text, float w, float s) {
		List<Line> out = new ArrayList<>();
		for (String para : text.split("\n")) {
			char kind = para.length() > 1 && para.charAt(1) == ' ' && "#-?".indexOf(para.charAt(0)) >= 0 ? para.charAt(0) : '.';
			String body = kind == '.' ? para : para.substring(2);
			float avail = kind == '-' ? w - 8 : w;
			StringBuilder line = new StringBuilder();
			boolean first = true;
			for (String word : body.split(" ")) {
				String next = line.isEmpty() ? word : line + " " + word;
				if (!line.isEmpty() && Ui.width(next, font(kind), CAP * s, 1) > avail) {
					out.add(new Line(first ? kind : kind == '-' ? ' ' : kind, line.toString()));
					first = false;
					line = new StringBuilder(word);
				} else {
					line = new StringBuilder(next);
				}
			}
			out.add(new Line(first ? kind : kind == '-' ? ' ' : kind, line.toString()));
		}
		return out;
	}

	@Override
	protected void back(GuiGraphicsExtractor g, double mx, double my, double k) {
		Ui.plainCard(g, cx0, cy0, W, H, k);
		Ui.title(g, tr("laprace.consent.title"), Labels.BOLD, 6.5, cx0 + PAD, cy0 + 12, -1, Ui.FG, k);
		float y = cy0 + 34;
		for (int i = 0; i < lines.size(); i++) {
			Line l = lines.get(i);
			if (i > 0 && l.kind() != lines.get(i - 1).kind() && l.kind() != ' ') {
				y += GAP * s;
			}
			switch (l.kind()) {
				case '#' -> Ui.text(g, l.text(), Labels.BOLD, CAP * s, cx0 + PAD, y, -1, Ui.GOLD, k);
				case '?' -> Ui.text(g, l.text(), Labels.BOLD, CAP * s, cx0 + PAD, y, -1, Ui.FG, k);
				case '-', ' ' -> {
					if (l.kind() == '-') {
						Ui.dot(g, cx0 + PAD + 2.5f, y + CAP * s / 2, 1.1f, Ui.ACCENT, k);
					}
					Ui.text(g, l.text(), Labels.UI, CAP * s, cx0 + PAD + 8, y, -1, Ui.FG, k);
				}
				default -> Ui.text(g, l.text(), Labels.UI, CAP * s, cx0 + PAD, y, -1, Ui.MUTED, k);
			}
			y += LINE * s;
		}
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(null);
	}
}
