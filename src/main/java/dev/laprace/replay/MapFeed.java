package dev.laprace.replay;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.laprace.net.Backend;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * The live map's data (the server's /api/race/map: judges and the race's pit crews): asked twice a second while a map
 * is shown (a screen calls {@link #want()} each frame). Each car's last two places are kept so the map can glide it
 * between them.
 */
public final class MapFeed {
	private static volatile JsonObject data;
	private static volatile String error;
	private static volatile boolean loading;
	private static long askedAt, wantedAt;
	/** uuid -> {x0, z0, x1, z1, at1 (ms), yaw}: the car glides from 0 to 1 over the time between two answers. */
	private static final Map<String, double[]> GLIDE = new HashMap<>();
	private static long gotAt, period = 500;

	private MapFeed() {
	}

	public static JsonObject data() {
		return data;
	}

	public static String error() {
		return error;
	}

	/** A map is shown this frame: keep asking. */
	public static void want() {
		wantedAt = System.currentTimeMillis();
	}

	public static void tick() {
		long now = System.currentTimeMillis();
		if (now - wantedAt > 1500 || loading || now - askedAt < 500 || Backend.state() != Backend.State.ONLINE) {
			return;
		}
		loading = true;
		askedAt = now;
		java.util.concurrent.CompletableFuture.runAsync(() -> {
			try {
				JsonObject o = JsonParser.parseString(new String(Backend.fetchSigned("/api/race/map"), StandardCharsets.UTF_8)).getAsJsonObject();
				took(o);
				data = o;
				error = null;
			} catch (Exception e) {
				error = e.getMessage();
			} finally {
				loading = false;
			}
		});
	}

	private static synchronized void took(JsonObject o) {
		long now = System.currentTimeMillis();
		period = gotAt > 0 ? Math.clamp(now - gotAt, 200, 2000) : 500;
		gotAt = now;
		JsonArray cars = o.has("cars") ? o.getAsJsonArray("cars") : new JsonArray();
		for (JsonElement e : cars) {
			JsonObject c = e.getAsJsonObject();
			if (!c.has("x")) {
				continue;
			}
			String u = c.get("uuid").getAsString();
			double x = c.get("x").getAsDouble(), z = c.get("z").getAsDouble();
			double[] g = GLIDE.get(u);
			double[] at = g == null ? new double[] {x, z} : where(g, now);
			GLIDE.put(u, new double[] {at[0], at[1], x, z, now, c.has("yaw") ? c.get("yaw").getAsDouble() : 0});
		}
	}

	private static double[] where(double[] g, long now) {
		double f = Math.clamp((now - g[4]) / (double) period, 0, 1);
		// (a jump - a reset, the box: no glide across the map)
		if (Math.hypot(g[2] - g[0], g[3] - g[1]) > 60) {
			f = 1;
		}
		return new double[] {g[0] + (g[2] - g[0]) * f, g[1] + (g[3] - g[1]) * f};
	}

	/** Where a car is drawn now (gliding), or null if not seen. */
	public static synchronized double[] at(String uuid) {
		double[] g = GLIDE.get(uuid);
		return g == null ? null : where(g, System.currentTimeMillis());
	}

	public static JsonArray cars() {
		JsonObject o = data;
		return o != null && o.has("cars") ? o.getAsJsonArray("cars") : new JsonArray();
	}

	public static JsonArray marks() {
		JsonObject o = data;
		return o != null && o.has("marks") ? o.getAsJsonArray("marks") : new JsonArray();
	}

	public static String track() {
		JsonObject o = data;
		return o != null && o.has("track") ? o.get("track").getAsString() : null;
	}
}
