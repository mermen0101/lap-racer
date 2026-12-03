package dev.laprace.replay;

import dev.laprace.LapRaceClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheCenterPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A replay anywhere: the game only holds the map round the player (the server sends no more), so while a replay runs
 * far from the judge the map round the camera is put in from {@link ChunkMemory} instead, moving with the camera as
 * the cars go, the way the server would stream it. Before, the chunks round the player are copied (with every change
 * made to them); after, they are put back. Meanwhile the server's map packets wait in a queue and are applied, in
 * order, once the player's map is back - nothing it sent is lost. The player (and their boat) stand still meanwhile.
 */
public final class ChunkSwap {
	/** Packets the server sent while the replay held the map. */
	private static final List<Packet<ClientGamePacketListener>> HELD = new ArrayList<>();
	private static final List<ClientboundLevelChunkWithLightPacket> OWN = new ArrayList<>();
	private static final Set<Long> FED = new HashSet<>();
	private static boolean swapped;
	/** Our own packets going through the game's handlers: not held, not kept. */
	public static boolean internal;
	private static int homeX, homeZ, centerX, centerZ, radius;
	private static Vec3 playerAt, vehicleAt;
	private static int missing;

	private ChunkSwap() {
	}

	public static boolean holding() {
		return swapped && !internal;
	}

	/** A packet the server sent while the map is the replay's: held for later. */
	@SuppressWarnings("unchecked")
	public static void hold(Packet<?> p) {
		HELD.add((Packet<ClientGamePacketListener>) p);
	}

	/** Kept chunks missing round the camera (none in memory): the replay shows a hole there. */
	public static int missing() {
		return swapped ? missing : 0;
	}

	// ------------------------------------------------------------------ the game's chunk storage (read only)

	private static Object storage(ClientLevel level) throws ReflectiveOperationException {
		var f = net.minecraft.client.multiplayer.ClientChunkCache.class.getDeclaredField("storage");
		f.setAccessible(true);
		return f.get(level.getChunkSource());
	}

	private static int intField(Object o, String name) throws ReflectiveOperationException {
		var f = o.getClass().getDeclaredField(name);
		f.setAccessible(true);
		return f.getInt(o);
	}

	// ------------------------------------------------------------------ every tick of a replay

	/** The camera is at (x, z): the map round it, from memory if the player's own does not reach there. */
	public static void tick(Minecraft mc, double x, double z) {
		ClientLevel level = mc.level;
		ClientPacketListener net = mc.getConnection();
		if (level == null || net == null) {
			return;
		}
		int cx = Mth(x), cz = Mth(z);
		try {
			if (!swapped) {
				Object st = storage(level);
				radius = intField(st, "chunkRadius");
				homeX = intField(st, "viewCenterX");
				homeZ = intField(st, "viewCenterZ");
				// near enough: the player's own map shows it
				if (Math.max(Math.abs(cx - homeX), Math.abs(cz - homeZ)) <= radius - 3) {
					return;
				}
				start(mc, level, net);
			}
			// the window of kept chunks follows the camera (a chunk or more off: moved)
			if (cx != centerX || cz != centerZ) {
				move(level, net, cx, cz);
			}
		} catch (ReflectiveOperationException e) {
			LapRaceClient.LOG.warn("replay map: {}", e.toString());
		}
		// the player and the boat stand where they were (their own map is gone meanwhile)
		if (mc.player != null && playerAt != null) {
			Entity v = mc.player.getVehicle();
			if (v != null && vehicleAt != null) {
				v.setPos(vehicleAt);
				v.setDeltaMovement(Vec3.ZERO);
			} else {
				mc.player.setPos(playerAt);
			}
			mc.player.setDeltaMovement(Vec3.ZERO);
		}
	}

	private static int Mth(double v) {
		return net.minecraft.util.Mth.floor(v) >> 4;
	}

	private static void start(Minecraft mc, ClientLevel level, ClientPacketListener net) {
		// a copy of the player's map as it is now (with every change since the server sent it)
		OWN.clear();
		for (int x = homeX - radius; x <= homeX + radius; x++) {
			for (int z = homeZ - radius; z <= homeZ + radius; z++) {
				LevelChunk c = level.getChunkSource().getChunk(x, z, false);
				if (c != null) {
					OWN.add(new ClientboundLevelChunkWithLightPacket(c, level.getLightEngine(), null, null));
				}
			}
		}
		playerAt = mc.player != null ? mc.player.position() : null;
		vehicleAt = mc.player != null && mc.player.getVehicle() != null ? mc.player.getVehicle().position() : null;
		swapped = true;
		internal = true;
		try {
			for (var p : OWN) {
				net.handleForgetLevelChunk(new ClientboundForgetLevelChunkPacket(new ChunkPos(p.x(), p.z())));
			}
		} finally {
			internal = false;
		}
		centerX = Integer.MIN_VALUE;
		LapRaceClient.LOG.info("replay map: {} own chunks put aside, {} kept in memory", OWN.size(), ChunkMemory.size());
	}

	/** The window moves to (cx, cz): chunks left behind go, kept ones now in it come in. */
	private static void move(ClientLevel level, ClientPacketListener net, int cx, int cz) {
		int r = radius - 1;
		internal = true;
		try {
			for (var it = FED.iterator(); it.hasNext(); ) {
				long k = it.next();
				int x = ChunkPos.getX(k), z = ChunkPos.getZ(k);
				if (Math.max(Math.abs(x - cx), Math.abs(z - cz)) > r) {
					net.handleForgetLevelChunk(new ClientboundForgetLevelChunkPacket(new ChunkPos(x, z)));
					it.remove();
				}
			}
			net.handleSetChunkCacheCenter(new ClientboundSetChunkCacheCenterPacket(cx, cz));
			int miss = 0;
			for (int x = cx - r; x <= cx + r; x++) {
				for (int z = cz - r; z <= cz + r; z++) {
					long k = ChunkPos.pack(x, z);
					if (FED.contains(k)) {
						continue;
					}
					ClientboundLevelChunkWithLightPacket p = ChunkMemory.get(x, z);
					if (p == null) {
						if (Math.max(Math.abs(x - cx), Math.abs(z - cz)) <= 4) {
							miss++; // (a hole by the cars, not one at the edge of sight)
						}
						continue;
					}
					net.handleLevelChunkWithLight(p);
					FED.add(k);
				}
			}
			if (miss > 0 && missing == 0) {
				LapRaceClient.LOG.info("replay map: {} chunks by the camera not kept (at chunk {} {})", miss, cx, cz);
			}
			missing = miss;
		} finally {
			internal = false;
		}
		centerX = cx;
		centerZ = cz;
	}

	/** The replay is over: the replay's chunks go, the player's come back, then everything the server sent meanwhile. */
	public static void end(Minecraft mc) {
		if (!swapped) {
			return;
		}
		ClientPacketListener net = mc.getConnection();
		swapped = false;
		if (net == null || mc.level == null) {
			HELD.clear();
			FED.clear();
			OWN.clear();
			return;
		}
		internal = true;
		try {
			for (long k : FED) {
				net.handleForgetLevelChunk(new ClientboundForgetLevelChunkPacket(new ChunkPos(ChunkPos.getX(k), ChunkPos.getZ(k))));
			}
			net.handleSetChunkCacheCenter(new ClientboundSetChunkCacheCenterPacket(homeX, homeZ));
			for (var p : OWN) {
				net.handleLevelChunkWithLight(p);
			}
		} finally {
			internal = false;
		}
		int held = HELD.size();
		for (var p : HELD) {
			try {
				p.handle(net);
			} catch (Exception e) {
				LapRaceClient.LOG.warn("replay map, a held packet: {}", e.toString());
			}
		}
		LapRaceClient.LOG.info("replay map: {} own chunks back, {} held packets applied", OWN.size(), held);
		HELD.clear();
		FED.clear();
		OWN.clear();
		playerAt = vehicleAt = null;
	}
}
