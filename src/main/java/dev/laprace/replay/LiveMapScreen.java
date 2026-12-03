package dev.laprace.replay;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.laprace.Track;
import dev.laprace.gfx.Labels;
import dev.laprace.ui.Ui;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * The live map on the whole screen (pit crews; judges have it in their window too): the map on the left, the timing
 * tower on the right as on a Formula 1 broadcast - place, the team's colour, the three-letter code, the gap to the
 * leader, and what is going on (in the box, a drive-through due, seconds added, out, not in the game). A click on a
 * row or a car rings it on the map.
 */
public final class LiveMapScreen extends Screen {
	private String selected;
	private final List<float[]> rowHits = new ArrayList<>();
	private final List<String> rowCars = new ArrayList<>();
	private LiveMap.Hover hover = LiveMap.Hover.NONE;

	public LiveMapScreen() {
		super(Component.translatable("laprace.map.title"));
	}

	public static void open(net.minecraft.client.Minecraft mc) {
		MapFeed.want();
		mc.gui.setScreen(new LiveMapScreen());
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float partial) {
		Ui.sync();
		double k = minecraft.getWindow().getGuiScale();
		Ui.fill(g, 0, 0, width, height, 0, 0xE60A0B0D, k);
		float towerW = Math.min(190, width * 0.3f);
		float mapW = width - towerW - 24;
		JsonObject d = MapFeed.data();
		// the head: the track, the state
		String track = MapFeed.track();
		String head = track != null ? Track.displayName(track) : I18n.get("laprace.map.title");
		Ui.title(g, head.toUpperCase(java.util.Locale.ROOT), Labels.BOLD, 6, 14, 10, -1, Ui.FG, k);
		if (d != null && d.has("red") && d.get("red").getAsBoolean()) {
			Ui.fill(g, 14 + (float) Ui.width(head.toUpperCase(java.util.Locale.ROOT), Labels.BOLD, 6, k) + 14, 8, 70, 13, 2, 0xFFD8231E, k);
			Ui.text(g, I18n.get("laprace.red.banner"), Labels.BOLD, 4, 14 + (float) Ui.width(head.toUpperCase(java.util.Locale.ROOT), Labels.BOLD, 6, k) + 49, 12.5f, 0, 0xFFFFFFFF, k);
		}
		hover = LiveMap.draw(g, 8, 26, mapW, height - 34, k, mx, my, selected, d != null && d.has("judge") && d.get("judge").getAsBoolean());
		tower(g, width - towerW - 10, 26, towerW, mx, my, k);
		Ui.text(g, I18n.get("laprace.map.hint"), Labels.UI, 3.4, 14, height - 10, -1, 0xFF6B7280, k);
	}

	/** The timing tower. */
	private void tower(GuiGraphicsExtractor g, float x, float y, float w, int mx, int my, double k) {
		rowHits.clear();
		rowCars.clear();
		JsonObject d = MapFeed.data();
		int laps = d != null && d.has("laps") ? d.get("laps").getAsInt() : 0;
		int lead = 0;
		for (JsonElement e : MapFeed.cars()) {
			lead = Math.max(lead, e.getAsJsonObject().get("laps").getAsInt());
		}
		Ui.fill(g, x, y, w, 16, 3, 0xFF15171A, k);
		Ui.text(g, laps > 0 ? I18n.get("laprace.map.lap_of", Math.min(laps, lead + 1), laps) : I18n.get("laprace.map.lap", lead + 1), Labels.BOLD, 4.4, x + 8, y + 5.5f, -1, 0xFFFFFFFF, k);
		float ry = y + 20;
		for (JsonElement e : MapFeed.cars()) {
			JsonObject c = e.getAsJsonObject();
			if (ry > height - 20) {
				break;
			}
			String u = c.get("uuid").getAsString();
			float[] hit = {x, ry, w, 13};
			rowHits.add(hit);
			rowCars.add(u);
			boolean sel = u.equals(selected), hov = mx >= x && mx < x + w && my >= ry && my < ry + 13;
			Ui.fill(g, x, ry, w, 13, 2, sel ? 0xFF2A2F36 : hov ? 0xFF1E2227 : 0xE6121418, k);
			int pos = c.get("pos").getAsInt();
			Ui.text(g, String.valueOf(pos), Labels.BOLD, 4.2, x + 10, ry + 4.2f, 0, 0xFFFFFFFF, k);
			Ui.fill(g, x + 19, ry + 2.5f, 2, 8, 1, LiveMap.color(c), k);
			boolean out = c.has("out");
			Ui.text(g, c.get("code").getAsString(), Labels.BOLD, 4.4, x + 25, ry + 4f, -1, out ? 0xFF6B7280 : 0xFFFFFFFF, k);
			// the gap, or what is going on
			String right;
			int col = 0xFFB8BEC6;
			if (out) {
				right = I18n.get("left".equals(c.get("out").getAsString()) ? "laprace.map.left" : "laprace.map.out");
				col = 0xFF6B7280;
			} else if (c.has("offline")) {
				right = I18n.get("laprace.map.offline", c.get("offline").getAsInt());
				col = 0xFFFF4A40;
			} else if (c.has("stop")) {
				right = "BOX";
				col = Ui.GOLD;
			} else if (pos == 1) {
				right = I18n.get("laprace.map.leader");
			} else {
				right = c.has("gap") ? LiveMap.gap(c.get("gap").getAsLong()) : "";
			}
			Ui.text(g, right, Labels.BOLD, 3.8, x + w - 6, ry + 4.4f, 1, col, k);
			// the penalties: a drive-through due, seconds added
			float tx = x + 25 + (float) Ui.width(c.get("code").getAsString(), Labels.BOLD, 4.4, k) + 6;
			if (c.has("dt")) {
				String t = "DT " + c.get("dt").getAsInt();
				Ui.fill(g, tx, ry + 2.5f, (float) Ui.width(t, Labels.BOLD, 3.2, k) + 6, 8, 2, 0xFFB8461E, k);
				Ui.text(g, t, Labels.BOLD, 3.2, tx + 3, ry + 4.8f, -1, 0xFFFFFFFF, k);
				tx += (float) Ui.width(t, Labels.BOLD, 3.2, k) + 9;
			}
			if (c.has("penSec")) {
				String t = "+" + c.get("penSec").getAsInt() + I18n.get("laprace.map.sec_short");
				Ui.text(g, t, Labels.BOLD, 3.2, tx, ry + 4.8f, -1, 0xFFFF8A60, k);
			}
			ry += 14;
		}
		if (MapFeed.cars().isEmpty()) {
			Ui.text(g, MapFeed.data() == null ? I18n.get("laprace.replay.loading") : I18n.get("laprace.ctl.none"), Labels.UI, 4, x + 8, ry + 4, -1, Ui.MUTED, k);
		}
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent e, boolean doubleClick) {
		for (int i = 0; i < rowHits.size(); i++) {
			float[] r = rowHits.get(i);
			if (e.x() >= r[0] && e.x() < r[0] + r[2] && e.y() >= r[1] && e.y() < r[1] + r[3]) {
				selected = rowCars.get(i).equals(selected) ? null : rowCars.get(i);
				return true;
			}
		}
		if (hover.car() != null) {
			selected = hover.car().equals(selected) ? null : hover.car();
			return true;
		}
		return super.mouseClicked(e, doubleClick);
	}
}
