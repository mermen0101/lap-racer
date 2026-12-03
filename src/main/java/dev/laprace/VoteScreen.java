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
 * The black flag's vote: a driver he wronged picks how the black-flagged driver goes (a zombie, lava, TNT), the votes
 * so far beside each. The vote can be changed until the judge holds the execution (pulls that lever in the world).
 * Opened on the race key while the vote is on; closes by itself when it is over.
 */
public final class VoteScreen extends UiScreen {
	private static final float PAD = 16;
	private static final List<String> WAYS = List.of("zombie", "lava", "tnt");

	private float W, H, cx0, cy0;
	/** What we picked here (the server tells only that we voted, not how). */
	private static String mine;
	private static String mineFor;
	private String builtFor = "";

	public VoteScreen() {
		super(Component.translatable("laprace.vote.title"));
	}

	public static void open(Minecraft mc) {
		mc.gui.setScreen(new VoteScreen());
	}

	private static String tr(String key, Object... args) {
		return Component.translatable(key, args).getString();
	}

	private static String stamp(ServerRace r) {
		return r == null || r.blackUuid == null ? "" : r.blackUuid + r.votes + r.voted.size();
	}

	@Override
	protected void layout() {
		ServerRace r = ServerRace.current();
		builtFor = stamp(r);
		W = Math.min(width - 20, 280);
		H = 186;
		cx0 = (width - W) / 2f;
		cy0 = Math.max(10, (height - H) / 2f);
		if (r == null || r.blackUuid == null) {
			return;
		}
		if (!r.blackUuid.equals(mineFor)) {
			mine = null;
			mineFor = r.blackUuid;
		}
		float x = cx0 + PAD, w = W - 2 * PAD, y = cy0 + 66;
		for (String way : WAYS) {
			int n = r.votes.getOrDefault(way, 0);
			El.Button b = add(new El.Button(() -> tr("laprace.vote." + way) + (n > 0 ? " · " + n : "") + (way.equals(mine) ? "  ✓" : ""),
					way.equals(mine) ? El.Style.PRIMARY : El.Style.GHOST, () -> {
						mine = way;
						ServerRace.vote(way);
						rebuildWidgets();
					}), x, y, w, 22);
			b.enabled = r.votesMe();
			y += 26;
		}
		add(new El.Button(() -> tr("laprace.vote.close"), El.Style.GHOST, this::onClose), x + w - 90, cy0 + H - 30, 90, 20);
	}

	@Override
	public void tick() {
		ServerRace r = ServerRace.current();
		if (r == null || r.blackUuid == null) {
			onClose(); // (the execution held or called off)
			return;
		}
		if (!stamp(r).equals(builtFor)) {
			rebuildWidgets();
		}
	}

	@Override
	protected void back(GuiGraphicsExtractor g, double mx, double my, double k) {
		Ui.card(g, cx0, cy0, W, H, k);
		ServerRace r = ServerRace.current();
		if (r == null || r.blackUuid == null) {
			return;
		}
		float x = cx0 + PAD;
		Ui.text(g, tr("laprace.vote.kicker").toUpperCase(Locale.ROOT), Labels.BOLD, 3.6, x, cy0 + PAD, -1, Ui.ACCENT, k);
		Ui.title(g, tr("laprace.vote.title_name", r.blackName), Labels.BOLD, 9, x, cy0 + PAD + 9, -1, Ui.FG, k);
		String sub = r.votedMe() || mine != null ? tr("laprace.vote.sub_voted", r.voted.size(), r.voters.size())
				: tr("laprace.vote.sub", r.voted.size(), r.voters.size());
		Ui.text(g, sub, Labels.UI, 4.2, x, cy0 + PAD + 28, -1, Ui.MUTED, k);
	}
}
