package dev.silian.client.nav;

/**
 * Narrow public bridge from the client-side tunnel planner to the navigation
 * core's standing/safety rules.
 *
 * <p>The tunnel plan is a read-only geometric plan, but it must not invent a
 * second support or danger vocabulary. The check below keeps the same
 * conditions as a v2 MINE_TWO destination: loaded foot/head/support cells, a
 * full solid support that is never removed, and no dangerous unloaded
 * neighbour. The cell directly ahead is excluded because it is the next
 * step's target; that step validates its own fluid/unloaded/falling hazard
 * instead of making the previous, still-valid step fail retroactively.
 */
public final class NavTunnelRules {
    private NavTunnelRules() {}

    /**
     * Whether the destination foot/head column is standable after the two
     * target cells are removed, with the next corridor column excluded from the
     * danger-adjacency check.
     */
    public static boolean isStandableAfterTunnelStep(
            NavWorld world,
            NavSettings settings,
            int x,
            int y,
            int z,
            int forwardDx,
            int forwardDz) {
        if (y <= world.minY() || y + 1 > world.maxY()) {
            return false;
        }
        if (!world.isLoaded(x, y, z)
                || !world.isLoaded(x, y + 1, z)
                || !world.isLoaded(x, y - 1, z)) {
            return false;
        }
        if (world.kindAt(x, y - 1, z) != NavBlockKind.SOLID) {
            return false;
        }
        if (!settings.avoidDangerAdjacent()) {
            return true;
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if ((dx == 0 && dz == 0) || (dx == forwardDx && dz == forwardDz)) {
                    continue;
                }
                int nx = x + dx;
                int nz = z + dz;
                if (!world.isLoaded(nx, y, nz) || !world.isLoaded(nx, y + 1, nz)) {
                    return false;
                }
                if (world.kindAt(nx, y, nz).isDangerous()
                        || world.kindAt(nx, y + 1, nz).isDangerous()) {
                    return false;
                }
            }
        }
        return true;
    }
}
