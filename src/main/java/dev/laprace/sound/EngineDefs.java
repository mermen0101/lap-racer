package dev.laprace.sound;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.laprace.LapRaceClient;

import java.io.DataInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The engines the live engine sound can be (assets/laprace/engines/engines.json, taken from engine-sim's engine files
 * by tools/engine_extract.py - engine-sim: github.com/ange-yaghi/engine-sim, MIT, Copyright 2022 AngeTheGreat): per
 * engine its cylinders in firing order (spark angle in the 720-degree cycle, the pipe they blow into, how loud, their
 * header's length), its pipes (length, volume, impulse response), how long an exhaust valve is open, its redline.
 * <p>
 * Every engine from engine-sim is played with its redline at our 13 000 rpm. "ours": the Ferrari 412 T2 F1 V12 with our
 * 13 000 at its {@link #OURS_TOP} (chosen by ear: its 18 000 sounded too high, our revs as they are too low), first in
 * the list; it is not listed twice.
 */
public final class EngineDefs {
	public static final String OURS = "ours", LOOPS = "loops";
	/** The revs of our V12 at our 13 000 rpm. */
	public static final double OURS_TOP = 14500;

	/** One cylinder: its spark angle (degrees in the cycle), its pipe, its loudness, its header length (m). */
	public record Cyl(double spark, int pipe, double gain, double header) {
	}

	/** One exhaust pipe: its length (m), its impulse response (44.1 kHz). */
	public record Pipe(double length, float[] ir) {
	}

	/** An engine: its name, cylinders, pipes, exhaust valve opening (crank degrees), its revs at our 13 000 rpm. */
	public record Def(String key, String name, List<Cyl> cyl, List<Pipe> pipes, double exhaustOpen, double top) {
	}

	private static Map<String, Def> defs;
	private static final Map<String, float[]> IRS = new HashMap<>();

	private EngineDefs() {
	}

	/** Every engine, "ours" first, then engine-sim's in its own order. */
	public static synchronized Map<String, Def> all() {
		if (defs == null) {
			defs = load();
		}
		return defs;
	}

	public static Def get(String key) {
		Def d = all().get(key);
		return d != null ? d : all().get(OURS);
	}

	/** The keys to choose from in the settings: the recorded loops, then every engine. */
	public static List<String> choices() {
		List<String> l = new ArrayList<>();
		l.add(LOOPS);
		l.addAll(all().keySet());
		return l;
	}

	private static Map<String, Def> load() {
		Map<String, Def> out = new LinkedHashMap<>();
		try (InputStream in = EngineDefs.class.getResourceAsStream("/assets/laprace/engines/engines.json")) {
			JsonObject all = new Gson().fromJson(new InputStreamReader(in, StandardCharsets.UTF_8), JsonObject.class).getAsJsonObject("engines");
			JsonObject t2 = all.getAsJsonObject("ferrari_412_t2");
			if (t2 != null) {
				out.put(OURS, def(OURS, "Lap Race V12", t2, OURS_TOP));
			}
			for (var e : all.entrySet()) {
				if (t2 != null && e.getKey().equals("ferrari_412_t2")) {
					continue; // (it is ours)
				}
				JsonObject o = e.getValue().getAsJsonObject();
				out.put(e.getKey(), def(e.getKey(), o.get("name").getAsString(), o, o.get("redline").getAsDouble()));
			}
		} catch (Exception e) {
			LapRaceClient.LOG.warn("engines.json could not be read", e);
		}
		return Collections.unmodifiableMap(out);
	}

	private static Def def(String key, String name, JsonObject o, double top) {
		List<Pipe> pipes = new ArrayList<>();
		List<Double> volume = new ArrayList<>();
		for (JsonElement p : o.getAsJsonArray("pipes")) {
			JsonArray a = p.getAsJsonArray();
			pipes.add(new Pipe(a.get(0).getAsDouble(), ir(a.get(2).getAsString())));
			volume.add(a.get(1).getAsDouble());
		}
		List<Cyl> cyl = new ArrayList<>();
		for (JsonElement c : o.getAsJsonArray("cylinders")) {
			JsonArray a = c.getAsJsonArray();
			int pipe = a.get(1).getAsInt();
			cyl.add(new Cyl(a.get(0).getAsDouble(), pipe, a.get(2).getAsDouble() * volume.get(pipe), a.get(3).getAsDouble()));
		}
		return new Def(key, name, List.copyOf(cyl), List.copyOf(pipes), o.get("exhaustOpen").getAsDouble(), top);
	}

	/** An impulse response (16-bit mono WAV), as floats. */
	private static float[] ir(String name) {
		return IRS.computeIfAbsent(name, n -> {
			try (InputStream in = EngineDefs.class.getResourceAsStream("/assets/laprace/engines/ir_" + n + ".wav")) {
				byte[] b = in.readAllBytes();
				ByteBuffer bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
				// the "data" chunk (after "fmt " and any other chunks)
				int i = 12;
				while (i + 8 <= b.length) {
					String id = new String(b, i, 4, StandardCharsets.US_ASCII);
					int size = bb.getInt(i + 4);
					if (id.equals("data")) {
						int count = Math.min(size, b.length - i - 8) / 2;
						float[] f = new float[count];
						for (int k = 0; k < count; k++) {
							f[k] = bb.getShort(i + 8 + 2 * k) / 32768f;
						}
						return trim(f);
					}
					i += 8 + size + (size & 1);
				}
			} catch (Exception e) {
				LapRaceClient.LOG.warn("engine impulse response {} could not be read", n, e);
			}
			return new float[] {1f};
		});
	}

	/**
	 * The response cut where 99.95 % of its energy is in (the rest 33 dB down: not heard, but every sample of it costs
	 * the convolution), faded over its last 10 %.
	 */
	private static float[] trim(float[] f) {
		double total = 0;
		for (float v : f) {
			total += v * v;
		}
		double sum = 0;
		int end = f.length;
		for (int i = 0; i < f.length; i++) {
			sum += f[i] * f[i];
			if (sum >= total * 0.9995) {
				end = i + 1;
				break;
			}
		}
		float[] out = java.util.Arrays.copyOf(f, Math.max(64, end));
		int fade = out.length / 10;
		for (int i = 0; i < fade; i++) {
			out[out.length - 1 - i] *= (float) (0.5 - 0.5 * Math.cos(Math.PI * i / fade));
		}
		return out;
	}
}
