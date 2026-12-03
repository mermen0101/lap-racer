package dev.laprace;

import dev.laprace.gfx.Labels;
import dev.laprace.ui.El;
import dev.laprace.ui.Ui;
import dev.laprace.ui.UiScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The host's invitations: everyone connected to our server with the mod, ticked on and off (a click on the row; all of
 * them at once; a search by name), then asked in with one button. Who is in the race already or asked and not
 * answered yet is shown, not ticked; who said no can be asked again. Back to the race screen after.
 */
public final class InviteScreen extends UiScreen {
	private static final float PAD = 16, ROW = 17;

	private final Set<String> picked = new LinkedHashSet<>();
	/** Asking pit crew for our own car in this race (an amateur one), not drivers into it. */
	private boolean crew;
	private String search = "";
	private boolean searchFocused;
	private String builtFor;
	private float W, H, cx0, cy0;
	private float scroll, scrollTo, listH;
	private long askedAt;
	/** The rows as built now: who can be ticked. */
	private final List<ServerRace.Player> pickable = new ArrayList<>();
	private int shownRows;

	public InviteScreen() {
		super(Component.translatable("laprace.invite.title"));
	}

	/** The players to ask to be our pit crew for this race (two at most). */
	public static void openCrew(Minecraft mc) {
		ServerRace.askPlayers();
		InviteScreen s = new InviteScreen();
		s.crew = true;
		s.askedAt = System.currentTimeMillis();
		mc.gui.setScreen(s);
	}

	public static void open(Minecraft mc) {
		ServerRace.askPlayers();
		InviteScreen s = new InviteScreen();
		s.askedAt = System.currentTimeMillis();
		mc.gui.setScreen(s);
	}

	private static String tr(String key, Object... args) {
		return Component.translatable(key, args).getString();
	}

	/** What a player is to the race now: "in", "pending", "declined", "crew" or "" (nothing yet). */
	private String stateOf(ServerRace r, ServerRace.Player p) {
		if (r == null) {
			return "";
		}
		if (crew) {
			if (r.drivers.stream().anyMatch(d -> d.uuid().equals(p.uuid()))) {
				return "in";
			}
			if (r.crews.stream().anyMatch(c -> c.has(p.name()))) {
				return "crew";
			}
			return r.crewAsks.stream().anyMatch(a -> a.uuid().equals(p.uuid())) ? "pending" : "";
		}
		if (r.drivers.stream().anyMatch(d -> d.uuid().equals(p.uuid()))) {
			return "in";
		}
		for (ServerRace.Invite i : r.invited) {
			if (i.uuid().equals(p.uuid())) {
				return i.pending() ? "pending" : "declined";
			}
		}
		return "";
	}

	private String stamp() {
		ServerRace r = ServerRace.current();
		StringBuilder sb = new StringBuilder(search).append('|').append(ServerRace.playersAt()).append('|');
		if (r != null) {
			sb.append(r.id).append(r.status).append(r.drivers.size());
			r.invited.forEach(i -> sb.append(i.uuid(), 0, 4).append(i.pending()));
		}
		return sb.toString();
	}

	private List<ServerRace.Player> listed() {
		String q = search.trim().toLowerCase(Locale.ROOT);
		List<ServerRace.Player> l = new ArrayList<>();
		for (ServerRace.Player p : ServerRace.players()) {
			if (q.isEmpty() || p.name().toLowerCase(Locale.ROOT).contains(q)) {
				l.add(p);
			}
		}
		return l;
	}

	@Override
	protected void layout() {
		builtFor = stamp();
		ServerRace r = ServerRace.current();
		W = Math.min(width - 20, 320);
		H = Math.min(height - 20, 330);
		cx0 = (width - W) / 2f;
		cy0 = Math.max(10, (height - H) / 2f);
		float x = cx0 + PAD, w = W - 2 * PAD;
		// the search, and all at once
		EditBox box = new EditBox(font, 0, 0, 100, 10, Component.literal(""));
		box.setMaxLength(16);
		box.setHint(Component.literal(tr("laprace.invite.search")));
		box.setValue(search);
		box.setResponder(v -> {
			search = v;
			searchFocused = true;
		});
		addWidget(box);
		add(new El.Text(box), x, cy0 + 58, w - 96, 18);
		if (searchFocused) {
			setFocused(box);
			box.setFocused(true);
		}
		List<ServerRace.Player> list = listed();
		pickable.clear();
		for (ServerRace.Player p : list) {
			String st = stateOf(r, p);
			if (st.isEmpty() || "declined".equals(st)) {
				pickable.add(p);
			}
		}
		picked.removeIf(u -> !canPick(r, u)); // (gone offline, or in / asked meanwhile)
		El.Button allBtn = add(new El.Button(() -> tr(allPicked() ? "laprace.invite.none" : "laprace.invite.all"), El.Style.GHOST, () -> {
			if (allPicked()) {
				pickable.forEach(p -> picked.remove(p.uuid()));
			} else {
				pickable.forEach(p -> picked.add(p.uuid()));
			}
			searchFocused = false;
			rebuildWidgets();
		}), x + w - 90, cy0 + 58, 90, 18);
		allBtn.enabled = !pickable.isEmpty();
		// the list
		clipY0 = cy0 + 84;
		clipY1 = cy0 + H - 40;
		float y = clipY0 + 2;
		shownRows = list.size();
		for (ServerRace.Player p : list) {
			String st = stateOf(r, p);
			El.Check c = new El.Check(p::name, () -> st.isEmpty() ? "" : tr("laprace.invite.state." + st),
					() -> picked.contains(p.uuid()), () -> {
						if (!picked.remove(p.uuid())) {
							picked.add(p.uuid());
						}
						searchFocused = false;
						setFocused(null);
					});
			c.enabled = st.isEmpty() || "declined".equals(st);
			c.clip = true;
			add(c, x, y - scroll, w, ROW - 2);
			y += ROW;
		}
		listH = y - clipY0;
		scrollTo = Math.clamp(scrollTo, 0, maxScroll());
		// ask them in, or back
		float by = cy0 + H - 32;
		El.Button go = add(new El.Button(() -> picked.isEmpty() ? tr("laprace.invite.send_none") : tr("laprace.invite.send", picked.size()), El.Style.PRIMARY, () -> {
			if (!picked.isEmpty()) {
				if (crew) {
					ServerRace.crewInvite(List.copyOf(picked));
				} else {
					ServerRace.invite(List.copyOf(picked));
				}
				picked.clear();
				RaceScreen.open(minecraft);
			}
		}), x, by, w - 96, 22);
		go.enabled = !picked.isEmpty() && r != null;
		add(new El.Button(() -> tr("laprace.invite.back"), El.Style.GHOST, () -> RaceScreen.open(minecraft)), x + w - 90, by, 90, 22);
	}

	private boolean allPicked() {
		return !pickable.isEmpty() && pickable.stream().allMatch(p -> picked.contains(p.uuid()));
	}

	/** Whether this player can be asked in now (online, not in, not asked yet); a ticked one hidden by the search stays. */
	private boolean canPick(ServerRace r, String uuid) {
		for (ServerRace.Player p : ServerRace.players()) {
			if (p.uuid().equals(uuid)) {
				String st = stateOf(r, p);
				return st.isEmpty() || "declined".equals(st);
			}
		}
		return false;
	}

	private float maxScroll() {
		return Math.max(0, listH + 2 - (clipY1 - clipY0));
	}

	@Override
	protected void place() {
		float was = scroll;
		scroll = Ui.ease(scroll, scrollTo);
		float d = scroll - was;
		if (d != 0) {
			for (El e : els) {
				if (e.clip) {
					e.y -= d;
				}
			}
		}
	}

	@Override
	public boolean mouseScrolled(double mx, double my, double dx, double dy) {
		if (my >= clipY0 && my < clipY1) {
			scrollTo = Math.clamp(scrollTo - (float) dy * ROW * 2, 0, maxScroll());
			return true;
		}
		return super.mouseScrolled(mx, my, dx, dy);
	}

	@Override
	public void tick() {
		long now = System.currentTimeMillis();
		if (now - askedAt > 3000) {
			askedAt = now; // (who is online changes: asked again every 3 s)
			ServerRace.askPlayers();
		}
		ServerRace r = ServerRace.current();
		if (r == null || !("open".equals(r.status) || "break".equals(r.status))) {
			RaceScreen.open(minecraft); // (the race is under way or gone: nobody to invite)
			return;
		}
		if (!stamp().equals(builtFor)) {
			rebuildWidgets();
		}
	}

	@Override
	protected void back(GuiGraphicsExtractor g, double mx, double my, double k) {
		Ui.card(g, cx0, cy0, W, H, k);
		float x = cx0 + PAD, x1 = cx0 + W - PAD;
		ServerRace r = ServerRace.current();
		Ui.text(g, tr("laprace.invite.kicker").toUpperCase(Locale.ROOT), Labels.BOLD, 3.6, x, cy0 + PAD, -1, Ui.ACCENT, k);
		Ui.title(g, tr(crew ? "laprace.crew.ask_title" : "laprace.invite.title"), Labels.BOLD, 9, x, cy0 + PAD + 9, -1, Ui.FG, k);
		String sub = tr("laprace.invite.sub", ServerRace.players().size(), picked.size())
				+ (r != null ? " · " + Track.displayName(r.track) : "");
		Ui.text(g, sub, Labels.UI, 4.2, x, cy0 + PAD + 28, -1, Ui.MUTED, k);
		g.fill(Math.round(x), Math.round(cy0 + 54), Math.round(x1), Math.round(cy0 + 54) + 1, Ui.LINE);
		if (shownRows == 0) {
			String t = ServerRace.playersAt() == 0 ? tr("laprace.invite.loading")
					: search.isBlank() ? tr("laprace.invite.empty") : tr("laprace.invite.no_match");
			Ui.text(g, t, Labels.UI, 4.4, cx0 + W / 2, clipY0 + 14, 0, Ui.DIM, k);
		}
		float max = maxScroll();
		if (max > 0) {
			float band = clipY1 - clipY0, bh = band * band / (band + max);
			Ui.fill(g, cx0 + W - 7, clipY0 + (band - bh) * scroll / max, 3, bh, 1.5f, Ui.CARD3, k);
		}
		g.fill(Math.round(x), Math.round(clipY1) + 1, Math.round(x1), Math.round(clipY1) + 2, Ui.LINE);
	}

	@Override
	protected void front(GuiGraphicsExtractor g, double mx, double my, double k) {
		String err = ServerRace.error();
		if (err != null) {
			String m = tr("laprace.race.err." + err);
			float w = (float) Ui.width(m, Labels.BOLD, 4.4, k) + 20;
			float y = Math.max(2, cy0 - 22);
			Ui.fill(g, (width - w) / 2, y, w, 16, 8, 0xF0E8302A, k);
			Ui.text(g, m, Labels.BOLD, 4.4, width / 2f, y + 5.8f, 0, 0xFFFFFFFF, k);
		}
	}
}
