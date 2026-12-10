package dev.silian.client.nav;

/**
 * Exact foot-cell goal.
 *
 * <p>The target must be representable and a loaded, navigable cell: a dry
 * standable cell, a valid water node when {@link NavSettings#allowWater()} is
 * enabled, or a ladder/vine climb node when {@link NavSettings#allowLadder()}
 * is enabled. With {@link NavSettings#allowDoor()} a closed wooden door cell is
 * a valid target because the executor opens it first. With {@link NavSettings#allowPlace()} enabled, the target may
 * additionally be the destination of one legal PLACE edge (the top of a planned
 * 1x1 column or the far side of a one-cell bridge) or of one legal B2a
 * {@link NavMove#PILLAR} self-scaffold: the goal validation shares
 * {@link NavStanding#isPlacementDestination} and {@link NavPillar#isDestination}
 * with the generator, so it does not invent a second placement rule. A goal
 * inside a wall that would require mining is still rejected; such a path must
 * target the cell beyond the wall. A {@link NavMove#MINE} or
 * {@link NavMove#MINE_TWO} node is never a valid exact goal. Otherwise {@link #isValidTarget(NavWorld, NavSettings)} fails and the
 * search returns {@link NavStatus#INVALID_GOAL}. The heuristic is the exact
 * weighted octile lower bound to the target and is zero at the target.
 */
public record NavGoalBlock(int x, int y, int z) implements NavGoal {

    public NavGoalBlock {
        if (!NavNode.isRepresentable(x, y, z)) {
            throw new IllegalArgumentException(
                    "goal coordinates outside the packed-key range: " + x + "," + y + "," + z);
        }
    }

    @Override
    public boolean isGoal(NavNode node) {
        return node.x == x && node.y == y && node.z == z;
    }

    @Override
    public double heuristic(NavNode node) {
        return NavCosts.heuristic(x - node.x, y - node.y, z - node.z);
    }

    @Override
    public boolean isValidTarget(NavWorld world, NavSettings settings) {
        return NavNode.isRepresentable(x, y, z)
                && (NavStanding.isNavigableCell(world, x, y, z, settings)
                    || NavStanding.isPlacementDestination(
                            world, settings, x, y, z)
                    || NavPillar.isDestination(world, settings, x, y, z));
    }
}
