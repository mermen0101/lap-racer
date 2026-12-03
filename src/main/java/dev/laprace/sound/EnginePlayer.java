package dev.laprace.sound;

import dev.laprace.LapRaceClient;
import org.lwjgl.BufferUtils;
import org.lwjgl.openal.AL10;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Plays the live engine ({@link EngineSynth}) straight through OpenAL, on its own thread: the game's own streaming
 * tops a stream up only once a game tick, so a tick late (a lag spike) and it ran dry - the engine stuttered as if the
 * game lagged. Here a thread of ours keeps {@link #BUFFERS} short buffers queued, looking every few milliseconds, the
 * game's ticks no matter: about a tenth of a second behind the throttle, and no gap unless the whole computer stalls
 * (then it starts again by itself).
 * <p>
 * OpenAL's context is the game's (one per process, current on every thread): one source of ours, relative to the
 * listener, at its position - heard the same whichever way we look.
 */
public final class EnginePlayer {
	private static final int CHUNK = EngineSynth.B * 2, BUFFERS = 8;
	private final EngineDefs.Def def;
	/** Made on our thread (its gain is calibrated by a second of sound: not on the game's thread). */
	private volatile EngineSynth synth;
	private volatile double rpm, thr, misfire;
	private volatile boolean cut;
	private volatile int pitch;
	/** Another car's engine: placed where the car is (else ours: with the listener). */
	private final boolean spatial;
	private volatile double px, py, pz;
	private volatile float gain;
	private volatile boolean running = true;
	private final Thread thread;
	private int source = -1;
	private final int[] buffers = new int[BUFFERS];

	public EnginePlayer(EngineDefs.Def def) {
		this(def, false);
	}

	public EnginePlayer(EngineDefs.Def def, boolean spatial) {
		this.def = def;
		this.spatial = spatial;
		thread = new Thread(this::run, "laprace-engine");
		thread.setDaemon(true);
		thread.setPriority(Thread.MAX_PRIORITY);
		thread.start();
	}

	public EngineDefs.Def def() {
		return def;
	}

	/** From the game, every tick: see {@link EngineSynth#set}. */
	public void set(double tachoRpm, double throttle, double misfire, boolean cut, int pitch) {
		this.rpm = tachoRpm;
		this.thr = throttle;
		this.misfire = misfire;
		this.cut = cut;
		this.pitch = pitch;
		EngineSynth s = synth;
		if (s != null) {
			s.set(tachoRpm, throttle, misfire, cut, pitch);
		}
	}

	/** Another car's engine: where the car is now (world coordinates). */
	public void at(double x, double y, double z) {
		px = x;
		py = y;
		pz = z;
	}

	/** The loudness (0..1, the game's master volume already in it). */
	public void gain(float g) {
		gain = g;
	}

	public void stop() {
		running = false;
	}

	private void run() {
		short[] pcm = new short[CHUNK];
		ByteBuffer bytes = BufferUtils.createByteBuffer(CHUNK * 2).order(ByteOrder.LITTLE_ENDIAN);
		try {
			EngineSynth s = new EngineSynth(def);
			s.set(rpm, thr, misfire, cut, pitch);
			synth = s;
			source = AL10.alGenSources();
			AL10.alGenBuffers(buffers);
			if (AL10.alGetError() != AL10.AL_NO_ERROR) {
				LapRaceClient.LOG.warn("engine sound: no OpenAL source");
				return;
			}
			if (spatial) {
				// where the car is, quieter with distance (full within 6 blocks, gone at OtherEngines.RANGE)
				AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_FALSE);
				AL10.alSource3f(source, AL10.AL_POSITION, (float) px, (float) py, (float) pz);
				AL10.alSourcef(source, AL10.AL_REFERENCE_DISTANCE, 6);
				AL10.alSourcef(source, AL10.AL_MAX_DISTANCE, (float) OtherEngines.RANGE);
				AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 1);
			} else {
				AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
				AL10.alSource3f(source, AL10.AL_POSITION, 0, 0, 0);
				AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 0);
			}
			for (int b : buffers) {
				fill(b, pcm, bytes);
				AL10.alSourceQueueBuffers(source, b);
			}
			AL10.alSourcef(source, AL10.AL_GAIN, gain);
			AL10.alSourcePlay(source);
			float applied = gain;
			while (running) {
				int done = AL10.alGetSourcei(source, AL10.AL_BUFFERS_PROCESSED);
				for (int i = 0; i < done; i++) {
					int b = AL10.alSourceUnqueueBuffers(source);
					fill(b, pcm, bytes);
					AL10.alSourceQueueBuffers(source, b);
				}
				if (applied != gain) {
					applied = gain;
					AL10.alSourcef(source, AL10.AL_GAIN, applied);
				}
				if (spatial) {
					AL10.alSource3f(source, AL10.AL_POSITION, (float) px, (float) py, (float) pz);
				}
				if (AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE) != AL10.AL_PLAYING) {
					AL10.alSourcePlay(source); // (ran dry - the computer stalled: on again)
					LapRaceClient.LOG.info("engine sound: ran dry, playing on");
				}
				Thread.sleep(4);
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		} catch (Exception e) {
			LapRaceClient.LOG.warn("engine sound: {}", e.toString());
		} finally {
			try {
				if (source >= 0) {
					AL10.alSourceStop(source);
					AL10.alSourcei(source, AL10.AL_BUFFER, 0);
					AL10.alDeleteSources(source);
					AL10.alDeleteBuffers(buffers);
				}
			} catch (Exception ignored) {
				// (the sound engine was shut down under us: nothing left to free)
			}
		}
	}

	private void fill(int buffer, short[] pcm, ByteBuffer bytes) {
		synth.render(pcm, CHUNK);
		SynthSound.dump(pcm);
		bytes.clear();
		for (short s : pcm) {
			bytes.putShort(s);
		}
		bytes.flip();
		AL10.alBufferData(buffer, AL10.AL_FORMAT_MONO16, bytes, EngineSynth.SR);
	}
}
