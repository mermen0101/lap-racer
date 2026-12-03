package dev.laprace.net;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/**
 * The pit crew's view of their team's cars, as the server sends it once a second during a race ({"t":"crew"}): each
 * driver connected or not, their speed, tank and whether they are in the pits. Only the crew of a team in the race get it.
 */
public final class CrewData {
	/**
	 * fuel: % of the tank, -1 when the race counts no fuel; v: m/s; dmg: the engine's damage (%); elec: the electronics
	 * failing ("glitch"), being rebooted ("reboot", elecMs left) or fine (null).
	 */
	public record Car(String name, boolean on, double v, boolean boat, double fuel, boolean pit, double dmg, String elec, long elecMs, double hunter) {
	}

	/**
	 * A penalty card of one of our drivers (the server gives them: what, which lap, how many points); status: "auto"
	 * (as given), "appealed", "upheld", "cancelled". seen: when it reached us (a new one blinks a while).
	 */
	public record Card(long id, String driver, String kind, int points, int lap, String status, long seen) {
	}

	private static volatile List<Car> cars = List.of();
	private static volatile List<Card> cardList = List.of();
	private static volatile long at;

	private CrewData() {
	}

	static void received(JsonObject m) {
		List<Car> l = new ArrayList<>();
		for (var e : m.getAsJsonArray("cars")) {
			JsonObject c = e.getAsJsonObject();
			boolean on = c.has("on") && c.get("on").getAsBoolean();
			l.add(new Car(c.get("name").getAsString(), on, c.has("v") ? c.get("v").getAsDouble() : 0, c.has("boat") && c.get("boat").getAsBoolean(),
					c.has("fuel") ? c.get("fuel").getAsDouble() : -1, c.has("pit") && c.get("pit").getAsBoolean(),
					c.has("dmg") ? c.get("dmg").getAsDouble() : 0, c.has("elec") ? c.get("elec").getAsString() : null,
					c.has("elecMs") ? c.get("elecMs").getAsLong() : 0, c.has("hunter") ? c.get("hunter").getAsDouble() : -1));
		}
		cars = List.copyOf(l);
		at = System.currentTimeMillis();
		if (m.has("cards")) {
			List<Card> cs = new ArrayList<>();
			for (var e : m.getAsJsonArray("cards")) {
				cs.add(card(e.getAsJsonObject()));
			}
			cardList = List.copyOf(cs);
		}
	}

	private static Card card(JsonObject c) {
		long id = c.get("id").getAsLong();
		long seen = System.currentTimeMillis();
		for (Card o : cardList) {
			if (o.id() == id && o.status().equals(c.get("status").getAsString())) {
				seen = o.seen(); // (known as it is: no new blink; a new word on it blinks)
			}
		}
		return new Card(id, c.get("driver").getAsString(), c.get("kind").getAsString(), c.get("points").getAsInt(),
				c.get("lap").getAsInt(), c.get("status").getAsString(), seen);
	}

	/** {"t":"penalty",...}: a new card of ours, or a new word on one - at once (the feed brings it within a second too). */
	static void penalty(JsonObject m) {
		Card k = card(m);
		List<Card> cs = new ArrayList<>(cardList);
		cs.removeIf(c -> c.id() == k.id());
		cs.addFirst(k);
		cardList = List.copyOf(cs);
		if ("auto".equals(k.status()) && k.points() > 0) {
			var mc = net.minecraft.client.Minecraft.getInstance();
			mc.execute(() -> mc.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
					net.minecraft.sounds.SoundEvents.NOTE_BLOCK_BASS.value(), 0.7f, 0.9f)));
		}
	}

	/** Our drivers' cards, newest first (none once the race's feed stops). */
	public static List<Card> cards() {
		return System.currentTimeMillis() - at < 4000 ? cardList : List.of();
	}

	/** The crew's appeal key: the newest card not appealed yet goes to the judges; false if there is none. */
	public static boolean appeal() {
		for (Card c : cards()) {
			if ("auto".equals(c.status())) {
				JsonObject m = new JsonObject();
				m.addProperty("t", "appeal");
				m.addProperty("id", c.id());
				Backend.sendRace(m);
				return true;
			}
		}
		return false;
	}

	/**
	 * The crew's reboot key: the electronics of our team's car {@code which} (0 the first on the track, 1 the second)
	 * rebooted - whether they fail or not (we are not told: the driver says so; a reboot for nothing darkens the dash all
	 * the same, and the server allows one a minute). False if there is no such car.
	 */
	public static boolean reboot(int which) {
		if (dev.laprace.Trainer.reboot()) {
			return true; // (the trainer's bot)
		}
		List<Car> on = cars().stream().filter(Car::on).toList();
		if (which >= on.size()) {
			return false;
		}
		JsonObject m = new JsonObject();
		m.addProperty("t", "elec-reboot");
		m.addProperty("driver", on.get(which).name());
		Backend.sendRace(m);
		return true;
	}

	/** The cars as last told, or none if the server has said nothing for a few seconds (no longer crew, or offline). */
	public static List<Car> cars() {
		return System.currentTimeMillis() - at < 4000 ? cars : List.of();
	}

	/** Per driver: the tank (%) when a lap was done, by lap number - what one lap really burns. */
	private static final java.util.Map<String, java.util.TreeMap<Integer, Double>> atLap = new java.util.HashMap<>();
	private static final java.util.Map<String, Double> lastFuel = new java.util.HashMap<>();
	private static long raceSeen = -1;

	/**
	 * About how many laps the tank lasts: the tank over what a lap burns - measured over the laps driven since the last
	 * fill-up once there are some, before that the track's length at race pace (the fuel rule of the race). -1: unknown.
	 */
	public static synchronized double lapsLeft(long raceId, String driver, int lapsDone, double fuel, String track, double rate) {
		if (raceId != raceSeen) {
			raceSeen = raceId;
			atLap.clear();
			lastFuel.clear();
		}
		if (fuel < 0) {
			return -1;
		}
		String key = driver.toLowerCase(java.util.Locale.ROOT);
		var m = atLap.computeIfAbsent(key, k -> new java.util.TreeMap<>());
		Double before = lastFuel.put(key, fuel);
		if (before != null && fuel > before + 0.5) {
			m.clear(); // (filling up in the pits: measured anew from here)
		}
		m.putIfAbsent(lapsDone, fuel);
		double perLap = -1;
		if (m.size() >= 2) {
			var first = m.firstEntry();
			var lastE = m.lastEntry();
			int n = lastE.getKey() - first.getKey();
			double used = first.getValue() - lastE.getValue();
			if (n > 0 && used > 0) {
				perLap = used / n;
			}
		}
		if (perLap <= 0) {
			dev.laprace.Track t = null;
			for (dev.laprace.Track x : dev.laprace.RaceSession.INSTANCE.tracks) {
				if (x.name.equals(track)) {
					t = x;
				}
			}
			if (t == null) {
				return -1;
			}
			// a full tank lasts ~27 km flat out (Engine), a race's pace burns a little less: ~0.93 of that
			perLap = t.length / 27000.0 * 0.93 * Math.max(0.1, rate) * 100;
		}
		return fuel / perLap;
	}

	public static Car of(String name) {
		for (Car c : cars()) {
			if (c.name().equalsIgnoreCase(name)) {
				return c;
			}
		}
		return null;
	}
}
