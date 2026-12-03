package dev.laprace;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Short status messages (track found, race started / aborted, autopilot on / off, track recording): cards at the side
 * of the screen inside our HUD (right or left), or AlinLib toasts; in a boat or a race only. Never the chat.
 */
public final class Notify {
	public enum Where { RIGHT, LEFT, TOAST }

	private static final boolean ALINLIB = FabricLoader.getInstance().isModLoaded("alinlib");
	/** Cards shown now, newest last. */
	public static final List<Card> CARDS = new ArrayList<>();
	/** Ticks a card stays. */
	public static final int LIFE = 80;

	public record Card(String text, long born) {
	}

	private Notify() {
	}

	public static void show(Minecraft mc, Component message) {
		// off the boat (and out of a race) nothing of ours is needed: not shown at all
		if (!LapConfig.INSTANCE.showHud || mc.player == null
				|| RaceSession.boatOf(mc.player) == null && !RaceSession.INSTANCE.racing()) {
			return;
		}
		if (LapConfig.INSTANCE.notifyWhere == Where.TOAST && ALINLIB) {
			try {
				dev.laprace.compat.AlinToasts.show(message);
				return;
			} catch (LinkageError | RuntimeException e) {
				// AlinLib changed its API: our cards instead
			}
		}
		CARDS.removeIf(c -> c.text().equals(message.getString()));
		CARDS.add(new Card(message.getString(), RaceSession.INSTANCE.now));
		while (CARDS.size() > 4) {
			CARDS.remove(0);
		}
	}

	/** Drops cards that have had their time. */
	public static void tick(long now) {
		CARDS.removeIf(c -> now - c.born() > LIFE || now < c.born());
	}
}
