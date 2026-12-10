package dev.silian.client;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Bounded stand-graph search behind reach's optional {@code check_return}.
 *
 * <p>Nodes are foot cells. Edges are the four horizontal neighbours with a
 * vertical delta of {@code -1}, {@code 0} or {@code +1}: level and descending
 * edges require the destination to be standable, ascending edges reuse
 * {@link NavGeometry#canJumpUp} so a one-block jump needs head clearance and
 * cannot pass through a wall. Intermediate nodes are therefore always
 * standable, free of hazards and unloaded cells, exactly like navigation's
 * mid-path rule. The start is the player's current foot and uses the same
 * start-only slab/stairs tolerance as navigation.
 *
 * <p>{@link #withoutTarget} returns a read-only virtual view in which the target
 * cell is air, so a newly opened hole or stand is visible to the graph while the
 * captured snapshot, the real world and every other cell stay untouched. One
 * BFS covers every candidate stand; callers must not repeat it per stand. The
 * search never writes input, inventory, navigation or the world.
 *
 * <p>Bounds: the search never leaves the view bounds and visits at most
 * {@link #MAX_NODES} foot cells (including the start). When the cap is reached
 * before the queue drains, {@link Result#truncated()} is true; callers must
 * treat that as an unproven path (conservative failure), never as a path.
 */
final class ReachReturnPath {
    /** Hard visited-node cap; the production reach snapshot is much smaller. */
    static final int MAX_NODES = 4096;

    private static final String AIR = "minecraft:air";
    private static final int[][] HORIZONTAL = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private ReachReturnPath() {}

    /**
     * Virtual view of {@code world} with the target cell set to air. The input
     * snapshot is never mutated; a target outside the view leaves the view
     * unchanged (the reach planner rejects that case before planning).
     */
    static NavBlockView withoutTarget(NavBlockView world, GatherBlock target) {
        if (!world.isWithin(target.x(), target.y(), target.z())) {
            return world;
        }
        return new RemovedTargetWorld(world, target.x(), target.y(), target.z());
    }

    /** BFS from the player foot over a view that already has the target removed. */
    static Result search(NavBlockView world, NavPlayerState player) {
        return search(world, player, MAX_NODES);
    }

    /**
     * Package-visible bounded overload used by tests to exercise the node cap.
     * A non-positive limit or an unsafe/outside start yields an empty result.
     */
    static Result search(NavBlockView world, NavPlayerState player, int nodeLimit) {
        if (world == null || player == null || nodeLimit <= 0) {
            return new Result(Map.of(), Map.of(), false);
        }
        int startX = player.footX();
        int startY = player.footY();
        int startZ = player.footZ();
        if (!NavGeometry.isSafeStart(world, player, startX, startY, startZ)) {
            return new Result(Map.of(), Map.of(), false);
        }
        Map<NavPoint, Integer> distances = new HashMap<>();
        Map<NavPoint, NavPoint> parents = new HashMap<>();
        ArrayDeque<NavPoint> queue = new ArrayDeque<>();
        NavPoint start = new NavPoint(startX, startY, startZ);
        distances.put(start, 0);
        queue.addLast(start);
        boolean truncated = false;
        search:
        while (!queue.isEmpty()) {
            NavPoint from = queue.removeFirst();
            int distance = distances.get(from);
            for (int[] horizontal : HORIZONTAL) {
                for (int dy = -1; dy <= 1; dy++) {
                    NavPoint next = new NavPoint(
                            from.x() + horizontal[0], from.y() + dy, from.z() + horizontal[1]);
                    if (distances.containsKey(next) || !canStep(world, from, next, dy)) {
                        continue;
                    }
                    if (distances.size() >= nodeLimit) {
                        truncated = true;
                        break search;
                    }
                    distances.put(next, distance + 1);
                    parents.put(next, from);
                    queue.addLast(next);
                }
            }
        }
        return new Result(distances, parents, truncated);
    }

    /**
     * One graph edge. Level/descending moves must land on a standable cell;
     * ascending moves additionally keep the one-block jump's head clearance and
     * may not cross a wall. View bounds are enforced by both helpers.
     */
    private static boolean canStep(NavBlockView world, NavPoint from, NavPoint to, int dy) {
        if (dy == 1) {
            return NavGeometry.canJumpUp(
                    world, from.x(), from.y(), from.z(), to.x(), to.y(), to.z());
        }
        return NavGeometry.isStandable(world, to.x(), to.y(), to.z());
    }

    /** Distances are BFS edge counts; unreachable stands are absent. */
    record Result(Map<NavPoint, Integer> distances, Map<NavPoint, NavPoint> parents, boolean truncated) {
        Result {
            distances = Map.copyOf(distances);
            parents = Map.copyOf(parents);
        }

        boolean reachable(NavPoint stand) {
            return distances.containsKey(stand);
        }

        Integer pathLength(NavPoint stand) {
            return distances.get(stand);
        }

        /**
         * Reconstructed shortest path from the BFS start to {@code target},
         * both inclusive, or an empty list when the target was not reached.
         * The parent map is immutable and bounded by the same node cap.
         */
        List<NavPoint> pathTo(NavPoint target) {
            if (!distances.containsKey(target)) {
                return List.of();
            }
            List<NavPoint> path = new ArrayList<>();
            NavPoint current = target;
            while (current != null) {
                path.add(current);
                current = parents.get(current);
            }
            java.util.Collections.reverse(path);
            return List.copyOf(path);
        }
    }

    /** Read-only virtual target removal; delegates every other cell unchanged. */
    private static final class RemovedTargetWorld extends NavBlockView {
        private final NavBlockView world;
        private final int targetX;
        private final int targetY;
        private final int targetZ;

        private RemovedTargetWorld(NavBlockView world, int targetX, int targetY, int targetZ) {
            this.world = world;
            this.targetX = targetX;
            this.targetY = targetY;
            this.targetZ = targetZ;
        }

        @Override
        boolean isWithin(int x, int y, int z) {
            return world.isWithin(x, y, z);
        }

        @Override
        NavBlockKind kindAt(int x, int y, int z) {
            if (x == targetX && y == targetY && z == targetZ) {
                return NavBlockKind.AIR;
            }
            return world.kindAt(x, y, z);
        }

        @Override
        String idAt(int x, int y, int z) {
            if (x == targetX && y == targetY && z == targetZ) {
                return AIR;
            }
            return world.idAt(x, y, z);
        }
    }
}
