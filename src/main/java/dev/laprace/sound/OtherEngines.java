package dev.laprace.sound;

import dev.laprace.LapConfig;
import dev.laprace.net.Backend;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Everyone else's car heard with the engine its driver chose (the server passes on each driver's choice, revs and
 * throttle with their position): the nearest {@link #MAX} cars within {@link #RANGE} blocks, each a live engine of its
 * own placed where the car is (louder near, gone past the range). More would only cost: the farther ones are not heard
 * over the near ones and our own.
 */
public final class OtherEngines {
	static final int MAX = 3;
	static final double RANGE = 96;
	private static final Map<String, EnginePlayer> PLAYING = new HashMap<>();

	private OtherEngines() {
	}

	/** Every client tick (after our own engine). */
	public static void tick(Minecraft mc) {
		LapConfig c = LapConfig.INSTANCE;
		if (mc.player == null || mc.level == null || mc.isPaused() || !c.engineSound
				|| Backend.state() != Backend.State.ONLINE && Backend.devOthers == null) {
			stopAll();
			return;
		}
		Backend.wantOthers(); // (everyone's position, revs and engine from the server)
		long now = System.currentTimeMillis();
		var cam = mc.player.getEyePosition(); // (the listener: near enough the camera)
		record Near(Backend.Other o, double x, double y, double z, double d) {
		}
		List<Near> near = new ArrayList<>();
		for (Backend.Other o : Backend.others()) {
			if (!o.boat() || o.engine() == null || now - o.arrived() > 1500) {
				continue;
			}
			// where the car is: its entity if we see it (smooth), else the server's last word
			double x = o.x(), y = o.y(), z = o.z();
			for (Player p : mc.level.players()) {
				if (p.getUUID().toString().equals(o.uuid())) {
					x = p.getX();
					y = p.getY();
					z = p.getZ();
				}
			}
			double d = Math.sqrt((x - cam.x) * (x - cam.x) + (y - cam.y) * (y - cam.y) + (z - cam.z) * (z - cam.z));
			if (d < RANGE) {
				near.add(new Near(o, x, y, z, d));
			}
		}
		near.sort(Comparator.comparingDouble(Near::d));
		List<String> keep = new ArrayList<>();
		float gain = (float) (c.engineVolume / 100.0 * 0.5 * mc.options.getFinalSoundSourceVolume(SoundSource.MASTER));
		for (Near n : near.subList(0, Math.min(MAX, near.size()))) {
			Backend.Other o = n.o();
			String model = EngineDefs.LOOPS.equals(o.engine()) ? EngineDefs.OURS : o.engine(); // (the recorded loops: ours)
			EngineDefs.Def def = EngineDefs.get(model);
			EnginePlayer p = PLAYING.get(o.uuid());
			if (p != null && !p.def().key().equals(def.key())) {
				p.stop(); // (they chose another engine)
				p = null;
			}
			if (p == null) {
				p = new EnginePlayer(def, true);
				PLAYING.put(o.uuid(), p);
				dev.laprace.LapRaceClient.LOG.info("engine sound: hearing {}'s {} ({} blocks away)", o.name(), def.key(), Math.round(n.d()));
			}
			p.set(o.rpm(), o.thr(), 0, false, o.enginePitch());
			p.at(n.x(), n.y(), n.z());
			p.gain(gain);
			keep.add(o.uuid());
		}
		PLAYING.entrySet().removeIf(e -> {
			if (!keep.contains(e.getKey())) {
				e.getValue().stop();
				return true;
			}
			return false;
		});
	}

	public static void stopAll() {
		PLAYING.values().forEach(EnginePlayer::stop);
		PLAYING.clear();
	}
}
