package dev.laprace;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.stats.Stats;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The driver's odometer (the dial's box), kept in config/laprace/odometer.json across games.
 * <p>On the first start with it, the distance already sailed in boats is added from Minecraft's own statistics
 * (minecraft:boat_one_cm): every single-player world of this game folder, of the launcher's other instances
 * (Prism / MultiMC) and of the default .minecraft. A server keeps its statistics itself, so each server is asked
 * once, on the first join after that; from then on the mod counts by itself (never both, so nothing is counted twice).
 */
public final class Odometer {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	/** What is kept. */
	private static final class Data {
		double km;
		/** The single-player worlds were added (once). */
		boolean worldsImported;
		double worldsKm;
		/** Server address -> km added from its statistics. */
		Map<String, Double> servers = new HashMap<>();
	}

	private static Data data = new Data();
	private static boolean loaded;
	private static boolean importing;
	private static double savedKm;
	private static int sinceSave;
	/** The server we asked for its statistics (null: none pending). */
	private static String askedServer;
	private static Object askedConnection;

	private Odometer() {
	}

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("laprace").resolve("odometer.json");
	}

	public static double km() {
		return data.km;
	}

	/** Driven this much (km) by the mod's own count. */
	public static void add(double km) {
		if (loaded) {
			data.km += km;
		}
	}

	public static void tick(Minecraft mc) {
		if (!loaded) {
			load();
			loaded = true;
			savedKm = data.km;
			if (!data.worldsImported) {
				startWorldImport(mc);
			}
		}
		if (++sinceSave >= 20 * 20 && data.km != savedKm) {
			save();
		}
		// a server: ask once for its statistics
		var conn = mc.getConnection();
		if (conn == null || mc.isLocalServer() || mc.getCurrentServer() == null || mc.player == null) {
			askedServer = null;
			askedConnection = null;
			return;
		}
		String key = serverKey(mc.getCurrentServer().ip);
		if (askedConnection != conn && !data.servers.containsKey(key)) {
			askedConnection = conn;
			askedServer = key;
			conn.send(new ServerboundClientCommandPacket(ServerboundClientCommandPacket.Action.REQUEST_STATS));
		}
	}

	/** The server's statistics came (ClientPacketListenerMixin): take its boat distance if we asked for it. */
	public static void statsArrived(Minecraft mc) {
		if (askedServer == null || mc.player == null || data.servers.containsKey(askedServer)) {
			return;
		}
		int cm = mc.player.getStats().getValue(Stats.CUSTOM.get(Stats.BOAT_ONE_CM));
		double km = Math.max(0, cm) / 100_000.0;
		data.servers.put(askedServer, km);
		data.km += km;
		LapRaceClient.LOG.info("odometer: {} km from the server {}", String.format("%.1f", km), askedServer);
		askedServer = null;
		save();
	}

	public static void save() {
		sinceSave = 0;
		savedKm = data.km;
		try {
			Files.createDirectories(file().getParent());
			Files.writeString(file(), GSON.toJson(data), StandardCharsets.UTF_8);
		} catch (Exception e) {
			LapRaceClient.LOG.warn("odometer could not be saved", e);
		}
	}

	private static void load() {
		try {
			if (Files.exists(file())) {
				Data d = GSON.fromJson(Files.readString(file(), StandardCharsets.UTF_8), Data.class);
				if (d != null) {
					data = d;
				}
			}
		} catch (Exception e) {
			LapRaceClient.LOG.warn("odometer could not be read", e);
		}
		if (data.servers == null) {
			data.servers = new HashMap<>();
		}
		if (!Double.isFinite(data.km) || data.km < 0) {
			data.km = 0;
		}
	}

	private static String serverKey(String ip) {
		return ip == null ? "?" : ip.trim().toLowerCase(java.util.Locale.ROOT);
	}

	private static void startWorldImport(Minecraft mc) {
		if (importing) {
			return;
		}
		importing = true;
		String dev = System.getenv("LAPRACE_ODO_UUID"); // dev: read another account's statistics
		UUID me = dev != null ? UUID.fromString(dev) : mc.getUser().getProfileId();
		File gameDir = mc.gameDirectory;
		Thread t = new Thread(() -> {
			double km = 0;
			try {
				km = scanWorlds(gameDir.toPath(), me);
			} catch (Exception e) {
				LapRaceClient.LOG.warn("odometer: the worlds could not be read", e);
			}
			double add = km;
			mc.execute(() -> {
				data.worldsImported = true;
				data.worldsKm = add;
				data.km += add;
				save();
			});
		}, "laprace-odometer");
		t.setDaemon(true);
		t.start();
	}

	/** km sailed in boats by this player in every world found (copies of a world counted once). */
	static double scanWorlds(Path gameDir, UUID me) {
		List<Path> savesDirs = new ArrayList<>();
		savesDirs.add(gameDir.resolve("saves"));
		// the launcher's other instances: instances/<name>/(.)minecraft/saves
		Path inst = gameDir.toAbsolutePath().normalize().getParent();
		List<Path> instanceDirs = new ArrayList<>();
		if (inst != null && inst.getParent() != null) {
			instanceDirs.add(inst.getParent());
		}
		String appData = System.getenv("APPDATA");
		if (appData != null) {
			savesDirs.add(Path.of(appData, ".minecraft", "saves"));
			instanceDirs.add(Path.of(appData, "PrismLauncher", "instances"));
		}
		for (Path all : instanceDirs) {
			if (!Files.isDirectory(all)) {
				continue;
			}
			try (var ds = Files.list(all)) {
				for (Path i : (Iterable<Path>) ds::iterator) {
					savesDirs.add(i.resolve("minecraft").resolve("saves"));
					savesDirs.add(i.resolve(".minecraft").resolve("saves"));
				}
			} catch (Exception ignored) {
			}
		}
		String home = System.getProperty("user.home");
		if (home != null) {
			savesDirs.add(Path.of(home, "Library", "Application Support", "minecraft", "saves"));
			savesDirs.add(Path.of(home, ".minecraft", "saves"));
		}

		String name = me + ".json";
		Set<Path> seenDirs = new HashSet<>();
		Set<String> seenWorlds = new HashSet<>();
		long cm = 0;
		int worlds = 0;
		for (Path saves : savesDirs) {
			Path real;
			try {
				if (!Files.isDirectory(saves)) {
					continue;
				}
				real = saves.toRealPath();
			} catch (Exception e) {
				continue;
			}
			if (!seenDirs.add(real)) {
				continue;
			}
			try (var ds = Files.list(real)) {
				for (Path w : (Iterable<Path>) ds::iterator) {
					Path stats = w.resolve("stats").resolve(name);
					if (!Files.isRegularFile(stats)) {
						continue;
					}
					long[] v = read(stats);
					// a copied world (a backup) has the same numbers: once
					if (v[0] > 0 && seenWorlds.add(v[0] + "/" + v[1])) {
						cm += v[0];
						worlds++;
					}
				}
			} catch (Exception ignored) {
			}
		}
		double km = cm / 100_000.0;
		LapRaceClient.LOG.info("odometer: {} km in boats from {} worlds", String.format("%.1f", km), worlds);
		return km;
	}

	/** {boat cm, play time} from a stats file (the current format, or the pre-1.13 one). */
	private static long[] read(Path f) {
		try {
			JsonElement root = JsonParser.parseString(Files.readString(f, StandardCharsets.UTF_8));
			if (!root.isJsonObject()) {
				return new long[]{0, 0};
			}
			JsonObject o = root.getAsJsonObject();
			if (o.has("stats") && o.get("stats").isJsonObject()) {
				JsonObject custom = o.getAsJsonObject("stats").getAsJsonObject("minecraft:custom");
				if (custom == null) {
					return new long[]{0, 0};
				}
				long boat = custom.has("minecraft:boat_one_cm") ? custom.get("minecraft:boat_one_cm").getAsLong() : 0;
				long time = custom.has("minecraft:play_time") ? custom.get("minecraft:play_time").getAsLong()
						: custom.has("minecraft:play_one_minute") ? custom.get("minecraft:play_one_minute").getAsLong() : 0;
				return new long[]{boat, time};
			}
			long boat = o.has("stat.boatOneCm") ? o.get("stat.boatOneCm").getAsLong() : 0;
			long time = o.has("stat.playOneMinute") ? o.get("stat.playOneMinute").getAsLong() : 0;
			return new long[]{boat, time};
		} catch (Exception e) {
			return new long[]{0, 0};
		}
	}
}
