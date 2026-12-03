package dev.laprace.common;

/**
 * A server race's grid, the same for the mod and the server: where each spot is and when a car stands on it. A spot's
 * mark is a line across the track {@link #back} blocks before the start line; a car stands on it when its nose (the
 * F1 car's, {@link #NOSE} ahead of the boat's centre) is on the mark, it is on its side of the track, points along
 * the track and stands still.
 */
public final class GridSpot {
	/** The pole's mark behind the start line; each next spot this much further back, on the other side (blocks). */
	public static final double FIRST = 6, GAP = 4;
	/** The car's nose ahead of the boat's centre (blocks): the model's front wing. */
	public static final double NOSE = 2.15;
	/** On the spot (the mod's own check): the nose this close to the mark, the car this close to its lane, the bow
	 * this close to the track's way, and slower than this (blocks, blocks, degrees, blocks/s). */
	public static final double ALONG_OK = 0.6, SIDE_OK = 0.6, ANGLE_OK = 8, SPEED_OK = 0.5;
	/** The server's own look, from the positions it gets: looser (it has a tenth of a second old position and its own,
	 * slightly simplified, line). */
	public static final double SERVER_ALONG_OK = 1.6, SERVER_ANGLE_OK = 20;

	private GridSpot() {
	}

	/** Spot number index (0 = pole): its mark, blocks before the start line. */
	public static double back(int index) {
		return FIRST + GAP * index;
	}

	/** Spot number index: its side of the track, +1 (left of the way) / -1. */
	public static int side(int index) {
		return index % 2 == 0 ? 1 : -1;
	}
}
