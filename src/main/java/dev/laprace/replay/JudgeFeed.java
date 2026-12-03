package dev.laprace.replay;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.laprace.LapRaceClient;
import dev.laprace.net.Backend;
import net.minecraft.client.Minecraft;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/**
 * What the judges see of the race under way (the server's /api/judge/race: the cars, the protocol, the cards), asked
 * every 2 s while a race of the server is live and we are a judge - every second while the judges' window shows it.
 * Shared by the side panel on the HUD and the window on U; also the judges' decisions sent from either.
 */
public final class JudgeFeed {
	private static volatile JsonObject data;
	private static volatile String error;
	private static volatile boolean loading;
	private static long askedAt;
	/** Cards already seen (ids): a new one rings once. */
	private static final Set<Long> SEEN = new HashSet<>();
	private static boolean primed;
	/** Ms between asks: 2 s on the HUD, 1 s with the window open. */
	static long every = 2000;

	private JudgeFeed() {
	}

	public static JsonObject data() {
		return data;
	}

	public static String error() {
		return error;
	}

	/** Asked again at the next tick. */
	public static void poke() {
		askedAt = 0;
	}

	/** Every tick: asked again when due (judges only, a server race live, or the window open). */
	public static void tick(Minecraft mc) {
		dev.laprace.ServerRace r = dev.laprace.ServerRace.current();
		boolean window = mc.gui.screen() instanceof ReplayScreen;
		if (!Backend.admin() || !window && (r == null || !(r.live() || r.quali && "running".equals(r.status)))) {
			if (!window) {
				data = null;
			}
			return;
		}
		long now = System.currentTimeMillis();
		if (loading || now - askedAt < (window ? 1000 : every)) {
			return;
		}
		loading = true;
		askedAt = now;
		java.util.concurrent.CompletableFuture.runAsync(() -> {
			try {
				JsonObject o = JsonParser.parseString(new String(Backend.fetchSigned("/api/judge/race"), StandardCharsets.UTF_8)).getAsJsonObject();
				o.addProperty("gotAt", System.currentTimeMillis());
				data = o;
				error = null;
				mc.execute(() -> ring(mc, o));
			} catch (Exception e) {
				error = e.getMessage();
			} finally {
				loading = false;
			}
		});
	}

	/** A card not seen before (after the first look): a chime for the judge. */
	private static void ring(Minecraft mc, JsonObject o) {
		JsonArray cs = cards(o);
		boolean fresh = false;
		for (JsonElement e : cs) {
			JsonObject c = e.getAsJsonObject();
			long id = c.get("id").getAsLong();
			if (SEEN.add(id) && primed) {
				fresh = true;
			}
		}
		primed = true;
		if (fresh && dev.laprace.LapConfig.INSTANCE.sounds) {
			mc.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.NOTE_BLOCK_BELL.value(), 1.8f, 0.6f));
		}
	}

	static JsonArray cards(JsonObject o) {
		return o != null && o.has("cards") && o.get("cards").isJsonArray() ? o.getAsJsonArray("cards") : new JsonArray();
	}

	public static JsonArray cards() {
		return cards(data);
	}

	public static JsonObject race() {
		JsonObject o = data;
		return o != null && o.has("race") && o.get("race").isJsonObject() ? o.getAsJsonObject("race") : null;
	}

	// ------------------------------------------------------------------ decisions

	/** A card upheld or cancelled. */
	public static void decide(long id, String verdict) {
		JsonObject b = new JsonObject();
		b.addProperty("id", id);
		b.addProperty("verdict", verdict);
		post("/api/judge/decide", b);
	}

	/** A card's points changed. */
	public static void points(long id, int points) {
		JsonObject b = new JsonObject();
		b.addProperty("id", id);
		b.addProperty("points", Math.max(0, points));
		post("/api/judge/decide", b);
	}

	/** Seconds on a driver's race time. */
	public static void time(String uuid, int sec) {
		JsonObject b = new JsonObject();
		b.addProperty("uuid", uuid);
		b.addProperty("sec", sec);
		post("/api/judge/time", b);
	}

	/** A drive-through for a driver. */
	public static void driveThrough(String uuid) {
		JsonObject b = new JsonObject();
		b.addProperty("uuid", uuid);
		b.addProperty("dt", true);
		post("/api/judge/time", b);
	}

	/** Points given by hand to a driver of the race. */
	public static void give(String uuid, int points) {
		JsonObject b = new JsonObject();
		b.addProperty("uuid", uuid);
		b.addProperty("points", points);
		post("/api/judge/card", b);
	}

	private static void post(String path, JsonObject body) {
		java.util.concurrent.CompletableFuture.runAsync(() -> {
			try {
				Backend.postSigned(path, body.toString());
			} catch (Exception e) {
				error = e.getMessage();
				LapRaceClient.LOG.warn("judge {}: {}", path, e.toString());
			}
			poke();
			ReplayScreen.reloadCards();
		});
	}
}
