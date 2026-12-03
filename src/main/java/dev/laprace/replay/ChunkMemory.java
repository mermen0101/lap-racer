package dev.laprace.replay;

import dev.laprace.LapRaceClient;
import io.netty.buffer.Unpooled;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.world.level.ChunkPos;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * The map as the server sent it, kept for the judges' replays: every chunk (blocks and light, the server's own packet)
 * deflated in memory, per world, and on disk between games (config/laprace/chunks). A replay far from the judge plays
 * on these: they are put in the game round the camera while it runs ({@link ChunkSwap}). A chunk is taken when it
 * comes and again when the game lets it go (with every change made to it since). Judges and dev runs only.
 */
public final class ChunkMemory {
	private static final String MAGIC = "LRCHUNK1";
	private static final Map<Long, byte[]> CHUNKS = new ConcurrentHashMap<>();
	private static String world;
	private static volatile boolean dirty, loaded;
	private static long savedAt;
	private static final ExecutorService WORK = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "laprace-chunks");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		return t;
	});

	private ChunkMemory() {
	}

	private static boolean on() {
		return dev.laprace.net.Backend.admin() || System.getenv("LAPRACE_DEMO") != null;
	}

	/** Which world we are in: the server's address (or the single player save) and the dimension. */
	private static String worldKey(Minecraft mc, ClientLevel level) {
		var sd = mc.getCurrentServer();
		String where = sd != null ? sd.ip : mc.getSingleplayerServer() != null ? "sp-" + mc.getSingleplayerServer().getWorldData().getLevelName() : "unknown";
		return (where + "_" + level.dimension().identifier().getPath()).replaceAll("[^A-Za-z0-9._-]", "_");
	}

	/** Every tick: the world we are in (a new one: the old one saved, the new one read), a save every 5 minutes. */
	public static void tick(Minecraft mc) {
		ClientLevel level = mc.level;
		String key = level == null ? null : worldKey(mc, level);
		if (!java.util.Objects.equals(key, world)) {
			saveNow();
			CHUNKS.clear();
			world = key;
			loaded = false;
			savedAt = System.currentTimeMillis();
			if (key != null && on()) {
				load(key);
			}
		}
		if (dirty && System.currentTimeMillis() - savedAt > 300_000) {
			saveNow();
		}
	}

	/** A chunk the server sent (or our own copy of one the game lets go): kept, packed off the game's thread. */
	public static void put(ClientboundLevelChunkWithLightPacket p) {
		ClientLevel level = Minecraft.getInstance().level;
		if (level == null || world == null || !on()) {
			return;
		}
		RegistryAccess ra = level.registryAccess();
		long k = ChunkPos.pack(p.x(), p.z());
		WORK.execute(() -> {
			try {
				RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(16384), ra);
				ClientboundLevelChunkWithLightPacket.STREAM_CODEC.encode(buf, p);
				byte[] raw = new byte[buf.readableBytes()];
				buf.readBytes(raw);
				ByteArrayOutputStream bo = new ByteArrayOutputStream(raw.length / 4);
				try (DeflaterOutputStream d = new DeflaterOutputStream(bo)) {
					d.write(raw);
				}
				CHUNKS.put(k, bo.toByteArray());
				dirty = true;
			} catch (Exception e) {
				LapRaceClient.LOG.debug("chunk memory: {}", e.toString());
			}
		});
	}

	public static boolean has(int x, int z) {
		return CHUNKS.containsKey(ChunkPos.pack(x, z));
	}

	public static int size() {
		return CHUNKS.size();
	}

	/** A kept chunk as the packet the server sent, or null. */
	public static ClientboundLevelChunkWithLightPacket get(int x, int z) {
		byte[] b = CHUNKS.get(ChunkPos.pack(x, z));
		ClientLevel level = Minecraft.getInstance().level;
		if (b == null || level == null) {
			return null;
		}
		try (InflaterInputStream in = new InflaterInputStream(new java.io.ByteArrayInputStream(b))) {
			RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(in.readAllBytes()), level.registryAccess());
			return ClientboundLevelChunkWithLightPacket.STREAM_CODEC.decode(buf);
		} catch (Exception e) {
			LapRaceClient.LOG.debug("chunk memory read: {}", e.toString());
			return null;
		}
	}

	// ------------------------------------------------------------------ on disk

	private static Path file(String key) {
		return net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("laprace").resolve("chunks").resolve(key + ".bin");
	}

	private static String version() {
		return MAGIC + "/" + net.minecraft.SharedConstants.getProtocolVersion();
	}

	private static void load(String key) {
		Path f = file(key);
		WORK.execute(() -> {
			if (Files.exists(f)) {
				try (DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(Files.newInputStream(f), 1 << 16))) {
					if (!version().equals(in.readUTF())) {
						return; // another game version: its packets may not read
					}
					int n = in.readInt();
					for (int i = 0; i < n; i++) {
						long k = in.readLong();
						byte[] b = new byte[in.readInt()];
						in.readFully(b);
						CHUNKS.putIfAbsent(k, b); // (one already taken this game is newer)
					}
					LapRaceClient.LOG.info("chunk memory {}: {} chunks from disk", key, n);
				} catch (IOException e) {
					LapRaceClient.LOG.warn("chunk memory {}: {}", key, e.toString());
				}
			}
			loaded = true;
		});
	}

	/** The game closes or leaves the server: written now, waiting for it (the worker thread would die with the game). */
	public static void saveAndWait() {
		saveNow();
		try {
			WORK.submit(() -> { }).get(20, java.util.concurrent.TimeUnit.SECONDS);
		} catch (Exception ignored) {
		}
	}

	/** Saved now (on leaving the world, every 5 minutes): a copy of what is held, written off the game's thread. */
	public static void saveNow() {
		String key = world;
		if (key == null || !dirty) {
			return;
		}
		dirty = false;
		savedAt = System.currentTimeMillis();
		Map<Long, byte[]> copy = Map.copyOf(CHUNKS);
		WORK.execute(() -> {
			Path f = file(key), tmp = f.resolveSibling(f.getFileName() + ".tmp");
			try {
				Files.createDirectories(f.getParent());
				try (DataOutputStream out = new DataOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(tmp), 1 << 16))) {
					out.writeUTF(version());
					out.writeInt(copy.size());
					for (var e : copy.entrySet()) {
						out.writeLong(e.getKey());
						out.writeInt(e.getValue().length);
						out.write(e.getValue());
					}
				}
				Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
			} catch (IOException e) {
				LapRaceClient.LOG.warn("chunk memory save {}: {}", key, e.toString());
			}
		});
	}
}
