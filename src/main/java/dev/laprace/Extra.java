package dev.laprace;

import com.google.gson.JsonObject;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.List;

/**
 * Room for the extras of a special build (a test feature not in the public mod). The public build has none: every
 * method does nothing and changes nothing. A build with extras carries the class {@link #IMPL}, found by name once.
 */
public interface Extra {
	String IMPL = "dev.laprace.AdminExtra";

	/** The one in this build (the empty one if the build has none). */
	static Extra get() {
		return Holder.ONE;
	}

	/** At start, with the mod's key category: its own keys. */
	default void init(KeyMapping.Category category) {
	}

	/** Every client tick (its keys too). */
	default void tick(Minecraft mc) {
	}

	/** What W's push is multiplied by now (1: unchanged). */
	default float push() {
		return 1f;
	}

	/** Its tag on the HUD, right of the lap timer (left edge, top, height). */
	default void hudTag(GuiGraphicsExtractor g, float left, float y, float h) {
	}

	/** Its rows in the race setup (more: the detailed rows shown). */
	default void raceRows(RaceScreen s, boolean more) {
	}

	/** Its options in a race to create. */
	default void raceOpts(JsonObject o) {
	}

	/** What of it the race setup's layout depends on (changes rebuild it). */
	default String raceKey() {
		return "";
	}

	/** Its words in a race's summary. */
	default void raceSummary(ServerRace r, List<String> out) {
	}

	/** Its rows in the settings' admin section. */
	default void settingsRows(SettingsScreen s, List<SettingsScreen.Row> rows) {
	}

	/** Its own text for this translation key in the game's language (null: not one of its own). */
	default String text(String key) {
		return null;
	}

	/** A development demo of its own (LAPRACE_DEMO): true if one runs (the others then wait). */
	default boolean demo(Minecraft mc) {
		return false;
	}

	final class Holder {
		static final Extra ONE = load();

		private Holder() {
		}

		private static Extra load() {
			try {
				return (Extra) Class.forName(IMPL).getDeclaredConstructor().newInstance();
			} catch (ClassNotFoundException e) {
				return new Extra() {
				};
			} catch (ReflectiveOperationException e) {
				LapRaceClient.LOG.warn("extra: {}", e.toString());
				return new Extra() {
				};
			}
		}
	}
}
