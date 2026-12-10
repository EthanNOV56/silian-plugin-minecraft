package dev.silian.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Bounded custom 3D A* over foot nodes, validated against an immutable snapshot.
 *
 * <p>Movement model:
 * <ul>
 *   <li>eight horizontal directions; diagonal steps cost {@code sqrt(2)} and are
 *       only generated when both orthogonal cells are passable (no corner cutting);</li>
 *   <li>level walk, +1 jump and safe -1/-2/-3 drops; landing must be standable and
 *       free of water/lava/fire/cactus/powder snow/unloaded cells;</li>
 *   <li>the trivial one-cell gap (landing 2 cells away) is generated in
 *       production now that the follower has a same-level launch gate; 2- and
 *       3-cell gaps (landing 3 and 4 cells away) remain test-only until a
 *       sprint launch is implemented.</li>
 * </ul>
 *
 * <p>Search uses a primitive cell index ({@code NavWorldSnapshot.indexOf}) instead of
 * boxed coordinate nodes, a consistent 3D octile heuristic, a hard node cap and a
 * bounded raw path length. The reconstructed path is string-pulled so redundant
 * level waypoints are removed, but never across hazards, unloaded cells, walls,
 * gaps, drops or planner-marked jumps.
 */
final class NavigationPathfinder {
    static final int MAX_NODES = 20_000;
    static final int MAX_PATH = 128;
    /**
     * String-pulling must not create a segment longer than the follower's
     * off-path budget (6 blocks).  Keeping segments short also preserves the
     * simple "walk to current waypoint" follower safety.
     */
    static final int SMOOTH_MAX_STEPS = 4;

    /**
     * Production enables one-cell gap jumps: the follower has
     * {@code shouldGapJump} for same-level landing nodes and no sprint is needed
     * for a two-block landing offset. Two- and three-cell gaps still need a
     * sprint launch and stay behind the test-only overload.
     */
    static final boolean ENABLE_GAP_JUMPS = true;
    /** Largest number of empty cells crossed by a production gap jump. */
    static final int PRODUCTION_MAX_GAP_BLOCKS = 1;

    private static final double SQRT_2 = Math.sqrt(2.0);
    private static final double EPSILON = 1.0e-9;
    /**
     * Vertical weight of the 3D octile heuristic. It must not exceed the extra
     * cost of the cheapest diagonal vertical step (a -1 drop adds 0.3) or the
     * heuristic stops being consistent.
     */
    private static final double HEURISTIC_VERTICAL_WEIGHT = 0.3;

    private static final double JUMP_UP_EXTRA = 0.6;
    private static final double DROP_EXTRA_1 = 0.3;
    private static final double DROP_EXTRA_2 = 0.6;
    private static final double DROP_EXTRA_3 = 1.0;
    private static final double GAP_EXTRA_PER_GAP_BLOCK = 0.5;

    /**
     * Horizontal landing offsets for gap jumps: 2 = one empty cell, 3 = two empty
     * cells ("2-block gap"), 4 = three empty cells ("3-block gap"). Four empty
     * cells are never generated.
     */
    private static final int[] GAP_JUMP_DISTANCES = {2, 3, 4};

    private static final int[][] NEIGHBOURS = {
        {1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };
    private static final int CARDINAL_DIRECTIONS = 4;
    private static final byte JUMP_INTO = 1;
    private static final byte CLOSED = 2;

    private NavigationPathfinder() {}

    static NavPathResult findPath(NavSnapshot snapshot, int goalX, int goalY, int goalZ) {
        return findPath(
                snapshot,
                goalX,
                goalY,
                goalZ,
                ENABLE_GAP_JUMPS,
                PRODUCTION_MAX_GAP_BLOCKS);
    }

    /**
     * Opt-in overload used by tests: all implemented gap distances are allowed.
     *
     * @param allowGapJumps whether same-level gap edges are considered
     */
    static NavPathResult findPath(
            NavSnapshot snapshot, int goalX, int goalY, int goalZ, boolean allowGapJumps) {
        return findPath(snapshot, goalX, goalY, goalZ, allowGapJumps, Integer.MAX_VALUE);
    }

    /**
     * @param allowGapJumps whether same-level gap edges are considered
     * @param maxGapBlocks number of empty cells a gap edge may cross
     */
    static NavPathResult findPath(
            NavSnapshot snapshot,
            int goalX,
            int goalY,
            int goalZ,
            boolean allowGapJumps,
            int maxGapBlocks) {
        NavWorldSnapshot world = snapshot.world();
        NavPlayerState player = snapshot.player();
        int startX = player.footX();
        int startY = player.footY();
        int startZ = player.footZ();

        if (!world.isWithin(startX, startY, startZ)
                || world.kindAt(startX, startY - 1, startZ) == NavBlockKind.UNLOADED
                || world.kindAt(startX, startY, startZ) == NavBlockKind.UNLOADED
                || world.kindAt(startX, startY + 1, startZ) == NavBlockKind.UNLOADED) {
            return NavPathResult.failure("no_path", "start_unloaded");
        }
        String startFailure = NavGeometry.startFailureReason(
                world, player, startX, startY, startZ);
        if ("start_unsafe".equals(startFailure)) {
            return NavPathResult.failure("dangerous_terrain", "start_unsafe");
        }
        if (startFailure != null) {
            return NavPathResult.failure("unsupported_state", startFailure);
        }
        if (!world.isWithin(goalX, goalY, goalZ)
                || world.kindAt(goalX, goalY - 1, goalZ) == NavBlockKind.UNLOADED
                || world.kindAt(goalX, goalY, goalZ) == NavBlockKind.UNLOADED
                || world.kindAt(goalX, goalY + 1, goalZ) == NavBlockKind.UNLOADED) {
            return NavPathResult.failure("target_unreachable", "goal_unloaded");
        }
        if (NavGeometry.isDangerous(world, goalX, goalY, goalZ)
                || NavGeometry.dangerAdjacent(world, goalX, goalY, goalZ)) {
            return NavPathResult.failure("dangerous_terrain", "goal_dangerous");
        }
        if (!NavGeometry.isStandable(world, goalX, goalY, goalZ)) {
            return NavPathResult.failure("target_unreachable", "goal_not_standable");
        }
        if (startX == goalX && startY == goalY && startZ == goalZ) {
            return NavPathResult.success(
                    List.of(new NavPathNode(startX, startY, startZ, false)));
        }

        int startIndex = world.indexOf(startX, startY, startZ);
        int goalIndex = world.indexOf(goalX, goalY, goalZ);
        if (startIndex < 0 || goalIndex < 0) {
            // isWithin was already validated above; this is a defensive guard only.
            return NavPathResult.failure("no_path", "start_unloaded");
        }
        return new Search(world, goalX, goalY, goalZ, allowGapJumps, maxGapBlocks)
                .run(startIndex, goalIndex);
    }

    /** Consistent 3D octile distance; package-visible for admissibility tests. */
    static double heuristic(int fromX, int fromY, int fromZ, int toX, int toY, int toZ) {
        int dx = Math.abs(fromX - toX);
        int dz = Math.abs(fromZ - toZ);
        int dy = Math.abs(fromY - toY);
        int diagonal = Math.min(dx, dz);
        int straight = Math.max(dx, dz);
        return straight + (SQRT_2 - 1.0) * diagonal + HEURISTIC_VERTICAL_WEIGHT * dy;
    }

    /**
     * A drop may only cross cells the falling body actually sweeps. Landing foot
     * and head are validated by {@link #isSafeLanding}; the cells between the
     * landing head and the launch foot (only present for a 3-block drop) must also
     * be passable, otherwise the drop would go through a solid floor.
     */
    static boolean isDropPathClear(
            NavWorldSnapshot world, int x, int fromY, int toY, int z) {
        for (int y = toY + 2; y < fromY; y++) {
            if (!isPassableBlock(world, x, y, z)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Landing is safe only on a standable cell whose foot/head/ground columns are
     * not unloaded and not a hazard (water, lava, fire, cactus, powder snow).
     * {@link NavGeometry#isStandable} already implies most of this; the explicit
     * check keeps the drop/gap rule readable and independently testable.
     */
    static boolean isSafeLanding(NavWorldSnapshot world, int x, int y, int z) {
        if (!world.isWithin(x, y, z)
                || !world.isWithin(x, y + 1, z)
                || !world.isWithin(x, y - 1, z)) {
            return false;
        }
        if (isDangerousOrUnloaded(world.kindAt(x, y, z))
                || isDangerousOrUnloaded(world.kindAt(x, y + 1, z))
                || isDangerousOrUnloaded(world.kindAt(x, y - 1, z))) {
            return false;
        }
        return NavGeometry.isStandable(world, x, y, z);
    }

    private static boolean isDangerousOrUnloaded(NavBlockKind kind) {
        return kind == NavBlockKind.UNLOADED || kind.isDangerous();
    }

    private static boolean isPassableBlock(NavWorldSnapshot world, int x, int y, int z) {
        return world.isWithin(x, y, z) && world.kindAt(x, y, z).isPassable();
    }

    /** Foot and head cells are both passable (body fits through the column). */
    private static boolean isPassableColumn(NavWorldSnapshot world, int x, int y, int z) {
        return isPassableBlock(world, x, y, z) && isPassableBlock(world, x, y + 1, z);
    }

    /** No diagonal through a wall corner: both orthogonal columns must be passable. */
    private static boolean isCornerClear(
            NavWorldSnapshot world, int x, int y, int z, int dx, int dz) {
        return isPassableColumn(world, x + dx, y, z) && isPassableColumn(world, x, y, z + dz);
    }

    /**
     * A gap jump is a level, straight, cardinal edge over {@code distance - 1}
     * empty cells. Launch and landing must be standable, every gap column must have
     * passable foot/head cells, and the space above head height must be clear at the
     * launch, over the gap and at the landing.
     */
    static boolean canGapJump(
            NavWorldSnapshot world, int x, int y, int z, int dx, int dz, int distance) {
        if (distance < 2 || distance > GAP_JUMP_DISTANCES[GAP_JUMP_DISTANCES.length - 1]) {
            return false;
        }
        if (!isPassableBlock(world, x, y + 2, z)) {
            return false;
        }
        for (int step = 1; step < distance; step++) {
            int gapX = x + dx * step;
            int gapZ = z + dz * step;
            if (!isPassableColumn(world, gapX, y, gapZ)
                    || !isPassableBlock(world, gapX, y + 2, gapZ)) {
                return false;
            }
        }
        int landingX = x + dx * distance;
        int landingZ = z + dz * distance;
        if (!isPassableBlock(world, landingX, y + 2, landingZ)) {
            return false;
        }
        return isSafeLanding(world, landingX, y, landingZ);
    }

    /**
     * Greedy string-pulling over a raw A* path. A direct cardinal or 45-degree line
     * replaces a run of waypoints only when every traversed cell is standable, every
     * diagonal step obeys the no-corner-cut rule, the whole run stays on one level,
     * and no skipped node carries a planner jump flag. Drops (level change) are never
     * smoothed away.
     */
    static List<NavPathNode> smoothPath(NavWorldSnapshot world, List<NavPathNode> path) {
        if (path.size() <= 2) {
            return List.copyOf(path);
        }
        List<NavPathNode> smoothed = new ArrayList<>();
        smoothed.add(path.get(0));
        int index = 0;
        while (index < path.size() - 1) {
            int next = index + 1;
            for (int candidate = path.size() - 1; candidate > index + 1; candidate--) {
                if (canWalkDirect(world, path, index, candidate)) {
                    next = candidate;
                    break;
                }
            }
            smoothed.add(path.get(next));
            index = next;
        }
        return List.copyOf(smoothed);
    }

    /** Package-visible so smoothing safety can be tested without relying on A* ties. */
    static boolean canWalkDirect(
            NavWorldSnapshot world, List<NavPathNode> path, int fromIndex, int toIndex) {
        NavPathNode from = path.get(fromIndex);
        NavPathNode to = path.get(toIndex);
        if (from.y() != to.y()) {
            return false;
        }
        for (int i = fromIndex + 1; i <= toIndex; i++) {
            NavPathNode node = path.get(i);
            if (node.y() != from.y() || node.jump()) {
                return false;
            }
        }
        int distanceX = Math.abs(to.x() - from.x());
        int distanceZ = Math.abs(to.z() - from.z());
        if (distanceX == 0 && distanceZ == 0) {
            return false;
        }
        if (distanceX != 0 && distanceZ != 0 && distanceX != distanceZ) {
            return false;
        }
        int dx = Integer.signum(to.x() - from.x());
        int dz = Integer.signum(to.z() - from.z());
        int steps = Math.max(distanceX, distanceZ);
        if (steps > SMOOTH_MAX_STEPS) {
            return false;
        }
        for (int step = 1; step <= steps; step++) {
            int x = from.x() + dx * step;
            int z = from.z() + dz * step;
            if (!NavGeometry.isStandable(world, x, from.y(), z)) {
                return false;
            }
            if (distanceX != 0
                    && distanceZ != 0
                    && !isCornerClear(world, x - dx, from.y(), z - dz, dx, dz)) {
                return false;
            }
        }
        return true;
    }

    private static int xOf(NavWorldSnapshot world, int index) {
        return world.minX() + index % world.sizeX();
    }

    private static int zOf(NavWorldSnapshot world, int index) {
        return world.minZ() + (index / world.sizeX()) % world.sizeZ();
    }

    private static int yOf(NavWorldSnapshot world, int index) {
        return world.minY() + index / (world.sizeX() * world.sizeZ());
    }

    /** Per-query primitive search state (cell-indexed arrays, no boxed nodes). */
    private static final class Search {
        private final NavWorldSnapshot world;
        private final int goalX;
        private final int goalY;
        private final int goalZ;
        private final double[] gScore;
        private final int[] parent;
        private final byte[] flags;
        private final boolean allowGapJumps;
        private final int maxGapBlocks;
        private final PriorityQueue<Frontier> open = new PriorityQueue<>();

        Search(
                NavWorldSnapshot world,
                int goalX,
                int goalY,
                int goalZ,
                boolean allowGapJumps,
                int maxGapBlocks) {
            this.world = world;
            this.goalX = goalX;
            this.goalY = goalY;
            this.goalZ = goalZ;
            this.allowGapJumps = allowGapJumps;
            this.maxGapBlocks = Math.max(0, maxGapBlocks);
            int cells = world.volume();
            this.gScore = new double[cells];
            Arrays.fill(gScore, Double.POSITIVE_INFINITY);
            this.parent = new int[cells];
            Arrays.fill(parent, -1);
            this.flags = new byte[cells];
        }

        NavPathResult run(int startIndex, int goalIndex) {
            double startH = heuristic(
                    xOf(world, startIndex), yOf(world, startIndex), zOf(world, startIndex),
                    goalX, goalY, goalZ);
            gScore[startIndex] = 0.0;
            open.add(new Frontier(startIndex, startH, 0.0, startH));

            int expanded = 0;
            while (!open.isEmpty()) {
                Frontier frontier = open.poll();
                int current = frontier.node();
                if (frontier.g() > gScore[current] + EPSILON) {
                    continue;
                }
                if ((flags[current] & CLOSED) != 0) {
                    continue;
                }
                flags[current] |= CLOSED;
                expanded++;
                if (expanded > MAX_NODES) {
                    return NavPathResult.failure("no_path", "max_nodes_exceeded");
                }
                if (current == goalIndex) {
                    return reconstruct(startIndex, goalIndex);
                }
                int cx = xOf(world, current);
                int cy = yOf(world, current);
                int cz = zOf(world, current);
                expand(current, cx, cy, cz);
            }
            return NavPathResult.failure("no_path", "unreachable");
        }

        private void expand(int current, int cx, int cy, int cz) {
            for (int direction = 0; direction < NEIGHBOURS.length; direction++) {
                int dx = NEIGHBOURS[direction][0];
                int dz = NEIGHBOURS[direction][1];
                boolean diagonal = direction >= CARDINAL_DIRECTIONS;
                if (diagonal && !isCornerClear(world, cx, cy, cz, dx, dz)) {
                    continue;
                }
                int nx = cx + dx;
                int nz = cz + dz;
                double levelCost = diagonal ? SQRT_2 : 1.0;

                if (NavGeometry.isStandable(world, nx, cy, nz)) {
                    offer(current, nx, cy, nz, levelCost, false);
                }

                if (NavGeometry.canJumpUp(world, cx, cy, cz, nx, cy + 1, nz)) {
                    offer(current, nx, cy + 1, nz, levelCost + JUMP_UP_EXTRA, true);
                }
                if (isSafeLanding(world, nx, cy - 1, nz)
                        && isDropPathClear(world, nx, cy, cy - 1, nz)) {
                    offer(current, nx, cy - 1, nz, levelCost + DROP_EXTRA_1, false);
                }
                if (isSafeLanding(world, nx, cy - 2, nz)
                        && isDropPathClear(world, nx, cy, cy - 2, nz)) {
                    offer(current, nx, cy - 2, nz, levelCost + DROP_EXTRA_2, false);
                }
                if (isSafeLanding(world, nx, cy - 3, nz)
                        && isDropPathClear(world, nx, cy, cy - 3, nz)) {
                    offer(current, nx, cy - 3, nz, levelCost + DROP_EXTRA_3, false);
                }
            }
            if (!allowGapJumps || !NavGeometry.isStandable(world, cx, cy, cz)) {
                return;
            }
            for (int direction = 0; direction < CARDINAL_DIRECTIONS; direction++) {
                int dx = NEIGHBOURS[direction][0];
                int dz = NEIGHBOURS[direction][1];
                for (int distance : GAP_JUMP_DISTANCES) {
                    if (distance - 1 > maxGapBlocks) {
                        continue;
                    }
                    if (!canGapJump(world, cx, cy, cz, dx, dz, distance)) {
                        continue;
                    }
                    int nx = cx + dx * distance;
                    int nz = cz + dz * distance;
                    double cost = distance + (distance - 1) * GAP_EXTRA_PER_GAP_BLOCK;
                    offer(current, nx, cy, nz, cost, true);
                }
            }
        }

        private void offer(int current, int x, int y, int z, double cost, boolean jump) {
            int index = world.indexOf(x, y, z);
            if (index < 0) {
                return;
            }
            double tentative = gScore[current] + cost;
            if (tentative + EPSILON >= gScore[index]) {
                return;
            }
            gScore[index] = tentative;
            parent[index] = current;
            if (jump) {
                flags[index] |= JUMP_INTO;
            } else {
                flags[index] &= ~JUMP_INTO;
            }
            double h = heuristic(x, y, z, goalX, goalY, goalZ);
            open.add(new Frontier(index, tentative + h, tentative, h));
        }

        private NavPathResult reconstruct(int startIndex, int goalIndex) {
            List<NavPathNode> path = new ArrayList<>();
            int current = goalIndex;
            int guard = 0;
            while (current != -1) {
                path.add(new NavPathNode(
                        xOf(world, current),
                        yOf(world, current),
                        zOf(world, current),
                        (flags[current] & JUMP_INTO) != 0));
                if (current == startIndex) {
                    break;
                }
                current = parent[current];
                guard++;
                if (guard > MAX_NODES + 1) {
                    return NavPathResult.failure("no_path", "path_reconstruction_failed");
                }
            }
            if (current != startIndex) {
                return NavPathResult.failure("no_path", "path_reconstruction_failed");
            }
            Collections.reverse(path);
            if (path.size() > MAX_PATH) {
                return NavPathResult.failure("no_path", "path_too_long");
            }
            return NavPathResult.success(smoothPath(world, path));
        }
    }

    private record Frontier(int node, double f, double g, double h) implements Comparable<Frontier> {
        @Override
        public int compareTo(Frontier other) {
            int byF = Double.compare(f, other.f);
            if (byF != 0) {
                return byF;
            }
            int byH = Double.compare(h, other.h);
            if (byH != 0) {
                return byH;
            }
            return Integer.compare(node, other.node);
        }
    }
}
