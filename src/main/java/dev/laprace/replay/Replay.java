package dev.laprace.replay;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.laprace.LapRaceClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.phys.Vec3;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * A replay for the judges: a stretch of a race cut by the server from its position logs (10 a second, every car), played
 * back here. Each car is a client-only boat (nothing else sees it, nothing collides with it); the camera leaves the
 * player for one of the views: behind a car, a fixed point beside the incident (as a TV camera), from above, or free.
 * Time runs at x0.25..x4, can be paused and moved; the screen ({@link ReplayScreen}) shows the cars' inputs.
 */
public final class Replay {
	/** One sample: ms from the start, where, heading (degrees, as the boat's yaw), speed (m/s), throttle, brake, gear. */
	public record Pt(long t, double x, double y, double z, float yaw, float speed, boolean throttle, boolean brake, int gear) {
	}

	public record Car(String uuid, String name, List<Pt> pts) {
	}

	/** A penalty card the replay is of (null for a plain stretch). */
	public record Card(long id, String name, String kind, int points, int lap, String detail, String status, double x, double z) {
	}

	public enum View {
		CHASE, TV, TOP, FREE
	}

	/** Playback speed, x0.1..x4 (a slider). */
	public static final float MIN_SPEED = 0.1f, MAX_SPEED = 4f;
	public static float speed = 1f;

	private static final int ID0 = -7_200_000;

	// ---- what is loaded
	public static List<Car> cars = List.of();
	public static long length; // ms
	public static long focusAt; // ms from the start: the card's moment
	public static Card card;
	public static String track;
	public static volatile String loading, error;

	// ---- playback
	public static boolean open;
	public static boolean playing = true;
	public static double t, tPrev;
	public static View view = View.CHASE;
	/** The car the camera follows, and the second one whose inputs are shown beside it. */
	public static int follow, second = -1;
	/** Turned round the car by the mouse in the chase view (degrees), the free camera itself. */
	public static float orbit, orbitPitch = 18;
	public static double fx, fy, fz;
	public static float fyaw, fpitch = 20;
	/** The TV camera's spot (set on the switch to it). */
	private static double tvx, tvy, tvz;
	/** TV cameras along the track (x, z), every TV_STEP blocks, both sides by turns; the one shooting now, since when. */
	private static List<double[]> tvCams;
	private static String tvFor;
	private static int tvCur = -1;
	private static double tvSince;
	private static float tvFov = 70, tvFovO = 70;
	private static final double TV_STEP = 70, TV_OFF = 18, TV_UP = 5;
	private static final List<Entity> boats = new ArrayList<>();
	private static boolean hudWas;
	/** Added to the record's heights so the cars stand on this world's ice (NaN: not worked out yet). */
	private static double dy = Double.NaN;

	private Replay() {
	}

	public static boolean active() {
		return open && !cars.isEmpty();
	}

	// ------------------------------------------------------------------ loading

	/** The replay of a penalty card, from the server (judges only). */
	public static void loadCard(long id) {
		fetch("/api/replay?card=" + id);
	}

	/** The replay of the moment of an entry in the journal of refused messages (judges only). */
	public static void loadSuspicious(long id) {
		fetch("/api/replay?sus=" + id);
	}

	public static void loadRace(long race, long from, long to) {
		fetch("/api/replay?race=" + race + "&from=" + from + "&to=" + to);
	}

	private static void fetch(String path) {
		loading = path;
		error = null;
		CompletableFuture.runAsync(() -> {
			try {
				byte[] b = dev.laprace.net.Backend.fetchSigned(path);
				JsonObject o = JsonParser.parseString(new String(b, StandardCharsets.UTF_8)).getAsJsonObject();
				Minecraft.getInstance().execute(() -> take(o));
			} catch (Exception e) {
				error = e.getMessage();
				LapRaceClient.LOG.warn("replay {}: {}", path, e.toString());
			} finally {
				loading = null;
			}
		});
	}

	/** A replay saved as the server sends it (dev: tried without a server). */
	public static void loadFile(java.nio.file.Path f) throws java.io.IOException {
		take(JsonParser.parseString(java.nio.file.Files.readString(f)).getAsJsonObject());
	}

	private static void take(JsonObject o) {
		removeBoats();
		List<Car> list = new ArrayList<>();
		long len = 0;
		for (JsonElement ce : o.getAsJsonArray("cars")) {
			JsonObject c = ce.getAsJsonObject();
			List<Pt> pts = new ArrayList<>();
			for (JsonElement pe : c.getAsJsonArray("pts")) {
				JsonArray a = pe.getAsJsonArray();
				int fl = a.get(6).getAsInt();
				pts.add(new Pt(a.get(0).getAsLong(), a.get(1).getAsDouble(), a.get(2).getAsDouble(), a.get(3).getAsDouble(),
						a.get(4).getAsFloat(), a.get(5).getAsFloat(), (fl & 2) != 0, (fl & 4) != 0, fl >> 4));
			}
			if (pts.size() >= 2) {
				list.add(new Car(c.get("uuid").getAsString(), c.get("name").getAsString(), pts));
				len = Math.max(len, pts.get(pts.size() - 1).t());
			}
		}
		length = Math.max(len, o.has("to") && o.has("from") ? o.get("to").getAsLong() - o.get("from").getAsLong() : 0);
		focusAt = o.has("at") ? o.get("at").getAsLong() : 0;
		track = o.has("track") && !o.get("track").isJsonNull() ? o.get("track").getAsString() : null;
		card = null;
		follow = 0;
		second = -1;
		if (o.has("sus") && o.get("sus").isJsonObject()) {
			// a journal entry: shown as a card of its own kind (id 0: no decisions on it), its reason as the detail
			JsonObject k = o.getAsJsonObject("sus");
			card = new Card(0, str(k, "name"), "sus", 0, num(k, "lap"), str(k, "reason"), "", dbl(k, "x"), dbl(k, "z"));
		}
		if (o.has("card") && o.get("card").isJsonObject()) {
			JsonObject k = o.getAsJsonObject("card");
			card = new Card(k.get("id").getAsLong(), str(k, "name"), str(k, "kind"), num(k, "points"), num(k, "lap"), str(k, "detail"),
					str(k, "status"), dbl(k, "x"), dbl(k, "z"));
		}
		if (card != null) {
			// the card's driver first; beside them the car nearest to them at the moment (the other in a contact)
			for (int i = 0; i < list.size(); i++) {
				if (list.get(i).name().equalsIgnoreCase(card.name())) {
					follow = i;
				}
			}
		}
		cars = List.copyOf(list);
		dy = Double.NaN;
		tvCur = -1;
		if (cars.size() > 1) {
			second = nearestTo(follow, focusAt);
		}
		t = tPrev = Math.max(0, focusAt - 8000);
		playing = true;
		view = View.CHASE;
		orbit = 0;
		Pt p = at(cars.isEmpty() ? null : cars.get(follow), t);
		if (p != null) {
			fx = p.x();
			fy = p.y() + 12;
			fz = p.z();
			placeTv(p);
		}
		LapRaceClient.LOG.info("replay: {} cars, {} s, focus at {} s", cars.size(), length / 1000, focusAt / 1000);
	}

	private static String str(JsonObject o, String k) {
		return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
	}

	private static int num(JsonObject o, String k) {
		return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsInt() : 0;
	}

	private static double dbl(JsonObject o, String k) {
		return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsDouble() : Double.NaN;
	}

	/** The other car nearest to car i at time ms, or -1. */
	public static int nearestTo(int i, double ms) {
		Pt a = at(cars.get(i), ms);
		int best = -1;
		double bd = Double.MAX_VALUE;
		for (int j = 0; j < cars.size(); j++) {
			Pt b = at(cars.get(j), ms);
			if (j != i && a != null && b != null) {
				double d = Math.hypot(a.x() - b.x(), a.z() - b.z());
				if (d < bd) {
					bd = d;
					best = j;
				}
			}
		}
		return best;
	}

	// ------------------------------------------------------------------ open / close

	public static void open(Minecraft mc) {
		open = true;
		hudWas = mc.gui.hud.isHidden();
		if (!hudWas) {
			mc.gui.hud.toggle(); // (as F1: nothing over the picture but the replay's own window)
		}
	}

	public static void close(Minecraft mc) {
		open = false;
		ChunkSwap.end(mc);
		if (!hudWas && mc.gui.hud.isHidden()) {
			mc.gui.hud.toggle();
		}
		removeBoats();
	}

	// ------------------------------------------------------------------ every tick

	public static void tick(Minecraft mc) {
		ClientLevel level = mc.level;
		if (!active() || level == null) {
			if (!boats.isEmpty()) {
				removeBoats();
			}
			return;
		}
		tPrev = t;
		if (playing) {
			t += 50 * speed;
			if (t >= length) {
				t = length;
				playing = false;
			}
		}
		fitHeight(level);
		while (boats.size() < cars.size()) {
			boats.add(null);
		}
		for (int i = 0; i < cars.size(); i++) {
			Car c = cars.get(i);
			Pt p = at(c, t);
			Entity b = boats.get(i);
			if (p == null) {
				if (b != null) {
					level.removeEntity(b.getId(), Entity.RemovalReason.DISCARDED);
					boats.set(i, null);
				}
				continue;
			}
			if (b == null || b.isRemoved() || b.level() != level) {
				b = EntityTypes.OAK_BOAT.create(level, EntitySpawnReason.LOAD);
				if (b == null) {
					continue;
				}
				b.setId(ID0 - i);
				dev.laprace.car.CarRenderer.owner(b.getId(), c.name()); // (in that driver's livery)
				b.noPhysics = true;
				b.setCustomName(Component.literal(c.name()));
				b.setCustomNameVisible(true);
				b.snapTo(p.x(), y(p), p.z(), p.yaw(), 0);
				level.addEntity(b);
				boats.set(i, b);
			}
			b.setOldPosAndRot();
			b.setPos(p.x(), y(p), p.z());
			b.setYRot(p.yaw());
			b.setDeltaMovement(Vec3.ZERO);
		}
		if (view == View.FREE) {
			freeMove(mc);
		}
		if (view == View.TV) {
			int was = tvCur;
			pickTv();
			Pt fp = at(cars.get(follow), t);
			if (fp != null) {
				zoomTv(fp, tvCur != was);
			}
		}
		// far from the player: the map round the camera from memory
		double[] cam = camera(1f);
		if (cam != null) {
			ChunkSwap.tick(mc, cam[0], cam[2]);
		}
	}

	/**
	 * The record's heights against this world: the ground under the followed car once its chunk is here (the server's
	 * world may hold the tracks higher or lower than this one). Under 1.5 blocks off: left as it is.
	 */
	private static void fitHeight(ClientLevel level) {
		if (!Double.isNaN(dy)) {
			return;
		}
		Pt p = at(cars.get(follow), t);
		if (p == null) {
			return;
		}
		int bx = Mth.floor(p.x()), bz = Mth.floor(p.z());
		if (level.getChunkSource().getChunk(bx >> 4, bz >> 4, false) == null) {
			return;
		}
		int top = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, bx, bz);
		if (top <= level.getMinY()) {
			return;
		}
		double d = top - p.y();
		dy = Math.abs(d) < 1.5 ? 0 : d;
		if (dy != 0) {
			LapRaceClient.LOG.info("replay: heights moved by {} to this world's ground", dy);
		}
	}

	/** Height to draw at: the record's, fitted to this world. */
	public static double y(Pt p) {
		return p.y() + (Double.isNaN(dy) ? 0 : dy);
	}

	private static void removeBoats() {
		ClientLevel level = Minecraft.getInstance().level;
		for (Entity b : boats) {
			if (b != null && level != null && !b.isRemoved()) {
				level.removeEntity(b.getId(), Entity.RemovalReason.DISCARDED);
			}
		}
		boats.clear();
	}

	/** Car i's boat as drawn this frame, or null. */
	public static Entity boat(int i) {
		Entity b = i < boats.size() ? boats.get(i) : null;
		return b != null && !b.isRemoved() ? b : null;
	}

	public static boolean isReplayBoat(Entity e) {
		int id = e == null ? 0 : dev.laprace.Ghost.idOf(e);
		return id <= ID0 && id > ID0 - 1000;
	}

	/** Where car c was at ms (between two samples), null outside its samples (or a gap in them over a second). */
	public static Pt at(Car c, double ms) {
		if (c == null) {
			return null;
		}
		List<Pt> l = c.pts();
		if (ms < l.get(0).t() || ms > l.get(l.size() - 1).t()) {
			return null;
		}
		int lo = 0, hi = l.size() - 1;
		while (hi - lo > 1) {
			int mid = (lo + hi) >>> 1;
			if (l.get(mid).t() <= ms) {
				lo = mid;
			} else {
				hi = mid;
			}
		}
		Pt a = l.get(lo), b = l.get(hi);
		if (b.t() - a.t() > 1000) {
			return ms - a.t() < 200 ? a : null;
		}
		double f = b.t() == a.t() ? 0 : (ms - a.t()) / (double) (b.t() - a.t());
		float yaw = a.yaw() + Mth.wrapDegrees(b.yaw() - a.yaw()) * (float) f;
		return new Pt((long) ms, Mth.lerp(f, a.x(), b.x()), Mth.lerp(f, a.y(), b.y()), Mth.lerp(f, a.z(), b.z()), yaw,
				(float) Mth.lerp(f, a.speed(), b.speed()), f < 0.5 ? a.throttle() : b.throttle(), f < 0.5 ? a.brake() : b.brake(),
				f < 0.5 ? a.gear() : b.gear());
	}

	// ------------------------------------------------------------------ the camera

	/** The time drawn this frame (between the last two ticks). */
	public static double frameTime(float partial) {
		return tPrev + (t - tPrev) * partial;
	}

	public static void setView(View v) {
		view = v;
		if (cars.isEmpty()) {
			return;
		}
		Pt p = at(cars.get(follow), t);
		if (p == null) {
			return;
		}
		if (v == View.TV) {
			placeTv(p);
			tvCur = -1;
			pickTv();
			Pt fp = at(cars.get(follow), t);
			if (fp != null) {
				zoomTv(fp, true);
			}
		} else if (v == View.FREE) {
			// the free camera starts where the chase one was
			double[] c = chase(p);
			fx = c[0];
			fy = c[1];
			fz = c[2];
			fyaw = (float) c[3];
			fpitch = (float) c[4];
		}
	}

	/** The cameras along the replay's track (its centre line from the mod's own tracks); none known: one by the incident. */
	private static void buildTv() {
		if (java.util.Objects.equals(tvFor, track) && tvCams != null) {
			return;
		}
		tvFor = track;
		tvCams = new ArrayList<>();
		dev.laprace.Track tr = null;
		for (dev.laprace.Track x : dev.laprace.RaceSession.INSTANCE.tracks) {
			if (x.name.equals(track)) {
				tr = x;
			}
		}
		if (tr == null) {
			return;
		}
		double run = 0;
		int k = 0;
		for (int i = 1; i < tr.size(); i++) {
			run += Math.hypot(tr.x[i] - tr.x[i - 1], tr.z[i] - tr.z[i - 1]);
			if (run < TV_STEP) {
				continue;
			}
			run = 0;
			int a = Math.max(0, i - 2), b = Math.min(tr.size() - 1, i + 2);
			double dx = tr.x[b] - tr.x[a], dz = tr.z[b] - tr.z[a], l = Math.max(1e-6, Math.hypot(dx, dz));
			double side = (k++ % 2 == 0) ? 1 : -1;
			tvCams.add(new double[] {tr.x[i] - dz / l * TV_OFF * side, tr.z[i] + dx / l * TV_OFF * side});
		}
	}

	/**
	 * The TV camera that shoots now: the nearest to the followed car, the car coming towards it counting nearer than one
	 * it has passed; changed only for a clearly better one (and not more than every 1.5 s), or when the car is far.
	 */
	private static void pickTv() {
		buildTv();
		Pt p = at(cars.get(follow), t);
		if (p == null || tvCams == null || tvCams.isEmpty()) {
			return;
		}
		double r = Math.toRadians(p.yaw()), fx = -Math.sin(r), fz = Math.cos(r);
		int best = -1;
		double bestCost = Double.MAX_VALUE, curCost = Double.MAX_VALUE;
		for (int i = 0; i < tvCams.size(); i++) {
			double[] c = tvCams.get(i);
			double dx = c[0] - p.x(), dz = c[1] - p.z(), d = Math.hypot(dx, dz);
			double cost = (dx * fx + dz * fz) < 0 ? d * 1.6 : d; // (passed already: worse)
			if (cost < bestCost) {
				bestCost = cost;
				best = i;
			}
			if (i == tvCur) {
				curCost = cost;
			}
		}
		boolean far = tvCur < 0 || Math.hypot(tvx - p.x(), tvz - p.z()) > 110;
		if (best != tvCur && (far || bestCost < curCost * 0.7 && Math.abs(t - tvSince) > 1500)) {
			tvCur = best;
			tvSince = t;
			double[] c = tvCams.get(best);
			tvx = c[0];
			tvz = c[1];
			tvy = y(p) + TV_UP;
			LapRaceClient.LOG.info("replay: TV camera {} of {} at {} {} (car {} blocks off)", best, tvCams.size(), Math.round(tvx), Math.round(tvz),
					Math.round(Math.hypot(tvx - p.x(), tvz - p.z())));
		}
	}

	/** The field of view (degrees) this frame; 0: the game's own. The TV camera zooms to keep the car a size on screen. */
	public static float fov(float partial) {
		if (!active() || view != View.TV) {
			return 0;
		}
		return tvFovO + (tvFov - tvFovO) * partial;
	}

	/**
	 * The TV camera's zoom as a camera operator does it: on a cut straight to the framing the car needs (never a zoom
	 * in from wide), then a slow, eased follow - the car about 16 blocks of picture, the angle kept between 15 and 60.
	 */
	private static void zoomTv(Pt p, boolean cut) {
		double d = Math.hypot(tvx - p.x(), tvz - p.z());
		float want = (float) Math.clamp(Math.toDegrees(2 * Math.atan(8 / Math.max(1, d))), 15, 60);
		if (cut) {
			tvFov = tvFovO = want;
			return;
		}
		tvFovO = tvFov;
		float step = (want - tvFov) * 0.06f;
		tvFov += Math.clamp(step, -0.8f, 0.8f); // (at most 16 degrees a second)
	}

	/** A TV camera beside the incident (the card's spot, else the followed car), off the side of its travel, up a bit. */
	private static void placeTv(Pt p) {
		double cx = card != null && !Double.isNaN(card.x()) ? card.x() : p.x(), cz = card != null && !Double.isNaN(card.z()) ? card.z() : p.z();
		double r = Math.toRadians(p.yaw());
		double sx = Math.cos(r), sz = Math.sin(r); // the boat's right
		tvx = cx + sx * 11;
		tvy = p.y() + 4;
		tvz = cz + sz * 11;
	}

	/** The camera this frame: x, y, z, yaw, pitch; null to leave it with the player. */
	public static double[] camera(float partial) {
		if (!active()) {
			return null;
		}
		Pt p = at(cars.get(follow), frameTime(partial));
		if (p == null) {
			p = nearestSample(cars.get(follow), frameTime(partial));
		}
		return switch (view) {
			case CHASE -> chase(p);
			case TV -> look(tvx, tvy + (Double.isNaN(dy) ? 0 : dy), tvz, p.x(), y(p) + 0.6, p.z());
			case TOP -> new double[] {p.x(), y(p) + 40, p.z(), 180, 90};
			case FREE -> new double[] {fx, fy, fz, fyaw, fpitch};
		};
	}

	private static Pt nearestSample(Car c, double ms) {
		List<Pt> l = c.pts();
		return ms < l.get(0).t() ? l.get(0) : l.get(l.size() - 1);
	}

	/** Behind the car, turned round it by the mouse. */
	private static double[] chase(Pt p) {
		double yaw = p.yaw() + orbit, pitch = orbitPitch;
		double r = Math.toRadians(yaw), pr = Math.toRadians(pitch), d = 7.5;
		double dx = -Math.sin(r) * Math.cos(pr), dz = Math.cos(r) * Math.cos(pr), dy = -Math.sin(pr);
		double x = p.x() - dx * d, y = y(p) + 0.8 - dy * d, z = p.z() - dz * d;
		return new double[] {x, y, z, yaw, pitch};
	}

	private static double[] look(double x, double y, double z, double tx, double ty, double tz) {
		double dx = tx - x, dy = ty - y, dz = tz - z;
		double yaw = Math.toDegrees(Math.atan2(-dx, dz));
		double pitch = -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz)));
		return new double[] {x, y, z, yaw, pitch};
	}

	/** The free camera flies on WASD, Space up, Shift down (Ctrl faster), while the replay screen is open. */
	private static void freeMove(Minecraft mc) {
		java.util.function.IntPredicate down = com.mojang.blaze3d.platform.InputConstants::isKeyDown;
		double sp = down.test(com.mojang.blaze3d.platform.InputConstants.KEY_LCONTROL) ? 2.5 : 0.8;
		double r = Math.toRadians(fyaw);
		double fwdX = -Math.sin(r), fwdZ = Math.cos(r), rightX = -Math.cos(r), rightZ = -Math.sin(r);
		if (down.test(com.mojang.blaze3d.platform.InputConstants.KEY_W)) {
			fx += fwdX * sp;
			fz += fwdZ * sp;
		}
		if (down.test(com.mojang.blaze3d.platform.InputConstants.KEY_S)) {
			fx -= fwdX * sp;
			fz -= fwdZ * sp;
		}
		if (down.test(com.mojang.blaze3d.platform.InputConstants.KEY_D)) {
			fx += rightX * sp;
			fz += rightZ * sp;
		}
		if (down.test(com.mojang.blaze3d.platform.InputConstants.KEY_A)) {
			fx -= rightX * sp;
			fz -= rightZ * sp;
		}
		if (down.test(com.mojang.blaze3d.platform.InputConstants.KEY_SPACE)) {
			fy += sp;
		}
		if (down.test(com.mojang.blaze3d.platform.InputConstants.KEY_LSHIFT)) {
			fy -= sp;
		}
	}

	/** The mouse dragged over the picture: the chase camera turns round the car, the free one looks about. */
	public static void drag(double dx, double dy) {
		if (view == View.CHASE) {
			orbit += (float) dx * 0.6f;
			orbitPitch = Math.clamp(orbitPitch + (float) dy * 0.4f, -5f, 80f);
		} else if (view == View.FREE) {
			fyaw += (float) dx * 0.5f;
			fpitch = Math.clamp(fpitch + (float) dy * 0.5f, -89f, 89f);
		}
	}

	public static void seek(double ms) {
		t = tPrev = Math.clamp(ms, 0, length);
	}
}
