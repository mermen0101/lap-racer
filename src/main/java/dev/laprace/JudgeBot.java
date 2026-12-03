package dev.laprace;

import com.google.gson.JsonObject;
import dev.laprace.common.PitBoxes;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * The judges' lever hand: a spare account standing in the judges' room under the hall by pit 1 does what the room's
 * automation would - when the black-flagged driver's car stands still in his box, his box's floor is opened (and shut
 * again once he has dropped); when he is down in the pit, the lever of the way most voted for is pulled (dynamite
 * again if he lives through it); once he is dead, the lava taken back and the zombie's door shut, and - if the
 * account is a judge - the execution told to the server as held.
 * <p>
 * On only in a game started with LAPRACE_JUDGEBOT=1 (or -Dlaprace.judgebot=true): the account walks and pulls the
 * levers itself, so nothing else should be done in that game.
 */
public final class JudgeBot {
	private JudgeBot() {
	}

	public static final boolean ON = "1".equals(System.getenv("LAPRACE_JUDGEBOT")) || Boolean.getBoolean("laprace.judgebot");

	// The room on the routes' own map (moved with the tracks, Track.worldDy), as built: the glass of the hall's
	// north window is the room's ceiling (see docs/execution-room.md and ExecutionCam).
	private static final int GLASS_Y = -61;
	/** The judges' room: walking height, x and z inside. */
	private static final int WALK_Y = GLASS_Y - 9;
	private static final double ROOM_X0 = 60.5, ROOM_X1 = 70.5, ROOM_Z0 = -6.7, ROOM_Z1 = 15.7;
	/** The box levers: pit 1 on the west wall (box 1 north), pit 2 on the east one (box 11 north). On = box shut. */
	private static final int BOX_LEVER_Y = GLASS_Y - 8;
	/** Dynamite and lava: ceiling levers at the window; the zombie's door: a floor lever (on = open). */
	private static final BlockPos TNT_REL = new BlockPos(62, GLASS_Y - 7, 16), LAVA_REL = new BlockPos(69, GLASS_Y - 7, 16),
			ZOMBIE_REL = new BlockPos(68, WALK_Y, 16);
	/** Where the bot waits: at the window, looking into the room. */
	private static final double IDLE_X = 65.5, IDLE_Z = 15.3;
	/** The pit at the bottom of the room the car ends in (x, z), and the ledge above it it is pushed off. */
	private static final double PIT_X0 = 63.3, PIT_X1 = 66.7, PIT_Z0 = 24.3, PIT_Z1 = 27.7;
	private static final int LEDGE_Y = GLASS_Y - 14;

	private enum Stage { IDLE, OPEN_BOX, FALLING, TO_PIT, VOTES, KILL, CLEAN }

	private static Stage stage = Stage.IDLE;
	/** The black flag we work on (uuid), the stage's start (ticks), whose box (pit, n), the pad's height. */
	private static String black;
	private static long tick, stageAt;
	private static int pit, box, tries;
	private static double padY;
	/** Still in his box: where and since when (ticks). */
	private static double stillX, stillZ;
	private static long stillSince;
	/** The way pulled; the lava poured and not taken back yet; the zombie's door open. */
	private static String way;
	/** Ticks the condemned has been out of sight (respawned far off). */
	private static int unseen;
	private static boolean lavaOut, zombieOpen;
	/** No lever touched again until this tick (the server's answer to the last one). */
	private static long busyUntil;

	public static void tick(Minecraft mc) {
		if (!ON) {
			return;
		}
		tick++;
		LocalPlayer me = mc.player;
		if (me == null || mc.level == null || mc.gameMode == null) {
			return;
		}
		ServerRace r = ServerRace.current();
		String now = r == null ? null : r.blackUuid;
		if (black != null && !black.equals(now)) {
			// the black flag is in (held, called off) or another one: put the room back as it was
			say(mc, "black flag over: putting the room back");
			to(Stage.CLEAN);
			black = null;
		}
		if (black == null && now != null && stage == Stage.IDLE) {
			black = now;
			pit = box = tries = 0;
			way = null;
			stillSince = -1;
			say(mc, "black flag: " + r.blackName + " - waiting for him in his box");
		}
		Player him = black == null ? null : mc.level.getPlayerByUUID(UUID.fromString(black));
		// too far to be seen from the room (pit 2's far boxes): where the server's live map has him (judges only)
		double[] far = null;
		if (black != null) {
			dev.laprace.replay.MapFeed.want();
			far = him != null ? null : dev.laprace.replay.MapFeed.at(black);
		}
		double dy = Track.worldDy();
		if (!inRoom(me, dy)) {
			// not in the judges' room: no walking blind - told now and then
			mc.options.keyUp.setDown(false);
			mc.options.keySprint.setDown(false);
			if (tick % 600 == 1) {
				say(mc, "stand me in the judges' room (x 60-70, z -7..16, under the hall by pit 1)");
			}
			return;
		}
		switch (stage) {
			case IDLE -> {
				walk(mc, IDLE_X, IDLE_Z);
				if (him != null) {
					findBox(mc, him.getX(), him.getZ(), him.getY(), him.getGameProfile().name());
				} else if (far != null) {
					findBox(mc, far[0], far[1], Double.NaN, r == null ? "?" : r.blackName);
				}
			}
			case OPEN_BOX -> {
				BlockPos lever = boxLever(pit, box, dy);
				if (lever(mc, lever, false)) {
					say(mc, "box " + pit + "-" + box + " open");
					to(Stage.FALLING);
				} else if (tick - stageAt > 20 * 20) {
					say(mc, "could not open box " + pit + "-" + box + ": watching again");
					to(Stage.IDLE);
				}
			}
			case FALLING -> {
				// he drops through the floor: shut it after him; still on it after a while: shut it and watch again
				// (seen: dropped below the pad; only on the map: gone off the pad's spot - the only way is down)
				double[] spot = PitBoxes.spot(pit == 1 ? "route1" : "route3", box);
				boolean fell = him != null && !Double.isNaN(padY) ? him.getY() < padY - 1.0
						: him != null ? Math.hypot(him.getX() - spot[0], him.getZ() - spot[1]) > 1.6
						: far != null && Math.hypot(far[0] - spot[0], far[1] - spot[1]) > 1.6;
				if (fell && tick - stageAt > 40 || tick - stageAt > 20 * 12) {
					if (lever(mc, boxLever(pit, box, dy), true)) {
						say(mc, fell ? "box " + pit + "-" + box + " shut after him" : "he did not drop: box shut, watching again");
						stillSince = -1;
						to(fell ? Stage.TO_PIT : Stage.IDLE);
					}
				} else {
					walk(mc, IDLE_X, IDLE_Z);
				}
			}
			case TO_PIT -> {
				walk(mc, IDLE_X, IDLE_Z);
				if (him != null && inPit(him, dy)) {
					say(mc, "he is in the pit");
					to(Stage.VOTES);
				} else if (tick - stageAt > 20 * 180) {
					say(mc, "he never came down to the pit: putting the room back");
					to(Stage.CLEAN);
				}
			}
			case VOTES -> {
				walk(mc, IDLE_X, IDLE_Z);
				// everyone voted, or a while to vote while he sits there
				if (r != null && (r.voted.size() >= r.voters.size() || tick - stageAt > 20 * 15)) {
					way = topWay(r);
					tries = 0;
					say(mc, "way: " + way + " " + r.votes);
					to(Stage.KILL);
				}
			}
			case KILL -> kill(mc, him, dy, r);
			case CLEAN -> {
				// the lava taken back, the zombie shut in, the box shut (a box left open by a call-off)
				if (lavaOut) {
					if (pulse(mc, LAVA_REL.offset(0, (int) Math.round(dy), 0))) {
						lavaOut = false;
					}
				} else if (zombieOpen) {
					if (lever(mc, ZOMBIE_REL.offset(0, (int) Math.round(dy), 0), false)) {
						zombieOpen = false;
					}
				} else if (box > 0 && !lever(mc, boxLever(pit, box, dy), true)) {
					// (walking to it)
				} else {
					say(mc, "room ready");
					box = 0;
					to(Stage.IDLE);
				}
			}
		}
	}

	/** The way: pulled, waited for, dynamite once more if he lives on; dead - the room put back, the server told. */
	private static void kill(Minecraft mc, Player him, double dy, ServerRace r) {
		int ry = (int) Math.round(dy);
		// dead: dying, or back alive far off (respawned), or gone from sight a while - out of the boat or out of the
		// pit alone is not death
		if (him == null) {
			unseen++;
		} else {
			unseen = 0;
		}
		boolean dead = him != null && (him.isDeadOrDying() || !him.isAlive()
				|| Math.hypot(him.getX() - (PIT_X0 + PIT_X1) / 2, him.getZ() - (PIT_Z0 + PIT_Z1) / 2) > 30) || unseen > 40;
		long t = tick - stageAt;
		if (dead && tries > 0) {
			say(mc, black == null ? "done" : "dead (" + way + ")");
			if (r != null && black != null && dev.laprace.net.Backend.admin()) {
				JsonObject m = new JsonObject();
				m.addProperty("t", "race-black-done");
				m.addProperty("way", way);
				dev.laprace.net.Backend.sendRace(m);
			}
			to(Stage.CLEAN);
			return;
		}
		if (tries == 0) {
			boolean pulled = switch (way) {
				case "lava" -> lavaOut = pulse(mc, LAVA_REL.offset(0, ry, 0));
				case "zombie" -> zombieOpen = lever(mc, ZOMBIE_REL.offset(0, ry, 0), true);
				default -> pulse(mc, TNT_REL.offset(0, ry, 0));
			};
			if (pulled) {
				tries = 1;
				stageAt = tick;
				say(mc, way + " pulled");
			}
			return;
		}
		// lived through it: dynamite after 7 s of dynamite, 30 s of lava, 45 s of the zombie; three times at most
		long wait = "tnt".equals(way) || tries > 1 ? 20 * 7 : "lava".equals(way) ? 20 * 30 : 20 * 45;
		if (t > wait) {
			if (tries >= 4) {
				say(mc, "he lives on: the rest is the judges'");
				to(Stage.CLEAN);
			} else if (pulse(mc, TNT_REL.offset(0, ry, 0))) {
				tries++;
				stageAt = tick;
				say(mc, "still alive: dynamite (" + (tries - 1) + ")");
			}
		} else {
			walk(mc, IDLE_X, IDLE_Z);
		}
	}

	/** The black-flagged car standing still on a box's pad for 1.5 s: that box, to open. */
	private static void findBox(Minecraft mc, double x, double z, double y, String name) {
		if (stillSince < 0 || Math.hypot(x - stillX, z - stillZ) > 0.15) {
			stillX = x;
			stillZ = z;
			stillSince = tick;
			return;
		}
		if (tick - stillSince < 30) {
			return;
		}
		for (int p = 1; p <= 2; p++) {
			for (int n = 1; n <= PitBoxes.COUNT; n++) {
				double[] s = PitBoxes.spot(p == 1 ? "route1" : "route3", n);
				if (Math.hypot(x - s[0], z - s[1]) < 2.0) {
					pit = p;
					box = n;
					padY = y;
					say(mc, name + " stands in box " + p + "-" + n + ": opening it");
					to(Stage.OPEN_BOX);
					return;
				}
			}
		}
	}

	private static boolean inRoom(LocalPlayer me, double dy) {
		return me.getX() > ROOM_X0 - 0.6 && me.getX() < ROOM_X1 + 0.6 && me.getZ() > ROOM_Z0 - 0.6 && me.getZ() < ROOM_Z1 + 0.6
				&& Math.abs(me.getY() - (WALK_Y + dy)) < 1.5;
	}

	private static boolean inPit(Player him, double dy) {
		return him.getX() > PIT_X0 && him.getX() < PIT_X1 && him.getZ() > PIT_Z0 && him.getZ() < PIT_Z1 && him.getY() < LEDGE_Y + dy;
	}

	/** Box n's lever: pit 1 on the west wall, box 1 north (z -6); pit 2 on the east wall, box 11 north. */
	private static BlockPos boxLever(int pit, int n, double dy) {
		int y = BOX_LEVER_Y + (int) Math.round(dy);
		return pit == 1 ? new BlockPos(60, y, -8 + 2 * n) : new BlockPos(70, y, 16 - 2 * n);
	}

	/** The way most voted for (the first in order on a tie), dynamite if no one voted - as the server has it. */
	private static String topWay(ServerRace r) {
		String best = "tnt";
		int n = 0;
		for (String w : new String[] {"zombie", "lava", "tnt"}) {
			int c = r.votes.getOrDefault(w, 0);
			if (c > n) {
				best = w;
				n = c;
			}
		}
		return best;
	}

	// --- the hands and feet ---

	/** Pulse step: 0 none, 1 set off, 2 set on again. */
	private static int pulseStep;

	/** A lever flicked off-on (a dispenser fires once): true when it is done. */
	private static boolean pulse(Minecraft mc, BlockPos pos) {
		Boolean on = state(mc, pos);
		if (on == null) {
			return false;
		}
		if (pulseStep == 0) {
			pulseStep = on ? 1 : 2; // (already off: just on)
		}
		if (pulseStep == 1) {
			if (lever(mc, pos, false)) {
				pulseStep = 2;
				busyUntil = tick + 10;
			}
			return false;
		}
		if (lever(mc, pos, true)) {
			pulseStep = 0;
			return true;
		}
		return false;
	}

	/** The lever set to on/off: walks to it and pulls it; true once it is so. */
	private static boolean lever(Minecraft mc, BlockPos pos, boolean on) {
		Boolean is = state(mc, pos);
		if (is == null) {
			if (tick % 200 == 0) {
				say(mc, "no lever at " + pos.toShortString());
			}
			return false;
		}
		if (is == on) {
			return tick >= busyUntil;
		}
		// stand in the room in front of it: by the wall for a wall lever, a little off a floor or ceiling one
		double sx = Math.clamp(pos.getX() < 63 ? pos.getX() + 2.5 : pos.getX() > 67 ? pos.getX() - 1.5 : pos.getX() + 0.5, ROOM_X0, ROOM_X1);
		double sz = Math.clamp(pos.getZ() + 0.5, ROOM_Z0, ROOM_Z1);
		if (pos.getZ() >= 16) {
			sx = Math.clamp(pos.getX() + 0.5, ROOM_X0, ROOM_X1);
			sz = 14.8;
		}
		if (!walk(mc, sx, sz) || tick < busyUntil) {
			return false;
		}
		LocalPlayer me = mc.player;
		Vec3 c = Vec3.atCenterOf(pos);
		look(me, c);
		mc.gameMode.useItemOn(me, InteractionHand.MAIN_HAND, new BlockHitResult(c, Direction.UP, pos, false));
		busyUntil = tick + 8;
		return false; // (true on a later tick, when the world says so)
	}

	/** A lever's state there (on), or null: none there (or not loaded). */
	private static Boolean state(Minecraft mc, BlockPos pos) {
		BlockState s = mc.level.getBlockState(pos);
		return s.getBlock() instanceof LeverBlock ? s.getValue(BlockStateProperties.POWERED) : null;
	}

	/** Walks to (x, z) in the judges' room; true when there (stopped). */
	private static boolean walk(Minecraft mc, double x, double z) {
		LocalPlayer me = mc.player;
		double dx = x - me.getX(), dz = z - me.getZ();
		double d = Math.hypot(dx, dz);
		boolean there = d < 0.35;
		if (!there) {
			me.setYRot((float) Math.toDegrees(Math.atan2(-dx, dz)));
			me.setXRot(10);
		} else if (stage == Stage.IDLE || stage == Stage.TO_PIT || stage == Stage.VOTES || stage == Stage.FALLING) {
			// waiting: look down through the window into the room
			look(me, new Vec3(65.5, GLASS_Y - 14 + Track.worldDy(), 25.5));
		}
		mc.options.keyUp.setDown(!there);
		mc.options.keySprint.setDown(d > 3);
		return there;
	}

	private static void look(LocalPlayer me, Vec3 at) {
		Vec3 eye = me.getEyePosition();
		double dx = at.x - eye.x, dy = at.y - eye.y, dz = at.z - eye.z;
		me.setYRot((float) Math.toDegrees(Math.atan2(-dx, dz)));
		me.setXRot((float) -Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz))));
	}

	private static void to(Stage s) {
		stage = s;
		stageAt = tick;
		pulseStep = 0;
		unseen = 0;
	}

	private static void say(Minecraft mc, String what) {
		LapRaceClient.LOG.info("[judgebot] {}", what);
		if (mc.player != null) {
			RaceSession.say(mc, Component.literal("[судья-бот] " + what));
		}
	}
}
