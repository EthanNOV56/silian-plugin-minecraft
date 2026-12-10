package dev.silian.client.nav;

/**
 * Goal region: any loaded foot cell whose horizontal Euclidean distance to
 * {@code (x, z)} is at most {@code radius}, at any Y.
 *
 * <p>A node entered by {@link NavMove#MINE} or {@link NavMove#MINE_TWO} is not
 * accepted; see {@link NavGoalNear} for the snapshot/revalidation rationale. A
 * {@link NavMove#PLACE} or {@link NavMove#PILLAR} node may satisfy this region
 * because it is standable after the planned placement; the executor must
 * execute and revalidate it.
 *
 * <p>Validation is limited to representable X/Z coordinates because the goal
 * spans every loaded Y column; an unreachable column simply yields
 * {@link NavStatus#NO_PATH}.
 *
 * <p>The heuristic is the horizontal octile lower bound with a conservative
 * region slack of {@code sqrt(2)*3.563*radius}, so all cells in the cylinder have
 * heuristic zero.
 */
public record NavGoalXZ(int x, int z, int radius) implements NavGoal {

    private static final double REGION_SLACK_PER_BLOCK =
            NavCosts.SQRT_2 * NavCosts.MIN_STEP_COST;

    public NavGoalXZ {
        if (radius < 0) {
            throw new IllegalArgumentException("radius must be >= 0: " + radius);
        }
        if (!NavNode.isRepresentable(x, 0, z)) {
            throw new IllegalArgumentException(
                    "goal column outside the packed-key range: " + x + "," + z);
        }
    }

    @Override
    public boolean isGoal(NavNode node) {
        if (node.move != null && node.move.isMine()) {
            return false;
        }
        long dx = (long) node.x - x;
        long dz = (long) node.z - z;
        long limit = (long) radius * radius;
        return dx * dx + dz * dz <= limit;
    }

    @Override
    public double heuristic(NavNode node) {
        double horizontal = NavCosts.MIN_STEP_COST * NavCosts.octile(x - node.x, z - node.z);
        return Math.max(0.0, horizontal - REGION_SLACK_PER_BLOCK * radius);
    }

    @Override
    public boolean isValidTarget(NavWorld world, NavSettings settings) {
        return NavNode.isRepresentable(x, 0, z);
    }
}
