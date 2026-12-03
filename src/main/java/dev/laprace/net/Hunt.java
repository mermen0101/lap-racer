package dev.laprace.net;

import com.google.gson.JsonObject;
import dev.laprace.LapRaceClient;
import dev.laprace.ServerRace;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The hunt after a driver with too many penalty points (the server's Penalties).
 * <ul>
 * <li>A kill-a-car is told whom to hunt once a second ({"t":"hunts"}): the target glows (seen through walls), the HUD
 * shows who, how far and how many laps are left. When it sees a target die it tells the server ("killed").</li>
 * <li>Every driver in a race tells the server when they die ("died"): the server decides whether it was a kill.</li>
 * <li>Killed: the race is over for us ({"t":"out"}) - said on screen.</li>
 * </ul>
 */
public final class Hunt {
	/** One hunt: the target's uuid and name, the laps of it and those left. */
	public record Target(String uuid, String name, int laps, int left) {
	}

	private static volatile List<Target> targets = List.of();
	private static volatile long at;
	private static final Set<String> killSaid = new HashSet<>();
	private static boolean wasDead;

	private Hunt() {
	}

	/** {"t":"hunts","list":[...]} (kill-a-cars only). */
	static void hunts(JsonObject m) {
		List<Target> l = new ArrayList<>();
		for (var e : m.getAsJsonArray("list")) {
			JsonObject t = e.getAsJsonObject();
			l.add(new Target(t.get("target").getAsString(), t.get("name").getAsString(), t.get("laps").getAsInt(), t.get("left").getAsInt()));
		}
		if (l.size() > targets.size()) {
			Minecraft mc = Minecraft.getInstance();
			mc.execute(() -> mc.getSoundManager().play(net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(
					net.minecraft.sounds.SoundEvents.NOTE_BLOCK_BELL.value(), 1.4f, 0.8f)));
		}
		targets = List.copyOf(l);
		at = System.currentTimeMillis();
	}

	/** {"t":"out","why":"killed"}: our race is over. */
	static void out(JsonObject m) {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> dev.laprace.RaceSession.INSTANCE.message(net.minecraft.network.chat.Component.translatable("laprace.msg.killed").getString(), 0xFFFF4A40, 200));
	}

	/** Whom we hunt now (none once the server stops telling: 3 s). */
	public static List<Target> targets() {
		return System.currentTimeMillis() - at < 3000 ? targets : List.of();
	}

	/** This entity is a hunted player (or the boat one rides): it glows for the kill-a-car. */
	public static boolean glows(Entity e) {
		List<Target> ts = targets();
		if (ts.isEmpty()) {
			return false;
		}
		Entity p = e instanceof Player ? e : e.getFirstPassenger();
		if (!(p instanceof Player)) {
			return false;
		}
		String id = p.getUUID().toString();
		for (Target t : ts) {
			if (t.uuid().equals(id)) {
				return true;
			}
		}
		return false;
	}

	/** Every tick: our own death told (in a race); a hunted target seen dying told (kill-a-car). */
	public static void tick(Minecraft mc) {
		if (mc.player == null || mc.level == null) {
			return;
		}
		ServerRace r = ServerRace.current();
		boolean racing = r != null && r.mine() && "running".equals(r.status);
		boolean dead = mc.player.isDeadOrDying();
		if (dead && !wasDead && racing) {
			JsonObject m = new JsonObject();
			m.addProperty("t", "died");
			Backend.sendRace(m);
			LapRaceClient.LOG.info("race: we died");
		}
		wasDead = dead;
		List<Target> ts = targets();
		if (ts.isEmpty()) {
			killSaid.clear();
			return;
		}
		for (Player p : mc.level.players()) {
			String id = p.getUUID().toString();
			if (p != mc.player && p.isDeadOrDying() && !killSaid.contains(id) && ts.stream().anyMatch(t -> t.uuid().equals(id))) {
				killSaid.add(id);
				JsonObject m = new JsonObject();
				m.addProperty("t", "killed");
				m.addProperty("target", id);
				Backend.sendRace(m);
				LapRaceClient.LOG.info("hunt: saw {} die", p.getGameProfile().name());
			}
		}
	}

	/** How far a target is from us (blocks) and its bearing relative to where we look (degrees, 0 ahead, + right); null if unseen. */
	public static double[] where(Minecraft mc, Target t) {
		if (mc.player == null) {
			return null;
		}
		double x = Double.NaN, z = Double.NaN;
		for (Backend.Other o : Backend.others()) {
			if (o.uuid().equals(t.uuid())) {
				x = o.x();
				z = o.z();
			}
		}
		if (mc.level != null) {
			for (Player p : mc.level.players()) {
				if (p.getUUID().toString().equals(t.uuid())) {
					x = p.getX();
					z = p.getZ();
				}
			}
		}
		if (Double.isNaN(x)) {
			Backend.wantOthers(); // (far away: everyone's positions from the server)
			return null;
		}
		double dx = x - mc.player.getX(), dz = z - mc.player.getZ();
		double bearing = Math.toDegrees(Math.atan2(-dx, dz)); // (Minecraft's yaw: 0 = +z, 90 = -x)
		double rel = net.minecraft.util.Mth.wrapDegrees(bearing - mc.player.getYRot());
		return new double[] {Math.hypot(dx, dz), rel};
	}
}
