package dev.silian.client;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

/**
 * Nearest natural-tree finder for offline PerceptionReplay fixtures only.
 * The dedicated gather RPC was retired; this is test-scope diagnostic code and
 * is not part of the production JAR. There is no FOV/LOS gate here: gather may
 * approach a tree behind the player. Naturalness is deliberately
 * conservative: non-stripped log/stem/hyphae ids and a nearby
 * leaf canopy. A single connected log is accepted when the canopy is present;
 * some brushland/bush trees have exactly one wood block and were previously
 * rejected as "isolated logs".
 */
final class GatherTreeFinder {
    static final int MAX_LOGS_PER_TREE = 128;
    private static final int CANOPY_RADIUS = 5;
    private static final int CANOPY_Y_BELOW = 2;
    private static final int CANOPY_Y_ABOVE = 6;
    private static final int MIN_LEAVES = 4;
    /** Some small trees have a single log; require the leaf canopy instead. */
    private static final int MIN_LOGS = 1;
    private static final int MIN_TRUNK_HEIGHT = 1;

    private GatherTreeFinder() {}

    static Result find(NavSnapshot snapshot, int maxDistance) {
        NavWorldSnapshot world = snapshot.world();
        NavPlayerState player = snapshot.player();
        int maxDistanceSq = maxDistance * maxDistance;
        Map<String, List<Pos>> byId = new HashMap<>();
        for (int y = world.minY(); y <= world.maxY(); y++) {
            for (int x = world.minX(); x <= world.maxX(); x++) {
                for (int z = world.minZ(); z <= world.maxZ(); z++) {
                    if (!world.kindAt(x, y, z).isLog()) {
                        continue;
                    }
                    String id = world.idAt(x, y, z);
                    if (!isNaturalLog(id)) {
                        continue;
                    }
                    double dx = x + 0.5 - player.x();
                    double dz = z + 0.5 - player.z();
                    if (dx * dx + dz * dz > maxDistanceSq) {
                        continue;
                    }
                    byId.computeIfAbsent(id, ignored -> new ArrayList<>()).add(new Pos(x, y, z));
                }
            }
        }

        List<GatherTree> trees = new ArrayList<>();
        for (Map.Entry<String, List<Pos>> entry : byId.entrySet()) {
            List<Pos> logs = entry.getValue();
            Set<Pos> remaining = new HashSet<>(logs);
            for (Pos start : logs) {
                if (!remaining.remove(start)) {
                    continue;
                }
                Set<Pos> cluster = new HashSet<>();
                Queue<Pos> queue = new ArrayDeque<>();
                queue.add(start);
                cluster.add(start);
                while (!queue.isEmpty()) {
                    Pos current = queue.remove();
                    for (int dx = -1; dx <= 1; dx++) {
                        for (int dy = -1; dy <= 1; dy++) {
                            for (int dz = -1; dz <= 1; dz++) {
                                if (Math.abs(dx) + Math.abs(dy) + Math.abs(dz) != 1) {
                                    continue;
                                }
                                Pos next = new Pos(current.x() + dx, current.y() + dy, current.z() + dz);
                                if (remaining.remove(next)) {
                                    cluster.add(next);
                                    queue.add(next);
                                }
                            }
                        }
                    }
                }
                if (cluster.size() < MIN_LOGS || cluster.size() > MAX_LOGS_PER_TREE) {
                    continue;
                }
                int minY = Integer.MAX_VALUE;
                for (Pos pos : cluster) {
                    minY = Math.min(minY, pos.y());
                }
                int maxY = Integer.MIN_VALUE;
                for (Pos pos : cluster) {
                    maxY = Math.max(maxY, pos.y());
                }
                if (maxY - minY + 1 < MIN_TRUNK_HEIGHT) {
                    continue;
                }
                if (countLeaves(world, cluster, minY, maxY) < MIN_LEAVES) {
                    continue;
                }
                int baseY = minY;
                List<Pos> bases = cluster.stream()
                        .filter(pos -> pos.y() == baseY)
                        .sorted(Comparator.comparingDouble(pos -> horizontalDistanceSq(player, pos)))
                        .toList();
                Pos base = bases.get(0);
                Pos stand = bestStand(world, player, base);
                if (stand == null) {
                    continue;
                }
                List<GatherBlock> gatherLogs = cluster.stream()
                        .map(pos -> new GatherBlock(pos.x(), pos.y(), pos.z()))
                        .sorted(Comparator.comparingInt(GatherBlock::y)
                                .thenComparingDouble(log -> log.distanceTo(player)))
                        .toList();
                List<GatherBlock> gatherLeaves = leavesAround(world, cluster).stream()
                        .sorted(Comparator.comparingDouble(leaf -> leaf.distanceTo(player)))
                        .toList();
                double distance = Math.sqrt(horizontalDistanceSq(player, base));
                trees.add(new GatherTree(
                        entry.getKey(),
                        gatherLogs,
                        gatherLeaves,
                        base.x(),
                        base.y(),
                        base.z(),
                        stand.x(),
                        stand.y(),
                        stand.z(),
                        distance));
            }
        }
        trees.sort(Comparator.comparingDouble(GatherTree::distance));
        if (trees.isEmpty()) {
            return Result.failure("no_natural_tree");
        }
        return Result.success(trees);
    }

    static boolean isNaturalLog(String id) {
        if (id == null) {
            return false;
        }
        String normalized = id.toLowerCase(java.util.Locale.ROOT);
        String path = normalized.substring(normalized.indexOf(':') + 1);
        if (path.contains("stripped_") || path.endsWith("_wood")) {
            return false;
        }
        return path.endsWith("_log") || path.endsWith("_stem") || path.endsWith("_hyphae");
    }

    private static int countLeaves(NavWorldSnapshot world, Set<Pos> cluster, int minY, int maxY) {
        int minX = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (Pos pos : cluster) {
            minX = Math.min(minX, pos.x());
            maxX = Math.max(maxX, pos.x());
            minZ = Math.min(minZ, pos.z());
            maxZ = Math.max(maxZ, pos.z());
        }
        int count = 0;
        for (int y = Math.max(world.minY(), minY - CANOPY_Y_BELOW);
                y <= Math.min(world.maxY(), maxY + CANOPY_Y_ABOVE);
                y++) {
            for (int x = Math.max(world.minX(), minX - CANOPY_RADIUS);
                    x <= Math.min(world.maxX(), maxX + CANOPY_RADIUS);
                    x++) {
                for (int z = Math.max(world.minZ(), minZ - CANOPY_RADIUS);
                        z <= Math.min(world.maxZ(), maxZ + CANOPY_RADIUS);
                        z++) {
                    if (world.kindAt(x, y, z).isLeaves()) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    /**
     * Leaves adjacent to the trunk. For a single-log bush tree the log can be
     * fully wrapped in leaves; the controller clears these leaves before it
     * tries to break the log, otherwise the server-side target can be blocked.
     */
    private static Set<GatherBlock> leavesAround(NavWorldSnapshot world, Set<Pos> cluster) {
        Set<GatherBlock> leaves = new HashSet<>();
        for (Pos pos : cluster) {
            for (int[] offset : new int[][] {
                {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
            }) {
                int x = pos.x() + offset[0];
                int y = pos.y() + offset[1];
                int z = pos.z() + offset[2];
                if (world.kindAt(x, y, z).isLeaves()) {
                    leaves.add(new GatherBlock(x, y, z));
                }
            }
        }
        return leaves;
    }

    private static Pos bestStand(NavWorldSnapshot world, NavPlayerState player, Pos base) {
        Pos best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        // A small tree can be fully wrapped in leaves, so the only safe stand
        // may be a couple of blocks outside the canopy.  Search a bounded ring
        // and keep the stand within interaction reach of the trunk.
        for (int dx = -3; dx <= 3; dx++) {
            for (int dz = -3; dz <= 3; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                for (int offset : new int[] {0, 1, -1, 2}) {
                    int x = base.x() + dx;
                    int y = base.y() + offset;
                    int z = base.z() + dz;
                    if (!NavGeometry.isStandable(world, x, y, z)) {
                        continue;
                    }
                    NavPlayerState standing = new NavPlayerState(
                            x + 0.5, y, z + 0.5, 0.0F, 0.0F, true, x, y, z);
                    if (GatherPlanner.reachDistance(standing, new GatherBlock(base.x(), base.y(), base.z()))
                            > 4.0) {
                        continue;
                    }
                    double score = horizontalDistanceSq(player, new Pos(x, y, z))
                            + Math.abs(offset) * 0.25
                            + (Math.abs(dx) + Math.abs(dz)) * 0.01;
                    if (score < bestScore) {
                        bestScore = score;
                        best = new Pos(x, y, z);
                    }
                }
            }
        }
        return best;
    }

    private static double horizontalDistanceSq(NavPlayerState player, Pos pos) {
        double dx = pos.x() + 0.5 - player.x();
        double dz = pos.z() + 0.5 - player.z();
        return dx * dx + dz * dz;
    }

    private record Pos(int x, int y, int z) {}

    record Result(List<GatherTree> trees, String error) {
        static Result success(List<GatherTree> trees) {
            return new Result(List.copyOf(trees), null);
        }

        static Result failure(String error) {
            return new Result(List.of(), error);
        }
    }
}
