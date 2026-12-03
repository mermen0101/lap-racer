package dev.laprace;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A debug tool: what each part of the mod costs. Every system of the client tick, the HUD frame, the drawing in the
 * world, new textures and the engine sound threads; logged every 10 s. On with LAPRACE_PERF=1 (logged and shown in the
 * corner), any LAPRACE_DEMO (logged only), or an admin's switch in the settings (shown; until the game closes). Players
 * never see it. Off: every call returns at once.
 */
public final class Perf {
	private static final boolean ENV_PERF = "1".equals(System.getenv("LAPRACE_PERF"));
	private static final boolean ENV_DEMO = System.getenv("LAPRACE_DEMO") != null;
	/** Measuring at all. */
	public static volatile boolean ON = ENV_PERF || ENV_DEMO;
	/** The report shown in the corner (vanilla font: it makes no textures of its own). */
	public static volatile boolean overlay = ENV_PERF;

	/** The admin's switch in the settings: measured and shown, or back as the environment says. */
	public static void setOverlay(boolean v) {
		overlay = v || ENV_PERF;
		ON = v || ENV_PERF || ENV_DEMO;
		if (!overlay) {
			lines = List.of();
		}
	}
	private static final long WINDOW_MS = 10_000;

	/** One measured thing: total and worst time in this window, how many times. */
	private static final class Slot {
		long ns, max, n;
	}

	private static final Map<String, Slot> SLOTS = new LinkedHashMap<>();
	private static long markAt, tickAt, windowAt;
	private static int textures, ticks;
	private static long texNs;
	private static final Map<Long, Long> threadCpu = new LinkedHashMap<>();
	private static volatile List<String> lines = List.of();

	private Perf() {
	}

	// ---------------------------------------------------------------- the tick, system by system

	/** At the start of the client tick: the next {@link #mark} measures from here. */
	public static void tickStart() {
		if (!ON) {
			return;
		}
		markAt = tickAt = System.nanoTime();
	}

	/** After a system of the tick: the time since the last mark is that system's. */
	public static void mark(String name) {
		if (!ON) {
			return;
		}
		long now = System.nanoTime();
		add(name, now - markAt);
		markAt = now;
	}

	/** At the end of the client tick: the whole tick, then (every 10 s) the report. */
	public static void tickEnd() {
		if (!ON) {
			return;
		}
		add("= tick", System.nanoTime() - tickAt);
		ticks++;
		report();
	}

	// ---------------------------------------------------------------- the rest

	/** Anything else timed by the caller (HUD frame, world drawing, the autopilot). */
	public static void add(String name, long ns) {
		if (!ON) {
			return;
		}
		Slot s = SLOTS.computeIfAbsent(name, k -> new Slot());
		s.ns += ns;
		s.n++;
		if (ns > s.max) {
			s.max = ns;
		}
	}

	public static void cruise(long ns) {
		add("autopilot", ns);
	}

	public static void hud(long ns) {
		add("HUD frame", ns);
		if (ns > 30_000_000L) {
			// a slow frame: what it was made of (since frameStart)
			LapRaceClient.LOG.info(String.format(Locale.ROOT,
					"[perf] slow HUD frame %.1f ms: font load %.1f ms, label bake %.1f ms (%d), textures %.1f ms (%d)", ns / 1e6,
					(slotNs("font load") - f0Font) / 1e6, (slotNs("label bake") - f0Label) / 1e6, slotN("label bake") - f0LabelN,
					(texNs - f0Tex) / 1e6, textures - f0TexN));
		}
	}

	private static long f0Font, f0Label, f0LabelN, f0Tex, f0TexN;

	/** Before a HUD frame: where the counters stood (a slow frame then says what it spent). */
	public static void frameStart() {
		f0Font = slotNs("font load");
		f0Label = slotNs("label bake");
		f0LabelN = slotN("label bake");
		f0Tex = texNs;
		f0TexN = textures;
	}

	private static long slotNs(String name) {
		Slot s = SLOTS.get(name);
		return s == null ? 0 : s.ns;
	}

	private static long slotN(String name) {
		Slot s = SLOTS.get(name);
		return s == null ? 0 : s.n;
	}

	/** A new texture made (and how long its drawing and upload took). */
	public static void texture(String name, long ns) {
		if (!ON) {
			return;
		}
		if (ns > 3_000_000L) {
			LapRaceClient.LOG.info(String.format(Locale.ROOT, "[perf] texture %s %.1f ms", name, ns / 1e6));
		}
		textures++;
		texNs += ns;
	}

	/** What the corner overlay shows (the last report). */
	public static List<String> lines() {
		return lines;
	}

	// ---------------------------------------------------------------- the report

	private static void report() {
		long now = System.currentTimeMillis();
		if (windowAt == 0) {
			windowAt = now;
			return;
		}
		long span = now - windowAt;
		if (span < WINDOW_MS) {
			return;
		}
		double sec = span / 1000.0;
		List<String> out = new ArrayList<>();
		List<Map.Entry<String, Slot>> all = new ArrayList<>(SLOTS.entrySet());
		// the costliest first (per second of play: a frame thing and a tick thing compare so)
		all.sort((a, b) -> Long.compare(b.getValue().ns, a.getValue().ns));
		out.add(String.format(Locale.ROOT, "[perf] %.0f s, %d ticks (%.1f/s)", sec, ticks, ticks / sec));
		for (Map.Entry<String, Slot> e : all) {
			Slot s = e.getValue();
			if (s.n == 0 || s.ns / sec < 1_000 && !e.getKey().startsWith("=") && !e.getKey().startsWith("ap ")) {
				continue; // (under 1 us a second: not worth a line)
			}
			out.add(String.format(Locale.ROOT, "%-14s %7.3f ms avg  %7.2f max  %6.2f ms/s  (%d)", e.getKey(),
					s.ns / 1e6 / s.n, s.max / 1e6, s.ns / 1e6 / sec, s.n));
		}
		out.add(String.format(Locale.ROOT, "textures       %5.1f new/s  %6.2f ms/s", textures / sec, texNs / 1e6 / sec));
		out.add(engineThreads(span));
		for (String l : out) {
			LapRaceClient.LOG.info(l);
		}
		lines = List.copyOf(out);
		SLOTS.clear();
		textures = ticks = 0;
		texNs = 0;
		windowAt = now;
	}

	/** The engine sound threads: how many, and how much of one core they took together. */
	private static String engineThreads(long spanMs) {
		ThreadMXBean mx = ManagementFactory.getThreadMXBean();
		int count = 0;
		long cpu = 0;
		Map<Long, Long> seen = new LinkedHashMap<>();
		for (Thread t : Thread.getAllStackTraces().keySet()) {
			if (!t.getName().startsWith("laprace-engine")) {
				continue;
			}
			count++;
			long id = t.threadId();
			long c = mx.isThreadCpuTimeSupported() ? mx.getThreadCpuTime(id) : -1;
			if (c < 0) {
				continue;
			}
			seen.put(id, c);
			cpu += c - threadCpu.getOrDefault(id, c);
		}
		threadCpu.clear();
		threadCpu.putAll(seen);
		return String.format(Locale.ROOT, "engine sound   %d threads  %5.1f%% of a core", count, cpu / 1e6 / spanMs * 100);
	}
}
