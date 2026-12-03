package dev.laprace.net;

import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;

/**
 * A pit stop of our team in the server's race, as the server tells it ({"t":"pit"}, then {"t":"pit-go"}): the driver
 * waits in the box for it, the crew work it in {@link dev.laprace.PitCrewScreen}. Fuel is % of the tank.
 */
public final class PitStop {
	/** The stop as last told; the times are ours (when it came, plus what the server said was left). */
	public record State(String driver, double fuel, double fuelFrom, boolean pouring, double rate, String fuelBy, boolean fuelDone,
			String engineBy, boolean engineDone, double damage, int[] order, int placed, long lockedUntil, long autoEngineAt,
			boolean noCrew, long startedAt, long receivedAt) {
		/** The tank now: while it is being filled, on from the last word at the rate it goes. */
		public double fuelNow() {
			return pouring ? Math.min(100, fuel + rate * (System.currentTimeMillis() - receivedAt) / 1000.0) : fuel;
		}

		public boolean mine(String job, String me) {
			return me.equalsIgnoreCase("fuel".equals(job) ? fuelBy : engineBy);
		}
	}

	private static volatile State state;
	/** The last stop's end: the driver it was for, the tank (%), how long it took (ms), when it came. */
	private static volatile String goDriver;
	private static volatile double goFuel;
	private static volatile long goMs, goAt;

	private PitStop() {
	}

	public static State current() {
		return state;
	}

	static void received(JsonObject o) {
		long now = System.currentTimeMillis();
		int[] order = new int[o.getAsJsonArray("order").size()];
		for (int i = 0; i < order.length; i++) {
			order[i] = o.getAsJsonArray("order").get(i).getAsInt();
		}
		long auto = o.has("autoEngineMs") ? o.get("autoEngineMs").getAsLong() : -1;
		state = new State(o.get("driver").getAsString(), o.get("fuel").getAsDouble(), o.get("fuelFrom").getAsDouble(),
				o.get("pouring").getAsBoolean(), o.get("rate").getAsDouble(), str(o, "fuelBy"), o.get("fuelDone").getAsBoolean(),
				str(o, "engineBy"), o.get("engineDone").getAsBoolean(), o.get("damage").getAsDouble(), order, o.get("placed").getAsInt(),
				now + o.get("lockedMs").getAsLong(), auto >= 0 ? now + auto : -1, o.get("noCrew").getAsBoolean(),
				now - o.get("ms").getAsLong(), now);
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> dev.laprace.PitCrewScreen.stopSeen(mc));
	}

	static void go(JsonObject m) {
		goDriver = m.get("driver").getAsString();
		goFuel = m.get("fuel").getAsDouble();
		goMs = m.get("ms").getAsLong();
		goAt = System.currentTimeMillis();
		state = null;
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> dev.laprace.PitCrewScreen.stopDone(mc, goDriver, goMs));
	}

	private static String str(JsonObject o, String k) {
		return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : null;
	}

	/** The end of a stop of this driver since `since` (ms): its tank (%), or -1 if none. */
	public static double released(String driver, long since) {
		return goDriver != null && goDriver.equalsIgnoreCase(driver) && goAt >= since ? goFuel : -1;
	}

	public static void forget() {
		state = null;
	}

	/** The trainer's stop (no server): as if the server had told it. */
	public static void local(State s) {
		state = s;
	}

	public static void localEnd() {
		state = null;
	}

	// ---- to the server

	private static void send(String t, java.util.function.Consumer<JsonObject> fill) {
		JsonObject m = new JsonObject();
		m.addProperty("t", t);
		fill.accept(m);
		if (dev.laprace.Trainer.on()) {
			dev.laprace.Trainer.command(t, m); // (the trainer plays the stop itself)
			return;
		}
		Backend.sendRace(m);
	}

	/** The driver: our car stands in the team's box; the tank (%). */
	public static void stop(double fuel) {
		send("pit-stop", m -> m.addProperty("fuel", Math.round(fuel * 10) / 10.0));
	}

	/** The driver, with no crew: off now (the engine done). */
	public static void leave() {
		send("pit-leave", m -> {
		});
	}

	public static void job(String job) {
		send("pit-job", m -> m.addProperty("job", job));
	}

	public static void pour(boolean on) {
		send("pit-fuel", m -> m.addProperty("on", on));
	}

	public static void piston(int cyl) {
		send("pit-piston", m -> m.addProperty("cyl", cyl));
	}

	public static void done(String job) {
		send("pit-done", m -> m.addProperty("job", job));
	}
}
