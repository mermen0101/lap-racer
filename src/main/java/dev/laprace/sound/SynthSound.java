package dev.laprace.sound;

import dev.laprace.LapRaceClient;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

import javax.sound.sampled.AudioFormat;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.CompletableFuture;

/**
 * The live engine ({@link EngineSynth}) as a sound the game plays: a stream (Fabric's sound API hands the game our own
 * audio). The game asks a stream for a second at a time and keeps four queued - four seconds behind; we give it
 * {@link #CHUNK} samples a time instead, so the engine is heard about 0.2 s after the throttle, not seconds.
 */
public final class SynthSound extends AbstractTickableSoundInstance {
	private static final SoundEvent EVENT = SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath(LapRaceClient.MOD_ID, "engine.synth"));
	/** Samples a read (46 ms; four queued: under 0.2 s behind). */
	private static final int CHUNK = EngineSynth.B * 4;
	private final EngineSynth synth;
	private volatile float want;
	private boolean ended;

	public SynthSound(EngineSynth synth) {
		super(EVENT, SoundSource.MASTER, SoundInstance.createUnseededRandom());
		this.synth = synth;
		this.looping = false;
		this.delay = 0;
		this.relative = true;
		this.attenuation = Attenuation.NONE;
		this.volume = 0;
	}

	public EngineSynth synth() {
		return synth;
	}

	/** The volume (0..1) the next ticks move to. */
	public void volume(float v) {
		want = v;
	}

	@Override
	public boolean canStartSilent() {
		return true;
	}

	@Override
	public void tick() {
		if (ended) {
			stop();
			return;
		}
		volume += (want - volume) * 0.6f;
	}

	public void end() {
		ended = true;
		stop();
	}

	/** Development only (LAPRACE_SYNTH_DUMP=file): what the engine gave the game, as raw 16-bit 44.1 kHz mono. */
	private static final String DUMP = System.getenv("LAPRACE_SYNTH_DUMP");
	private static java.io.OutputStream dumpOut;

	static synchronized void dump(short[] pcm) {
		if (DUMP == null) {
			return;
		}
		try {
			if (dumpOut == null) {
				dumpOut = new java.io.BufferedOutputStream(new java.io.FileOutputStream(DUMP));
			}
			for (short v : pcm) {
				dumpOut.write(v & 0xFF);
				dumpOut.write((v >> 8) & 0xFF);
			}
			dumpOut.flush();
		} catch (java.io.IOException e) {
			LapRaceClient.LOG.warn("synth dump: {}", e.toString());
		}
	}

	@Override
	public CompletableFuture<AudioStream> getAudioStream(SoundBufferLibrary loader, Identifier id, boolean repeatInstantly) {
		return CompletableFuture.completedFuture(new AudioStream() {
			private final AudioFormat format = new AudioFormat(EngineSynth.SR, 16, 1, true, false);
			private final short[] pcm = new short[CHUNK];

			@Override
			public AudioFormat getFormat() {
				return format;
			}

			@Override
			public ByteBuffer read(int size) {
				synth.render(pcm, CHUNK);
				dump(pcm);
				ByteBuffer b = org.lwjgl.BufferUtils.createByteBuffer(CHUNK * 2).order(ByteOrder.LITTLE_ENDIAN);
				for (short s : pcm) {
					b.putShort(s);
				}
				b.flip();
				return b;
			}

			@Override
			public void close() {
			}
		});
	}
}
