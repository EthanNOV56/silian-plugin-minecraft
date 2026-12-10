package dev.silian.client.nav;

/**
 * Goal region: every foot cell within a Euclidean 3D radius of a centre.
 *
 * <p>The centre must be representable and loaded, but it need not be standable:
 * a region goal is allowed to surround a wall, a ledge, or (when
 * {@link NavSettings#allowWater()} is enabled) water as long as some navigable
 * cell inside it is reachable. Reachability is decided by the search, and the
 * goal predicate accepts both dry standing cells and valid water nodes.
 *
 * <p>A node entered by {@link NavMove#MINE} or {@link NavMove#MINE_TWO} is
 * never accepted: it lies inside the still-solid planning snapshot, and treating
 * it as the destination would end a route on a cell the executor has not yet
 * opened. A {@link NavMove#PLACE} or {@link NavMove#PILLAR} node may still
 * satisfy the region because it is standable after the planned placement; the
 * executor must execute/revalidate it and report it separately.
 *
 * <p>The heuristic removes a conservative region slack from the point distance,
 * so any node inside the radius has heuristic zero. The slack is
 * {@code (sqrt(2)*3.563 + 1.0) * radius}, an upper bound on the weighted
 * distance of any point inside the sphere.
 */
public record NavGoalNear(int x, int y, int z, int radius) implements NavGoal {

    private static final double REGION_SLACK_PER_BLOCK =
            NavCosts.SQRT_2 * NavCosts.MIN_STEP_COST + NavCosts.VERTICAL_HEURISTIC_WEIGHT;

    public NavGoalNear {
        if (radius < 0) {
            throw new IllegalArgumentException("radius must be >= 0: " + radius);
        }
        if (!NavNode.isRepresentable(x, y, z)) {
            throw new IllegalArgumentException(
                    "goal centre outside the packed-key range: " + x + "," + y + "," + z);
        }
    }

    @Override
    public boolean isGoal(NavNode node) {
        if (node.move != null && node.move.isMine()) {
            return false;
        }
        long dx = (long) node.x - x;
        long dy = (long) node.y - y;
        long dz = (long) node.z - z;
        long limit = (long) radius * radius;
        return dx * dx + dy * dy + dz * dz <= limit;
    }

    @Override
    public double heuristic(NavNode node) {
        double distance = NavCosts.heuristic(x - node.x, y - node.y, z - node.z);
        return Math.max(0.0, distance - REGION_SLACK_PER_BLOCK * radius);
    }

    @Override
    public boolean isValidTarget(NavWorld world, NavSettings settings) {
        return NavNode.isRepresentable(x, y, z) && world.isLoaded(x, y, z);
    }
}
