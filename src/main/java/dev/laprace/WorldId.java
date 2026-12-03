package dev.laprace;

import io.netty.buffer.ByteBuf;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

/**
 * The world number (a test, to tell the server's worlds apart): servers with Xaero's map support give each of their worlds
 * a random number of their own (kept in the world's folder as xaeromap.txt, not the seed or anything made from it) and
 * send it to the map mods as the player enters a world. We take it the same way:
 * <ul>
 * <li>with Xaero's Minimap or World Map installed: from Xaero itself, as it gets it ({@code XaeroLevelIdMixin}), so
 * that Xaero's own channel stays Xaero's;</li>
 * <li>without Xaero's Minimap: on its channel {@code xaerominimap:main} ourselves - packet 0 there is the number.</li>
 * </ul>
 * Each number got is logged and sent to our server, which compares what everybody got.
 */
public final class WorldId {
	/** The last number this connection got (null: none yet), how, when (ms). */
	private static volatile Integer id;
	private static volatile String via;
	private static volatile long at;
	/** The world (client level) we were in when it came: a number is good for that world only. */
	private static volatile net.minecraft.world.level.Level levelAt;

	private WorldId() {
	}

	public static Integer id() {
		return id;
	}

	/** The number of the world we are in now; null if it has not come for this world (yet). */
	public static Integer idHere() {
		Integer n = id;
		return n != null && levelAt != null && levelAt == Minecraft.getInstance().level ? n : null;
	}

	public static String via() {
		return via;
	}

	/** Xaero's packet on its channel: one byte, which packet; packet 0 is the number (an int), the rest we skip. */
	record XaeroPayload(Integer levelId) implements CustomPacketPayload {
		static final Type<XaeroPayload> TYPE = new Type<>(Identifier.fromNamespaceAndPath("xaerominimap", "main"));
		static final StreamCodec<RegistryFriendlyByteBuf, XaeroPayload> CODEC = StreamCodec.of((buf, p) -> {
			throw new UnsupportedOperationException("we never send on Xaero's channel");
		}, buf -> {
			Integer n = null;
			if (buf.readableBytes() >= 5 && buf.readByte() == 0) {
				n = buf.readInt();
			}
			skip(buf);
			return new XaeroPayload(n);
		});

		private static void skip(ByteBuf buf) {
			buf.skipBytes(buf.readableBytes());
		}

		@Override
		public Type<? extends CustomPacketPayload> type() {
			return TYPE;
		}
	}

	/** Once, at the mod's start. */
	public static void init() {
		if (!FabricLoader.getInstance().isModLoaded("xaerominimap")) {
			PayloadTypeRegistry.clientboundPlay().register(XaeroPayload.TYPE, XaeroPayload.CODEC);
			ClientPlayNetworking.registerGlobalReceiver(XaeroPayload.TYPE, (p, ctx) -> {
				if (p.levelId() != null) {
					got(p.levelId(), "own");
				}
			});
		}
		ClientPlayConnectionEvents.DISCONNECT.register((h, mc) -> {
			id = null;
			via = null;
			levelAt = null;
		});
	}

	private static net.minecraft.world.level.Level seenLevel;
	private static int seenTicks;

	/** Every tick: 3 s into each world, what we hold as its number, in the log (to see the check work in the field). */
	public static void tick(Minecraft mc) {
		if (mc.level != seenLevel) {
			seenLevel = mc.level;
			seenTicks = 0;
			return;
		}
		if (mc.level != null && ++seenTicks == 60) {
			Integer n = idHere();
			LapRaceClient.LOG.info("world number for this world: {}", n == null ? "none" : n);
		}
	}

	/** A number got (from Xaero or our receiver; any thread). */
	public static void got(int n, String how) {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> {
			boolean changed = id == null || id != n;
			id = n;
			via = how;
			levelAt = mc.level; // (the world's own packet comes after the server has put us in it)
			at = System.currentTimeMillis();
			ServerData sd = mc.getCurrentServer();
			String server = sd == null ? "(singleplayer)" : sd.ip;
			if (changed) {
				LapRaceClient.LOG.info("world number {} on {} (via {})", n, server, how);
			}
			dev.laprace.net.Backend.sendWorld(n, server, how);
		});
	}
}
