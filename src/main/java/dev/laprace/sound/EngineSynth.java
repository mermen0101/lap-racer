package dev.laprace.sound;

import java.util.Random;

/**
 * The engine's sound worked out live, a simplified engine-sim (tools/engine_model.py is the same model in Python, to try
 * changes by ear first). 44.1 kHz mono, rendered in blocks of {@link #B} samples on the sound thread.
 * <ul>
 * <li>Every cylinder, when its exhaust valve opens (EXHAUST_OPENS after its spark), blows a pulse into its pipe: a sharp
 * blowdown, then the piston pushing the rest out over the valve's opening; as strong as the throttle lets it burn (off
 * the throttle a little, now and then a pop), a little different each time, its timing a little jittered. A damaged
 * engine: one cylinder now and then does not fire.</li>
 * <li>The pulse reaches the pipe's end delayed by its length (343 m/s), quieter by 1 / length^2, times the cylinder's
 * own loudness.</li>
 * <li>Each pipe: the DC out, times low-passed noise (the air's hiss), a little of its change mixed in (the edge: the
 * high harmonics), convolved with the pipe's impulse response (uniformly partitioned, FFT).</li>
 * <li>Then levelled over a sixth of a second to one loudness (the revs heard, not a volume jump), half as loud off the
 * throttle, a little drive.</li>
 * </ul>
 * The game thread only sets {@link #set} (revs, throttle, misfire); the sound thread calls {@link #render}.
 */
public final class EngineSynth {
	static final int SR = 44100, B = 512, N = 2 * B;
	private static final double EXHAUST_OPENS = 140, C = 343;
	// variant "a" (the user's pick): blowdown sharpness, air noise, edge
	private static final double BLOW = 0.05, NOISE = 0.35, EDGE = 0.25;
	/**
	 * How the engine's revs follow the tachometer: engine rpm = top * (tacho / 13000) ^ PITCH. Our gearbox drops from
	 * 11 500 to 7000 on a change (x1.64), an F1 engine far less: at 0.5 the tone moves x1.28 within a gear (the user's
	 * pick, by ear).
	 */
	private static final double PITCH = 0.5;
	private static final int RING = 1 << 15;

	private final EngineDefs.Def def;
	private final Random rng = new Random();
	/** The pulse's shape over its event (a table: no exp and sin per sample). */
	private static final int SHAPE_N = 2048;
	private static final float[] SHAPE = new float[SHAPE_N + 1];

	static {
		for (int i = 0; i <= SHAPE_N; i++) {
			double u = i / (double) SHAPE_N;
			SHAPE[i] = (float) ((u / BLOW) * Math.exp(1 - u / BLOW) + 0.25 * Math.pow(Math.sin(Math.PI * u), 2));
		}
	}

	/** The air noise's source: a xorshift (cheaper than Random for 44 100 numbers a second). */
	private long seed = System.nanoTime() | 1;
	// what the game wants (engine revs, throttle 0..1, misfire 0..1), set from the game thread
	private volatile double wantRpm = 1000, wantThr, wantMisfire;
	/** On the rev limiter: the ignition cut, half the sparks skipped (the limiter's rasp). */
	private volatile boolean wantCut;
	private double rpmS = -1, thrS;
	/** Calibrating: the raw output kept. */
	private final double[] raw;
	private int rawAt;
	private double crank;
	private long pos;
	private final double[][] ring;
	private final int[] delay;
	private final double[] gain;
	private final int misfireCyl;
	private final Conv[] conv;
	// per-pipe filter state: DC high-pass, the edge's last value
	private final double[] dcX, dcY, edgeLast;
	// shared: the air noise's low-pass (biquad)
	private double n1, n2, ny1, ny2;
	/** The engine's gain (calibrated once: no leveller, its loudness its own), and whether calibrating. */
	private double cal = 1;
	private final boolean calibrating;
	private final double na0, na1, na2, nb1, nb2;

	public EngineSynth(EngineDefs.Def def) {
		this(def, false);
		// the gain: a second flat out at 70 % of the engine's top revs comes out at 0.2 rms (the Python model's)
		EngineSynth probe = new EngineSynth(def, true);
		probe.wantRpm = probe.rpmS = 0.7 * def.top();
		probe.wantThr = probe.thrS = 1;
		int n = SR - SR % B;
		probe.render(new short[n], n);
		double sum = 0;
		for (int i = SR / 2; i < n; i++) {
			sum += probe.raw[i] * probe.raw[i];
		}
		cal = 0.2 / Math.max(1e-9, Math.sqrt(sum / (n - SR / 2)));
	}

	private EngineSynth(EngineDefs.Def def, boolean calibrating) {
		this.def = def;
		this.calibrating = calibrating;
		this.raw = calibrating ? new double[SR] : null;
		int pipes = def.pipes().size();
		ring = new double[pipes][RING];
		conv = new Conv[pipes];
		for (int p = 0; p < pipes; p++) {
			conv[p] = new Conv(def.pipes().get(p).ir());
		}
		int n = def.cyl().size();
		delay = new int[n];
		gain = new double[n];
		double maxGain = 0;
		for (int i = 0; i < n; i++) {
			EngineDefs.Cyl c = def.cyl().get(i);
			double len = Math.max(0.05, def.pipes().get(c.pipe()).length() + c.header());
			delay[i] = (int) (len / C * SR);
			gain[i] = c.gain() / (len * len);
			maxGain = Math.max(maxGain, gain[i]);
		}
		for (int i = 0; i < n; i++) {
			gain[i] /= Math.max(1e-9, maxGain);
		}
		misfireCyl = n / 2;
		dcX = new double[pipes];
		dcY = new double[pipes];
		edgeLast = new double[pipes];
		// the air noise's low-pass: 2 kHz, Butterworth (RBJ biquad, Q = 0.707)
		double w = 2 * Math.PI * 2000 / SR, cs = Math.cos(w), al = Math.sin(w) / (2 * 0.7071);
		double a0 = 1 + al;
		na0 = (1 - cs) / 2 / a0;
		na1 = (1 - cs) / a0;
		na2 = (1 - cs) / 2 / a0;
		nb1 = -2 * cs / a0;
		nb2 = (1 - al) / a0;
	}

	public EngineDefs.Def def() {
		return def;
	}

	/** From the game: the tachometer's revs, the throttle (0..1), how often a damaged cylinder misfires (0..1). */
	public void set(double tachoRpm, double throttle, double misfire, boolean cut, int pitch) {
		wantCut = cut;
		// (the driver's pitch setting: the engine as if it turned that many semitones faster or slower)
		double semis = Math.pow(2, Math.clamp(pitch, -12, 12) / 12.0);
		wantRpm = Math.max(200, def.top() * Math.pow(Math.max(0, tachoRpm) / dev.laprace.Engine.MAX_RPM, PITCH) * semis);
		wantThr = Math.clamp(throttle, 0, 1);
		wantMisfire = Math.clamp(misfire, 0, 1);
	}

	/** Renders n samples (a multiple of B) into out, 16-bit. */
	public void render(short[] out, int n) {
		double[] block = new double[B];
		double[] mix = new double[B];
		for (int off = 0; off < n; off += B) {
			java.util.Arrays.fill(mix, 0);
			if (rpmS < 0) {
				rpmS = wantRpm;
			}
			double wr = wantRpm, wt = wantThr;
			// the pulses this block's crank turn fires, written ahead into the pipes (their delay); the revs and the
			// throttle follow the game's smoothly (it sets them twenty times a second: no steps in the tone)
			for (int k = 0; k < B; k++) {
				rpmS += (wr - rpmS) * (1.0 / (0.06 * SR));
				thrS += (wt - thrS) * (1.0 / (0.02 * SR));
				double r = rpmS, t = thrS;
				double before = crank;
				crank += r * 6.0 / SR;
				fire(before, crank, r, t, k);
				if (crank >= 720) {
					crank -= 720;
				}
			}
			for (int p = 0; p < ring.length; p++) {
				double[] rg = ring[p];
				for (int k = 0; k < B; k++) {
					int idx = (int) ((pos + k) & (RING - 1));
					double x = rg[idx];
					rg[idx] = 0;
					// DC out (20 Hz high-pass)
					double y = 0.99715 * (dcY[p] + x - dcX[p]);
					dcX[p] = x;
					dcY[p] = y;
					block[k] = y;
				}
				for (int k = 0; k < B; k++) {
					double nz = noise(p, k);
					double v = block[k] * (1 - 0.45 * NOISE + NOISE * nz);
					double d = (v - edgeLast[p]) * (SR / 3000.0);
					edgeLast[p] = v;
					block[k] = (1 - EDGE) * v + EDGE * d;
				}
				conv[p].process(block, mix);
			}
			pos += B;
			for (int k = 0; k < B; k++) {
				// no leveller, no drive: the engine's own loudness (louder flat out and high in the revs, quieter off the
				// throttle) times its gain; only near full scale a soft limit
				double v = mix[k] * cal;
				if (calibrating && rawAt < raw.length) {
					raw[rawAt++] = v;
				}
				double a = Math.abs(v);
				double o = a < 0.8 ? v : Math.signum(v) * (0.8 + 0.2 * Math.tanh((a - 0.8) / 0.2));
				out[off + k] = (short) Math.clamp(Math.round(o * 32000), -32767, 32767);
			}
		}
	}

	private final double[] noiseBuf = new double[B];
	private int noiseFor = -1;

	/** The air noise (2 kHz low-passed, about +-0.33), the same for every pipe within a block. */
	private double noise(int pipe, int k) {
		if (pipe == 0 && k == 0 || noiseFor != (int) pos) {
			noiseFor = (int) pos;
			for (int i = 0; i < B; i++) {
				seed ^= seed << 13;
				seed ^= seed >>> 7;
				seed ^= seed << 17;
				double x = (seed >>> 11) * (2.0 / (1L << 53)) - 1;
				double y = na0 * x + na1 * n1 + na2 * n2 - nb1 * ny1 - nb2 * ny2;
				n2 = n1;
				n1 = x;
				ny2 = ny1;
				ny1 = y;
				noiseBuf[i] = y * 1.6;
			}
		}
		return noiseBuf[k];
	}

	/** The cylinders whose exhaust opens between crank angles a and b (this sample): their pulses into the pipes. */
	private void fire(double a, double b, double r, double t, int k) {
		for (int i = 0; i < def.cyl().size(); i++) {
			EngineDefs.Cyl c = def.cyl().get(i);
			double at = (c.spark() + EXHAUST_OPENS) % 720;
			boolean crossed = a <= at && at < b || b >= 720 && at < b - 720;
			if (!crossed) {
				continue;
			}
			if (i == misfireCyl && rng.nextDouble() < wantMisfire || wantCut && rng.nextDouble() < 0.5) {
				continue;
			}
			int dur = Math.max(8, (int) (def.exhaustOpen() / (r * 6.0) * SR));
			double amp = (0.35 + 0.65 * Math.pow(t, 1.3)) * (1 + rng.nextGaussian() * 0.12) * gain[i];
			// more gas through the pipes the faster it turns: the pulses harder high in the revs
			amp *= Math.clamp(Math.sqrt(r / (0.7 * def.top())), 0.45, 1.3);
			if (t < 0.05 && rng.nextDouble() < 0.012) {
				amp *= 5; // overrun: now and then a pop of unburnt fuel
			}
			int jitter = (int) (rng.nextGaussian() * 1.5 / (r * 6.0) * SR);
			long start = pos + k + delay[i] + Math.max(0, jitter);
			double[] rg = ring[c.pipe()];
			double step = SHAPE_N / (double) dur;
			for (int j = 0; j < dur && j < RING / 2; j++) {
				double u = j * step;
				int ai = (int) u;
				double s = SHAPE[ai] + (SHAPE[ai + 1] - SHAPE[ai]) * (u - ai);
				rg[(int) ((start + j) & (RING - 1))] += s * amp;
			}
		}
	}

	// ------------------------------------------------------------------ convolution

	/** Uniformly partitioned convolution (overlap-save), blocks of B, FFT size 2B. */
	private static final class Conv {
		private final int parts;
		private final double[][] hRe, hIm, xRe, xIm;
		private final double[] prev = new double[B], fr = new double[N], fi = new double[N];
		private int head;

		Conv(float[] ir) {
			parts = Math.max(1, (ir.length + B - 1) / B); // (the whole response: the exhaust's body and tail)
			hRe = new double[parts][N];
			hIm = new double[parts][N];
			xRe = new double[parts][N];
			xIm = new double[parts][N];
			for (int p = 0; p < parts; p++) {
				for (int i = 0; i < B && p * B + i < ir.length; i++) {
					hRe[p][i] = ir[p * B + i];
				}
				Fft.fft(hRe[p], hIm[p], false);
			}
		}

		void process(double[] in, double[] addTo) {
			head = (head + parts - 1) % parts;
			double[] re = xRe[head], im = xIm[head];
			System.arraycopy(prev, 0, re, 0, B);
			System.arraycopy(in, 0, re, B, B);
			java.util.Arrays.fill(im, 0);
			System.arraycopy(in, 0, prev, 0, B);
			Fft.fft(re, im, false);
			java.util.Arrays.fill(fr, 0);
			java.util.Arrays.fill(fi, 0);
			for (int p = 0; p < parts; p++) {
				double[] ar = xRe[(head + p) % parts], ai = xIm[(head + p) % parts], br = hRe[p], bi = hIm[p];
				for (int i = 0; i < N; i++) {
					fr[i] += ar[i] * br[i] - ai[i] * bi[i];
					fi[i] += ar[i] * bi[i] + ai[i] * br[i];
				}
			}
			Fft.fft(fr, fi, true);
			for (int i = 0; i < B; i++) {
				addTo[i] += fr[B + i];
			}
		}
	}

	/** A radix-2 FFT of size N, in place. */
	private static final class Fft {
		private static final double[] COS = new double[N / 2], SIN = new double[N / 2];
		private static final int[] REV = new int[N];

		static {
			for (int i = 0; i < N / 2; i++) {
				COS[i] = Math.cos(2 * Math.PI * i / N);
				SIN[i] = Math.sin(2 * Math.PI * i / N);
			}
			int bits = Integer.numberOfTrailingZeros(N);
			for (int i = 0; i < N; i++) {
				REV[i] = Integer.reverse(i) >>> (32 - bits);
			}
		}

		static void fft(double[] re, double[] im, boolean inverse) {
			for (int i = 0; i < N; i++) {
				int j = REV[i];
				if (j > i) {
					double t = re[i];
					re[i] = re[j];
					re[j] = t;
					t = im[i];
					im[i] = im[j];
					im[j] = t;
				}
			}
			for (int size = 2; size <= N; size <<= 1) {
				int half = size / 2, step = N / size;
				for (int i = 0; i < N; i += size) {
					for (int j = 0; j < half; j++) {
						double c = COS[j * step], s = inverse ? SIN[j * step] : -SIN[j * step];
						int a = i + j, b = a + half;
						double tr = re[b] * c - im[b] * s, ti = re[b] * s + im[b] * c;
						re[b] = re[a] - tr;
						im[b] = im[a] - ti;
						re[a] += tr;
						im[a] += ti;
					}
				}
			}
			if (inverse) {
				for (int i = 0; i < N; i++) {
					re[i] /= N;
					im[i] /= N;
				}
			}
		}
	}
}
