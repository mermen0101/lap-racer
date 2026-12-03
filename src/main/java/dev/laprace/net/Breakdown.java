package dev.laprace.net;

import com.google.gson.JsonObject;
import dev.laprace.LapRaceClient;
import dev.laprace.ServerRace;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

import java.util.Random;

/**
 * Our car's breakdowns, as the server tells them (it decides them: see the backend's Breakdowns).
 * <ul>
 * <li>The engine damage (%, 0..10): the push of the throttle falls with it - as a real engine's power does, so the top
 * speed by its cube root ({@link #thrust}): 10 % less power is ~3.5 % less speed. The pit crew repairs it.</li>
 * <li>The electronics: while they fail, the dash lies ({@link #lie}), worse and worse. At first, unnoticed: now and
 * then one number is wrong for a few seconds - the fuel shows 13 % instead of 60, a gear too high - and right again;
 * then more and more often ({@link #events}); after {@link #FULL_S} s every number twitches, now and then nonsense,
 * and a quiet glitchy sound loops. The driver has to notice and tell the crew (it is not told); while the crew
 * reboots them the dash is dark ({@link #rebooting}).</li>
 * </ul>
 */
public final class Breakdown {
	private static volatile double dmg;
	private static volatile String elec; // "glitch", "reboot" or null
	private static volatile long elecFrom, rebootUntil;
	private static Loop loop;
	/** The glitch loop's volume (quiet: it plays the whole failure long). */
	private static final float VOLUME = 0.1f;
	private static final long SEED = new Random().nextLong();
	/** From how long a failure on (s) the whole dash lies and the sound plays. */
	static final int FULL_S = 300;
	/** The numbers that lie (see the callers): 0 speed, 1 revs, 2 gear, 3 fuel (share of the tank), 4-5 g, 6 laps of fuel. */
	private static final int[] EVENT_CHANNELS = {0, 0, 1, 2, 2, 3, 3, 3, 6};
	/**
	 * Dev only (LAPRACE_GLITCH=glitch|reboot): the dash failing or rebooting in any demo, no race needed (failing from
	 * when we sit in the car); LAPRACE_GLITCH_AT: as if failing that many seconds already (300: the whole dash at once).
	 */
	private static final String TEST = System.getenv("LAPRACE_GLITCH");
	private static final long TEST_AT = System.getenv("LAPRACE_GLITCH_AT") != null ? Long.parseLong(System.getenv("LAPRACE_GLITCH_AT")) * 1000 : 0;
	private static boolean testStarted;
	/** The current failure's wrong moments: start, end (ms from its start), channel, and the lie's draw. */
	private static long[][] events = new long[0][];
	private static long eventsFor = -1;
	private static final SoundEvent GLITCH = SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath(LapRaceClient.MOD_ID, "dash.glitch_loop"));

	private Breakdown() {
	}

	/** {"t":"engine","dmg":%}. */
	public static void engine(JsonObject m) {
		dmg = Math.clamp(m.get("dmg").getAsDouble(), 0, 10);
	}

	/** {"t":"elec","state":"glitch|reboot|ok","ms":...}. */
	public static void elec(JsonObject m) {
		String s = m.get("state").getAsString();
		long now = System.currentTimeMillis();
		if ("ok".equals(s)) {
			elec = null;
		} else if ("reboot".equals(s)) {
			elec = "reboot";
			rebootUntil = now + (m.has("ms") ? m.get("ms").getAsLong() : 12_000);
		} else {
			// (the server counts how long it has been failing: a reconnect does not start it over)
			long from = m.has("ms") ? now - m.get("ms").getAsLong() : now;
			if (!"glitch".equals(elec) || Math.abs(from - elecFrom) > 3000) {
				elecFrom = from;
			}
			elec = "glitch";
		}
	}

	public static double damage() {
		return dmg;
	}

	/** The throttle's push, as a share of a whole engine's. */
	public static float thrust() {
		double d = dmg;
		return d <= 0 ? 1f : (float) Math.cbrt(1 - d / 100);
	}

	public static boolean glitch() {
		return "glitch".equals(TEST) ? testStarted : "glitch".equals(elec);
	}

	public static boolean rebooting() {
		return "reboot".equals(TEST) || "reboot".equals(elec);
	}

	/** Seconds left of the reboot. */
	public static double rebootLeft() {
		return TEST != null ? 8 : Math.max(0, (rebootUntil - System.currentTimeMillis()) / 1000.0);
	}

	/** The wrong moments of the failure that began at elecFrom (drawn from it: the same all through it). */
	private static long[][] events() {
		if (eventsFor != elecFrom) {
			Random r = new Random(SEED ^ elecFrom);
			java.util.List<long[]> l = new java.util.ArrayList<>();
			double t = 20 + r.nextDouble() * 20, gap = 60;
			while (t < FULL_S) {
				int ch = EVENT_CHANNELS[r.nextInt(EVENT_CHANNELS.length)];
				double len = ch == 3 ? 4 + r.nextDouble() * 4 : 2.5 + r.nextDouble() * 2.5;
				l.add(new long[] {(long) (t * 1000), (long) ((t + len) * 1000), ch, r.nextLong()});
				gap = Math.max(8, gap * 0.82);
				t += gap * (0.8 + r.nextDouble() * 0.4);
			}
			events = l.toArray(new long[0][]);
			eventsFor = elecFrom;
		}
		return events;
	}

	/** Whether the whole dash lies now (and the sound plays): failing long enough. */
	public static boolean fullGlitch() {
		return glitch() && System.currentTimeMillis() - elecFrom >= FULL_S * 1000L;
	}

	/**
	 * A number on the dash as the failing electronics show it: the truth when they work. Early in a failure only now
	 * and then, one number at a time, a few seconds of a steady wrong value (believable: the fuel at 13 % instead of
	 * 60); later every number twitches round the truth (a new lie some ten times a second), every so often far off.
	 * {@code scale}: how far "far off" is; ch: which number (each lies on its own).
	 */
	public static double lie(double real, double scale, int ch) {
		if (!glitch()) {
			return real;
		}
		long now = System.currentTimeMillis();
		long at = now - elecFrom;
		if (at < FULL_S * 1000L) {
			for (long[] e : events()) {
				if (e[2] == ch && at >= e[0] && at < e[1]) {
					Random r = new Random(e[3]);
					return switch (ch) {
						case 2 -> Math.max(1, real + (r.nextBoolean() ? 1 : -1) * (1 + r.nextInt(2))); // a gear off
						case 3 -> { // the fuel: a share of the tank well away from the truth
							double u = 0.08 + r.nextDouble() * 0.8;
							yield Math.abs(u - real) >= 0.25 ? u : real > 0.5 ? real - 0.3 - r.nextDouble() * 0.2 : real + 0.3 + r.nextDouble() * 0.2;
						}
						default -> Math.max(0, real * (r.nextBoolean() ? 0.45 + r.nextDouble() * 0.25 : 1.3 + r.nextDouble() * 0.3));
					};
				}
			}
			return real;
		}
		long slot = now / 95;
		Random r = new Random(SEED ^ (slot * 0x9E3779B97F4A7C15L) ^ (ch * 0xC2B2AE3DL));
		double p = r.nextDouble();
		if (p < 0.14) {
			return Math.max(0, real + (r.nextDouble() * 2 - 1) * scale); // nonsense
		}
		if (p < 0.5) {
			return Math.max(0, real * (0.8 + 0.4 * r.nextDouble()));
		}
		return Math.max(0, real + (r.nextDouble() * 2 - 1) * scale * 0.04);
	}

	/** Every client tick: forgotten outside a race; the glitch loop on while the electronics fail. */
	public static void tick(Minecraft mc) {
		ServerRace r = ServerRace.current();
		if (TEST == null && (r == null || !"running".equals(r.status))) {
			dmg = 0;
			elec = null;
		}
		long now = System.currentTimeMillis();
		if ("reboot".equals(elec) && now > rebootUntil + 3000) {
			elec = null; // (the "ok" lost: the reboot is over anyway)
		}
		if (TEST != null && !testStarted && mc.player != null && mc.player.getVehicle() != null) {
			testStarted = true;
			elecFrom = now - TEST_AT;
		}
		boolean want = fullGlitch() && mc.player != null;
		if (want && (loop == null || loop.isStopped())) {
			loop = new Loop();
			mc.getSoundManager().play(loop);
		} else if (!want && loop != null) {
			loop.end();
			loop = null;
		}
	}

	/** The glitch sound, looping, quiet, heard as from inside the car. */
	private static final class Loop extends AbstractTickableSoundInstance {
		Loop() {
			super(GLITCH, SoundSource.MASTER, SoundInstance.createUnseededRandom());
			looping = true;
			delay = 0;
			relative = true;
			attenuation = Attenuation.NONE;
			volume = VOLUME;
		}

		@Override
		public void tick() {
		}

		void end() {
			stop();
		}
	}
}
