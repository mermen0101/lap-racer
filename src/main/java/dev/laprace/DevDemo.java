package dev.laprace;

import dev.laprace.cruise.Cruise;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

/**
 * Development only (environment variable LAPRACE_DEMO=1): once in a boat on a track, turns the 80 km/h autopilot
 * on, starts a race and takes screenshots (run/screenshots) at fixed moments, so the HUD can be checked without
 * anyone at the keyboard. Does nothing in a normal game.
 */
public final class DevDemo {
	private static final boolean ON = "1".equals(System.getenv("LAPRACE_DEMO"));
	/** LAPRACE_DEMO=pits: into a boat before the pit entry, the box screen, then an automatic stop in box 4. */
	private static final boolean PITS = "pits".equals(System.getenv("LAPRACE_DEMO"));
	private static long t = -1;
	private static int shot;

	private DevDemo() {
	}

	/** A height of the old map (tracks at -60) where the tracks lie in this world. */
	private static String y(double old) {
		return String.format(java.util.Locale.ROOT, "%.1f", old + Track.worldDy());
	}

	static void cmd(Minecraft mc, String c) {
		var srv = mc.getSingleplayerServer();
		if (srv != null) {
			srv.execute(() -> srv.getCommands().performPrefixedCommand(srv.createCommandSourceStack(), c));
		}
	}

	/** LAPRACE_DEMO=pitsall: every box in turn, each judged (on the concrete, nose first, no spin, time). */
	private static int waitAdmin;
	private static final boolean ALL = "pitsall".equals(System.getenv("LAPRACE_DEMO"));
	private static final int[] BOXES = System.getenv("LAPRACE_BOXES") == null ? new int[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11}
			: java.util.Arrays.stream(System.getenv("LAPRACE_BOXES").split(",")).mapToInt(Integer::parseInt).toArray();
	private static int bi, box = BOXES[0], phase, phaseT;
	private static double spin, startT, lastYaw;
	private static boolean judged, backed;
	private static double maxOff, lastSp;

	/** LAPRACE_TRACK: the track whose pits pitsall goes through (route3 if not set). */
	private static final String ALL_TRACK = System.getenv("LAPRACE_TRACK") == null ? "route3" : System.getenv("LAPRACE_TRACK");

	/** "x y z yaw": lane point i of the track's pits, facing along the lane (for tp). */
	private static String laneSpot(int i) {
		for (Track tr : RaceSession.INSTANCE.tracks) {
			if (tr.name.equals(ALL_TRACK)) {
				PitLane l = PitLane.of(tr);
				i = Math.clamp(i < 0 ? l.entryAt() : i, 0, l.pts.size() - 4);
				double[] a0 = l.pts.get(i), a1 = l.pts.get(i + 3);
				return String.format(java.util.Locale.ROOT, "%.1f %.1f %.1f %.0f", a0[0], -59.5 + Track.worldDy(), a0[2], Math.toDegrees(Math.atan2(-(a1[0] - a0[0]), a1[2] - a0[2])));
			}
		}
		throw new IllegalStateException("no track " + ALL_TRACK);
	}

	private static void all(Minecraft mc) {
		var b = mc.player.getVehicle();
		t++;
		if (System.getenv("LAPRACE_ACCEPT") != null) {
			// (in a server race too: accept the host's invitation; while the crew's stop goes on, a shot every 2 s)
			if (t == 140) {
				ServerRace.simple("accept");
				LapConfig.INSTANCE.fuel = true;
				LapConfig.INSTANCE.mfdPage = 3;
			}
			if (dev.laprace.cruise.Cruise.crewStop() && t % 40 == 0) {
				Screenshot.grab(mc, false);
			}
		}
		if (t == 40) {
			String[] at = ALL_TRACK.equals("route3") ? new String[] {"168.5", y(-59.5), "216.5", "160"} : laneSpot(-1).split(" ");
			if (b != null) {
				cmd(mc, "execute as @p on vehicle run tp @s " + String.join(" ", at) + " 0");
			} else {
				cmd(mc, "tp @a " + String.join(" ", at) + " 0");
				cmd(mc, "summon minecraft:oak_boat " + at[0] + " " + at[1] + " " + at[2] + " {Rotation:[" + at[3] + "f,0f]}");
			}
		}
		if (t == 100 && b == null) {
			cmd(mc, "ride @p mount @e[type=minecraft:oak_boat,limit=1,sort=nearest]");
		}
		if (t == 150) {
			for (Track tr : RaceSession.INSTANCE.tracks) {
				if (tr.name.equals(ALL_TRACK)) {
					RaceSession.INSTANCE.setTrack(tr);
				}
			}
		}
		if (t == 200) {
			// the box screen: is the mouse free, does a click on a number take?
			PitScreen.open(mc);
		}
		if (t == 215 && mc.gui.screen() instanceof PitScreen ps) {
			boolean grabbed = mc.mouseHandler.isMouseGrabbed();
			ps.devClick(7);
			LapRaceClient.LOG.info("[pitall] screen: mouse grabbed={}, click on 7 -> selected {}", grabbed, ps.selected());
			Screenshot.grab(mc, false);
		}
		if (t == 240 && mc.gui.screen() != null) {
			mc.gui.screen().onClose();
		}
		if (bi >= BOXES.length && t > 300 && System.getenv("LAPRACE_TRACK") != null) {
			mc.stop(); // a run for one track's pits: done
			return;
		}
		if (t < 260 || b == null || bi >= BOXES.length) {
			return;
		}
		phaseT++;
		switch (phase) {
			case 0 -> { // to the start, settle
				LapConfig.INSTANCE.pitBoxes.put(ALL_TRACK, box);
				// where the autopilot takes over
				cmd(mc, "execute as @p on vehicle run tp @s " + (ALL_TRACK.equals("route3") ? "205.8 " + y(-59.5) + " 286.7 154" : laneSpot(-1)) + " 0");
				phase = 1;
				phaseT = 0;
			}
			case 1 -> {
				if (phaseT == 30) {
					Cruise.devPit(mc);
					startT = t;
					spin = 0;
					maxOff = 0;
					backed = false;
					judged = false;
					phase = 2;
				}
			}
			case 2 -> {
				PitLane l = Cruise.pitLane();
				double spNow = b.getDeltaMovement().horizontalDistance() * 20;
				if ((Cruise.mode == Cruise.Mode.PIT_IN || Cruise.mode == Cruise.Mode.PIT_OUT) && t % 4 == 0 && l != null) {
					double ex = l.stopX - b.getX(), ez = l.stopZ - b.getZ();
					double al = Cruise.mode == Cruise.Mode.PIT_IN ? Cruise.dockAlong : ex * l.stopDx + ez * l.stopDz;
					double sd = Cruise.mode == Cruise.Mode.PIT_IN ? Cruise.dockSide : ex * l.stopDz - ez * l.stopDx;
					LapRaceClient.LOG.info("[pitall]   box {} TRACE {} {} v {} heading {} along {} side {} lane {} free {} mode {}", box, String.format("%.1f", b.getX()), String.format("%.1f", b.getZ()),
							String.format("%.1f", b.getDeltaMovement().horizontalDistance() * 20), Math.round(b.getYRot()), String.format("%.1f", al), String.format("%.1f", sd),
							String.format("%.1f", l.laneSide), l.freeIn, Cruise.mode);
				}
				if (Cruise.inPits() && lastSp - spNow > 0.6 && !Cruise.backingUp()) {
					StringBuilder under = new StringBuilder();
					for (int ix = -1; ix <= 1; ix += 2) {
						for (int iz = -1; iz <= 1; iz += 2) {
							under.append(mc.level.getBlockState(net.minecraft.core.BlockPos.containing(b.getX() + ix * 0.69, b.getY() - 0.3, b.getZ() + iz * 0.69)).getBlock().getDescriptionId().replace("block.minecraft.", "")).append(' ');
						}
					}
					LapRaceClient.LOG.info("[pitall]   box {} SLOW {} -> {} at {} {} heading {} mode {} along {} brake {} under {}", box, String.format("%.1f", lastSp), String.format("%.1f", spNow),
							String.format("%.1f", b.getX()), String.format("%.1f", b.getZ()), Math.round(b.getYRot()), Cruise.mode, String.format("%.1f", Cruise.dockAlong),
							dev.laprace.Engine.brake, under);
				}
				lastSp = spNow;
				if (b.horizontalCollision && Cruise.inPits()) {
					var v = b.getDeltaMovement();
					LapRaceClient.LOG.info("[pitall]   box {} WALL at {} {} speed {} heading {} mode {} along {}", box, String.format("%.1f", b.getX()), String.format("%.1f", b.getZ()),
							String.format("%.1f", v.horizontalDistance() * 20), Math.round(b.getYRot()), Cruise.mode, String.format("%.1f", Cruise.dockAlong));
				}
				if (Cruise.mode == Cruise.Mode.PIT_IN && Cruise.dockAlong > 0.5 && Cruise.dockAlong < 25) {
					maxOff = Math.max(maxOff, Math.abs(net.minecraft.util.Mth.wrapDegrees(b.getYRot() - Math.toDegrees(Math.atan2(-l.stopDx, l.stopDz)))));
					backed |= Cruise.backingUp();
				}
				if (Cruise.mode == Cruise.Mode.PIT_IN && t % 5 == 0 && Math.abs(Cruise.dockAlong) < 25) {
					LapRaceClient.LOG.info("[pitall]   box {} along {} side {} v {} yaw-off {}", box, String.format("%.2f", Cruise.dockAlong),
							String.format("%.2f", Cruise.dockSide), String.format("%.1f", b.getDeltaMovement().horizontalDistance() * 20),
							Math.round(net.minecraft.util.Mth.wrapDegrees(b.getYRot() - Math.toDegrees(Math.atan2(-l.stopDx, l.stopDz)))));
				}
				if (Cruise.mode == Cruise.Mode.PIT_STOP) {
					if (!judged) {
						judged = true;
						PitLane.Box pb = l.chosen();
						double err = Math.hypot(b.getX() - pb.x(), b.getZ() - pb.z());
						boolean onPad = false;
						for (int ix = -1; ix <= 1; ix++) {
							for (int iz = -1; iz <= 1; iz++) {
								var under = mc.level.getBlockState(net.minecraft.core.BlockPos.containing(b.getX() + ix * 0.6875, b.getY() - 0.3, b.getZ() + iz * 0.6875));
								onPad |= under.is(net.minecraft.world.level.block.Blocks.CONCRETE.black()) || under.is(net.minecraft.world.level.block.Blocks.CONCRETE.yellow());
							}
						}
						double[] a0 = l.pts.get(Math.max(0, pb.at() - 3)), a1 = l.pts.get(Math.min(l.pts.size() - 1, pb.at() + 3));
						double laneYaw = Math.toDegrees(Math.atan2(-(a1[0] - a0[0]), a1[2] - a0[2]));
						double nose = Math.abs(net.minecraft.util.Mth.wrapDegrees(b.getYRot() - laneYaw));
						LapRaceClient.LOG.info("[pitall] box {}: stopped after {} s, {} from the spot, on the pad {}, nose {} deg off the lane, at most {} deg off on the way in, backed up {}",
								box, String.format("%.1f", (t - startT) / 20.0), String.format("%.2f", err), onPad, Math.round(nose), Math.round(maxOff), backed);
						lastYaw = b.getYRot();
					} else {
						spin += Math.abs(net.minecraft.util.Mth.wrapDegrees(b.getYRot() - lastYaw));
						lastYaw = b.getYRot();
					}
				} else if (judged && Cruise.mode != Cruise.Mode.PIT_STOP) {
					LapRaceClient.LOG.info("[pitall] box {}: turned {} deg while standing; planning {} ms a tick on average, {} at most", box, Math.round(spin),
							String.format("%.2f", Cruise.dockSumMs / Math.max(1, Cruise.dockN)), String.format("%.2f", Cruise.dockMaxMs));
					Cruise.dockMaxMs = 0;
					Cruise.dockSumMs = 0;
					Cruise.dockN = 0;
					phase = 3;
					phaseT = 0;
				} else if (phaseT > 1200) {
					LapRaceClient.LOG.info("[pitall] box {}: never stopped (mode {})", box, Cruise.mode);
					phase = 3;
					phaseT = 0;
				}
			}
			case 3 -> {
				PitLane l3 = Cruise.pitLane();
				if (Cruise.mode == Cruise.Mode.PIT_OUT && t % 4 == 0 && l3 != null) {
					double ex = l3.stopX - b.getX(), ez = l3.stopZ - b.getZ();
					LapRaceClient.LOG.info("[pitall]   box {} TRACE {} {} v {} heading {} along {} side {} lane {} free {} mode {}", box, String.format("%.1f", b.getX()), String.format("%.1f", b.getZ()),
							String.format("%.1f", b.getDeltaMovement().horizontalDistance() * 20), Math.round(b.getYRot()), String.format("%.1f", ex * l3.stopDx + ez * l3.stopDz),
							String.format("%.1f", ex * l3.stopDz - ez * l3.stopDx), String.format("%.1f", l3.laneSide), l3.freeIn, Cruise.mode);
				}
				if (!Cruise.inPits() || phaseT > 900) {
					LapRaceClient.LOG.info("[pitall] box {}: out, {} s in all", box, String.format("%.1f", (t - startT) / 20.0));
					if (Cruise.enabled) {
						Cruise.disable(mc.player, null);
					}
					bi++;
					box = bi < BOXES.length ? BOXES[bi] : 99;
					phase = 0;
					phaseT = 0;
				}
			}
			default -> {
			}
		}
	}

	private static final boolean TRIG = "1".equals(System.getenv("LAPRACE_PITTRIG"));

	private static void pits(Minecraft mc) {
		if (mc.player == null || mc.level == null) {
			return;
		}
		t++;
		if (t == 40) {
			// in a boat already (the saved player is): move the boat with the player in it; if not, a new boat
			if (mc.player.getVehicle() != null) {
				cmd(mc, "execute as @p on vehicle run tp @s 168 " + y(-59.5) + " 216 180 0");
			} else {
				cmd(mc, "tp @a 168 " + y(-59) + " 216 180 0");
				cmd(mc, "summon minecraft:oak_boat 168 " + y(-59.5) + " 216 {Rotation:[180f,0f]}");
			}
		}
		if (t == 100 && mc.player.getVehicle() == null) {
			cmd(mc, "ride @p mount @e[type=minecraft:oak_boat,limit=1,sort=nearest]");
		}
		if (t == 190) {
			LapRaceClient.LOG.info("[pittest] boat at {} {}", mc.player.getVehicle() == null ? "none" : String.format("%.1f", mc.player.getVehicle().getX()),
					mc.player.getVehicle() == null ? "" : String.format("%.1f", mc.player.getVehicle().getZ()));
		}
		if (t == 200) {
			LapConfig.INSTANCE.pitBoxes.put("route3", 4);
			PitScreen.open(mc);
		}
		if (t == 240) {
			Screenshot.grab(mc, false);
		}
		if (t == 260 && mc.gui.screen() != null) {
			mc.gui.screen().onClose();
		}
		if (TRIG && t == 270) {
			cmd(mc, "execute as @p on vehicle run tp @s 216.9 " + y(-59.5) + " 311.6 156 0"); // on the pit road before the straight
		}
		if (TRIG && t > 280 && t < 400 && !Cruise.inPits()) {
			mc.options.keyUp.setDown(true);
		}
		if (TRIG && (Cruise.inPits() || t == 400)) {
			mc.options.keyUp.setDown(false);
		}
		if (t == 280) {
			if (TRIG) {
				// drive up the pit road by hand (W held): the automatic stop must take the car at the red line only
				mc.options.keyUp.setDown(true);
			} else {
				Cruise.devPit(mc);
			}
		}
		if (t > 280 && t % 10 == 0 && mc.player.getVehicle() != null) {
			var b = mc.player.getVehicle();
			LapRaceClient.LOG.info("[pittest] t={} mode={} pos={} {} v={}", t, Cruise.mode, String.format("%.2f", b.getX()),
					String.format("%.2f", b.getZ()), String.format("%.1f", b.getDeltaMovement().horizontalDistance() * 72));
		}
		if (t == 400 || t == 520 || t == 640 || t == 760 || t == 900) {
			Screenshot.grab(mc, false);
		}
	}

	/** LAPRACE_DEMO=car: the F1 car from behind, the side, the front and first person, an empty one beside it. */
	private static final boolean CAR = "car".equals(System.getenv("LAPRACE_DEMO"));

	private static void car(Minecraft mc) {
		t++;
		if (t == 40) {
			cmd(mc, "tp @a 168.5 " + y(-59) + " 216.5 160 10");
			cmd(mc, "summon minecraft:oak_boat 168.5 " + y(-59.5) + " 216.5 {Rotation:[160f,0f]}");
			cmd(mc, "summon minecraft:birch_boat 172.5 " + y(-59.5) + " 215.5 {Rotation:[100f,0f]}");
			cmd(mc, "time set noon");
		}
		if (t == 100) {
			cmd(mc, "ride @p mount @e[type=minecraft:oak_boat,limit=1,sort=nearest]");
		}
		if (t == 120) {
			for (Track tr : RaceSession.INSTANCE.tracks) {
				if (tr.name.equals("route3")) {
					RaceSession.INSTANCE.setTrack(tr);
				}
			}
		}
		float yaw = mc.player.getVehicle() != null ? mc.player.getVehicle().getYRot() : 160;
		String[] views = {"back", "side", "front", "first"};
		for (int i = 0; i < views.length; i++) {
			int at = 140 + i * 30;
			if (i == 1 && t > at && t < at + 20) {
				// the side view: hold the look turned (riding, the game pulls it back with the boat)
				mc.player.setYRot(yaw + 85);
				mc.player.setYHeadRot(yaw + 85);
			}
			if (t == at) {
				mc.options.setCameraType(i == 3 ? net.minecraft.client.CameraType.FIRST_PERSON
						: i == 2 ? net.minecraft.client.CameraType.THIRD_PERSON_FRONT : net.minecraft.client.CameraType.THIRD_PERSON_BACK);
				mc.player.setYRot(yaw + (i == 1 ? 80 : 0));
				mc.player.setXRot(i == 3 ? 10 : 20);
			}
			if (t == at + 20) {
				LapRaceClient.LOG.info("[car] shot {}", views[i]);
				Screenshot.grab(mc, false);
			}
		}
		if (t == 280) {
			mc.stop();
		}
	}

	/** LAPRACE_DEMO=drive: into a boat on route3 and the autopilot laps it for good (practice), for the live map. */
	private static final boolean DRIVE = "drive".equals(System.getenv("LAPRACE_DEMO")) || "rivals".equals(System.getenv("LAPRACE_DEMO"));
	/** LAPRACE_DEMO=rivals: drive, and 10 made-up cars (each a different engine) around ours on the track, revving. */
	private static final boolean RIVALS = "rivals".equals(System.getenv("LAPRACE_DEMO"));
	/** LAPRACE_RIVALS_MUTE=1: the same cars, no engines (the control run). */
	private static final boolean RIVALS_MUTE = System.getenv("LAPRACE_RIVALS_MUTE") != null;
	private static final Track.Projection rivalAt = new Track.Projection();
	private static int rivalHint = -1;

	private static void rivals(Minecraft mc) {
		Track tr = RaceSession.INSTANCE.track;
		var car = mc.player.getVehicle();
		if (tr == null || car == null) {
			return;
		}
		tr.project(car.getX(), car.getZ(), rivalHint, rivalAt);
		rivalHint = rivalAt.idx;
		java.util.List<String> models = new java.util.ArrayList<>(dev.laprace.sound.EngineDefs.all().keySet());
		long now = System.currentTimeMillis();
		java.util.List<dev.laprace.net.Backend.Other> l = new java.util.ArrayList<>();
		int n = tr.size();
		for (int k = 0; k < 10; k++) {
			// 5 ahead, 5 behind, 4 points apart; each revving on its own cycle
			int i = Math.floorMod(rivalAt.idx + (k < 5 ? (k + 1) * 4 : -(k - 4) * 4), n);
			double rpm = 9000 + 3500 * Math.sin(t * 0.07 + k);
			l.add(new dev.laprace.net.Backend.Other("00000000-0000-0000-0000-00000000000" + k, "rival" + k, tr.x[i], tr.y[i] + 0.5, tr.z[i],
					0, 20, tr.name, true, now, now, rpm, 1, RIVALS_MUTE ? null : models.get(k % models.size()), 0));
		}
		dev.laprace.net.Backend.devOthers = java.util.List.copyOf(l);
	}

	private static void drive(Minecraft mc) {
		t++;
		if (t == 40) {
			cmd(mc, "tp @a 205.8 " + y(-59) + " 286.7 154 0");
			cmd(mc, "summon minecraft:oak_boat 205.8 " + y(-59.5) + " 286.7 {Rotation:[154f,0f]}");
		}
		if (t == 100) {
			cmd(mc, "ride @p mount @e[type=minecraft:oak_boat,limit=1,sort=nearest]");
		}
		if (t == 130) {
			for (Track tr : RaceSession.INSTANCE.tracks) {
				if (tr.name.equals("route3")) {
					RaceSession.INSTANCE.setTrack(tr);
				}
			}
		}
		if (t == 160 && !Cruise.enabled) {
			Cruise.toggle(mc);
		}
		if (RIVALS && t > 200) {
			rivals(mc);
		}
		if (t % 200 == 0 && mc.player.getVehicle() != null) {
			var v = mc.player.getVehicle().getDeltaMovement();
			LapRaceClient.LOG.info("[demo] speed {} km/h, autopilot {}", Math.round(Math.hypot(v.x, v.z) * 20 * 3.6), Cruise.enabled ? "on" : "off");
		}
	}

	private static boolean cleaned;
	private static int cleanWait;

	/** Demos summon boats: before one starts, every empty boat in the world goes (the ridden one stays). */
	private static void cleanBoats(Minecraft mc) {
		var srv = mc.getSingleplayerServer();
		if (srv == null) {
			return;
		}
		srv.execute(() -> {
			int n = 0;
			for (var level : srv.getAllLevels()) {
				java.util.List<net.minecraft.world.entity.Entity> empty = new java.util.ArrayList<>();
				for (var e : level.getAllEntities()) {
					if (e instanceof net.minecraft.world.entity.vehicle.boat.AbstractBoat && !e.isVehicle()) {
						empty.add(e);
					}
				}
				for (var e : empty) {
					e.discard();
					n++;
				}
			}
			LapRaceClient.LOG.info("[demo] removed {} empty boats", n);
		});
	}

	/**
	 * LAPRACE_DEMO=pitlap (LAPRACE_TRACK, route2 if not set): the autopilot drives laps of the track, the second one into
	 * the pits (box LAPRACE_BOXES' first, else 6); every finished lap is logged with whether it counted.
	 */
	private static final boolean PITLAP = "pitlap".equals(System.getenv("LAPRACE_DEMO"));
	private static int plPhase, plLaps = -1;

	private static void pitLap(Minecraft mc) {
		Track tr = null;
		String name = System.getenv("LAPRACE_TRACK") == null ? "route2" : System.getenv("LAPRACE_TRACK");
		for (Track x : RaceSession.INSTANCE.tracks) {
			if (x.name.equals(name)) {
				tr = x;
			}
		}
		if (tr == null) {
			return;
		}
		t++;
		var b = mc.player.getVehicle();
		if (t == 40) {
			// 300 blocks before the line, along the track
			int i = tr.indexAt(tr.length - 300);
			int j = Math.min(tr.size() - 1, i + 3);
			String at = String.format(java.util.Locale.ROOT, "%.1f %.1f %.1f %.0f", tr.x[i], tr.y[i] + 0.5, tr.z[i], Math.toDegrees(Math.atan2(-(tr.x[j] - tr.x[i]), tr.z[j] - tr.z[i])));
			cmd(mc, "tp @a " + at + " 0");
			String[] a = at.split(" ");
			cmd(mc, "summon minecraft:oak_boat " + a[0] + " " + a[1] + " " + a[2] + " {Rotation:[" + a[3] + "f,0f]}");
		}
		if (t == 100 && b == null) {
			cmd(mc, "ride @p mount @e[type=minecraft:oak_boat,limit=1,sort=nearest]");
		}
		if (t == 150) {
			RaceSession.INSTANCE.setTrack(tr);
			int box = BOXES.length > 0 && System.getenv("LAPRACE_BOXES") != null ? BOXES[0] : 6;
			LapConfig.INSTANCE.pitBoxes.put(tr.name, box);
		}
		if (t == 180 && b != null) {
			Cruise.toggle(mc);
		}
		if (t < 200 || b == null) {
			return;
		}
		Racer me = RaceSession.INSTANCE.self;
		if (me != null && me.lapTimes.size() != plLaps) {
			if (plLaps >= 0 && !me.lapTimes.isEmpty()) {
				LapRaceClient.LOG.info("[pitlap] lap {} counted: {} s, pit in it {}", me.lapTimes.size(), String.format("%.3f", me.lapTimes.get(me.lapTimes.size() - 1)),
						me.lapPit.get(me.lapPit.size() - 1));
			}
			plLaps = me.lapTimes.size();
		}
		if (me != null && t % 100 == 0) {
			LapRaceClient.LOG.info("[pitlap] s {} off {} lapStart {} laps {} mode {}", Math.round(me.s), String.format("%.1f", me.off), me.lapStart, me.lapTimes.size(), Cruise.mode);
		}
		PitLane l = PitLane.of(tr);
		// lap 1 done: on the way round again, into the pits just before the lane leaves the track
		if (plPhase == 0 && me != null && me.lapTimes.size() >= 1 && l != null) {
			double toEntry = l.entryS - me.s;
			if (toEntry < 0) {
				toEntry += tr.length;
			}
			if (toEntry < 40 && toEntry > 10) {
				Cruise.devPit(mc, false);
				plPhase = 1;
				LapRaceClient.LOG.info("[pitlap] into the pits at s {}", Math.round(me.s));
			}
		}
		// out of the pits the autopilot hands the car back: take it again round the track
		if (plPhase == 1 && Cruise.mode == Cruise.Mode.TRACK) {
			plPhase = 2;
			LapRaceClient.LOG.info("[pitlap] out of the pits, back on the track at s {} off {}", Math.round(me.s), String.format("%.1f", me.off));
		}
		if (me != null && me.lapTimes.size() >= 3 || t > 20 * 60 * 11) {
			LapRaceClient.LOG.info("[pitlap] done: {} laps", me == null ? 0 : me.lapTimes.size());
			mc.stop();
		}
	}

	/**
	 * LAPRACE_DEMO=icetest: straight lanes 1400 blocks long high over the world (x 5008-5039, y 150): blue ice; a
	 * chessboard of packed and blue ice with the boat on the blocks' middles; the same chessboard with the boat on a
	 * seam between them. On each, from standing, W held: the times to 50/100/150/200 km/h and the top speed.
	 */
	private static final boolean ICE = "icetest".equals(System.getenv("LAPRACE_DEMO"));
	/** LAPRACE_ICESET=stripes: packed ice only; rows across of 1 blue to 2 packed; 1 blue to 3 packed. */
	private static final boolean ICE_STRIPES = "stripes".equals(System.getenv("LAPRACE_ICESET"));
	private static final String[] ICE_NAME = ICE_STRIPES ? new String[] {"packed ice only", "rows 1 blue : 2 packed", "rows 1 blue : 3 packed"}
			: new String[] {"blue ice", "chess, boat on block middles", "chess, boat on a seam"};
	private static final double[] ICE_X = {5010.5, 5017.5, 5026.0};
	private static final int ICE_Y = 150, ICE_LEN = 1400;
	private static int it, iceLane, icePhase, iceT, iceSet;
	private static java.util.List<int[]> iceChess;
	private static double iceTop;
	private static final double[] ICE_MARKS = {50, 100, 150, 200, 250};
	private static double[] iceHit;
	private static final java.util.ArrayDeque<Double> ICE_LAST = new java.util.ArrayDeque<>();

	private static void iceTest(Minecraft mc) {
		it++;
		int y = ICE_Y;
		if (it == 40) {
			cmd(mc, "forceload add 5008 0 5039 " + ICE_LEN);
		}
		if (it == 80 && ICE_STRIPES) {
			cmd(mc, "fill 5009 " + y + " 0 5011 " + y + " " + ICE_LEN + " minecraft:packed_ice");
			cmd(mc, "fill 5016 " + y + " 0 5018 " + y + " " + ICE_LEN + " minecraft:packed_ice");
			cmd(mc, "fill 5024 " + y + " 0 5027 " + y + " " + ICE_LEN + " minecraft:packed_ice");
			iceChess = new java.util.ArrayList<>();
			for (int z = 0; z <= ICE_LEN; z++) {
				if (z % 3 == 0) {
					iceChess.add(new int[] {5016, z, 5018});
				}
				if (z % 4 == 0) {
					iceChess.add(new int[] {5024, z, 5027});
				}
			}
		} else if (it == 80) {
			cmd(mc, "fill 5009 " + y + " 0 5011 " + y + " " + ICE_LEN + " minecraft:blue_ice");
			cmd(mc, "fill 5016 " + y + " 0 5018 " + y + " " + ICE_LEN + " minecraft:packed_ice");
			cmd(mc, "fill 5024 " + y + " 0 5027 " + y + " " + ICE_LEN + " minecraft:packed_ice");
			iceChess = new java.util.ArrayList<>();
			for (int z = 0; z <= ICE_LEN; z++) {
				for (int x : new int[] {5016, 5017, 5018, 5024, 5025, 5026, 5027}) {
					if (((x + z) & 1) == 0) {
						iceChess.add(new int[] {x, z});
					}
				}
			}
		}
		if (it > 90 && iceChess != null && iceSet < iceChess.size()) {
			for (int k = 0; k < 300 && iceSet < iceChess.size(); k++, iceSet++) {
				int[] q = iceChess.get(iceSet);
				cmd(mc, q.length == 3 ? "fill " + q[0] + " " + y + " " + q[1] + " " + q[2] + " " + y + " " + q[1] + " minecraft:blue_ice"
						: "setblock " + q[0] + " " + y + " " + q[1] + " minecraft:blue_ice");
			}
			if (iceSet == iceChess.size()) {
				LapRaceClient.LOG.info("[icetest] lanes built ({} blue squares in the chessboards)", iceSet);
			}
			return;
		}
		if (it < 120 || iceChess == null) {
			return;
		}
		if (iceLane >= ICE_X.length) {
			mc.options.keyUp.setDown(false);
			if (iceT++ == 40) {
				mc.stop();
			}
			return;
		}
		net.minecraft.world.entity.Entity b = mc.player.getVehicle();
		String at = String.format(java.util.Locale.ROOT, "%.1f %d 2.5", ICE_X[iceLane], y + 1);
		switch (icePhase) {
			case 0 -> {
				// (a teleported boat drops its rider: out, old boats away, the player to the lane, a new boat there)
				mc.options.keyUp.setDown(false);
				mc.options.pauseOnLostFocus = false;
				cmd(mc, "ride @p dismount");
				cmd(mc, "kill @e[type=minecraft:oak_boat]");
				cmd(mc, "tp @a " + at + " 0 0");
				icePhase = 1;
				iceT = 0;
			}
			case 1 -> {
				iceT++;
				if (iceT == 20) {
					cmd(mc, "summon minecraft:oak_boat " + at + " {Rotation:[0f,0f]}");
				}
				if (iceT == 40 || iceT == 60 && b == null) {
					cmd(mc, "ride @p mount @e[type=minecraft:oak_boat,limit=1,sort=nearest]");
				}
				if (iceT >= 80 && b != null) {
					b.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
					icePhase = 2;
					iceT = 0;
					iceTop = 0;
					iceHit = new double[ICE_MARKS.length];
					java.util.Arrays.fill(iceHit, -1);
					ICE_LAST.clear();
				}
			}
			case 2 -> {
				if (b == null) {
					icePhase = 0;
					return;
				}
				mc.options.keyUp.setDown(true);
				b.setYRot(0); // straight down the lane
				iceT++;
				double kmh = b.getDeltaMovement().horizontalDistance() * 20 * 3.6;
				iceTop = Math.max(iceTop, kmh);
				ICE_LAST.addLast(kmh);
				if (ICE_LAST.size() > 40) {
					ICE_LAST.removeFirst();
				}
				for (int k = 0; k < ICE_MARKS.length; k++) {
					if (iceHit[k] < 0 && kmh >= ICE_MARKS[k]) {
						iceHit[k] = iceT / 20.0;
					}
				}
				if (iceT % 20 == 0) {
					LapRaceClient.LOG.info("[icetest] {}: t {} s z {} speed {} km/h x {}", ICE_NAME[iceLane], iceT / 20, String.format("%.0f", b.getZ()),
							String.format("%.1f", kmh), String.format("%.2f", b.getX()));
				}
				if (b.getZ() > ICE_LEN - 20 || iceT > 20 * 90 || b.getY() < y - 2) {
					double settled = ICE_LAST.stream().mapToDouble(Double::doubleValue).average().orElse(0);
					StringBuilder sb = new StringBuilder();
					for (int k = 0; k < ICE_MARKS.length; k++) {
						sb.append((int) ICE_MARKS[k]).append(" km/h: ").append(iceHit[k] < 0 ? "-" : String.format(java.util.Locale.ROOT, "%.2f s", iceHit[k])).append("; ");
					}
					LapRaceClient.LOG.info("[icetest] RESULT {}: {}top {} km/h, last 2 s average {} km/h, after {} blocks in {} s{}", ICE_NAME[iceLane], sb,
							String.format("%.1f", iceTop), String.format("%.1f", settled), String.format("%.0f", b.getZ() - 2.5), String.format("%.1f", iceT / 20.0),
							b.getY() < y - 2 ? " (fell off)" : "");
					mc.options.keyUp.setDown(false);
					iceLane++;
					icePhase = 0;
					iceT = 0;
				}
			}
			default -> {
			}
		}
	}

	/** LAPRACE_DEMO=limiter: a driver at the keys (W held, A/D along the pit lane) into the pits, the limiter checked. */
	private static final boolean LIMITER = "limiter".equals(System.getenv("LAPRACE_DEMO"));

	private static void limiter(Minecraft mc) {
		t++;
		if (t == 30) {
			cleaned = true;
			cleanBoats(mc);
		}
		if (t == 40) {
			LapConfig.INSTANCE.pitMode = LapConfig.PitMode.MANUAL; // no automatic pit stop: the keys drive
			for (Track tr : RaceSession.INSTANCE.tracks) {
				if (tr.name.equals(ALL_TRACK)) {
					RaceSession.INSTANCE.setTrack(tr);
				}
			}
		}
		if (t == 50) {
			// start on the lane well before it leaves the track, bow along it
			PitLane l0 = PitLane.of(RaceSession.INSTANCE.track);
			int s0 = Math.max(0, l0.firstOff - 60);
			double[] a0 = l0.pts.get(s0), a1 = l0.pts.get(s0 + 3);
			float yaw = (float) Math.toDegrees(Math.atan2(-(a1[0] - a0[0]), a1[2] - a0[2]));
			String at = String.format(java.util.Locale.ROOT, "%.1f %.1f %.1f", a0[0], a0[1], a0[2]);
			cmd(mc, "tp @a " + at + " " + yaw + " 0");
			cmd(mc, "summon minecraft:oak_boat " + at + " {Rotation:[" + yaw + "f,0f]}");
			LapRaceClient.LOG.info("[limiter] start at lane {} (leaves the track at {})", s0, l0.firstOff);
		}
		if (t == 100) {
			cmd(mc, "ride @p mount @e[type=minecraft:oak_boat,limit=1,sort=nearest]");
		}
		var boat = mc.player.getVehicle();
		PitLane l = PitLane.of(RaceSession.INSTANCE.track);
		if (t < 130 || boat == null || l == null) {
			return;
		}
		// the "driver": W held, steering at a lane point a few blocks ahead
		int k = nearFrom(l, boat.getX(), boat.getZ());
		double[] aim = l.pts.get(Math.min(l.pts.size() - 1, k + 6));
		double want = Math.toDegrees(Math.atan2(-(aim[0] - boat.getX()), aim[2] - boat.getZ()));
		double err = net.minecraft.util.Mth.wrapDegrees(want - boat.getYRot());
		boolean end = k >= l.pts.size() - 3 || t > 1400;
		mc.options.keyUp.setDown(!end);
		mc.options.keyLeft.setDown(!end && err < -4);
		mc.options.keyRight.setDown(!end && err > 4);
		// the box guide, seen on the way in (third person)
		PitLane.Box box = l.chosen();
		if (box != null) {
			mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
			for (int before : new int[] {40, 12}) {
				if (k >= box.at() - before && !shots.contains(before)) {
					shots.add(before);
					LapRaceClient.LOG.info("[limiter] shot {} points before box {}", before, box.number());
					Screenshot.grab(mc, false);
				}
			}
		}
		if (t % 5 == 0) {
			var v = boat.getDeltaMovement();
			LapRaceClient.LOG.info("[limiter] lane {} (red {}..{}) speed {} km/h, limiter {} cap {} km/h", k, l.limitFrom(), l.limitTo(),
					Math.round(Math.hypot(v.x, v.z) * 72), dev.laprace.cruise.PitLimiter.active,
					Math.round(dev.laprace.cruise.PitLimiter.cap * 3.6));
		}
		if (end && t % 20 == 0) {
			mc.options.keyUp.setDown(false);
			LapRaceClient.LOG.info("[limiter] done");
			mc.stop();
		}
	}

	private static int laneHint = -1;
	private static final java.util.Set<Integer> shots = new java.util.HashSet<>();

	/** Nearest lane point near the last one (the lane runs back alongside itself: a global search can jump). */
	private static int nearFrom(PitLane l, double x, double z) {
		if (laneHint < 0) {
			laneHint = l.nearest(x, z);
		}
		int best = laneHint;
		double bd = Double.MAX_VALUE;
		for (int i = Math.max(0, laneHint - 5); i < Math.min(l.pts.size(), laneHint + 15); i++) {
			double[] q = l.pts.get(i);
			double d = (q[0] - x) * (q[0] - x) + (q[2] - z) * (q[2] - z);
			if (d < bd) {
				bd = d;
				best = i;
			}
		}
		return laneHint = best;
	}

	/** LAPRACE_DEMO=race-grid / race-rolling: a server race of one, its start driven by the autopilot. */
	private static final String RSTART = System.getenv("LAPRACE_DEMO") != null && System.getenv("LAPRACE_DEMO").startsWith("race-")
			? System.getenv("LAPRACE_DEMO").substring(5) : null;
	private static int rt;
	private static String rLast = "";

	private static void raceStart(Minecraft mc) {
		var b = mc.player.getVehicle();
		rt++;
		if (rt == 40) {
			if (b != null) {
				cmd(mc, "execute as @p on vehicle run tp @s 168.5 " + y(-59.5) + " 216.5 160 0");
			} else {
				cmd(mc, "tp @a 168.5 " + y(-59) + " 216.5 160 0");
				cmd(mc, "summon minecraft:oak_boat 168.5 " + y(-59.5) + " 216.5 {Rotation:[160f,0f]}");
			}
		}
		if (rt == 100 && b == null) {
			cmd(mc, "ride @p mount @e[type=minecraft:oak_boat,limit=1,sort=nearest]");
		}
		if (rt == 150) {
			for (Track tr : RaceSession.INSTANCE.tracks) {
				if (tr.name.equals("route3")) {
					RaceSession.INSTANCE.setTrack(tr);
				}
			}
			cmd(mc, "execute as @p on vehicle run tp @s 115.3 " + y(-59.5) + " 212.9 -159 0"); // on route3, 150 blocks before the line
		}
		if (rt == 160) {
			mc.gui.setScreen(new SettingsScreen(null));
		}
		if (rt == 175) {
			net.minecraft.client.Screenshot.grab(mc, false);
		}
		if (rt == 185 && mc.gui.screen() != null) {
			mc.gui.screen().onClose();
		}
		if (rt == 200) {
			ServerRace.simple("cancel");
		}
		if (rt == 215 || rt == 262 || rt == 330) {
			RaceScreen.open(mc);
		}
		if ("lights".equals(RSTART) && (rt == 335 || rt == 362)) {
			net.minecraft.client.Screenshot.grab(mc, false);
		}
		if (rt == 225 || rt == 272 || rt == 340) {
			net.minecraft.client.Screenshot.grab(mc, false);
		}
		if ((rt == 230 || rt == 277 || rt == 345) && mc.gui.screen() != null) {
			mc.gui.screen().onClose();
		}
		if (rt == 240) {
			if ("lights".equals(RSTART)) {
				com.google.gson.JsonObject o = new com.google.gson.JsonObject();
				o.addProperty("format", "race");
				o.addProperty("laps", 1);
				o.addProperty("start", "self");
				o.addProperty("lights", true);
				ServerRace.create("amateur", "route3", o);
			} else if ("quali".equals(RSTART)) {
				ServerRace.createQuali("amateur", "route3", 1);
			} else {
				ServerRace.create("amateur", "route3", 1, RSTART);
			}
		}
		if (rt == 248) {
			InviteScreen.open(mc); // (the host's invitations: a screenshot)
		}
		if (rt == 257) {
			net.minecraft.client.Screenshot.grab(mc, false);
		}
		if (rt == 280) {
			ServerRace.simple("start");
		}
		ServerRace r = ServerRace.current();
		// the grid spot: from behind, a frame every half second from the last 15 blocks until the lights go out
		if (r != null && System.getenv("LAPRACE_GRIDSHOTS") != null && ("grid".equals(r.status) || "countdown".equals(r.status))
				&& dev.laprace.cruise.RaceStart.spot() != null && Math.abs(dev.laprace.cruise.RaceStart.spotDist()) < 15) {
			if (mc.options.getCameraType() == net.minecraft.client.CameraType.FIRST_PERSON) {
				mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
			}
			if (rt % 10 == 0) {
				LapRaceClient.LOG.info("[gridshot] {} nose {} lane {}", dev.laprace.cruise.RaceStart.spot(),
						String.format("%.2f", dev.laprace.cruise.RaceStart.spotDist()), String.format("%.2f", dev.laprace.cruise.RaceStart.laneOff()));
				net.minecraft.client.Screenshot.grab(mc, false);
			}
		}
		String st = (r == null ? "none" : r.status) + " phase " + RaceSession.INSTANCE.phase + " cruise " + dev.laprace.cruise.Cruise.enabled
				+ " start " + dev.laprace.cruise.RaceStart.active() + " parked " + dev.laprace.cruise.RaceStart.parked();
		if (!st.equals(rLast) || rt % 100 == 0) {
			rLast = st;
			Racer me = RaceSession.INSTANCE.self;
			LapRaceClient.LOG.info("[racestart] t {} {} | s {} v {} at {} {}", rt, st, me == null ? "-" : String.format("%.1f", me.s),
					b == null ? "-" : String.format("%.1f", b.getDeltaMovement().horizontalDistance() * 20),
					b == null ? "-" : String.format("%.1f", b.getX()), b == null ? "-" : String.format("%.1f", b.getZ()));
		}
	}

	/**
	 * LAPRACE_DEMO=redflag (a test server, LAPRACE_URL, we an admin): a server race of one on route3, the autopilot
	 * driving; the red flag (the plate, the 60 km/h cap at the keys), race control in the judges' window, then the
	 * restart: to the grid by the autopilot, the lights, our laps kept.
	 */
	private static int rf, rfLaps = -1, judgeAt = -1;
	private static String rfLast = "";

	private static void redFlag(Minecraft mc) {
		// a test server only, set before the world is in (so the real one is never reached)
		if (System.getenv("LAPRACE_URL") == null) {
			LapRaceClient.LOG.warn("[redflag] LAPRACE_URL not set: a test server only, nothing done");
			mc.stop();
			return;
		}
		LapConfig.INSTANCE.serverUrl = System.getenv("LAPRACE_URL"); // (not saved)
		if (mc.player == null || mc.level == null) {
			return;
		}
		var b = mc.player.getVehicle();
		ServerRace r = ServerRace.current();
		if (rf < 200 || dev.laprace.net.Backend.admin()) {
			rf++;
		}
		if (rf == 40) {
			cmd(mc, "tp @a 168.5 " + y(-59) + " 216.5 160 0");
			cmd(mc, "summon minecraft:oak_boat 168.5 " + y(-59.5) + " 216.5 {Rotation:[160f,0f]}");
		}
		if (rf == 100 && b == null) {
			cmd(mc, "ride @p mount @e[type=minecraft:oak_boat,limit=1,sort=nearest]");
		}
		if (rf == 150) {
			for (Track tr : RaceSession.INSTANCE.tracks) {
				if (tr.name.equals("route3")) {
					RaceSession.INSTANCE.setTrack(tr);
				}
			}
			cmd(mc, "execute as @p on vehicle run tp @s 115.3 " + y(-59.5) + " 212.9 -159 0");
		}
		if (rf == 200) {
			ServerRace.simple("cancel");
		}
		if (rf == 220) {
			com.google.gson.JsonObject o = new com.google.gson.JsonObject();
			o.addProperty("format", "race");
			o.addProperty("laps", 5);
			o.addProperty("start", "self");
			o.addProperty("countdownSec", 3);
			ServerRace.create("amateur", "route3", o);
		}
		if (rf == 240) {
			ServerRace.simple("start");
		}
		if (rf == 340 && !dev.laprace.cruise.Cruise.enabled) {
			dev.laprace.cruise.Cruise.toggle(mc); // the autopilot drives (fast)
		}
		if (rf == 1900) {
			ServerRace.simple("red");
		}
		if (rf == 1930) {
			net.minecraft.client.Screenshot.grab(mc, false); // the plate
		}
		if (rf == 1940 && dev.laprace.cruise.Cruise.enabled) {
			dev.laprace.cruise.Cruise.toggle(mc); // at the keys now: W held
		}
		if (rf >= 1945 && rf < 2000) {
			mc.options.keyUp.setDown(true);
		}
		if (rf == 2100) {
			mc.options.keyUp.setDown(false);
		}
		if (rf >= 1960 && rf < 2100 && rf % 20 == 0 && b != null) {
			LapRaceClient.LOG.info("[redflag] at the keys under red: {} km/h (cap {})", String.format("%.1f", b.getDeltaMovement().horizontalDistance() * 20 * 3.6),
					dev.laprace.cruise.PitLimiter.RED_KMH);
		}
		if (rf == 2060) {
			net.minecraft.client.Screenshot.grab(mc, false);
		}
		if (rf == 2110) {
			dev.laprace.replay.ReplayScreen.show(mc);
		}
		if (rf == 2150) {
			net.minecraft.client.Screenshot.grab(mc, false); // race control
		}
		if (rf == 2160 && mc.gui.screen() != null) {
			mc.gui.screen().onClose();
		}
		if (rf == 2165) {
			cmd(mc, "execute as @p on vehicle run tp @s 115.3 " + y(-59.5) + " 212.9 -159 0"); // (out of the wall the keys drove it into)
		}
		if (rf == 2190 && !dev.laprace.cruise.Cruise.enabled) {
			dev.laprace.cruise.Cruise.toggle(mc); // (the driver drives towards the grid; near it the grid's autopilot takes over)
		}
		if (rf == 2170 && RaceSession.INSTANCE.self != null) {
			rfLaps = RaceSession.INSTANCE.self.lapsDone;
			ServerRace.simple("resume");
		}
		if (r != null && rf > 2170 && "countdown".equals(r.status) && rf % 10 == 0) {
			net.minecraft.client.Screenshot.grab(mc, false);
		}
		if (r != null && rf > 2170 && "running".equals(r.status) && RaceSession.INSTANCE.phase == RaceSession.Phase.RUNNING && rfLaps >= 0) {
			Racer me = RaceSession.INSTANCE.self;
			LapRaceClient.LOG.info("[redflag] restarted: laps before {} now {} server {}", rfLaps, me == null ? -1 : me.lapsDone,
					r.me() == null ? -1 : r.me().laps());
			rfLaps = -2;
			net.minecraft.client.Screenshot.grab(mc, false);
		}
		if (rfLaps == -2 && rf % 200 == 0) {
			ServerRace.simple("cancel");
			mc.stop();
		}
		if (rf > 12000) {
			LapRaceClient.LOG.info("[redflag] gave up");
			mc.stop();
		}
		String st = (r == null ? "none" : r.status + (r.red ? " RED" : "")) + " phase " + RaceSession.INSTANCE.phase + " cruise " + dev.laprace.cruise.Cruise.enabled
				+ " start " + dev.laprace.cruise.RaceStart.active() + " parked " + dev.laprace.cruise.RaceStart.parked() + " limiter " + dev.laprace.cruise.PitLimiter.active;
		if (!st.equals(rfLast) || rf % 100 == 0) {
			rfLast = st;
			Racer me = RaceSession.INSTANCE.self;
			LapRaceClient.LOG.info("[redflag] t {} {} | laps {} s {} spot {} {} v {}", rf, st, me == null ? "-" : me.lapsDone, me == null ? "-" : String.format("%.0f", me.s),
					dev.laprace.cruise.RaceStart.spot(), String.format("%.1f", dev.laprace.cruise.RaceStart.spotDist()),
					b == null ? "-" : String.format("%.1f", b.getDeltaMovement().horizontalDistance() * 20 * 3.6));
		}
	}

	/**
	 * LAPRACE_DEMO=blackflag (a test server, LAPRACE_URL; scratchpad blackdemo.py runs the race: DrvA hosts, has 500
	 * all-time points and a contact against us): we accept, sit in the race; then as the judge show DrvA the black flag,
	 * vote (we are the one he wronged), hold the execution in the judges' window - a screenshot of each.
	 */
	private static int bf, bfAt = -1;

	private static void blackFlag(Minecraft mc) {
		if (System.getenv("LAPRACE_URL") == null) {
			LapRaceClient.LOG.warn("[blackflag] LAPRACE_URL not set: a test server only, nothing done");
			mc.stop();
			return;
		}
		LapConfig.INSTANCE.serverUrl = System.getenv("LAPRACE_URL");
		if (mc.player == null || mc.level == null) {
			return;
		}
		bf++;
		var b = mc.player.getVehicle();
		if (bf == 40) {
			cmd(mc, "tp @a 168.5 " + y(-59) + " 216.5 160 0");
			cmd(mc, "summon minecraft:oak_boat 168.5 " + y(-59.5) + " 216.5 {Rotation:[160f,0f]}");
		}
		if (bf == 100 && b == null) {
			cmd(mc, "ride @p mount @e[type=minecraft:oak_boat,limit=1,sort=nearest]");
		}
		if (bf == 150) {
			for (Track tr : RaceSession.INSTANCE.tracks) {
				if (tr.name.equals("route3")) {
					RaceSession.INSTANCE.setTrack(tr);
				}
			}
			cmd(mc, "execute as @p on vehicle run tp @s 115.3 " + y(-59.5) + " 212.9 -159 0");
		}
		ServerRace r = ServerRace.current();
		if (r != null && r.invitedMe() && bf % 40 == 0) {
			ServerRace.simple("accept");
		}
		if (bfAt < 0 && r != null && "running".equals(r.status) && r.mine()) {
			bfAt = bf;
		}
		if (bfAt > 0) {
			int t = bf - bfAt;
			if (t == 200 && r != null) {
				for (ServerRace.Driver d : r.drivers) {
					if (d.name().equals("DrvA")) {
						ServerRace.black(d.uuid());
					}
				}
			}
			if (t == 210) {
				Screenshot.grab(mc, false); // the flag full screen
			}
			if (t > 200 && t % 40 == 0 && b != null) {
				LapRaceClient.LOG.info("[blackflag] t {} cruise {} mode {} locked {} at {} {} v {} km/h", t, dev.laprace.cruise.Cruise.enabled, dev.laprace.cruise.Cruise.mode,
						dev.laprace.cruise.Cruise.toBoxLocked, String.format("%.1f", b.getX()), String.format("%.1f", b.getZ()),
						String.format("%.1f", b.getDeltaMovement().horizontalDistance() * 20 * 3.6));
			}
			if (t == 260) {
				LapRaceClient.LOG.info("[blackflag] black {} voters {} me votes {}", r == null ? null : r.blackName, r == null ? null : r.voters, r != null && r.votesMe());
				Screenshot.grab(mc, false); // the black plate, our vote hint
			}
			if (t == 280) {
				VoteScreen.open(mc);
			}
			if (t == 320) {
				Screenshot.grab(mc, false); // the vote
			}
			if (t == 330) {
				ServerRace.vote("lava");
			}
			if (t == 370) {
				Screenshot.grab(mc, false); // voted
			}
			if (t == 380 && mc.gui.screen() != null) {
				mc.gui.screen().onClose();
			}
			if (t == 400) {
				dev.laprace.replay.ReplayScreen.show(mc);
				dev.laprace.replay.ReplayScreen.tab(true);
			}
			if (t == 470) {
				Screenshot.grab(mc, false); // the judges' window: the execution block
			}
			if (t == 480) {
				ServerRace.simple("black-done");
				dev.laprace.replay.JudgeFeed.poke();
			}
			if (t == 560) {
				Screenshot.grab(mc, false); // executed
			}
			if (t == 570 && mc.gui.screen() != null) {
				mc.gui.screen().onClose();
			}
			if (t == 1500) {
				Screenshot.grab(mc, false); // where the autopilot has the car
			}
			if (t == 1520) {
				com.google.gson.JsonArray cs = dev.laprace.replay.JudgeFeed.cards();
				for (var e : cs) {
					var o = e.getAsJsonObject();
					if (o.has("kind") && "block".equals(o.get("kind").getAsString())) {
						dev.laprace.replay.ReplayScreen.show(mc);
						dev.laprace.replay.Replay.loadCard(o.get("id").getAsLong());
						break;
					}
				}
			}
			if (t == 1640) {
				Screenshot.grab(mc, false); // the replay of the card with the decisions
			}
			if (t == 1660) {
				ServerRace.simple("cancel");
				mc.stop();
			}
		}
		if (bf > 9000) {
			mc.stop();
		}
	}

	/**
	 * LAPRACE_DEMO=livemap (a test server, LAPRACE_URL; scratchpad maptest.py runs the race and the fake cars): we
	 * accept the invitation, the autopilot drives; once a drive-through is ours: the HUD plate, the judges' full
	 * window (race control, the cards), the live map screen - a screenshot of each.
	 */
	private static int lm = 0, lmDt = -1;

	private static void liveMap(Minecraft mc) {
		if (System.getenv("LAPRACE_URL") == null) {
			mc.stop();
			return;
		}
		LapConfig.INSTANCE.serverUrl = System.getenv("LAPRACE_URL");
		if (mc.player == null || mc.level == null) {
			return;
		}
		lm++;
		var b = mc.player.getVehicle();
		if (lm == 40) {
			cmd(mc, "tp @a 168.5 " + y(-59) + " 216.5 160 0");
			cmd(mc, "summon minecraft:oak_boat 168.5 " + y(-59.5) + " 216.5 {Rotation:[160f,0f]}");
		}
		if (lm == 100 && b == null) {
			cmd(mc, "ride @p mount @e[type=minecraft:oak_boat,limit=1,sort=nearest]");
		}
		if (lm == 150) {
			for (Track tr : RaceSession.INSTANCE.tracks) {
				if (tr.name.equals("route3")) {
					RaceSession.INSTANCE.setTrack(tr);
				}
			}
			cmd(mc, "execute as @p on vehicle run tp @s 115.3 " + y(-59.5) + " 212.9 -159 0");
		}
		ServerRace r = ServerRace.current();
		if (r != null && r.invitedMe() && lm % 40 == 0) {
			ServerRace.simple("accept");
		}
		if (r != null && "running".equals(r.status) && r.mine() && !dev.laprace.cruise.Cruise.enabled && lmDt < 0) {
			dev.laprace.cruise.Cruise.toggle(mc);
		}
		if (lmDt < 0 && ServerRace.dtForMe() >= 0) {
			lmDt = lm;
		}
		if (lmDt > 0) {
			int t = lm - lmDt;
			if (t == 40) {
				Screenshot.grab(mc, false); // the drive-through plate
			}
			if (t == 60) {
				dev.laprace.replay.ReplayScreen.show(mc);
				dev.laprace.replay.ReplayScreen.tab(true);
			}
			if (t == 120) {
				Screenshot.grab(mc, false); // the judges' window: the map, race control
			}
			if (t == 125) {
				dev.laprace.replay.ReplayScreen.tab(false);
			}
			if (t == 165) {
				Screenshot.grab(mc, false); // the map, the cards
			}
			if (t == 170 && mc.gui.screen() != null) {
				mc.gui.screen().onClose();
			}
			if (t == 180) {
				dev.laprace.replay.LiveMapScreen.open(mc);
			}
			if (t == 240) {
				Screenshot.grab(mc, false); // the pit crew's live map
			}
			if (t == 250 && mc.gui.screen() != null) {
				mc.gui.screen().onClose();
			}
			if (t == 260) {
				mc.stop();
			}
		}
		if (lm > 9000) {
			mc.stop();
		}
	}

	/** LAPRACE_DEMO=ui: the screens - a settings text field clicked and typed into, the event setup, the pit boxes. */
	private static final boolean UI = "ui".equals(System.getenv("LAPRACE_DEMO"));
	private static int ut;

	private static String Backend_state() {
		return String.valueOf(dev.laprace.net.Backend.state());
	}

	private static void ui(Minecraft mc) {
		ut++;
		if (ut == 40) {
			for (Track tr : RaceSession.INSTANCE.tracks) {
				if (tr.name.equals("route3")) {
					RaceSession.INSTANCE.setTrack(tr);
				}
			}
			cmd(mc, "tp @a 168.5 " + y(-59) + " 216.5 160 0");
		}
		if (ut == 100) {
			mc.gui.setScreen(new SettingsScreen(null));
		}
		if (ut == 105 && mc.gui.screen() instanceof SettingsScreen ss) {
			dev.laprace.ui.El.Text t = ss.devSection(8);
			if (t == null) {
				LapRaceClient.LOG.info("[ui] no text field in section 8");
			} else {
				double x = t.x + t.w / 2, y = t.y + t.h / 2;
				var info = new net.minecraft.client.input.MouseButtonInfo(1, 0); // (this mouse's left button arrives as 1)
				ss.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(x, y, info), false);
				ss.mouseReleased(new net.minecraft.client.input.MouseButtonEvent(x, y, info));
				LapRaceClient.LOG.info("[ui] text field clicked: focused {}, value '{}'", t.box.isFocused(), t.box.getValue());
				t.box.moveCursorToEnd(false);
				t.box.insertText("/x");
				LapRaceClient.LOG.info("[ui] typed: value '{}', config {}", t.box.getValue(), LapConfig.INSTANCE.serverUrl);
				t.box.deleteChars(-2);
			}
		}
		if (ut == 115 || ut == 160 || ut == 205) {
			net.minecraft.client.Screenshot.grab(mc, false);
		}
		if ((ut == 125 || ut == 170) && mc.gui.screen() != null) {
			mc.gui.screen().onClose();
		}
		if (ut == 140) {
			RaceScreen.open(mc);
		}
		if (ut == 155 && mc.gui.screen() instanceof RaceScreen rs) {
			LapRaceClient.LOG.info("[ui] race setup rows ({}, admin {}): {}", Backend_state(), dev.laprace.net.Backend.admin(), rs.devLabels());
		}
		if (ut == 185) {
			PitScreen.open(mc);
		}
		if (ut == 230 && System.getenv("LAPRACE_STOP") != null) {
			mc.stop(); // a run just for these shots: done
		}
	}

	/** LAPRACE_DEMO=ghost: the autopilot drives laps; once one is the ghost, an empty tank slows us and the ghost pulls away. */
	private static final boolean GHOST = "ghost".equals(System.getenv("LAPRACE_DEMO"));
	/** LAPRACE_DEMO=line: as ghost (the autopilot drives route3), the racing line shown; screenshots on the way. */
	public static final boolean LINE = "line".equals(System.getenv("LAPRACE_DEMO"));
	/** LAPRACE_DEMO=settings: every section of the settings, a screenshot of each (its top and its bottom). */
	private static final boolean SETTINGS = "settings".equals(System.getenv("LAPRACE_DEMO"));
	/** LAPRACE_DEMO=garage: the garage open, a screenshot. */
	private static final boolean GARAGE = "garage".equals(System.getenv("LAPRACE_DEMO"));
	private static int st;
	/** crewtour: the step the race went live at (-1: not yet). */
	private static int liveAt = -1;
	/** pitcrew: the step our stop was first told at (-1: not yet). */
	private static int pitAt = -1;

	private static void settings(Minecraft mc) {
		st++;
		if (st < 80) {
			return;
		}
		int step = (st - 80) / 25, phase = (st - 80) % 25;
		int section = step / 2;
		boolean bottom = step % 2 == 1;
		if (section >= 9) {
			if (phase == 0 && step == 18) {
				mc.gui.setScreen(null);
			}
			if (step == 19 && System.getenv("LAPRACE_STOP") != null) {
				mc.stop(); // a run just for these shots: done
			}
			return;
		}
		if (phase == 0) {
			if (!(mc.gui.screen() instanceof SettingsScreen)) {
				mc.gui.setScreen(new SettingsScreen(null));
			}
			SettingsScreen s = (SettingsScreen) mc.gui.screen();
			s.devSection(section);
			if (!s.devScroll(bottom ? 1 : 0) && bottom) {
				st += 24; // nothing below: on to the next
			}
		}
		if (phase == 18) {
			net.minecraft.client.Screenshot.grab(mc, false);
		}
	}
	private static int gt, slowAt = -1;

	private static void ghost(Minecraft mc) {
		gt++;
		var b = mc.player.getVehicle();
		if (gt == 40) {
			if (b != null) {
				cmd(mc, "execute as @p on vehicle run tp @s 115.3 " + y(-59.5) + " 212.9 -159 0");
			} else {
				cmd(mc, "tp @a 115.3 " + y(-59) + " 212.9 -159 0");
				cmd(mc, "summon minecraft:oak_boat 115.3 " + y(-59.5) + " 212.9 {Rotation:[-159f,0f]}");
			}
		}
		if (gt == 100 && b == null) {
			cmd(mc, "ride @p mount @e[type=minecraft:oak_boat,limit=1,sort=nearest]");
		}
		if (gt == 150) {
			for (Track tr : RaceSession.INSTANCE.tracks) {
				if (tr.name.equals("route3")) {
					RaceSession.INSTANCE.setTrack(tr);
				}
			}
		}
		if (gt == 200) {
			dev.laprace.cruise.Cruise.toggle(mc);
		}
		Racer me = RaceSession.INSTANCE.self;
		if (gt % 100 == 0) {
			var gb = mc.level.getEntity(-7_000_001);
			LapRaceClient.LOG.info("[ghost] t {} laps {} gap {} ghost {} cruise {} entity {}", gt, me == null ? -1 : me.lapsDone, Ghost.gap, Ghost.time("route3"), dev.laprace.cruise.Cruise.enabled,
					gb == null ? "none" : String.format("%.1f %.1f %.1f, %.1f from us", gb.getX(), gb.getY(), gb.getZ(), gb.distanceTo(mc.player)));
		}
		if (slowAt < 0 && me != null && me.lapStart >= 0 && RaceSession.INSTANCE.now - me.lapStart > 300 && Ghost.time("route3") > 0) {
			slowAt = gt;
			mc.options.setCameraType(net.minecraft.client.CameraType.THIRD_PERSON_BACK);
		}
		if (slowAt > 0 && gt - slowAt < 30) {
			if (!LINE) {
				Engine.fuel = 0; // (kept empty: no power)
			}
		}
		if (slowAt > 0 && (gt - slowAt) % 40 == 0 && gt - slowAt <= 200) {
			var gb = mc.level.getEntity(-7_000_001);
			LapRaceClient.LOG.info("[ghost] +{} gap {} entity {}", gt - slowAt, Ghost.gap, gb == null ? "none" : String.format("%.1f from us", gb.distanceTo(mc.player)));
		}
		if (slowAt > 0 && (gt - slowAt == 60 || gt - slowAt == 120)) {
			net.minecraft.client.Screenshot.grab(mc, false);
		}
	}

	/** LAPRACE_DEMO=themes: each window theme, the event setup and the settings, a screenshot of each. */
	private static final boolean THEMES = "themes".equals(System.getenv("LAPRACE_DEMO"));
	private static int tt;

	private static void themes(Minecraft mc) {
		tt++;
		if (tt == 40) {
			for (Track tr : RaceSession.INSTANCE.tracks) {
				if (tr.name.equals("route3")) {
					RaceSession.INSTANCE.setTrack(tr);
				}
			}
		}
		int i = (tt - 100) / 60, phase = (tt - 100) % 60;
		if (tt < 100 || i >= dev.laprace.ui.Ui.THEMES.length) {
			if (tt == 100 + 60 * dev.laprace.ui.Ui.THEMES.length) {
				LapConfig.INSTANCE.uiTheme = 0;
				mc.gui.setScreen(null);
			}
			return;
		}
		if (phase == 0) {
			LapConfig.INSTANCE.uiTheme = i;
			RaceScreen.open(mc);
		}
		if (phase == 20 || phase == 50) {
			net.minecraft.client.Screenshot.grab(mc, false);
		}
		if (phase == 30) {
			SettingsScreen ss = new SettingsScreen(null);
			mc.gui.setScreen(ss);
			ss.devSection(2);
		}
	}

	/** LAPRACE_DEMO=invited: someone else's race asks us in - the notification, then the race screen with the answer. */
	private static int invitedAt = -1, invT;

	private static void invited(Minecraft mc) {
		invT++;
		ServerRace r = ServerRace.current();
		if (invitedAt < 0 && r != null && r.invitedMe()) {
			invitedAt = invT;
		}
		if (invitedAt < 0) {
			return;
		}
		int k = invT - invitedAt;
		boolean tour = ServerRace.current() != null && ServerRace.current().tour();
		int small = tour ? 840 : 450; // (a tournament's plate stays big for 40 s)
		if (k == 30 || k == 60 || k == small || k == small + 70) {
			net.minecraft.client.Screenshot.grab(mc, false); // the invitation plate, small later; then the screen
		}
		if (k == small + 40) {
			RaceScreen.open(mc);
		}
	}

	private static int pitDoneAt = -1;

	public static void tick(Minecraft mc) {
		if ("consent".equals(System.getenv("LAPRACE_DEMO"))) {
			// the consent window (shown as at the first game), a picture, then the game closed
			if (mc.player != null && mc.level != null) {
				st++;
				if (st == 60) {
					mc.gui.setScreen(new ConsentScreen());
				} else if (st == 100) {
					Screenshot.grab(mc, false);
				} else if (st == 120) {
					mc.gui.setScreen(new WelcomeScreen()); // (a window with the routes behind, to compare)
				} else if (st == 160) {
					Screenshot.grab(mc, false);
				} else if (st == 180) {
					mc.stop();
				}
			}
			return;
		}
		if ("invited".equals(System.getenv("LAPRACE_DEMO"))) {
			if (mc.player != null && mc.level != null) {
				invited(mc);
			}
			return;
		}
		if (THEMES) {
			if (mc.player != null && mc.level != null) {
				themes(mc);
			}
			return;
		}
		if ("garage2".equals(System.getenv("LAPRACE_DEMO"))) {
			if (mc.player != null && mc.level != null) {
				st++;
				if (st == 80) {
					try {
						byte[] png = java.nio.file.Files.readAllBytes(java.nio.file.Path.of(System.getenv("LAPRACE_PNG")));
						mc.gui.setScreen(new LiveryEditScreen(new GarageScreen(null), png, "my_cool_livery.png"));
					} catch (Exception e) {
						LapRaceClient.LOG.warn("demo: {}", e.toString());
					}
				}
				if (st == 110 || st == 200) {
					net.minecraft.client.Screenshot.grab(mc, false);
				}
				if (st == 140 && mc.gui.screen() instanceof LiveryEditScreen les) {
					les.devDone();
				}
				if (st == 170 && mc.gui.screen() instanceof GarageScreen gs) {
					gs.devMenu();
				}
			}
			return;
		}
		if ("tour".equals(System.getenv("LAPRACE_DEMO"))) {
			// the first-entry welcome and the settings tour (LapConfig.tourDone reset first)
			if (mc.player == null || mc.level == null) {
				return;
			}
			st++;
			if (st == 2) {
				LapConfig.INSTANCE.tourDone = false;
			}
			if (st == 110) {
				Screenshot.grab(mc, false); // the welcome with the keys
			}
			if (st == 120) {
				SettingsScreen.startTour(null);
			}
			int[] at = {140, 160, 180, 200, 220};
			int[] moves = {0, 1, 3, 12, 30};
			for (int i = 0; i < at.length; i++) {
				if (st == at[i] && mc.gui.screen() instanceof SettingsScreen ss) {
					if (moves[i] > 0) {
						ss.devTour(moves[i]);
					}
				}
				if (st == at[i] + 8) {
					Screenshot.grab(mc, false);
				}
			}
			if (st == 260) {
				mc.stop();
			}
			return;
		}
		if ("trainer".equals(System.getenv("LAPRACE_DEMO"))) {
			// the pit crew's trainer: we stand in box 3 of pit 2 (route3), a bot comes in; one stop worked by script
			if (mc.player == null || mc.level == null) {
				return;
			}
			st++;
			if (st == 60) {
				cmd(mc, "tp @p 168.5 " + y(-59) + " 133.5 90 22");
				for (Track tr : RaceSession.INSTANCE.tracks) {
					if (tr.name.equals("route3")) {
						RaceSession.INSTANCE.setTrack(tr);
					}
				}
			}
			PitLane tl = RaceSession.INSTANCE.track == null ? null : PitLane.of(RaceSession.INSTANCE.track);
			if (st > 80 && st < 400 && tl != null && !tl.fresh()) {
				tl.scan(mc.level);
			}
			if (st == 140) {
				LapRaceClient.LOG.info("[trainer] lane {} boxes {}", tl != null, tl == null ? 0 : tl.boxes().size());
				mc.gui.setScreen(new PitScreen(tl));
			}
			if (st == 160) {
				Screenshot.grab(mc, false); // the box map with the trainer's line
				mc.gui.setScreen(null);
				Trainer.toggle(mc, tl, 3);
			}
			if (st == 200) {
				Screenshot.grab(mc, false); // the bot on its way in
			}
			dev.laprace.net.PitStop.State ps = dev.laprace.net.PitStop.current();
			if (ps != null && pitAt < 0) {
				pitAt = st;
				LapRaceClient.LOG.info("[trainer] stop open at {}: fuel {} damage {} pistons {}", st, ps.fuel(), ps.damage(), ps.order().length);
			}
			if (pitAt > 0) {
				int t = st - pitAt;
				if (t == 5) {
					dev.laprace.net.CrewData.reboot(0);
				}
				if (t == 15) {
					Screenshot.grab(mc, false); // the stop: both jobs free, the bot in the box
				}
				if (t == 25) {
					dev.laprace.net.PitStop.job("fuel");
				}
				if (t == 35) {
					dev.laprace.net.PitStop.pour(true);
				}
				if (t == 60) {
					Screenshot.grab(mc, false); // pouring
				}
				if (t == 95) {
					dev.laprace.net.PitStop.pour(false);
					dev.laprace.net.PitStop.done("fuel");
				}
				if (t == 105) {
					Screenshot.grab(mc, false); // fuel done: the engine still to take (one mechanic, both jobs)
					dev.laprace.net.PitStop.job("engine");
				}
				dev.laprace.net.PitStop.State now = dev.laprace.net.PitStop.current();
				if (now != null && t >= 115 && t % 6 == 0 && now.placed() < now.order().length) {
					int want = now.order()[now.placed()];
					dev.laprace.net.PitStop.piston(t == 120 ? (want % 8) + 1 : want); // (one wrong)
				}
				if (now != null && t > 115 && now.order().length > 0 && now.placed() >= now.order().length && !now.engineDone()) {
					dev.laprace.net.PitStop.done("engine");
				}
				if (now == null && pitDoneAt < 0) {
					pitDoneAt = st;
				}
				if (pitDoneAt > 0 && st == pitDoneAt + 10) {
					Screenshot.grab(mc, false); // the result line, the bot off
				}
				if (pitDoneAt > 0 && st == pitDoneAt + 40) {
					Trainer.stop(mc, true);
				}
				if (pitDoneAt > 0 && st == pitDoneAt + 55) {
					Screenshot.grab(mc, false); // the summary
				}
				if (pitDoneAt > 0 && st == pitDoneAt + 70) {
					mc.stop();
				}
			}
			if (st > 2400) {
				mc.stop();
			}
			return;
		}
		if ("pitcrew".equals(System.getenv("LAPRACE_DEMO"))) {
			// the crew's pit window (scratchpad pitcrew.py drives the race): we are Crw1 in box 3; the engine is ours
			if (mc.player == null || mc.level == null) {
				return;
			}
			st++;
			if (st == 60) {
				cmd(mc, "tp @p 167.5 -59 133.5 90 25"); // (in box 3, by the pad)
			}
			dev.laprace.net.PitStop.State ps = dev.laprace.net.PitStop.current();
			if (ps != null && pitAt < 0) {
				pitAt = st;
			}
			if (pitAt > 0) {
				int t = st - pitAt;
				if (t == 20) {
					Screenshot.grab(mc, false); // a: the stop opens, both jobs free
				}
				boolean fuelJob = "fuel".equals(System.getenv("LAPRACE_JOB"));
				if (t == 30) {
					dev.laprace.net.PitStop.job(fuelJob ? "fuel" : "engine");
				}
				if (fuelJob) {
					if (t == 45) {
						dev.laprace.net.PitStop.pour(true);
					}
					if (t == 70 || t == 100) {
						Screenshot.grab(mc, false); // the refuel big, pouring
					}
					if (t == 105) {
						dev.laprace.net.PitStop.pour(false);
					}
					if (t == 120) {
						dev.laprace.net.PitStop.done("fuel");
					}
					if (t == 135) {
						Screenshot.grab(mc, false); // done, waiting for the engine
					}
					if (t == 200) {
						mc.stop();
					}
					return;
				}
				if (t == 50) {
					Screenshot.grab(mc, false); // b: the card and the V8
				}
				if (ps != null && ps.order().length > 0) {
					if (t == 60) {
						dev.laprace.net.PitStop.piston(ps.order()[0]);
					}
					if (t == 66) {
						dev.laprace.net.PitStop.piston(ps.order()[1]);
					}
					if (t == 72) {
						dev.laprace.net.PitStop.piston(ps.order()[0] == 8 ? 7 : 8 == ps.order()[2] ? 6 : 8); // (a wrong one)
					}
					if (t == 74) {
						Screenshot.grab(mc, false); // c: two placed, a wrong one - red
					}
					if (t >= 90 && t <= 130 && t % 6 == 0 && ps.placed() < ps.order().length) {
						dev.laprace.net.PitStop.piston(ps.order()[ps.placed()]);
					}
					if (t == 140) {
						Screenshot.grab(mc, false); // d: all placed, "done"
						dev.laprace.net.PitStop.done("engine");
					}
				}
			}
			if (pitAt > 0 && st - pitAt == 260) {
				Screenshot.grab(mc, false); // e: released, the time
			}
			if (pitAt > 0 && st - pitAt == 280) {
				mc.stop();
			}
			return;
		}
		if ("board".equals(System.getenv("LAPRACE_DEMO"))) {
			// the race board with drivers we never see (fake, scratchpad boardrace.py): we sit at route3's line in a boat
			if (mc.player == null || mc.level == null) {
				return;
			}
			st++;
			if (st == 40) {
				cmd(mc, "tp @p 141.5 -59 66 180 15");
				cmd(mc, "summon minecraft:oak_boat 141.5 -59 66 {Rotation:[180f,0f]}");
			}
			if (st == 80) {
				cmd(mc, "ride @p mount @e[type=minecraft:oak_boat,limit=1,sort=nearest]");
			}
			if (st == 140) {
				ServerRace.simple("accept");
			}
			if (st > 400 && (st - 400) % 500 == 0 && st <= 2900) {
				Screenshot.grab(mc, false); // every 25 s
			}
			if (st == 2920) {
				mc.stop();
			}
			return;
		}
		if ("boatplace".equals(System.getenv("LAPRACE_DEMO"))) {
			// a boat placed by hand next to another (the game checks for room with a boat that has no id yet: it crashed)
			LapConfig.INSTANCE.serverUrl = "http://localhost:1";
			if (mc.player == null || mc.level == null) {
				return;
			}
			st++;
			if (st == 40) {
				cmd(mc, "tp @a 168.5 " + y(-59) + " 216.5 0 60");
				cmd(mc, "summon minecraft:oak_boat 168.5 " + y(-59.5) + " 218.5");
				cmd(mc, "item replace entity @p weapon.mainhand with minecraft:oak_boat 4");
			}
			if (st == 80 || st == 100 || st == 120) {
				mc.gameMode.useItem(mc.player, net.minecraft.world.InteractionHand.MAIN_HAND);
				LapRaceClient.LOG.info("[boatplace] used a boat, still alive ({} boats near)", mc.level.getEntitiesOfClass(
						net.minecraft.world.entity.vehicle.boat.AbstractBoat.class, mc.player.getBoundingBox().inflate(8)).size());
			}
			if (st == 160) {
				mc.stop();
			}
			return;
		}
		if ("livemap".equals(System.getenv("LAPRACE_DEMO"))) {
			liveMap(mc);
			return;
		}
		if ("journal".equals(System.getenv("LAPRACE_DEMO"))) {
			// the judges' window: the journal of refused messages, then the replay of an entry's moment (a test server,
			// LAPRACE_URL, with entries made by scratchpad sustest.py; signed in as an admin)
			if (System.getenv("LAPRACE_URL") == null) {
				mc.stop();
				return;
			}
			LapConfig.INSTANCE.serverUrl = System.getenv("LAPRACE_URL");
			if (mc.player == null || mc.level == null || !dev.laprace.net.Backend.admin()) {
				return;
			}
			st++;
			if (st == 60) {
				dev.laprace.replay.ReplayScreen.show(mc);
				dev.laprace.replay.ReplayScreen.tabSuspicious();
			}
			if (st == 120) {
				Screenshot.grab(mc, false); // the journal
				LapRaceClient.LOG.info("[journal] first entry in a race: {}", dev.laprace.replay.ReplayScreen.firstSusId());
			}
			if (st == 130 && dev.laprace.replay.ReplayScreen.firstSusId() > 0) {
				dev.laprace.replay.Replay.loadSuspicious(dev.laprace.replay.ReplayScreen.firstSusId());
			}
			if (st == 260) {
				LapRaceClient.LOG.info("[journal] replay: {} cars, card {}", dev.laprace.replay.Replay.cars.size(), dev.laprace.replay.Replay.card);
				Screenshot.grab(mc, false); // the replay of the entry's moment
			}
			if (st == 280) {
				mc.stop();
			}
			return;
		}
		if ("judge".equals(System.getenv("LAPRACE_DEMO"))) {
			// the judges' panel and window (a test server, LAPRACE_URL; a fake race run by scratchpad judgetest.py)
			if (System.getenv("LAPRACE_URL") == null) {
				mc.stop();
				return;
			}
			LapConfig.INSTANCE.serverUrl = System.getenv("LAPRACE_URL");
			if (mc.player == null || mc.level == null) {
				return;
			}
			st++;
			boolean appeal = false;
			for (var e : dev.laprace.replay.JudgeFeed.cards()) {
				appeal |= "appealed".equals(e.getAsJsonObject().get("status").getAsString());
			}
			if (st % 200 == 0) {
				LapRaceClient.LOG.info("[judge] t {} admin {} race {} cards {} appeal {}", st, dev.laprace.net.Backend.admin(),
						dev.laprace.replay.JudgeFeed.race() != null, dev.laprace.replay.JudgeFeed.cards().size(), appeal);
			}
			if (judgeAt < 0 && appeal) {
				judgeAt = st;
			}
			if (judgeAt > 0) {
				int t = st - judgeAt;
				if (t == 40) {
					Screenshot.grab(mc, false); // the side panel
				}
				if (t == 60) {
					dev.laprace.replay.ReplayScreen.show(mc);
					dev.laprace.replay.ReplayScreen.tab(false);
				}
				if (t == 120) {
					Screenshot.grab(mc, false); // the cards with the decisions
				}
				if (t == 130) {
					dev.laprace.replay.ReplayScreen.tab(true);
				}
				if (t == 170) {
					Screenshot.grab(mc, false); // race control with points by hand
				}
				if (t == 180 && mc.gui.screen() != null) {
					mc.gui.screen().onClose();
				}
				if (t == 1000) {
					Screenshot.grab(mc, false); // the panel after the decisions (judgetest.py's)
				}
				if (t == 1020) {
					mc.stop();
				}
			}
			if (st > 8000) {
				mc.stop();
			}
			return;
		}
		if ("cutnote".equals(System.getenv("LAPRACE_DEMO"))) {
			// the driver's cut notifications as they show (no server: the link pointed nowhere)
			LapConfig.INSTANCE.serverUrl = "http://localhost:1";
			if (mc.player == null || mc.level == null) {
				return;
			}
			st++;
			if (st == 60) {
				cmd(mc, "tp @a 168.5 " + y(-59) + " 216.5 160 0");
				cmd(mc, "summon minecraft:oak_boat 168.5 " + y(-59.5) + " 216.5 {Rotation:[160f,0f]}");
			}
			if (st == 100) {
				cmd(mc, "ride @p mount @e[type=minecraft:oak_boat,limit=1,sort=nearest]");
			}
			if (st == 160) {
				Notify.show(mc, net.minecraft.network.chat.Component.translatable("laprace.cut.given", 3));
			}
			if (st == 180) {
				Screenshot.grab(mc, false);
			}
			if (st == 300) {
				Notify.show(mc, net.minecraft.network.chat.Component.translatable("laprace.cut.cancelled", 3));
			}
			if (st == 320) {
				Screenshot.grab(mc, false);
			}
			if (st == 360) {
				mc.stop();
			}
			return;
		}
		if ("redflag".equals(System.getenv("LAPRACE_DEMO"))) {
			redFlag(mc);
			return;
		}
		if ("blackflag".equals(System.getenv("LAPRACE_DEMO"))) {
			blackFlag(mc);
			return;
		}
		if ("replay".equals(System.getenv("LAPRACE_DEMO"))) {
			if (st == 0) {
				waitAdmin = 0;
			}
			// the judges' replay from a saved file (LAPRACE_REPLAY): every view at the card's moment, paused and playing
			if (mc.player == null || mc.level == null) {
				return;
			}
			st++;
			if (st == 40) {
				for (Track tr : RaceSession.INSTANCE.tracks) {
					if (tr.name.equals("route3")) {
						RaceSession.INSTANCE.setTrack(tr); // (the board: replay cars must not get on it)
					}
				}
				cmd(mc, "tp @p " + System.getenv().getOrDefault("LAPRACE_AT", "-221 -58 -93") + " 0 20");
			}
			if (st == 2 && System.getenv("LAPRACE_URL") != null) {
				LapConfig.INSTANCE.serverUrl = System.getenv("LAPRACE_URL"); // (a test server; not saved)
			}
			if (System.getenv("LAPRACE_REPLAY") == null) {
				// from the server: the judges' list first, then its newest card
				if (st == 160 && !dev.laprace.net.Backend.admin() && waitAdmin++ < 600) {
					st--; // (signed in to the test server as a judge first)
					return;
				}
				if (st == 160) {
					LapRaceClient.LOG.info("[replay] online {} admin {}", dev.laprace.net.Backend.state(), dev.laprace.net.Backend.admin());
					dev.laprace.replay.ReplayScreen.show(mc);
				}
				if (st == 190) {
					Screenshot.grab(mc, false);
					long id = dev.laprace.replay.ReplayScreen.firstCardId();
					LapRaceClient.LOG.info("[replay] list: first card {}", id);
					if (id > 0) {
						dev.laprace.replay.Replay.loadCard(id);
					}
				}
				if (st == 260) {
					LapRaceClient.LOG.info("[replay] loaded {} cars, error {}", dev.laprace.replay.Replay.cars.size(), dev.laprace.replay.Replay.error);
					Screenshot.grab(mc, false);
				}
				if (st == 300) {
					mc.stop();
				}
				return;
			}
			// LAPRACE_FAR: first at the incident (its map kept), then far away - the replay must still show it
			String far = System.getenv("LAPRACE_FAR");
			int o = far != null ? 100 : 0;
			if (far != null && st == 70) {
				cmd(mc, "tp @p " + far + " 0 20");
			}
			if (far != null && st == 160) {
				LapRaceClient.LOG.info("[replay] far away now, {} chunks kept", dev.laprace.replay.ChunkMemory.size());
				Screenshot.grab(mc, false);
			}
			if (st == 120 + o) {
				try {
					dev.laprace.replay.Replay.loadFile(java.nio.file.Path.of(System.getenv("LAPRACE_REPLAY")));
				} catch (java.io.IOException e) {
					LapRaceClient.LOG.warn("replay demo: {}", e.toString());
					mc.stop();
					return;
				}
				dev.laprace.replay.ReplayScreen.show(mc);
			}
			// 8 s before the moment it starts: at x1, 160 ticks to the moment
			int[] at = {200, 260, 290, 320, 350, 380, 400, 415};
			dev.laprace.replay.Replay.View[] v = {dev.laprace.replay.Replay.View.CHASE, dev.laprace.replay.Replay.View.CHASE,
					dev.laprace.replay.Replay.View.TV, dev.laprace.replay.Replay.View.TOP, dev.laprace.replay.Replay.View.FREE,
					dev.laprace.replay.Replay.View.TV, dev.laprace.replay.Replay.View.TV, dev.laprace.replay.Replay.View.TV};
			for (int i = 0; i < at.length; i++) {
				if (st == at[i] + o - 5) {
					dev.laprace.replay.Replay.setView(v[i]);
					if (i == 1) {
						dev.laprace.replay.Replay.playing = false; // paused at the moment
					}
					if (i == 4) {
						dev.laprace.replay.Replay.drag(-120, 30); // the free camera looks round
					}
					if (i == 5) {
						dev.laprace.replay.Replay.playing = true;
					}
				}
				if (st == at[i] + o) {
					LapRaceClient.LOG.info("[replay] shot {} view {} t {} fov {}", i, v[i], Math.round(dev.laprace.replay.Replay.t), dev.laprace.replay.Replay.fov(1f));
					Screenshot.grab(mc, false);
				}
			}
			if (st > 380 + o && st < 420 + o && st % 4 == 0) {
				LapRaceClient.LOG.info("[replay] tv fov {}", dev.laprace.replay.Replay.fov(1f));
			}
			if (st == 420 + o) {
				mc.gui.setScreen(null);
			}
			if (st == 440 + o) {
				LapRaceClient.LOG.info("[replay] board: {}", RaceSession.INSTANCE.racers.values().stream().map(r -> r.name).toList());
				LapRaceClient.LOG.info("[replay] closed: active {} hud hidden {} player at {}", dev.laprace.replay.Replay.active(), mc.gui.hud.isHidden(), mc.player.position());
				Screenshot.grab(mc, false);
				mc.stop();
			}
			return;
		}
		if ("fuelring".equals(System.getenv("LAPRACE_DEMO"))) {
			// the fuel page of the centre display at a full, a low and an almost empty tank (route3)
			if (mc.player == null || mc.level == null) {
				return;
			}
			st++;
			if (st == 40) {
				cmd(mc, "tp @p 140 -59 90 0 20");
				cmd(mc, "summon minecraft:oak_boat 140 -59 90 {Rotation:[0f,0f]}");
			}
			if (st == 80) {
				cmd(mc, "ride @p mount @e[type=minecraft:oak_boat,limit=1,sort=nearest]");
				LapConfig.INSTANCE.fuel = true;
				LapConfig.INSTANCE.mfdPage = 3;
				for (Track tr : RaceSession.INSTANCE.tracks) {
					if (tr.name.equals("route3")) {
						RaceSession.INSTANCE.setTrack(tr);
					}
				}
			}
			if (st == 120) {
				Engine.fuel = Engine.MAX_FUEL * 0.92;
			}
			if (st == 140) {
				Screenshot.grab(mc, false);
				Engine.fuel = Engine.MAX_FUEL * 0.27;
			}
			if (st == 160) {
				Screenshot.grab(mc, false);
				Engine.fuel = Engine.MAX_FUEL * 0.09;
			}
			if (st == 180) {
				Screenshot.grab(mc, false);
			}
			if (st == 200) {
				mc.stop();
			}
			return;
		}
		if ("amateur".equals(System.getenv("LAPRACE_DEMO"))) {
			// an amateur race (scratchpad amateurtour.py drives it): LAPRACE_ROLE=driver - the box screen with taken boxes,
			// taking one, asking a mechanic; LAPRACE_ROLE=mate - asked to be crew, the answer, the panel
			if (mc.player == null || mc.level == null) {
				return;
			}
			st++;
			boolean drv = "driver".equals(System.getenv("LAPRACE_ROLE"));
			if (st == 60) {
				cmd(mc, drv ? "tp @p 158 -59 128 -90 20" : "tp @p 165.5 -59 77.5 90 15"); // (the mate: on box 7's pad)
			}
			if (drv) {
				if (st == 140) {
					ServerRace.simple("accept");
				}
				if (st == 220) {
					for (Track tr : RaceSession.INSTANCE.tracks) {
						if (tr.name.equals("route3")) {
							RaceSession.INSTANCE.setTrack(tr);
						}
					}
					PitScreen.open(mc);
				}
				if (st == 250) {
					Screenshot.grab(mc, false); // a: boxes 3 and 5 crossed out
				}
				if (st == 260 && mc.gui.screen() instanceof PitScreen ps) {
					ps.devClick(5);
				}
				if (st == 275) {
					Screenshot.grab(mc, false); // b: box 5 taken, a notice
				}
				if (st == 290) {
					PitScreen.open(mc);
				}
				if (st == 300 && mc.gui.screen() instanceof PitScreen ps) {
					ps.devClick(7);
				}
				if (st == 330) {
					PitScreen.open(mc);
				}
				if (st == 350) {
					Screenshot.grab(mc, false); // c: box 7 ours
				}
				if (st == 370) {
					RaceScreen.open(mc);
				}
				if (st == 400) {
					Screenshot.grab(mc, false); // d: the race window, "ask a mechanic"
				}
				if (st == 420) {
					InviteScreen.openCrew(mc);
				}
				if (st == 470) {
					Screenshot.grab(mc, false); // e: the crew invitation window
				}
				if (st == 490) {
					mc.stop();
				}
			} else {
				ServerRace r = ServerRace.current();
				if (st == 200) {
					Screenshot.grab(mc, false); // a: asked to be crew, a notice
				}
				if (st == 220) {
					RaceScreen.open(mc);
				}
				if (st == 250) {
					Screenshot.grab(mc, false); // b: the answer in the race window
				}
				if (st == 260) {
					ServerRace.simple("crew-accept");
				}
				if (st == 270 && mc.gui.screen() != null) {
					mc.gui.screen().onClose();
				}
				if (r != null && r.live() && liveAt < 0) {
					liveAt = st;
				}
				if (liveAt > 0 && st == liveAt + 60) {
					Screenshot.grab(mc, false); // c: the panel of the one-race team, box 7
				}
				if (liveAt > 0 && st == liveAt + 80) {
					mc.stop();
				}
			}
			return;
		}
		if ("crewtour".equals(System.getenv("LAPRACE_DEMO"))) {
			// stages 1-2 shown step by step (scratchpad crewtour.py drives the race on a test backend):
			// LAPRACE_ROLE=crew - refused as a driver, told the role, steps into box 3, the panel;
			// LAPRACE_ROLE=driver - the box screen (B) in the race keeps the team's box
			if (mc.player == null || mc.level == null) {
				return;
			}
			st++;
			boolean crew = "crew".equals(System.getenv("LAPRACE_ROLE"));
			ServerRace r = ServerRace.current();
			if (st == 60) {
				cmd(mc, crew ? "tp @p 150 -59 150 -90 10" : "tp @p 158 -59 128 -90 20"); // (in the pits, out of the boxes)
			}
			if (st == 140) {
				ServerRace.simple("accept"); // a crew member trying to drive in his team's race: refused
			}
			if (crew && st == 150) {
				Screenshot.grab(mc, false); // 1: refused
			}
			if (r != null && r.live() && liveAt < 0) {
				liveAt = st;
			}
			if (liveAt > 0 && crew) {
				if (st == liveAt + 30) {
					Screenshot.grab(mc, false); // 2: told the role, standing outside the box
				}
				if (st == liveAt + 60) {
					cmd(mc, "tp @p 165.5 -59 133.5 90 15"); // on box 3's pad
				}
				if (st == liveAt + 110) {
					Screenshot.grab(mc, false); // 3: in the box, the panel green
				}
				if (st == liveAt + 140) {
					mc.stop();
				}
			}
			if (liveAt > 0 && !crew) {
				if (st == liveAt + 40) {
					PitScreen.open(mc);
				}
				if (st == liveAt + 70) {
					Screenshot.grab(mc, false); // 4: the box screen shows the team's box 3
				}
				if (st == liveAt + 80 && mc.gui.screen() instanceof PitScreen ps) {
					ps.devClick(7); // trying another box: refused, a notice
				}
				if (st == liveAt + 95) {
					Screenshot.grab(mc, false); // 5: still box 3, the notice
				}
				if (st == liveAt + 120) {
					mc.stop();
				}
			}
			return;
		}
		if ("crewpanel".equals(System.getenv("LAPRACE_DEMO"))) {
			// the pit crew's panel: we (a crew member) stand in box 3 of pit 2 while fake drivers race (scratchpad crewrace.py)
			if (mc.player != null && mc.level != null) {
				st++;
				if (st == 60) {
					cmd(mc, "tp @p 172 -59 134 90 10");
				}
				if (st == 300 || st == 500) {
					net.minecraft.client.Screenshot.grab(mc, false);
				}
				if (st == 520) {
					mc.stop();
				}
			}
			return;
		}
		if ("crewok".equals(System.getenv("LAPRACE_DEMO"))) {
			if (mc.player != null && mc.level != null) {
				st++;
				if (st == 80) {
					dev.laprace.net.CrewOk.received("Drv");
				}
				if (st == 90) {
					dev.laprace.net.CrewOk.received("TheCopsy");
				}
				if (st == 110) {
					net.minecraft.client.Screenshot.grab(mc, false);
				}
			}
			return;
		}
		if (GARAGE) {
			if (mc.player != null && mc.level != null) {
				st++;
				if (st == 80) {
					mc.gui.setScreen(new GarageScreen(null));
				}
				if (st == 120 || st == 160) {
					net.minecraft.client.Screenshot.grab(mc, false);
				}
			}
			return;
		}
		if (SETTINGS) {
			if (mc.player != null && mc.level != null) {
				settings(mc);
			}
			return;
		}
		if (GHOST || LINE) {
			if (mc.player != null && mc.level != null && !mc.isPaused()) {
				ghost(mc);
				if (LINE && gt >= 300 && gt <= 900 && gt % 120 == 0) {
					mc.options.setCameraType(gt % 240 == 0 ? net.minecraft.client.CameraType.THIRD_PERSON_BACK : net.minecraft.client.CameraType.FIRST_PERSON);
				}
				if (LINE && gt >= 330 && gt <= 930 && (gt - 330) % 120 == 0) {
					net.minecraft.client.Screenshot.grab(mc, false);
				}
			}
			return;
		}
		if (UI) {
			if (mc.player != null && mc.level != null) {
				ui(mc);
			}
			return;
		}
		if (LIMITER) {
			if (!mc.isPaused() && mc.player != null && mc.level != null) {
				limiter(mc);
			}
			return;
		}
		// once the world around has loaded (at the very first tick the boats are not there yet)
		if (!cleaned && System.getenv("LAPRACE_DEMO") != null && mc.player != null && mc.level != null && ++cleanWait > 30) {
			cleaned = true;
			cleanBoats(mc);
		}
		if (DRIVE) {
			if (!mc.isPaused() && mc.player != null && mc.level != null) {
				drive(mc);
			}
			return;
		}
		if (CAR) {
			if (!mc.isPaused() && mc.player != null && mc.level != null) {
				car(mc);
			}
			return;
		}
		if (RSTART != null) {
			if (!mc.isPaused() && mc.player != null && mc.level != null) {
				raceStart(mc);
			}
			return;
		}
		if ((ALL || PITS || PITLAP) && !TrackHeight.learned()) {
			return; // where the tracks lie in this world first: the demo's spots are the old map's heights
		}
		if (Extra.get().demo(mc)) {
			return; // (a demo of the build's extras)
		}
		if (ICE) {
			if (!mc.isPaused() && mc.player != null && mc.level != null) {
				iceTest(mc);
			}
			return;
		}
		if (PITLAP) {
			if (!mc.isPaused() && mc.player != null && mc.level != null) {
				pitLap(mc);
			}
			return;
		}
		if (ALL) {
			if (!mc.isPaused() && mc.player != null && mc.level != null) {
				if (mc.player.tickCount % 40 == 0 && RaceSession.boatOf(mc.player) != null) {
					var v = RaceSession.boatOf(mc.player).getDeltaMovement();
					LapRaceClient.LOG.info("[fuel] {} of {} rate {} power {} speed {} throttle {}", String.format("%.1f", Engine.fuel), Engine.MAX_FUEL,
							Engine.fuelRate(), Engine.power(), String.format("%.1f", Math.hypot(v.x, v.z) * 20), Engine.throttle);
				}
				if (System.getenv("LAPRACE_FUEL") != null && mc.player.tickCount == 300) {
					Engine.fuel = Double.parseDouble(System.getenv("LAPRACE_FUEL")); // dev: start the run with this much
				}
				all(mc);
			}
			return;
		}
		if (PITS) {
			if (!mc.isPaused()) {
				pits(mc);
			}
			return;
		}
		if (!ON || mc.player == null || mc.level == null || mc.isPaused()) {
			return;
		}
		RaceSession s = RaceSession.INSTANCE;
		if (t < 0) {
			if (RaceSession.boatOf(mc.player) == null || s.track == null) {
				return;
			}
			t = 0;
		}
		t++;
		if (t == 60 && !Cruise.enabled) {
			Cruise.toggle(mc);
		}
		if (t == 100) {
			LapConfig.INSTANCE.raceLaps = 2;
			s.toggleRace(mc);
		}
		long[] at = {150, 260, 700, 1300, 1900, 2500, 3100, 3700, 4300};
		for (long a : at) {
			if (t == a) {
				if (shot >= 1) {
					LapConfig.INSTANCE.mfdPage = (LapConfig.INSTANCE.mfdPage + 1) % Hud.mfdPages();
				}
				Screenshot.grab(mc, false);
				shot++;
			}
		}
	}
}
