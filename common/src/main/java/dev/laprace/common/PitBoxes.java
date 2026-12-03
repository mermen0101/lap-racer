package dev.laprace.common;

/**
 * The pit boxes of the two pits, numbered 1..11 in the lane's driving order (box 1 first after the entry). A team's box
 * is one number on both pits. Each box's spot is where a car stops on its pad (as in the mod's
 * assets/laprace/pits/routeN.json "boxes"); the garages stand on the +x side of the lane on both pits.
 * Pit 1 (the west one) serves route1, route2, route5; pit 2 (the east one) route3, route4, route6.
 */
public final class PitBoxes {
	public static final int COUNT = 11;
	/** A box's module along the lane: 14 blocks, the box's own stretch half of it either side of its spot. */
	private static final double HALF_ALONG = 7;
	/** Across: from a little into the lane (the car on its pad) to the garage's back wall. */
	private static final double FROM_X = -3, TO_X = 18;

	private static final double PIT1_X = 8.5, PIT1_Z = -24, PIT1_STEP = 14;
	private static final double PIT2_X = 163.5, PIT2_Z = 161, PIT2_STEP = -14;

	private PitBoxes() {
	}

	/** 1 or 2: the pit this route uses; 0: none known. */
	public static int pitOf(String route) {
		if (route == null) {
			return 0;
		}
		return switch (route) {
			case "route1", "route2", "route5" -> 1;
			case "route3", "route4", "route6" -> 2;
			default -> 0;
		};
	}

	/** Box n's spot (x, z) on this route's pit, or null. */
	public static double[] spot(String route, int n) {
		int pit = pitOf(route);
		if (pit == 0 || n < 1 || n > COUNT) {
			return null;
		}
		return pit == 1 ? new double[] {PIT1_X, PIT1_Z + (n - 1) * PIT1_STEP} : new double[] {PIT2_X, PIT2_Z + (n - 1) * PIT2_STEP};
	}

	/** Someone standing at (x, z) is in box n of this route's pit: on its pad or in its garage. */
	public static boolean inBox(String route, int n, double x, double z) {
		double[] s = spot(route, n);
		if (s == null) {
			return false;
		}
		double dx = x - s[0];
		return Math.abs(z - s[1]) <= HALF_ALONG && dx >= FROM_X && dx <= TO_X;
	}
}
