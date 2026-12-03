package dev.laprace;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.Map;

/**
 * The tracks' height in this world. The route files keep the heights of the map they were made on; the same map may
 * stand higher or lower in another world (it was raised by 128 blocks to dig lakes under it). Every few seconds, until
 * found for this world: a few points of the track near the driver, the ice under each looked for in the whole column;
 * the height most of them agree on is the track's, and every track is moved to it ({@link Track#setWorldDy}).
 */
public final class TrackHeight {
	private TrackHeight() {
	}

	private static Level learnedIn;
	private static int tries;

	/** The height was found for the world being played. */
	public static boolean learned() {
		Minecraft mc = Minecraft.getInstance();
		return mc.level != null && learnedIn == mc.level;
	}

	public static void tick(Minecraft mc) {
		if (mc.level == null || mc.player == null) {
			learnedIn = null;
			return;
		}
		if (learnedIn == mc.level || mc.player.tickCount % 40 != 13) {
			return;
		}
		// the track chosen, or any of the location's near the player (they all lie at the same height)
		Track t = RaceSession.INSTANCE.track;
		Double dy = t == null ? null : find(mc.level, t, mc.player.getX(), mc.player.getZ());
		for (int i = 0; dy == null && i < RaceSession.INSTANCE.tracks.size(); i++) {
			t = RaceSession.INSTANCE.tracks.get(i);
			dy = find(mc.level, t, mc.player.getX(), mc.player.getZ());
		}
		if (dy == null) {
			if (++tries % 15 == 0) {
				LapRaceClient.LOG.debug("track height: not found yet");
			}
			return;
		}
		learnedIn = mc.level;
		tries = 0;
		if (dy != Track.worldDy()) {
			LapRaceClient.LOG.info("tracks lie {} blocks off their files' height in this world", dy);
			Track.setWorldDy(dy, RaceSession.INSTANCE.tracks);
		}
	}

	/** The offset of the track's floor from its file's height near x, z; null when the track is not loaded there. */
	static Double find(Level level, Track t, double px, double pz) {
		Track.Projection p = new Track.Projection();
		t.project(px, pz, -1, p);
		if (p.off > 96) {
			return null;
		}
		int n = t.size();
		Map<Double, Integer> votes = new HashMap<>();
		int looked = 0;
		BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
		for (int k = 0; k < 5; k++) {
			int i = Math.floorMod(p.idx + (k - 2) * 25, n);
			int x = (int) Math.floor(t.x[i]), z = (int) Math.floor(t.z[i]);
			if (level.getChunkSource().getChunk(x >> 4, z >> 4, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false) == null) {
				continue;
			}
			looked++;
			double base = t.fileY(i);
			BlockState above = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
			for (int y = level.getMaxY(); y >= level.getMinY(); y--) {
				BlockState st = level.getBlockState(mp.set(x, y, z));
				if (floor(st) && (above.isAir() || above.is(Blocks.SNOW))) {
					votes.merge((double) (y + 1) - Math.round(base), 1, Integer::sum);
				}
				above = st;
			}
		}
		if (looked < 3) {
			return null;
		}
		// the offset most points agree on (at least 3); a tie goes to the one nearest the current height
		Double best = null;
		int bestN = 0;
		for (var e : votes.entrySet()) {
			if (e.getValue() < 3) {
				continue;
			}
			if (best == null || e.getValue() > bestN
					|| e.getValue() == bestN && Math.abs(e.getKey() - Track.worldDy()) < Math.abs(best - Track.worldDy())) {
				best = e.getKey();
				bestN = e.getValue();
			}
		}
		return best;
	}

	/** What the track's surface is made of: ice, or snow (the start line and the edges). */
	private static boolean floor(BlockState st) {
		return st.is(BlockTags.ICE) || st.is(Blocks.SNOW_BLOCK)
				|| st.is(Blocks.SNOW) && st.getValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS) == 8;
	}
}
