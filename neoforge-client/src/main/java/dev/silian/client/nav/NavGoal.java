package dev.silian.client.nav;

/**
 * Search target: a predicate over foot nodes plus an admissible lower bound.
 *
 * <p>Point goals in this package use the octile + vertical-penalty metric from
 * {@link NavCosts}; region goals subtract a documented conservative slack, and
 * the inverted goal uses a zero heuristic. User implementations may supply any
 * admissible and consistent heuristic. A* does not trust the heuristic and will
 * reopen an already-expanded node when a cheaper route is discovered, so an
 * inconsistent heuristic still terminates but may expand more nodes.
 */
public interface NavGoal {

    /** True when {@code node} satisfies this goal. */
    boolean isGoal(NavNode node);

    /** Admissible estimate of the remaining cost from {@code node}. */
    double heuristic(NavNode node);

    /**
     * Optional early validation of the goal target, used to return
     * {@link NavStatus#INVALID_GOAL} before searching.
     *
     * <p>Goals without a single representative cell (XZ columns, inverted goals)
     * return {@code true}; the search then discovers reachability normally.
     */
    default boolean isValidTarget(NavWorld world, NavSettings settings) {
        return true;
    }
}
