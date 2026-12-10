package dev.silian.client;

import java.util.List;

/**
 * Bounded home anchor sampled on the client thread for {@link HomeGuard}.
 *
 * <p>Vanilla does not synchronise a client player's individual bed/respawn
 * point, so the capture rule is:
 *
 * <ul>
 *   <li>the nearest bed block found inside the bounded navigation snapshot, if
 *       any;</li>
 *   <li>otherwise the level's shared world spawn.</li>
 * </ul>
 *
 * <p>{@link Source#NONE} means no anchor could be sampled (no level/player).
 * The point is only a protection centre; the actual guarded radius comes from
 * {@code NavigationConfig.homeRadius()}.
 */
record NavHomeAnchor(int x, int y, int z, Source source) {

    /** Where the anchor came from. */
    enum Source {
        /** No anchor is available; only unconditional block protections apply. */
        NONE,
        /** Nearest bed found in the bounded snapshot. */
        BED,
        /** Level shared world spawn. */
        WORLD_SPAWN
    }

    NavHomeAnchor {
        if (source == null) {
            throw new NullPointerException("source");
        }
    }

    static NavHomeAnchor none() {
        return new NavHomeAnchor(0, 0, 0, Source.NONE);
    }

    static NavHomeAnchor bed(int x, int y, int z) {
        return new NavHomeAnchor(x, y, z, Source.BED);
    }

    static NavHomeAnchor worldSpawn(int x, int y, int z) {
        return new NavHomeAnchor(x, y, z, Source.WORLD_SPAWN);
    }

    /**
     * Chooses the nearest bed position, otherwise the shared world spawn.
     *
     * <p>Pure helper used by the live capture so the bed-distance/fallback
     * rule can be tested without a Minecraft client. Ties are resolved by
     * lexicographic {@code x,y,z} order for deterministic snapshots.
     *
     * @param beds captured bed block positions, each {@code {x,y,z}}
     * @param playerX player block X (the distance reference)
     * @param playerY player block Y
     * @param playerZ player block Z
     * @param spawnX level shared spawn X
     * @param spawnY level shared spawn Y
     * @param spawnZ level shared spawn Z
     */
    static NavHomeAnchor nearestBedOrSpawn(
            List<int[]> beds,
            int playerX,
            int playerY,
            int playerZ,
            int spawnX,
            int spawnY,
            int spawnZ) {
        int[] best = null;
        long bestDistance = Long.MAX_VALUE;
        if (beds != null) {
            for (int[] bed : beds) {
                if (bed == null || bed.length != 3) {
                    throw new IllegalArgumentException("bed position must have three coordinates");
                }
                long dx = (long) bed[0] - playerX;
                long dy = (long) bed[1] - playerY;
                long dz = (long) bed[2] - playerZ;
                long distance = dx * dx + dy * dy + dz * dz;
                if (best == null
                        || distance < bestDistance
                        || (distance == bestDistance && lexicographicallyBefore(bed, best))) {
                    best = bed;
                    bestDistance = distance;
                }
            }
        }
        if (best != null) {
            return bed(best[0], best[1], best[2]);
        }
        return worldSpawn(spawnX, spawnY, spawnZ);
    }

    private static boolean lexicographicallyBefore(int[] left, int[] right) {
        for (int index = 0; index < 3; index++) {
            if (left[index] != right[index]) {
                return left[index] < right[index];
            }
        }
        return false;
    }

    boolean present() {
        return source != Source.NONE;
    }
}
