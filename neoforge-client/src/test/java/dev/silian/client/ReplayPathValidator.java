package dev.silian.client;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Test-scope invariant checker for paths returned by the production
 * {@link NavigationPathfinder}. It does not search or re-plan: every check calls
 * the same {@link NavGeometry}/{@link NavigationPathfinder} predicates the A*
 * expansion uses, so a passing path is one the production movement model could
 * have generated.
 *
 * <p>The reported path is string-pulled, so same-level edges may span up to
 * {@link NavigationPathfinder#SMOOTH_MAX_STEPS} cells. Drops and jump-ups are
 * never smoothed away by production and therefore must be single horizontal
 * steps. Production only generates one-cell gap jumps (landing two cells away,
 * flagged as jump); wider gaps are rejected by the replay invariant.
 */
final class ReplayPathValidator {
    private ReplayPathValidator() {}

    /** Result of validating one successful path. */
    record Report(
            int nodes,
            int walkEdges,
            int jumpEdges,
            int dropEdges,
            int maxWalkSteps,
            int maxDrop,
            Set<Integer> dropSizes,
            int gapJumps) {
        Report {
            dropSizes = Set.copyOf(dropSizes);
        }
    }

    /** Assert the requested goal itself is a legal production goal. */
    static void validateGoal(NavSnapshot snapshot, int goalX, int goalY, int goalZ) {
        if (snapshot == null || snapshot.world() == null || snapshot.player() == null) {
            throw new ValidationException("snapshot must contain a world and player");
        }
        NavWorldSnapshot world = snapshot.world();
        if (!world.isWithin(goalX, goalY, goalZ)
                || !world.isWithin(goalX, goalY + 1, goalZ)
                || !world.isWithin(goalX, goalY - 1, goalZ)) {
            throw new ValidationException("goal_out_of_bounds");
        }
        if (world.kindAt(goalX, goalY, goalZ) == NavBlockKind.UNLOADED
                || world.kindAt(goalX, goalY + 1, goalZ) == NavBlockKind.UNLOADED
                || world.kindAt(goalX, goalY - 1, goalZ) == NavBlockKind.UNLOADED) {
            throw new ValidationException("goal_unloaded");
        }
        if (!NavGeometry.isStandable(world, goalX, goalY, goalZ)) {
            throw new ValidationException("goal_not_standable");
        }
        if (NavGeometry.isDangerous(world, goalX, goalY, goalZ)
                || NavGeometry.dangerAdjacent(world, goalX, goalY, goalZ)) {
            throw new ValidationException("goal_dangerous");
        }
        if (!NavigationPathfinder.isSafeLanding(world, goalX, goalY, goalZ)) {
            throw new ValidationException("goal_unsafe_landing");
        }
    }

    /** Validate a successful production path from the captured player foot to the goal. */
    static Report validate(
            NavSnapshot snapshot, int goalX, int goalY, int goalZ, NavPathResult result) {
        if (snapshot == null || snapshot.world() == null || snapshot.player() == null) {
            throw new ValidationException("snapshot must contain a world and player");
        }
        if (result == null || !result.success()) {
            String state = result == null ? "missing" : result.state();
            String error = result == null ? "missing" : result.error();
            throw new ValidationException("path_failed:" + state + ":" + error);
        }
        if (!NavigationPathfinder.ENABLE_GAP_JUMPS) {
            throw new ValidationException("gap_jumps_disabled_in_production");
        }
        validateGoal(snapshot, goalX, goalY, goalZ);
        int gapJumps = 0;

        NavWorldSnapshot world = snapshot.world();
        NavPlayerState player = snapshot.player();
        List<NavPathNode> path = result.path();
        if (path.isEmpty()) {
            throw new ValidationException("empty_path");
        }
        NavPathNode start = path.get(0);
        if (start.x() != player.footX() || start.y() != player.footY() || start.z() != player.footZ()) {
            throw new ValidationException("path_does_not_start_at_player_foot");
        }
        String startFailure = NavGeometry.startFailureReason(
                world, player, start.x(), start.y(), start.z());
        if (startFailure != null) {
            throw new ValidationException("invalid_start:" + startFailure);
        }
        NavPathNode end = path.get(path.size() - 1);
        if (end.x() != goalX || end.y() != goalY || end.z() != goalZ) {
            throw new ValidationException("path_does_not_end_at_goal");
        }

        int walkEdges = 0;
        int jumpEdges = 0;
        int dropEdges = 0;
        int maxWalkSteps = 0;
        int maxDrop = 0;
        Set<Integer> dropSizes = new LinkedHashSet<>();
        for (int index = 0; index < path.size(); index++) {
            NavPathNode node = path.get(index);
            if (!world.isWithin(node.x(), node.y(), node.z())) {
                throw new ValidationException("node_out_of_bounds:" + describe(node));
            }
            if (index > 0 && !NavigationPathfinder.isSafeLanding(world, node.x(), node.y(), node.z())) {
                // Rejects water/lava/fire/cactus/powder_snow/unloaded/danger-adjacent
                // or non-standable landings for every non-start node.
                throw new ValidationException("unsafe_landing:" + describe(node));
            }
        }

        for (int index = 1; index < path.size(); index++) {
            NavPathNode from = path.get(index - 1);
            NavPathNode to = path.get(index);
            int dx = to.x() - from.x();
            int dz = to.z() - from.z();
            int dy = to.y() - from.y();
            boolean horizontalNeighbour = Math.abs(dx) <= 1 && Math.abs(dz) <= 1 && (dx != 0 || dz != 0);

            if (dy == 0) {
                int distance = Math.max(Math.abs(dx), Math.abs(dz));
                boolean gap = isGapJump(world, from, dx, dz);
                if (to.jump()) {
                    if (!gap) {
                        throw new ValidationException(
                                "gap_jump_edge:jump_flag_without_gap:" + describe(from)
                                        + "->" + describe(to));
                    }
                    if (distance - 1 > NavigationPathfinder.PRODUCTION_MAX_GAP_BLOCKS) {
                        throw new ValidationException(
                                "gap_jump_edge:gap_too_wide:" + describe(from)
                                        + "->" + describe(to));
                    }
                    gapJumps++;
                    continue;
                }
                if (NavigationPathfinder.canWalkDirect(world, List.of(from, to), 0, 1)) {
                    walkEdges++;
                    maxWalkSteps = Math.max(maxWalkSteps, Math.max(Math.abs(dx), Math.abs(dz)));
                    continue;
                }
                if (gap) {
                    throw new ValidationException("gap_jump_edge:unflagged:" + describe(from)
                            + "->" + describe(to));
                }
                throw new ValidationException("invalid_level_edge:" + describe(from) + "->" + describe(to));
            }
            if (dy == 1) {
                if (!horizontalNeighbour) {
                    throw new ValidationException("invalid_jump_edge:" + describe(from) + "->" + describe(to));
                }
                if (dx != 0 && dz != 0 && !isCornerClear(world, from, dx, dz)) {
                    throw new ValidationException("corner_cut_jump:" + describe(from) + "->" + describe(to));
                }
                if (!to.jump()) {
                    throw new ValidationException("jump_up_not_flagged:" + describe(from) + "->" + describe(to));
                }
                if (!NavGeometry.canJumpUp(
                        world, from.x(), from.y(), from.z(), to.x(), to.y(), to.z())) {
                    throw new ValidationException("invalid_jump_up:" + describe(from) + "->" + describe(to));
                }
                jumpEdges++;
                continue;
            }
            if (dy < 0) {
                int drop = -dy;
                if (drop > 3) {
                    throw new ValidationException("drop_too_deep:" + drop + ":" + describe(from) + "->"
                            + describe(to));
                }
                if (!horizontalNeighbour) {
                    throw new ValidationException("invalid_drop_edge:" + describe(from) + "->" + describe(to));
                }
                if (dx != 0 && dz != 0 && !isCornerClear(world, from, dx, dz)) {
                    throw new ValidationException("corner_cut_drop:" + describe(from) + "->" + describe(to));
                }
                if (to.jump()) {
                    throw new ValidationException("drop_marked_as_jump:" + describe(from) + "->" + describe(to));
                }
                if (!NavigationPathfinder.isDropPathClear(world, to.x(), from.y(), to.y(), to.z())) {
                    throw new ValidationException("drop_path_blocked:" + describe(from) + "->" + describe(to));
                }
                dropEdges++;
                maxDrop = Math.max(maxDrop, drop);
                dropSizes.add(drop);
                continue;
            }
            throw new ValidationException("invalid_upward_edge:" + describe(from) + "->" + describe(to));
        }

        return new Report(
                path.size(),
                walkEdges,
                jumpEdges,
                dropEdges,
                maxWalkSteps,
                maxDrop,
                dropSizes,
                gapJumps);
    }

    /**
     * Production rejects a diagonal step when either orthogonal column blocks the
     * body. This mirrors the package-private pathfinder rule for jump/drop edges;
     * same-level diagonals are already covered by {@code canWalkDirect}.
     */
    private static boolean isCornerClear(
            NavWorldSnapshot world, NavPathNode from, int dx, int dz) {
        return isPassableColumn(world, from.x() + dx, from.y(), from.z())
                && isPassableColumn(world, from.x(), from.y(), from.z() + dz);
    }

    private static boolean isPassableColumn(NavWorldSnapshot world, int x, int y, int z) {
        return world.isWithin(x, y, z)
                && world.isWithin(x, y + 1, z)
                && world.kindAt(x, y, z).isPassable()
                && world.kindAt(x, y + 1, z).isPassable();
    }

    /** A same-level gap jump is only legal for cardinal 2/3/4 landings. */
    private static boolean isGapJump(NavWorldSnapshot world, NavPathNode from, int dx, int dz) {
        if (dx != 0 && dz != 0) {
            return false;
        }
        int distance = Math.abs(dx) + Math.abs(dz);
        if (distance < 2 || distance > 4) {
            return false;
        }
        int stepX = Integer.signum(dx);
        int stepZ = Integer.signum(dz);
        for (int step = 1; step < distance; step++) {
            if (NavGeometry.isStandable(
                    world,
                    from.x() + stepX * step,
                    from.y(),
                    from.z() + stepZ * step)) {
                // Ground in the skipped cells means this is a walkable edge, not
                // a gap; production would never flag it as a jump.
                return false;
            }
        }
        return NavigationPathfinder.canGapJump(
                world,
                from.x(),
                from.y(),
                from.z(),
                stepX,
                stepZ,
                distance);
    }

    private static String describe(NavPathNode node) {
        return "(" + node.x() + "," + node.y() + "," + node.z() + ")";
    }

    /** A replay invariant was violated; the CLI fails closed with this message. */
    static final class ValidationException extends RuntimeException {
        ValidationException(String message) {
            super(message);
        }
    }
}
