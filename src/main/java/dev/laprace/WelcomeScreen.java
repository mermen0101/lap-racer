package dev.laprace;

import dev.laprace.gfx.Labels;
import dev.laprace.ui.El;
import dev.laprace.ui.Ui;
import dev.laprace.ui.UiScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;

/**
 * The first time in a world with the mod: hello, the mod's keys (as bound now), then the training - the settings, one
 * by one ({@link SettingsScreen#startTour}). Skipped or done, it does not come by itself again; the settings keep a
 * button for it.
 */
public final class WelcomeScreen extends UiScreen {
	/** The keys told here: the mod's own (judges' and test ones left out). */
	private static final List<String> KEYS = List.of("race", "pit_box", "garage", "board", "mfd_prev", "mfd_next", "ok", "reboot",
			"appeal", "reset", "track");
	private static final float PAD = 16, LINE = 11;
	private static boolean offered;

	private float W, H, cx0, cy0;

	public WelcomeScreen() {
		super(Component.translatable("laprace.tour.welcome"));
	}

	/** Each tick: the first time in a world (the tour not done), offered once a game. */
	public static void tick(Minecraft mc) {
		if (offered || LapConfig.INSTANCE.tourDone || !LapConfig.INSTANCE.onlineAsked && !ConsentScreen.offeredThisGame() || mc.player == null || mc.gui.screen() != null || mc.player.tickCount < 60
				|| JudgeBot.ON || System.getenv("LAPRACE_DEMO") != null && !"tour".equals(System.getenv("LAPRACE_DEMO"))) {
			return;
		}
		offered = true;
		mc.gui.setScreen(new WelcomeScreen());
	}

	private static String tr(String key, Object... args) {
		return Component.translatable(key, args).getString();
	}

	@Override
	protected void layout() {
		W = Math.min(width - 20, 320);
		H = 74 + KEYS.size() * LINE + 40;
		cx0 = (width - W) / 2f;
		cy0 = Math.max(8, (height - H) / 2f);
		float bw = (W - 2 * PAD - 8) / 2;
		add(new El.Button(() -> tr("laprace.tour.go"), El.Style.PRIMARY, () -> SettingsScreen.startTour(null)), cx0 + PAD, cy0 + H - 30, bw, 22);
		add(new El.Button(() -> tr("laprace.tour.skip"), El.Style.GHOST, () -> {
			LapConfig.INSTANCE.tourDone = true;
			LapConfig.save();
			onClose();
		}), cx0 + PAD + bw + 8, cy0 + H - 30, bw, 22);
	}

	@Override
	protected void back(GuiGraphicsExtractor g, double mx, double my, double k) {
		Ui.card(g, cx0, cy0, W, H, k);
		Ui.title(g, tr("laprace.tour.welcome"), Labels.BOLD, 8, cx0 + PAD, cy0 + 16, -1, Ui.FG, k);
		Ui.text(g, tr("laprace.tour.welcome_sub"), Labels.UI, 3.9, cx0 + PAD, cy0 + 40, -1, Ui.MUTED, k);
		Ui.text(g, tr("laprace.tour.keys_head").toUpperCase(Locale.ROOT), Labels.BOLD, 3.4, cx0 + PAD, cy0 + 56, -1, Ui.ACCENT, k);
		float y = cy0 + 66;
		for (String key : KEYS) {
			String cap = Component.keybind("key.laprace." + key).getString().toUpperCase(Locale.ROOT);
			float cw = (float) Ui.width(cap, Labels.BOLD, 3.8, k) + 8;
			Ui.fill(g, cx0 + PAD, y - 1.5f, Math.max(16, cw), 9, 2, Ui.CARD3, k);
			Ui.text(g, cap, Labels.BOLD, 3.8, cx0 + PAD + Math.max(16, cw) / 2, y, 0, Ui.FG, k);
			Ui.text(g, tr("key.laprace." + key), Labels.UI, 3.9, cx0 + PAD + 46, y, -1, Ui.mix(Ui.FG, Ui.MUTED, 0.25f), k);
			y += LINE;
		}
	}

	@Override
	public void onClose() {
		minecraft.gui.setScreen(null);
	}
}
