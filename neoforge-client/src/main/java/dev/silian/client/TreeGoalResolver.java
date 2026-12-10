package dev.silian.client;

import dev.silian.client.nav.NavGoal;
import dev.silian.client.nav.NavGoalNear;

/**
 * Shared L2 tree-goal resolver.
 *
 * <p>The v1 navigation pipeline already owns the tree geometry
 * ({@link LandmarkFinder}: log clustering, canopy, FOV/occlusion, stand
 * candidates and the selected {@link TreeTarget}). This class is the single
 * seam used by both engines instead of copying that logic into the v2 engine:
 *
 * <ul>
 *   <li>v1 ({@link DefaultNavigationPlanner}) uses the resolved
 *       {@link TreeTarget} for its landmark + pathfinder pipeline;</li>
 *   <li>v2 ({@link NavigationV2Engine}) uses the same target and the
 *       {@link NavGoalNear} stand region for its bounded A*.</li>
 * </ul>
 *
 * <p>No block scan happens here and no controller internal state is consulted:
 * the resolver is a pure function of one immutable {@link NavSnapshot}. Its
 * diagnostics are the existing {@code navigation_landmark} events, so a v2
 * tree request keeps the same fail-closed sub-reasons as v1
 * ({@code no_tree_in_range}, {@code tree_too_short},
 * {@code tree_without_canopy}, {@code no_standable_side},
 * {@code tree_out_of_fov}, {@code tree_occluded},
 * {@code species_mismatch}, {@code too_large}, {@code no_visible_tree}).
 *
 * <p>Both engines call the same {@link LandmarkFinder} cluster/validate code;
 * the optional {@link TreeRules} overload exists for tests and for a future
 * caller that needs FallingTree-style settings, not as a second geometry
 * implementation.
 */
final class TreeGoalResolver {

    /**
     * Region radius around the selected tree stand. The stand itself is the
     * preferred interaction cell; a radius of one keeps the same "near the
     * tree" semantics as v1 without requiring the follower to step exactly onto
     * a cell whose partial-block shape may not be navigable in the coarse v2
     * world.
     */
    static final int STAND_GOAL_RADIUS = 1;

    private static final String FALLBACK_ERROR = "landmark_unavailable";

    private TreeGoalResolver() {}

    /** Resolves one tree target and its v2 stand goal from a captured snapshot. */
    static Resolution resolve(
            NavSnapshot snapshot, int maxDistance, NavigationDiagnostics diagnostics) {
        return resolve(snapshot, maxDistance, diagnostics, TreeRules.DEFAULTS);
    }

    /**
     * Resolves with explicit tree rules. v1 and v2 share this one path; the
     * rules only change cluster/canopy acceptance, never the stand/FOV/aim
     * geometry.
     */
    static Resolution resolve(
            NavSnapshot snapshot,
            int maxDistance,
            NavigationDiagnostics diagnostics,
            TreeRules rules) {
        LandmarkFinder.TreeSearchResult found =
                LandmarkFinder.findTree(snapshot, maxDistance, diagnostics, rules);
        if (found.target() == null) {
            return Resolution.failure(found.error());
        }
        return new Resolution(found.target(), goalFor(found.target()), null);
    }

    /**
     * Maps a resolved tree target to the v2 A* goal. The finder already
     * guarantees a stand adjacent to the selected trunk; the goal region keeps
     * that stand as the centre instead of inventing a second geometry rule.
     */
    static NavGoal goalFor(TreeTarget target) {
        if (target == null) {
            throw new IllegalArgumentException("tree target is required");
        }
        return new NavGoalNear(
                target.standX(), target.standY(), target.standZ(), STAND_GOAL_RADIUS);
    }

    /** One resolved tree target plus its v2 goal, or the fail-closed reason. */
    record Resolution(TreeTarget target, NavGoal goal, String error) {
        Resolution {
            if (error == null && (target == null || goal == null)) {
                error = FALLBACK_ERROR;
            }
        }

        boolean found() {
            return target != null && goal != null;
        }

        static Resolution failure(String error) {
            return new Resolution(null, null, error == null ? FALLBACK_ERROR : error);
        }
    }
}
