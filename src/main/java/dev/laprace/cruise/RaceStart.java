package dev.laprace.cruise;

import dev.laprace.RaceSession;
import dev.laprace.Racer;
import dev.laprace.ServerRace;
import dev.laprace.Track;
import dev.laprace.common.GridSpot;
import net.minecraft.client.Minecraft;

import java.util.Locale;
import java.util.Set;

/**
 * The autopilot at a server race's start, the car locked to it (no keys) until it hands back:
 * <ul>
 * <li>grid: round the track to its own box painted behind the start line ({@link dev.laprace.common.GridBoxes}, in the
 * order the drivers signed up or qualified), the car's nose on the box's mark ({@link GridSpot}), and holds it there
 * until the lights go out. Whether the car stands on its spot (driven there by the autopilot or by hand) is
 * checked every tick and told to the server, which gives the lights only once every car does;</li>
 * <li>rolling (as in Gran Turismo): round to the line at 80 km/h, keeping its distance to the car ahead; over the line
 * the car is the driver's - and the first car over it starts the race for everyone.</li>
 * </ul>
 */
public final class RaceStart {
	/** A track without painted boxes: how far off the centre line a grid spot is (blocks), less if the ice is narrower. */
	static final double SIDE = 1.8;
	/** Rolling start: the distance kept to the car ahead (blocks). */
	private static final double KEEP = 9;

	public enum Kind { GRID, ROLLING }

	private static Kind kind;
	/** The grid spot: its mark (s on the track) and how far before the start line it is. */
	private static double slotS, slotBack;
	/** The grid spot's side: +1 / -1 (alternating from the pole). */
	private static int side;
	private static boolean parked;
	private static Set<String> drivers = Set.of();
	private static double lastS = -1;

	private RaceStart() {
	}

	public static boolean active() {
		return kind != null && Cruise.enabled;
	}

	public static boolean parked() {
		return parked;
	}

	/** Grid: to spot number index (0 = pole). Out of a boat: the autopilot takes the car once we are in one. */
	public static void grid(Minecraft mc, int index, Set<String> names) {
		grid(mc, index, names, false);
	}

	/**
	 * A restart after the red flag: the driver drives out of the pit lane by hand; the autopilot takes the car only on
	 * the track, {@link #TAKE_AHEAD} blocks or less before its spot (it drives the track, not the pit lane).
	 */
	private static boolean byHand;
	static final double TAKE_AHEAD = 250;

	public static void grid(Minecraft mc, int index, Set<String> names, boolean restart) {
		Track t = RaceSession.INSTANCE.track;
		if (t == null || mc.player == null) {
			return;
		}
		kind = Kind.GRID;
		if (System.getenv("LAPRACE_GRIDIDX") != null) {
			index = Integer.parseInt(System.getenv("LAPRACE_GRIDIDX")); // dev: test another spot
		}
		double[] mark = dev.laprace.common.GridBoxes.mark(t.name, index);
		boxLane = Double.NaN;
		if (mark != null) {
			// the painted box: the nose on its mark, the car in the middle of it
			Track.Projection p = t.project(mark[0], mark[1], -1, new Track.Projection());
			slotBack = p.s > t.length / 2 ? t.length - p.s : -p.s;
			double cx = mark[0] - p.dx * GridSpot.NOSE, cz = mark[1] - p.dz * GridSpot.NOSE;
			Track.Projection c = t.project(cx, cz, p.idx, new Track.Projection());
			boxLane = (cx - t.x[c.idx]) * c.dz - (cz - t.z[c.idx]) * c.dx;
			side = boxLane >= 0 ? 1 : -1;
			dev.laprace.LapRaceClient.LOG.info("grid: box {} of {}, mark {} {}, {} blocks before the line, {} off the centre", index + 1, t.name,
					mark[0], mark[1], String.format(Locale.ROOT, "%.2f", slotBack), String.format(Locale.ROOT, "%.2f", boxLane));
		} else {
			slotBack = GridSpot.back(index);
			side = GridSpot.side(index);
		}
		slotS = Math.floorMod(Math.round(-slotBack * 10), Math.round(t.length * 10)) / 10.0;
		parked = false;
		spotWhy = null;
		spotSentAt = 0;
		hadBoat = false;
		drivers = names;
		byHand = restart;
		if (restart && Cruise.enabled) {
			Cruise.disable(mc.player, null); // (whatever drove it under the flag: the driver's now)
		}
		if (RaceSession.boatOf(mc.player) != null) {
			hadBoat = true;
			if (!restart) {
				take(mc);
			}
		}
	}

	// ------------------------------------------------------------------ on the spot or not

	/** Our car's spot as last checked: "ok" or why not (as the server takes it), the nose off the mark (+ short of it). */
	private static String spotWhy;
	private static double spotD, spotLane, spotAngle, spotVlat, spotSpeed;
	private static long spotSentAt;
	private static boolean hadBoat;
	private static final Track.Projection PROJ = new Track.Projection();
	/** The painted box's lane: its middle off the centre line (+ to the left of the way); NaN: no box (the old spacing). */
	private static double boxLane = Double.NaN;

	/** The spot's lane off the centre line, if a painted box sets it (NaN: worked out from the ice). */
	static double boxLane() {
		return kind == Kind.GRID ? boxLane : Double.NaN;
	}

	/** On the grid: how far the nose is short of the mark (blocks; less than 0: over it); 0 off the grid. */
	static double noseToMark() {
		return kind == Kind.GRID && spotWhy != null ? spotD : 0;
	}

	/** On the grid: the car within its box (nose, row, bow), whether still or not. */
	static boolean inBox() {
		return kind == Kind.GRID && spotWhy != null && Math.abs(spotD) <= GridSpot.ALONG_OK * 0.8 && Math.abs(spotLane) <= GridSpot.SIDE_OK * 0.8
				&& spotAngle <= GridSpot.ANGLE_OK;
	}

	/** On the grid: how far our nose is short of the mark (blocks; less than 0: over it). */
	public static double spotDist() {
		return spotD;
	}

	/** On the grid: the car off its row sideways (blocks, + to the left of the way); 0 off the grid. */
	public static double laneOff() {
		return kind == Kind.GRID && spotWhy != null ? spotLane : 0;
	}

	/** On the grid: "ok" or why the car is not on its spot (null: not on the grid). */
	public static String spot() {
		return kind == Kind.GRID ? spotWhy : null;
	}

	/** Our car against its spot, this tick: its reason (see {@link #spotWhy}). */
	private static String check(Minecraft mc, Track t) {
		var boat = RaceSession.boatOf(mc.player);
		if (boat == null) {
			spotD = 0;
			return "boat";
		}
		double yaw = Math.toRadians(boat.getYRot());
		double hx = -Math.sin(yaw), hz = Math.cos(yaw);
		double nx = boat.getX() + hx * GridSpot.NOSE, nz = boat.getZ() + hz * GridSpot.NOSE;
		t.project(nx, nz, PROJ.idx >= 0 && PROJ.idx < t.size() ? PROJ.idx : -1, PROJ);
		double back = PROJ.s > t.length / 2 ? t.length - PROJ.s : -PROJ.s;
		spotD = back - slotBack;
		// sideways: the car's centre against the spot's lane (+ to the left of the way, as the autopilot's)
		double nlx = PROJ.dz, nlz = -PROJ.dx;
		int i = PROJ.idx;
		double lat = (boat.getX() - t.x[i]) * nlx + (boat.getZ() - t.z[i]) * nlz;
		double lane = !Double.isNaN(boxLane) ? boxLane : Cruise.gridLane(mc);
		if (lane == 0) {
			lane = side * SIDE;
		}
		spotLane = lat - lane;
		spotAngle = Math.toDegrees(Math.acos(Math.clamp(hx * PROJ.dx + hz * PROJ.dz, -1, 1)));
		var v = boat.getDeltaMovement();
		double speed = Math.hypot(v.x, v.z) * 20;
		spotSpeed = speed;
		spotVlat = (v.x * nlx + v.z * nlz) * 20; // (sliding sideways: parked only once that has stopped too)
		if (Math.abs(spotD) > 12 || PROJ.off > 9) {
			return "away";
		}
		if (speed > GridSpot.SPEED_OK) {
			return "moving";
		}
		if (spotD > GridSpot.ALONG_OK) {
			return "short";
		}
		if (spotD < -GridSpot.ALONG_OK) {
			return "over";
		}
		if (Math.abs(spotLane) > GridSpot.SIDE_OK) {
			return "side";
		}
		if (spotAngle > GridSpot.ANGLE_OK) {
			return "angle";
		}
		return "ok";
	}

	/** Rolling start speed (blocks/s). */
	private static double rollBps = Cruise.LIMIT_BPS;

	/** Rolling: at kmh (at most the autopilot's 80) to the line. */
	public static void rolling(Minecraft mc, Set<String> names, int kmh) {
		rollBps = Math.min(Cruise.LIMIT_BPS, kmh / 3.6);
		if (RaceSession.INSTANCE.track == null || mc.player == null || RaceSession.boatOf(mc.player) == null) {
			return;
		}
		kind = Kind.ROLLING;
		parked = false;
		drivers = names;
		lastS = -1;
		take(mc);
	}

	private static void take(Minecraft mc) {
		if (!Cruise.enabled || Cruise.mode != Cruise.Mode.TRACK) {
			Cruise.takeForStart(mc);
		}
	}

	/** Hands the car back to the driver (lights out on the grid; over the line in a rolling start; race gone). */
	public static void release(Minecraft mc) {
		boolean was = kind != null;
		kind = null;
		parked = false;
		if (was && Cruise.enabled && Cruise.mode == Cruise.Mode.TRACK) {
			Cruise.disable(mc.player, null);
		}
	}

	/** The lights are out: a car held on the grid is the driver's. */
	public static void lightsOut(Minecraft mc) {
		if (kind == Kind.GRID) {
			release(mc);
		}
	}

	/** Driving to a grid spot (or standing on it): its place on the track (s) and side (+1 / -1); 0 = not on the grid. */
	static int gridSide() {
		return kind == Kind.GRID ? side : 0;
	}

	static double gridS() {
		return slotS;
	}

	/** Standing on the grid spot: hold the car there. */
	static boolean hold() {
		// on it, or stopped near it (a little short or over): the hold eases the nose onto the mark, W or S
		return kind == Kind.GRID && (parked || spotWhy != null && Math.abs(spotD) < 3 && !"away".equals(spotWhy) && !"boat".equals(spotWhy)
				&& RaceSession.INSTANCE.self != null && RaceSession.INSTANCE.self.speed < 1.5);
	}

	/** The top speed now (blocks/s): coming down to the grid spot, or the rolling start's distance to the car ahead. */
	static double cap(float f) {
		RaceSession s = RaceSession.INSTANCE;
		Racer me = s.self;
		Track t = s.track;
		if (me == null || t == null) {
			return Cruise.LIMIT_BPS;
		}
		if (kind == Kind.GRID) {
			// by the nose: down to a stop with it on the mark (a crawl for the last bit; a little over: stop where it is,
			// the hold eases it back)
			double to = spotWhy != null && Math.abs(spotD) < 30 ? spotD
					: Math.floorMod(Math.round((slotS - me.s) * 10), Math.round(t.length * 10)) / 10.0 - GridSpot.NOSE;
			if (to > t.length - 30) {
				to = 0;
			}
			// fast from far, then down in a straight ramp to a crawl at the box (on ice the braking curve alone came in
			// too fast: 5 blocks over and 5 aside)
			double ramp = 2.5 + Math.max(0, to - 3) * 0.45;
			return Math.min(Math.min(16, ramp), Math.max(to > 0.4 ? 0.9 : 0, Cruise.brakeSpeed(to - 1.2, f, 0)));
		}
		// rolling: no closer than KEEP to whoever of the race is ahead on the track
		double gap = Double.MAX_VALUE;
		for (Racer r : s.racers.values()) {
			if (r.self || !drivers.contains(r.name.toLowerCase(Locale.ROOT))) {
				continue;
			}
			double d = Math.floorMod(Math.round((r.s - me.s) * 10), Math.round(t.length * 10)) / 10.0;
			if (d > 0 && d < gap) {
				gap = d;
			}
		}
		return gap > 40 ? rollBps : Math.clamp((gap - KEEP) * 2.5 + 0.0, 0, rollBps);
	}

	/** Every tick: parked on the grid spot (say so to the server), over the line in a rolling start (hand back, go). */
	public static void tick(Minecraft mc) {
		if (kind == null) {
			return;
		}
		if (kind == Kind.GRID) {
			gridTick(mc);
			return;
		}
		if (!Cruise.enabled || mc.player == null || RaceSession.boatOf(mc.player) == null) {
			kind = null;
			parked = false;
			return;
		}
		RaceSession s = RaceSession.INSTANCE;
		Racer me = s.self;
		Track t = s.track;
		if (me == null || t == null) {
			return;
		}
		{
			// over the line: from the end of the lap to its start
			if (lastS >= 0 && lastS > t.length * 0.8 && me.s < t.length * 0.2) {
				ServerRace.simple("go");
				release(mc);
				return;
			}
			lastS = me.s;
		}
	}

	/**
	 * The grid, every tick: whether the car stands on its spot (autopilot or not), told to the server when that changes
	 * (and every 2 s); the autopilot holds the car once it is there, and takes it again whenever we get into a boat.
	 */
	private static void gridTick(Minecraft mc) {
		Track t = RaceSession.INSTANCE.track;
		if (mc.player == null || t == null) {
			return;
		}
		boolean boat = RaceSession.boatOf(mc.player) != null;
		if (boat && !hadBoat && !Cruise.enabled && !byHand) {
			take(mc); // (into a boat on the grid: the autopilot drives it to the spot)
		}
		hadBoat = boat;
		String why = check(mc, t);
		if (byHand && boat && !Cruise.enabled && RaceSession.INSTANCE.self != null) {
			// a restart: on the track and near the spot - the autopilot parks it from here
			double ahead = Math.floorMod(Math.round((slotS - RaceSession.INSTANCE.self.s) * 10), Math.round(t.length * 10)) / 10.0;
			if (ahead < TAKE_AHEAD && PROJ.off < 5) {
				byHand = false;
				dev.laprace.LapRaceClient.LOG.info("grid (restart): the autopilot takes the car {} blocks before its spot", Math.round(ahead));
				take(mc);
			}
		}
		if ("ok".equals(why) && !dev.laprace.net.Inventory.bad(mc).isEmpty()) {
			why = "inventory"; // (on the spot, but carrying what the rules forbid: the lights wait)
		}
		if (!parked && Cruise.enabled && inBox() && spotSpeed < 0.25) {
			parked = true;
			dev.laprace.LapRaceClient.LOG.info("grid: parked at {} {}, nose {} off the mark, {} off the lane, {} deg", String.format(Locale.ROOT, "%.2f", mc.player.getX()),
					String.format(Locale.ROOT, "%.2f", mc.player.getZ()), String.format(Locale.ROOT, "%.2f", spotD), String.format(Locale.ROOT, "%.2f", spotLane),
					String.format(Locale.ROOT, "%.1f", spotAngle));
		} else if (parked && (!Cruise.enabled || Math.abs(spotD) > GridSpot.ALONG_OK || Math.abs(spotLane) > GridSpot.SIDE_OK
				|| spotAngle > GridSpot.ANGLE_OK || "boat".equals(why) || "away".equals(why))) {
			parked = false; // (pushed off it, or the autopilot let go: drive to it again)
		}
		long now = System.currentTimeMillis();
		ServerRace sr = ServerRace.current();
		if (sr != null && "grid".equals(sr.status) && (!why.equals(spotWhy) || now - spotSentAt > 2000)) {
			if (!why.equals(spotWhy)) {
				dev.laprace.LapRaceClient.LOG.info("grid spot: {} (nose {}, lane {}, {} deg)", why, String.format(Locale.ROOT, "%.2f", spotD),
						String.format(Locale.ROOT, "%.2f", spotLane), String.format(Locale.ROOT, "%.1f", spotAngle));
			}
			spotSentAt = now;
			ServerRace.spot("ok".equals(why), why, spotD);
		}
		spotWhy = why;
	}
}
