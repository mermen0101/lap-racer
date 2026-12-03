package dev.laprace.common;

/**
 * How fuel burns - one formula for the mod (its tank) and the server (its own count of everyone's tank in a race, the
 * one that counts): by the distance driven, more on the throttle than coasting; a full tank lasts about 27 km flat out
 * at a rate of 1. Fuel here is % of the tank.
 */
public final class FuelModel {
	private FuelModel() {
	}

	/** Flat out, a full tank lasts this far (blocks) at a rate of 1. */
	public static final double FULL_TANK_BLOCKS = 27000;

	/** % of the tank burnt over this many blocks at this throttle (0..1) and rate. */
	public static double burn(double blocks, double throttle, double rate) {
		return blocks * 100.0 / FULL_TANK_BLOCKS * (0.35 + 0.65 * Math.clamp(throttle, 0, 1)) * rate;
	}
}
