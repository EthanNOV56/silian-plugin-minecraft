package dev.silian.client.nav;

/** Terminal status of an A* search. */
public enum NavStatus {
    /** A route satisfying the goal was reconstructed. */
    FOUND,
    /**
     * A legal best-so-far route was reconstructed, but its end is not a goal.
     *
     * <p>This is Baritone's {@code SUCCESS_SEGMENT} semantics: the search hit
     * its primary/failure budget or exhausted the open set while at least one
     * best candidate was more than five blocks from the start. The caller may
     * follow the segment and replan from its end; a segment closer than five
     * blocks is never returned.
     */
    SEGMENT,
    /** The reachable search space was exhausted without satisfying the goal. */
    NO_PATH,
    /** The start is unrepresentable, unloaded, unsupported, obstructed, or dangerously placed. */
    INVALID_START,
    /**
     * The goal failed early anchor/target validation. Exact {@code NavGoalBlock}
     * targets must be representable, loaded, and standable; {@code NavGoalNear}
     * centres must be representable and loaded; composite validity follows its
     * ANY/ALL rule; {@code NavGoalXZ} validates representability only.
     */
    INVALID_GOAL,
    /** The {@link NavSettings#maxNodes()} expansion budget was exhausted. */
    MAX_NODES,
    /** The optimal route exceeds {@link NavSettings#maxPath()} waypoints. */
    PATH_TOO_LONG,
    /** The {@link NavSettings#timeoutMs()} wall-clock budget was exhausted. */
    TIMEOUT
}
