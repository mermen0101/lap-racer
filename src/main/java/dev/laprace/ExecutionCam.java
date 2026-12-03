package dev.laprace;

import net.minecraft.client.Minecraft;

/**
 * The black flag's watching camera: once a driver's car is parked in its box (the autopilot took it there), and for the
 * pit crews at once, the view is a camera over the execution room - above the north floor window of the hall by pit 1,
 * looking straight down through the glass. Not for the one being executed (he has to drive into the room), not for
 * the judges (they pull the levers). Gone when the black flag is.
 */
public final class ExecutionCam {
	private ExecutionCam() {
	}

	/** The window's centre (x, z) and the glass's height on the routes' own map (moved with the tracks, Track.worldDy). */
	private static final double X = 65.0, Z = 26.0, GLASS_Y = -61;
	/** The camera this high over the glass. */
	private static final double OVER = 9;

	/** Our car is parked in its box under this black flag (set when the autopilot's drive there is over). */
	public static boolean parked;
	/** Where it was parked (height): held on the pad until it drops below it. */
	public static double parkY;
	/** The black flag (uuid) under which we have died: free again. */
	private static String diedUnder;

	/** The black flag is on us (in a race of ours). */
	public static boolean onMe() {
		ServerRace r = ServerRace.current();
		Minecraft mc = Minecraft.getInstance();
		return r != null && r.blackName != null && mc.player != null && r.mine() && mc.player.getGameProfile().name().equalsIgnoreCase(r.blackName);
	}

	/**
	 * Our keys under the black flag until we die: never out of the boat; parked in the box (in the boat or out of it),
	 * nothing at all until the floor opens and we drop (then on down the tunnel, the only way there is).
	 */
	public static net.minecraft.world.entity.player.Input hold(net.minecraft.world.entity.player.Input k) {
		Minecraft mc = Minecraft.getInstance();
		if (!onMe()) {
			return k;
		}
		// only death sets him free (getting out of the boat does not): from then on, under this flag, his keys are his
		String flag = ServerRace.current().blackUuid;
		if (mc.player.isDeadOrDying()) {
			diedUnder = flag;
		}
		if (flag.equals(diedUnder)) {
			return k;
		}
		if (parked && mc.player.getY() > parkY - 1.0) {
			return new net.minecraft.world.entity.player.Input(false, false, false, false, false, false, false);
		}
		return new net.minecraft.world.entity.player.Input(k.forward(), k.backward(), k.left(), k.right(), k.jump(), false, k.sprint());
	}

	/** Each tick: our death under our black flag noticed (the death screen stops the keys, so not left to them). */
	public static void watch(Minecraft mc) {
		if (onMe() && (mc.player.isDeadOrDying() || mc.gui.screen() instanceof net.minecraft.client.gui.screens.DeathScreen)) {
			diedUnder = ServerRace.current().blackUuid;
		}
	}

	/** The camera now: x, y, z, yaw, pitch; or null (our own view). */
	public static double[] camera() {
		ServerRace r = ServerRace.current();
		Minecraft mc = Minecraft.getInstance();
		if (r == null || r.blackUuid == null || mc.player == null) {
			parked = false;
			return null;
		}
		if (mc.player.getGameProfile().name().equalsIgnoreCase(r.blackName) || dev.laprace.net.Backend.admin() && !r.mine()) {
			return null;
		}
		boolean crew = r.myCrew() != null && !r.mine();
		if (!crew && !(r.mine() && parked)) {
			return null;
		}
		return new double[] {X, GLASS_Y + Track.worldDy() + OVER, Z, 180, 89.9};
	}
}
