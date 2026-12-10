package dev.silian.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Pure, bounded landing-candidate scan for E7.
 *
 * <p>The scan walks candidate columns inside a horizontal radius, finds the
 * first collision surface at or below the player feet (up to {@code depth}),
 * and keeps a column only when the two blocks above the surface are free of
 * collision, fluid and vanilla landing hazards and the column is inside the
 * world border. A {@code flat} candidate (all eight neighbours expose the same
 * surface height) is preferred over a one-block pillar top.
 *
 * <p>This mirrors the vanilla standability notion rather than inventing a
 * route: a candidate is only a safe place to touch down. Ordering uses the
 * horizontal distance, how far below the player the surface is, flatness and
 * the turn needed from the current yaw; L1 still decides whether to use it.
 * The whole scan is bounded by {@link ElytraScanOptions} and never queries
 * outside the requested column footprint.
 */
final class ElytraLandingPlanner {
    /** Stable per-block hazard codes surfaced in rejected columns. */
    static final String HAZARD_WATER = "water";
    static final String HAZARD_LAVA = "lava";
    static final String HAZARD_FIRE = "fire";
    static final String HAZARD_MAGMA = "magma";
    static final String HAZARD_CACTUS = "cactus";
    static final String HAZARD_POWDER_SNOW = "powder_snow";
    static final String HAZARD_SWEET_BERRY = "sweet_berry";
    static final String HAZARD_CAMPFIRE = "campfire";

    private static final double FLAT_BONUS = 0.0;
    private static final double PILLAR_PENALTY = 2.5;
    private static final double BELOW_WEIGHT = 0.2;
    private static final double TURN_WEIGHT = 4.0;

    private ElytraLandingPlanner() {}

    /**
     * One block as seen by the pure scan. {@code null} from {@link Probe#block}
     * means unloaded/out of world; a blocked column is then abandoned rather
     * than treated as air.
     */
    record Block(boolean collides, boolean liquid, String hazard, String id) {
        boolean blocked() {
            return collides || liquid || hazard != null;
        }
    }

    /** Bounded read-only world seam implemented by the live client body. */
    interface Probe {
        Block block(int x, int y, int z);

        boolean withinBorder(int x, int z);

        int minY();
    }

    static ElytraLandingScan scan(
            Probe probe,
            double playerX,
            double playerY,
            double playerZ,
            float yaw,
            ElytraScanOptions options) {
        if (probe == null || options == null) {
            throw new NullPointerException("probe and options are required");
        }
        int centerX = (int) Math.floor(playerX);
        int centerZ = (int) Math.floor(playerZ);
        int radius = (int) Math.ceil(options.radius());
        int top = (int) Math.floor(playerY) + 1;
        int bottom = Math.max(probe.minY(), (int) Math.floor(playerY) - options.depth());
        double radiusSq = options.radius() * options.radius();
        int scanned = 0;
        List<ElytraLanding> safe = new ArrayList<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if ((double) dx * dx + (double) dz * dz > radiusSq) {
                    continue;
                }
                int x = centerX + dx;
                int z = centerZ + dz;
                if (!probe.withinBorder(x, z)) {
                    continue;
                }
                scanned++;
                ElytraLanding candidate =
                        candidate(probe, x, z, top, bottom, playerX, playerY, playerZ, yaw, dx, dz);
                if (candidate != null) {
                    safe.add(candidate);
                }
            }
        }
        safe.sort(Comparator.comparingDouble(ElytraLanding::score)
                .thenComparingInt(ElytraLanding::x)
                .thenComparingInt(ElytraLanding::z));
        boolean truncated = safe.size() > options.maxCandidates();
        List<ElytraLanding> candidates = safe.size() > options.maxCandidates()
                ? List.copyOf(safe.subList(0, options.maxCandidates()))
                : List.copyOf(safe);
        String reason = candidates.isEmpty() ? ElytraLandingScan.NO_SAFE_GROUND : null;
        return new ElytraLandingScan(candidates, scanned, truncated, reason);
    }

    private static ElytraLanding candidate(
            Probe probe,
            int x,
            int z,
            int top,
            int bottom,
            double playerX,
            double playerY,
            double playerZ,
            float yaw,
            int dx,
            int dz) {
        Block surface = null;
        int surfaceY = 0;
        for (int y = top; y >= bottom; y--) {
            Block block = probe.block(x, y, z);
            if (block == null) {
                return null;
            }
            if (block.liquid()) {
                // Water/lava above the first solid block (or no solid at all).
                return null;
            }
            if (block.collides()) {
                surface = block;
                surfaceY = y;
                break;
            }
        }
        if (surface == null || surface.hazard() != null) {
            return null;
        }
        int standY = surfaceY + 1;
        double below = playerY - standY;
        if (below < -0.5) {
            // The "surface" is above the player: not a landing below us.
            return null;
        }
        if (!free(probe, x, standY, z) || !free(probe, x, standY + 1, z)) {
            return null;
        }
        boolean flat = true;
        for (int ndx = -1; ndx <= 1 && flat; ndx++) {
            for (int ndz = -1; ndz <= 1; ndz++) {
                if (ndx == 0 && ndz == 0) {
                    continue;
                }
                Block neighbour = probe.block(x + ndx, surfaceY, z + ndz);
                Block above = probe.block(x + ndx, surfaceY + 1, z + ndz);
                if (neighbour == null
                        || above == null
                        || !neighbour.collides()
                        || neighbour.liquid()
                        || neighbour.hazard() != null
                        || above.blocked()) {
                    flat = false;
                    break;
                }
            }
        }
        double centerDx = x + 0.5 - playerX;
        double centerDz = z + 0.5 - playerZ;
        double distance = Math.sqrt(centerDx * centerDx + centerDz * centerDz);
        double candidateYaw = Math.toDegrees(Math.atan2(-centerDx, centerDz));
        double turn = Math.abs(PlayerAim.wrapDegrees(candidateYaw - yaw));
        double score = distance
                + Math.max(0.0, below) * BELOW_WEIGHT
                + (flat ? FLAT_BONUS : PILLAR_PENALTY)
                + (turn / 180.0) * TURN_WEIGHT;
        return new ElytraLanding(
                x,
                standY,
                z,
                surface.id(),
                round(distance),
                round(below),
                flat,
                round(score));
    }

    /** True only when the block exists and exposes neither collision nor hazard. */
    private static boolean free(Probe probe, int x, int y, int z) {
        Block block = probe.block(x, y, z);
        return block != null && !block.blocked();
    }

    private static double round(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }
}
