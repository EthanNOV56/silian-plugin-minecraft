package dev.silian.client.nav;

import java.util.Objects;

/**
 * Negates a goal predicate.
 *
 * <p>A node entered by {@link NavMove#MINE} or {@link NavMove#MINE_TWO} is never
 * accepted, even when the delegate rejects it (which would otherwise make the
 * negation true): a mining waypoint is inside the still-solid planning snapshot
 * and cannot be a terminal. {@link NavMove#PLACE} and {@link NavMove#PILLAR}
 * nodes keep the delegate's normal negation; the executor must execute and
 * revalidate them.
 *
 * <p>The heuristic is identically zero: an inverted target is usually the
 * complement of a local region and has no useful distance field. Zero is
 * admissible and consistent, so the search degrades gracefully to a bounded
 * Dijkstra-like exploration. Validation is always true.
 */
public record NavGoalInverted(NavGoal delegate) implements NavGoal {

    public NavGoalInverted {
        Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public boolean isGoal(NavNode node) {
        if (node.move != null && node.move.isMine()) {
            return false;
        }
        return !delegate.isGoal(node);
    }

    @Override
    public double heuristic(NavNode node) {
        return 0.0;
    }
}
