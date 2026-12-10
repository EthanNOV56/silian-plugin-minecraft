package dev.silian.client.nav;

import java.util.List;

/**
 * Produces one combat navigation route for {@link CombatNavigator}.
 *
 * <p>Implementations read the immutable {@link NavWorld} only and must not load
 * chunks, mutate the world, or touch a player. The navigator calls this interface
 * synchronously from its tick; a slow A* run blocks that tick. M3b may wrap this
 * in its existing planner worker if needed.
 *
 * <p>Contract:
 *
 * <ul>
 *   <li>{@link CombatNavMode#CHASE}: return a route to a {@link NavGoalNear}
 *       region around the target (the default implementation uses radius 2).</li>
 *   <li>{@link CombatNavMode#KITE}: return a route to a one-block region around
 *       the preferred standoff point.</li>
 *   <li>{@link CombatNavMode#RETREAT}: return a route to a one-block region
 *       around the retreat point.</li>
 *   <li>{@link CombatNavMode#HOLD}: return {@code null}; HOLD never plans.</li>
 *   <li>Target dead or no route: return {@code null}.</li>
 * </ul>
 *
 * <p>A returned path is the dense node-by-node route expected by
 * {@link NavPathFollower}. Returning {@link NavPath#empty()} is treated exactly
 * like {@code null} by the navigator. Implementations should not throw for
 * ordinary unreachable terrain; {@link CombatNavigator} catches
 * {@link RuntimeException} from a planner and reports a failure rather than
 * propagating it.
 */
@FunctionalInterface
public interface CombatNavPlanner {

    /**
     * Plans one route.
     *
     * @param world read-only world snapshot
     * @param sx start foot X
     * @param sy start foot Y
     * @param sz start foot Z
     * @param target read-only target snapshot
     * @param mode requested combat movement mode
     * @param settings combat navigation settings
     * @return the dense route, or {@code null} when no route exists or the mode
     *     does not plan
     */
    NavPath plan(
            NavWorld world,
            int sx,
            int sy,
            int sz,
            CombatNavTarget target,
            CombatNavMode mode,
            CombatNavSettings settings);

    /**
     * Plans one route with read-only secondary threats.
     *
     * <p>M5 L2 adds this overload so a planner can score goal candidates and
     * route cells against nearby hostile bodies without changing the global
     * navigation graph or its cost table. The default ignores the threat list
     * and delegates to the seven-argument method, so every existing lambda/fake
     * planner keeps working. Implementations that understand terrain should
     * override it; {@link CombatNavigator} always calls this overload.
     *
     * @param world read-only world snapshot
     * @param sx start foot X
     * @param sy start foot Y
     * @param sz start foot Z
     * @param target read-only primary target snapshot
     * @param mode requested combat movement mode
     * @param settings combat navigation settings
     * @param threats immutable secondary-threat snapshots, never {@code null}
     * @return the dense route, or {@code null} when no route exists
     */
    default NavPath plan(
            NavWorld world,
            int sx,
            int sy,
            int sz,
            CombatNavTarget target,
            CombatNavMode mode,
            CombatNavSettings settings,
            List<CombatNavThreat> threats) {
        return plan(world, sx, sy, sz, target, mode, settings);
    }

    /**
     * True when the latest {@link #plan} call returned {@code null} because an
     * asynchronous plan was submitted and is still pending, rather than because
     * no path exists. Synchronous planners keep the default {@code false}.
     *
     * <p>When this is true and a follower route is already active,
     * {@link CombatNavigator} keeps that route (and its input) until the new
     * async plan is ready instead of treating the pending retarget as a
     * planner failure. This is what prevents a periodic four-tick goal refresh
     * from dropping the route and falling back to local movement every time.
     */
    default boolean pendingPlan() {
        return false;
    }
}
