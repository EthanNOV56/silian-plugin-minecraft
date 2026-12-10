package dev.silian.client;

import dev.silian.client.nav.AStarPathfinder;
import dev.silian.client.nav.NavGoal;
import dev.silian.client.nav.NavResult;
import dev.silian.client.nav.NavSettings;
import dev.silian.client.nav.NavWorld;

/**
 * One bounded v2 search. Production uses {@link #aStar()}; tests inject a fake
 * to exercise status mapping, cancellation and replan budgets without building
 * a world.
 *
 * <p>Implementations run only on the navigation worker, never on the client
 * thread, and must be pure with respect to the world snapshot.
 */
@FunctionalInterface
interface NavV2PathPlanner {

    NavResult plan(
            NavWorld world,
            int startX,
            int startY,
            int startZ,
            NavGoal goal,
            NavSettings settings,
            boolean allowSupportedStart);

    /** Production planner: the clean-room bounded A* over the snapshot world. */
    static NavV2PathPlanner aStar() {
        return (world, startX, startY, startZ, goal, settings, allowSupportedStart) ->
                new AStarPathfinder().find(
                        world, startX, startY, startZ, goal, settings, allowSupportedStart);
    }
}
