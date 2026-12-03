package dev.laprace;

import dev.laprace.net.PitStop;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * The pit crew's trainer (stage 7): no server, any world with boxes. A bot car drives down the pit lane into the box
 * chosen on the box map, with an empty-ish tank and now and then a damaged engine; the mechanic works the stop in the
 * usual crew window - the stop itself is played here as the server would (one mechanic does both jobs) - and once both
 * jobs are done the bot drives off and the next one comes. Now and then the bot says on the radio that its instruments
 * lie: the electronics are rebooted with the crew's key (N). After each stop: its time and where it was lost.
 */
public final class Trainer {
	private Trainer() {
	}

	private static final int ID = -7_300_001;
	/** Fuel rate by hand (% a second), a wrong piston's lock (ms): as the server's. */
	private static final double HAND_RATE = 100 / 6.0;
	private static final long WRONG_MS = 500;
	/** The bot: how far back up the lane it starts (lane points), its braking and pulling away (blocks/s^2). */
	private static final int RUN_IN = 70;
	private static final double BRAKE = 3.5, PULL = 6;

	private enum Phase { IN, STOP, OUT, WAIT }

	private static boolean on;
	private static PitLane lane;
	private static PitLane.Box box;
	private static Phase phase;
	private static Entity bot;
	/** The bot's way (x, y, z) and where on it it is (blocks along), its speed (blocks/s); the stop's place on the way. */
	private static List<double[]> way;
	private static double[] along;
	private static double s, v, stopAt;
	private static long waitUntil;
	private static final Random RNG = new Random();

	// ---- the stop, as the server plays it
	private static double fuel, fuelFrom, damage;
	private static String fuelBy, engineBy;
	private static boolean fuelDone, engineDone;
	private static long pourFrom = -1, started, lockedUntil;
	private static int[] order = new int[0];
	private static int placed;
	/** Where the time went: the first job taken, the fuel from the first pour to done, the engine taken to done, misses. */
	private static long firstJob, pourStart, fuelEnd, engineStart, engineEnd;
	private static int misses;

	// ---- the electronics
	/** When the bot says its instruments lie (ms; 0: not this time), when it was said, when the crew rebooted them. */
	private static long elecAt, elecSaid, elecFixed;

	/** The stops so far: their times (s). */
	private static final List<Double> TIMES = new ArrayList<>();

	public static boolean on() {
		return on;
	}

	/** The box trained in (its number), 0 when off. */
	public static int boxNumber() {
		return on && box != null ? box.number() : 0;
	}

	public static boolean isBot(Entity e) {
		return e != null && e == bot;
	}

	private static String botName() {
		return Component.translatable("laprace.trainer.bot").getString();
	}

	/** From the box map: the trainer at this box of this lane, or off. */
	public static void toggle(Minecraft mc, PitLane l, int boxNumber) {
		if (on) {
			stop(mc, true);
			return;
		}
		if (RaceSession.INSTANCE.serverRace) {
			Notify.show(mc, Component.translatable("laprace.trainer.busy"));
			return;
		}
		if (l == null || boxNumber < 1 || boxNumber > l.boxes().size()) {
			Notify.show(mc, Component.translatable("laprace.pits.no_boxes"));
			return;
		}
		lane = l;
		box = l.boxes().get(boxNumber - 1);
		on = true;
		TIMES.clear();
		Notify.show(mc, Component.translatable("laprace.trainer.on", boxNumber));
		next(mc);
	}

	/** Off: the bot gone, the stop closed; a summary of the stops if asked. */
	public static void stop(Minecraft mc, boolean summary) {
		if (!on) {
			return;
		}
		on = false;
		PitStop.localEnd();
		if (mc.gui.screen() instanceof PitCrewScreen sc) {
			sc.onClose();
		}
		remove(mc.level);
		Notify.show(mc, Component.translatable("laprace.trainer.off"));
	}

	// ------------------------------------------------------------------ a new bot

	private static void next(Minecraft mc) {
		way = new ArrayList<>();
		int j = box.at();
		double[] q = lane.pts.get(j);
		double ox = box.x() - q[0], oz = box.z() - q[2];
		int from = Math.max(0, j - RUN_IN), to = lane.pts.size() - 1;
		for (int i = from; i <= to; i++) {
			// along the lane, moved over into the box's line round its spot (smoothly, 12 points either side)
			int d = Math.abs(i - j);
			double w = d <= 3 ? 1 : d >= 15 ? 0 : 1 - smooth((d - 3) / 12.0);
			double[] p = lane.pts.get(i);
			way.add(new double[] {p[0] + ox * w, p[1], p[2] + oz * w});
		}
		along = new double[way.size()];
		for (int i = 1; i < way.size(); i++) {
			double[] a = way.get(i - 1), b = way.get(i);
			along[i] = along[i - 1] + Math.hypot(b[0] - a[0], b[2] - a[2]);
		}
		stopAt = along[j - from];
		s = 0;
		v = pitBps();
		phase = Phase.IN;
		// the stop it will need: a tank of 5-60 %, an engine damaged two times in three (2-8 pistons)
		fuel = fuelFrom = 5 + RNG.nextInt(56);
		damage = RNG.nextInt(3) == 0 ? 0 : 1 + RNG.nextInt(10);
		// the electronics, one stop in three: said on the way in, a few seconds before it arrives
		elecAt = System.getenv("LAPRACE_TRAINER_ELEC") != null || RNG.nextInt(3) == 0 ? System.currentTimeMillis() + 1500 + RNG.nextInt(2500) : 0;
		elecSaid = elecFixed = 0;
	}

	private static double smooth(double t) {
		t = Math.clamp(t, 0, 1);
		return t * t * (3 - 2 * t);
	}

	private static double pitBps() {
		return LapConfig.INSTANCE.pitLimitKmh / 3.6;
	}

	// ------------------------------------------------------------------ every tick

	public static void tick(Minecraft mc) {
		if (!on) {
			return;
		}
		ClientLevel level = mc.level;
		if (level == null || mc.player == null || RaceSession.INSTANCE.serverRace || lane == null
				|| RaceSession.INSTANCE.track == null || !lane.track.equals(RaceSession.INSTANCE.track.name)) {
			stop(mc, false);
			return;
		}
		long now = System.currentTimeMillis();
		if (elecAt > 0 && elecSaid == 0 && now >= elecAt) {
			elecSaid = now;
			Notify.show(mc, Component.translatable("laprace.trainer.elec_radio", botName()));
			mc.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.NOTE_BLOCK_PLING.value(), 1.4f, 0.8f));
		}
		switch (phase) {
			case IN -> {
				double left = stopAt - s;
				v = Math.min(pitBps(), Math.max(0.6, Math.sqrt(2 * BRAKE * Math.max(0, left))));
				s = Math.min(stopAt, s + v / 20);
				if (left <= 0.02) {
					v = 0;
					open(mc, now);
				}
			}
			case STOP -> work(mc, now);
			case OUT -> {
				v = Math.min(pitBps(), v + PULL / 20);
				s += v / 20;
				if (s >= along[along.length - 1]) {
					phase = Phase.WAIT;
					waitUntil = now + 2500;
					remove(level);
					return;
				}
			}
			case WAIT -> {
				if (now >= waitUntil) {
					next(mc);
				}
				return;
			}
		}
		place(level);
	}

	/** The bot where it is on its way, facing along it. */
	private static void place(ClientLevel level) {
		int i = 1;
		while (i < along.length - 1 && along[i] < s) {
			i++;
		}
		double[] a = way.get(i - 1), b = way.get(i);
		double seg = Math.max(1e-6, along[i] - along[i - 1]);
		double f = Math.clamp((s - along[i - 1]) / seg, 0, 1);
		double x = a[0] + (b[0] - a[0]) * f, y = a[1] + (b[1] - a[1]) * f, z = a[2] + (b[2] - a[2]) * f;
		// heading: a few blocks either side (smooth through the move over into the box)
		double[] p0 = at(s - 2), p1 = at(s + 2);
		float yaw = (float) Math.toDegrees(Math.atan2(-(p1[0] - p0[0]), p1[1] - p0[1]));
		if (bot == null || bot.isRemoved() || bot.level() != level) {
			bot = EntityTypes.OAK_BOAT.create(level, EntitySpawnReason.LOAD);
			if (bot == null) {
				return;
			}
			bot.setId(ID);
			bot.noPhysics = true;
			bot.snapTo(x, y, z, yaw, 0);
			level.addEntity(bot);
		}
		bot.setOldPosAndRot();
		bot.setPos(x, y, z);
		bot.setYRot(yaw);
		bot.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
	}

	private static double[] at(double d) {
		d = Math.clamp(d, 0, along[along.length - 1]);
		int i = 1;
		while (i < along.length - 1 && along[i] < d) {
			i++;
		}
		double[] a = way.get(i - 1), b = way.get(i);
		double f = Math.clamp((d - along[i - 1]) / Math.max(1e-6, along[i] - along[i - 1]), 0, 1);
		return new double[] {a[0] + (b[0] - a[0]) * f, a[2] + (b[2] - a[2]) * f};
	}

	private static void remove(ClientLevel level) {
		if (bot != null && level != null && !bot.isRemoved()) {
			level.removeEntity(ID, Entity.RemovalReason.DISCARDED);
		}
		bot = null;
	}

	// ------------------------------------------------------------------ the stop

	private static void open(Minecraft mc, long now) {
		phase = Phase.STOP;
		started = now;
		fuelBy = engineBy = null;
		fuelDone = engineDone = false;
		pourFrom = -1;
		lockedUntil = 0;
		placed = 0;
		misses = 0;
		firstJob = pourStart = fuelEnd = engineStart = engineEnd = 0;
		if (damage > 0) {
			int n = (int) Math.clamp(Math.ceil(damage / 10 * 8), 2, 8);
			List<Integer> cyl = new ArrayList<>(List.of(1, 2, 3, 4, 5, 6, 7, 8));
			Collections.shuffle(cyl, RNG);
			order = cyl.subList(0, n).stream().mapToInt(Integer::intValue).toArray();
		} else {
			order = new int[0];
			engineDone = true;
			engineBy = "none";
		}
		publish(now);
		PitCrewScreen.stopSeen(mc);
	}

	/** A crew message, as the mod would send it to the server (pit-job, pit-fuel, pit-piston, pit-done). */
	public static void command(String t, com.google.gson.JsonObject m) {
		if (phase != Phase.STOP) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		String me = mc.player == null ? "" : mc.player.getGameProfile().name();
		long now = System.currentTimeMillis();
		switch (t) {
			case "pit-job" -> {
				String job = m.has("job") ? m.get("job").getAsString() : "";
				if ("fuel".equals(job) && fuelBy == null) {
					fuelBy = me;
				} else if ("engine".equals(job) && engineBy == null) {
					engineBy = me;
					engineStart = now;
				} else {
					return;
				}
				if (firstJob == 0) {
					firstJob = now;
				}
			}
			case "pit-fuel" -> {
				if (!me.equals(fuelBy) || fuelDone) {
					return;
				}
				settle(now);
				boolean pour = m.has("on") && m.get("on").getAsBoolean();
				pourFrom = pour && fuel < 100 ? now : -1;
				if (pour && pourStart == 0) {
					pourStart = now;
				}
			}
			case "pit-piston" -> {
				if (!me.equals(engineBy) || engineDone || placed >= order.length || now < lockedUntil) {
					return;
				}
				int c = m.has("cyl") ? m.get("cyl").getAsInt() : 0;
				if (c == order[placed]) {
					placed++;
				} else {
					lockedUntil = now + WRONG_MS;
					misses++;
				}
			}
			case "pit-done" -> {
				String job = m.has("job") ? m.get("job").getAsString() : "";
				if ("fuel".equals(job) && me.equals(fuelBy) && !fuelDone) {
					settle(now);
					pourFrom = -1;
					fuelDone = true;
					fuelEnd = now;
				} else if ("engine".equals(job) && me.equals(engineBy) && placed >= order.length && !engineDone) {
					engineDone = true;
					engineEnd = now;
				} else {
					return;
				}
			}
			default -> {
				return;
			}
		}
		publish(now);
	}

	/** The crew's reboot key: the bot's electronics rebooted (true: taken, the trainer is on). */
	public static boolean reboot() {
		if (!on) {
			return false;
		}
		Minecraft mc = Minecraft.getInstance();
		long now = System.currentTimeMillis();
		if (elecSaid > 0 && elecFixed == 0) {
			elecFixed = now;
			Notify.show(mc, Component.translatable("laprace.trainer.elec_fixed", sec((now - elecSaid) / 1000.0)));
		} else {
			Notify.show(mc, Component.translatable("laprace.trainer.elec_nothing"));
		}
		return true;
	}

	private static void work(Minecraft mc, long now) {
		if (pourFrom >= 0) {
			settle(now);
			if (fuel >= 100) {
				pourFrom = -1; // (full: it stops; "done" is the mechanic's)
			}
		}
		if (fuelDone && engineDone) {
			release(mc, now);
			return;
		}
		publish(now);
	}

	private static void settle(long now) {
		if (pourFrom >= 0) {
			fuel = Math.min(100, fuel + HAND_RATE * (now - pourFrom) / 1000.0);
			pourFrom = fuel >= 100 ? -1 : now;
		}
	}

	private static void publish(long now) {
		PitStop.local(new PitStop.State(botName(), Math.round(fuel * 10) / 10.0, fuelFrom, pourFrom >= 0, HAND_RATE, fuelBy, fuelDone,
				engineBy, engineDone, damage, order, placed, now + Math.max(0, lockedUntil - now), -1, false, started, now));
	}

	/** Both jobs done: the bot goes; the stop's time and where it went. */
	private static void release(Minecraft mc, long now) {
		PitStop.localEnd();
		if (mc.gui.screen() instanceof PitCrewScreen sc) {
			sc.onClose();
		}
		double total = (now - started) / 1000.0;
		TIMES.add(total);
		Notify.show(mc, Component.translatable("laprace.trainer.done", sec(total)));
		phase = Phase.OUT;
		v = 0;
	}

	private static String tr(String k, Object... a) {
		return Component.translatable(k, a).getString();
	}

	private static String sec(double s) {
		return String.format(Locale.ROOT, "%.1f", s).replace('.', ',');
	}

	/** Development: the bot's place on its way and the stage (for the demo). */
	public static String phase() {
		return on ? phase.name() : "OFF";
	}
}
