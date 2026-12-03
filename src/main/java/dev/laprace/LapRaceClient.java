package dev.laprace;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class LapRaceClient implements ClientModInitializer {
	public static final String MOD_ID = "laprace";
	public static final Logger LOG = LoggerFactory.getLogger("Lap Race");

	private static KeyMapping raceKey;
	private static KeyMapping resetKey;
	private static KeyMapping trackKey;
	private static KeyMapping recordKey;
	private static KeyMapping boardKey;
	private static KeyMapping mfdPrev;
	private static KeyMapping boxKey;
	private static KeyMapping rebootKey;
	private static KeyMapping appealKey;
	private static KeyMapping garageKey;
	private static KeyMapping okKey;
	private static KeyMapping mfdNext;
	private static KeyMapping replayKey;

	@Override
	public void onInitializeClient() {
		WorldId.init(); // the world number the server gives map mods (a test)
		// the chosen pit box lit up in the world for a driver at the keys
		net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.COLLECT_SUBMITS.register(dev.laprace.cruise.PitGuide::render);
		net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents.COLLECT_SUBMITS.register(dev.laprace.cruise.RacingLine::render);
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));
		raceKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.laprace.race", InputConstants.KEY_R, category));
		resetKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.laprace.reset", InputConstants.KEY_Y, category));
		trackKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.laprace.track", InputConstants.KEY_RBRACKET, category));
		recordKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.laprace.record", InputConstants.KEY_O, category));
		boardKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.laprace.board", InputConstants.KEY_I, category));
		// no autopilot key: the 80 km/h autopilot drives only in the pit lane (it takes over by itself there)
		boxKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.laprace.pit_box", InputConstants.KEY_B, category));
		garageKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.laprace.garage", InputConstants.KEY_G, category));
		appealKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.laprace.appeal", InputConstants.KEY_J, category));
		rebootKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.laprace.reboot", InputConstants.KEY_N, category));
		okKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.laprace.ok", InputConstants.KEY_K, category));
		mfdPrev = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.laprace.mfd_prev", InputConstants.KEY_LEFT, category));
		mfdNext = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.laprace.mfd_next", InputConstants.KEY_RIGHT, category));
		replayKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.laprace.replay", InputConstants.KEY_U, category));
		Extra.get().init(category); // (the keys of a build's extras, if any)

		dev.laprace.gfx.Labels.warmUp(); // (off the render thread: else the first HUD frame waits for it)
		LapConfig.load();
		RaceSession.INSTANCE.reloadTracks();

		// the judges' kept map: on disk when the game leaves a server or closes
		net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register((h, mc) -> dev.laprace.replay.ChunkMemory.saveAndWait());
		net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> dev.laprace.replay.ChunkMemory.saveAndWait());

		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			Perf.tickStart();
			RaceSession session = RaceSession.INSTANCE;
			if (mc.player != null) {
				while (raceKey.consumeClick()) {
					ServerRace sr = ServerRace.current();
					if (sr != null && sr.votesMe()) {
						VoteScreen.open(mc); // (the black flag out: those he wronged vote first)
					} else {
						RaceScreen.open(mc);
					}
				}
				while (resetKey.consumeClick()) {
					session.resetSession(mc);
				}
				while (trackKey.consumeClick()) {
					if (session.racing()) {
						RaceSession.say(mc, net.minecraft.network.chat.Component.translatable("laprace.msg.busy"));
					} else {
						session.cycleTrack(mc);
					}
				}
				// recording a track: the judges' tool (the server says who is one)
				while (recordKey.consumeClick()) {
					if (trackTools(mc)) {
						TrackRecorder.toggle(mc);
					}
				}
				while (okKey.consumeClick()) {
					dev.laprace.net.CrewOk.send(mc);
				}
				while (appealKey.consumeClick()) {
					dev.laprace.net.CrewData.appeal(); // the crew: the newest penalty card to the judges
				}
				while (rebootKey.consumeClick()) {
					// the crew reboots its car's electronics (shift: the team's second car)
					dev.laprace.net.CrewData.reboot(InputConstants.isKeyDown(InputConstants.KEY_LSHIFT) ? 1 : 0);
				}
				while (garageKey.consumeClick()) {
					mc.gui.setScreen(new GarageScreen(null));
				}
				while (boxKey.consumeClick()) {
					// our crew's stop going on: its screen; pit crew of a race under way: the live map; else the box map
					ServerRace sr = ServerRace.current();
					if (!PitCrewScreen.reopen(mc)) {
						if (sr != null && sr.live() && sr.myCrew() != null) {
							dev.laprace.replay.LiveMapScreen.open(mc);
						} else {
							PitScreen.open(mc);
						}
					}
				}
				while (mfdPrev.consumeClick()) {
					LapConfig.INSTANCE.mfdPage = Math.floorMod(LapConfig.INSTANCE.mfdPage - 1, Hud.mfdPages());
					LapConfig.save();
				}
				while (mfdNext.consumeClick()) {
					LapConfig.INSTANCE.mfdPage = Math.floorMod(LapConfig.INSTANCE.mfdPage + 1, Hud.mfdPages());
					LapConfig.save();
				}
				// the judges' replays (dev: LAPRACE_REPLAY=file.json plays a saved one without a server)
				while (replayKey.consumeClick()) {
					String file = System.getenv("LAPRACE_REPLAY");
					if (file != null && dev.laprace.replay.Replay.cars.isEmpty()) {
						try {
							dev.laprace.replay.Replay.loadFile(java.nio.file.Path.of(file));
						} catch (java.io.IOException e) {
							LOG.warn("replay file: {}", e.toString());
						}
					}
					if (file != null || dev.laprace.net.Backend.admin() || !dev.laprace.replay.ReplayScreen.files().isEmpty()) {
						dev.laprace.replay.ReplayScreen.show(mc);
					} else {
						RaceSession.say(mc, net.minecraft.network.chat.Component.translatable("laprace.replay.judges_only"));
					}
				}
				while (boardKey.consumeClick()) {
					LapConfig.INSTANCE.showBoard = !LapConfig.INSTANCE.showBoard;
					LapConfig.save();
				}
			}
			Perf.mark("keys");
			BoatData.tick(mc);
			Perf.mark("BoatData");
			Engine.tick(mc);
			Perf.mark("Engine");
			Odometer.tick(mc);
			Perf.mark("Odometer");
			EngineSound.tick(mc);
			Perf.mark("EngineSound");
			// the engine we chose, for everyone else to hear; theirs, for us
			dev.laprace.net.Backend.engineChoice(LapConfig.INSTANCE.engineModel, LapConfig.INSTANCE.enginePitch);
			Perf.mark("engineChoice");
			dev.laprace.sound.OtherEngines.tick(mc);
			Perf.mark("OtherEngines");
			dev.laprace.net.Backend.tick(mc);
			Perf.mark("Backend");
			dev.laprace.net.Breakdown.tick(mc);
			Perf.mark("Breakdown");
			dev.laprace.net.Inventory.tick(mc);
			Perf.mark("Inventory");
			dev.laprace.net.Hunt.tick(mc);
			Perf.mark("Hunt");
			TrackRecorder.tick(mc);
			Perf.mark("TrackRecorder");
			TrackHeight.tick(mc);
			Perf.mark("TrackHeight");
			PitLane.tick(mc);
			Perf.mark("PitLane");
			session.tick(mc);
			Perf.mark("RaceSession");
			Ghost.tick(mc);
			Perf.mark("Ghost");
			dev.laprace.replay.Replay.tick(mc);
			Perf.mark("Replay");
			dev.laprace.replay.ChunkMemory.tick(mc);
			Perf.mark("ChunkMemory");
			WorldId.tick(mc);
			Perf.mark("WorldId");
			Extra.get().tick(mc);
			Perf.mark("Extra");
			dev.laprace.cruise.RaceStart.tick(mc);
			Perf.mark("RaceStart");
			ServerRace.tick(mc);
			Perf.mark("ServerRace");
			Notify.tick(session.now);
			Perf.mark("Notify");
			TrackScan.tick(mc, session.now);
			Perf.mark("TrackScan");
			dev.laprace.replay.JudgeFeed.tick(mc);
			Perf.mark("JudgeFeed");
			dev.laprace.replay.MapFeed.tick();
			Perf.mark("MapFeed");
			DevDemo.tick(mc);
			Perf.mark("DevDemo");
			ExecutionCam.watch(mc); // (the black flag: death alone lets us go)
			Perf.mark("ExecutionCam");
			JudgeBot.tick(mc);
			Perf.mark("JudgeBot");
			Trainer.tick(mc); // (the pit crew's trainer: its bot and its stop)
			Perf.mark("Trainer");
			ConsentScreen.tick(mc); // (may the mod go online: asked before anything is sent)
			WelcomeScreen.tick(mc); // (the first time in a world: hello, the keys, the training)
			Perf.mark("WelcomeScreen");
			Perf.tickEnd();
		});

		net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> Odometer.save());
		net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register((h, mc) -> {
			Odometer.save();
			dev.laprace.cruise.Cruise.forget(); // (no autopilot carried into the next world)
			Trainer.stop(mc, false);
		});

		VerticalHotbar.register(); // (in a boat: the hotbar upright at the lower right)
		HudElementRegistry.attachElementBefore(
				VanillaHudElements.CHAT,
				Identifier.fromNamespaceAndPath(MOD_ID, "race_hud"),
				Hud::extract);
	}

	/** This mod's version (fabric.mod.json). */
	public static String version() {
		return net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer(MOD_ID)
				.map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("?");
	}

	/** Whether we may record tracks and pit lanes: the judges (and a development run) only; others are told so. */
	private static boolean trackTools(net.minecraft.client.Minecraft mc) {
		if (dev.laprace.net.Backend.admin() || System.getenv("LAPRACE_DEMO") != null) {
			return true;
		}
		Notify.show(mc, net.minecraft.network.chat.Component.translatable("laprace.msg.judges_only"));
		return false;
	}
}
