package dev.silian.client;

import com.google.gson.JsonObject;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Finds one visible tree in the captured snapshot. Bounded to the snapshot and
 * max_distance; no world access happens here.
 *
 * <p>Tree geometry follows the FallingTree/TreeChop rules rather than a plain
 * cardinal flood fill:
 *
 * <ul>
 *   <li>{@link TreeRules#DEFAULTS 26-neighbour} log cluster from each candidate,
 *       same log block id unless {@code allowMixedLogs};</li>
 *   <li>player-placed logs (when the snapshot can attribute one) are skipped;</li>
 *   <li>{@code maxScanSize}/{@code maxSize} overruns abort with {@code too_large};</li>
 *   <li>at least one leaf in the six neighbours of a top log (persistent leaves
 *       countable per rule), leaves reached through the connected-leaf graph up
 *       to {@code maxLeafDistanceFromLog};</li>
 *   <li>a passable one-block gap is bridged when a log sits two blocks above or
 *       below another log of the same cluster.</li>
 * </ul>
 *
 * <p>FOV, occlusion, stand candidates and target scoring are deliberately
 * unchanged from the previous finder; only cluster/validate geometry moved.
 */
final class LandmarkFinder {
    private static final double HORIZONTAL_FOV = 35.0;
    private static final double VERTICAL_FOV = 25.0;
    private static final int LOG_Y_RADIUS = 16;
    private static final int MAX_DDA_STEPS = 256;

    private static final int[][] SIX_DIRECTIONS = {
        {0, 1, 0}, {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}
    };

    private static final Comparator<Pos> POS_ORDER = Comparator
            .comparingInt(Pos::y)
            .thenComparingInt(Pos::x)
            .thenComparingInt(Pos::z);

    private LandmarkFinder() {}

    static TreeSearchResult findTree(NavSnapshot snapshot, int maxDistance) {
        return findTree(snapshot, maxDistance, NavigationDiagnostics.NONE, TreeRules.DEFAULTS);
    }

    static TreeSearchResult findTree(
            NavSnapshot snapshot, int maxDistance, NavigationDiagnostics diagnostics) {
        return findTree(snapshot, maxDistance, diagnostics, TreeRules.DEFAULTS);
    }

    static TreeSearchResult findTree(
            NavSnapshot snapshot,
            int maxDistance,
            NavigationDiagnostics diagnostics,
            TreeRules rules) {
        NavigationDiagnostics sink = diagnostics == null ? NavigationDiagnostics.NONE : diagnostics;
        NavWorldSnapshot world = snapshot.world();
        NavPlayerState player = snapshot.player();
        int eyeBlockY = (int) Math.floor(player.eyeY());
        int maxDistanceSq = maxDistance * maxDistance;
        List<Pos> logs = new ArrayList<>();
        int logBlocks = 0;
        int leafBlocks = 0;
        int logIdMismatch = 0;
        int leafIdMismatch = 0;
        List<String> mismatchSamples = new ArrayList<>();

        for (int y = world.minY(); y <= world.maxY(); y++) {
            for (int x = world.minX(); x <= world.maxX(); x++) {
                for (int z = world.minZ(); z <= world.maxZ(); z++) {
                    NavBlockKind kind = world.kindAt(x, y, z);
                    String id = world.idAt(x, y, z);
                    if (kind.isLog()) {
                        logBlocks++;
                    }
                    if (kind.isLeaves()) {
                        leafBlocks++;
                    }
                    if (NavBlockId.isLog(id) && !kind.isLog()) {
                        logIdMismatch++;
                        addSample(mismatchSamples, id);
                    }
                    if (NavBlockId.isLeaves(id) && !kind.isLeaves()) {
                        leafIdMismatch++;
                        addSample(mismatchSamples, id);
                    }
                    if (!kind.isLog() || y < eyeBlockY - LOG_Y_RADIUS || y > eyeBlockY + LOG_Y_RADIUS) {
                        continue;
                    }
                    double dx = x + 0.5 - player.x();
                    double dz = z + 0.5 - player.z();
                    if (dx * dx + dz * dz > maxDistanceSq) {
                        continue;
                    }
                    logs.add(new Pos(x, y, z));
                }
            }
        }

        logs.sort(POS_ORDER);
        Map<Pos, CandidateLog> candidates = new HashMap<>();
        int playerPlacedTotal = 0;
        for (Pos pos : logs) {
            boolean playerPlaced = hasFlag(world, pos, NavCellFlags.PLAYER_PLACED_LOG);
            if (playerPlaced) {
                playerPlacedTotal++;
            }
            candidates.put(
                    pos,
                    new CandidateLog(world.idAt(pos.x(), pos.y(), pos.z()), playerPlaced));
        }
        int naturalLogCount = logs.size() - playerPlacedTotal;

        JsonObject summary = baseDetails(snapshot, maxDistance);
        summary.addProperty("summary", true);
        summary.addProperty("log_blocks", logBlocks);
        summary.addProperty("leaf_blocks", leafBlocks);
        summary.addProperty("log_id_mismatch", logIdMismatch);
        summary.addProperty("leaf_id_mismatch", leafIdMismatch);
        summary.addProperty("mismatch_samples", String.join(",", mismatchSamples));
        summary.addProperty("log_count_in_range", logs.size());
        summary.addProperty("player_placed_skipped", playerPlacedTotal);
        summary.addProperty("allow_mixed_logs", rules.allowMixedLogs());
        summary.addProperty("max_scan_size", rules.maxScanSize());
        summary.addProperty("max_size", rules.maxSize());
        summary.addProperty("max_leaf_distance_from_log", rules.maxLeafDistanceFromLog());
        summary.addProperty("include_persistent_leaves", rules.includePersistentLeaves());
        summary.addProperty("minimum_leaves_around_top_log", rules.minimumLeavesAroundTopLog());
        summary.addProperty("bridge_two_above", rules.bridgeTwoAbove());

        if (logs.isEmpty() || naturalLogCount == 0) {
            summary.addProperty("cluster_count", 0);
            summary.addProperty("species_mismatch", 0);
            summary.addProperty("persistent_leaves", 0);
            summary.addProperty("bridge", 0);
            summary.addProperty("tree_too_large", 0);
            summary.addProperty("result", "no_tree_in_range");
            record(sink, summary);
            return TreeSearchResult.failure("no_tree_in_range");
        }

        List<Cluster> clusters = cluster(world, candidates, logs, rules);
        summary.addProperty("cluster_count", clusters.size());

        boolean sawTall = false;
        boolean sawCanopy = false;
        boolean sawStand = false;
        boolean sawFov = false;
        boolean sawOcclusion = false;
        boolean sawTooLarge = false;
        boolean sawSpeciesMismatch = false;
        int speciesMismatchTotal = 0;
        int persistentLeavesTotal = 0;
        int bridgeTotal = 0;
        int tooLargeTotal = 0;
        TreeTarget best = null;
        double bestScore = Double.POSITIVE_INFINITY;

        for (int clusterIndex = 0; clusterIndex < clusters.size(); clusterIndex++) {
            Cluster cluster = clusters.get(clusterIndex);
            List<Pos> clusterLogs = cluster.logs();
            Set<Pos> clusterSet = new HashSet<>(clusterLogs);
            int minY = Integer.MAX_VALUE;
            int maxY = Integer.MIN_VALUE;
            for (Pos pos : clusterLogs) {
                minY = Math.min(minY, pos.y());
                maxY = Math.max(maxY, pos.y());
            }
            int height = maxY - minY + 1;
            int baseY = minY;
            CanopyScan canopy = scanCanopy(world, clusterLogs, maxY, rules);
            List<Pos> bases = clusterLogs.stream()
                    .filter(pos -> pos.y() == baseY)
                    .sorted(Comparator
                            .comparingDouble((Pos pos) -> horizontalDistanceSq(player, pos))
                            .thenComparing(POS_ORDER))
                    .toList();

            JsonObject details = baseDetails(snapshot, maxDistance);
            details.addProperty("cluster_index", clusterIndex);
            details.addProperty("block_id", world.idAt(
                    clusterLogs.get(0).x(), clusterLogs.get(0).y(), clusterLogs.get(0).z()));
            details.addProperty("log_blocks", clusterLogs.size());
            details.addProperty("min_y", minY);
            details.addProperty("max_y", maxY);
            details.addProperty("height", height);
            details.addProperty("leaves", canopy.countedLeaves());
            details.addProperty("top_leaves", canopy.topLeaves());
            details.addProperty("persistent_leaves", canopy.persistentLeaves());
            details.addProperty("include_persistent_leaves", rules.includePersistentLeaves());
            details.addProperty("bridge", cluster.bridgeCount());
            details.addProperty("species_mismatch", cluster.speciesMismatchCount());
            details.addProperty("player_placed", cluster.playerPlacedSkipped());
            details.addProperty("scan_size", canopy.treeParts());
            details.addProperty("base_x", bases.get(0).x());
            details.addProperty("base_y", bases.get(0).y());
            details.addProperty("base_z", bases.get(0).z());
            double[] firstBaseAngles = angleTo(player, bases.get(0));
            details.addProperty("base_yaw_delta", firstBaseAngles[0]);
            details.addProperty("base_pitch_delta", firstBaseAngles[1]);

            speciesMismatchTotal += cluster.speciesMismatchCount();
            persistentLeavesTotal += canopy.persistentLeaves();
            bridgeTotal += cluster.bridgeCount();
            sawSpeciesMismatch |= cluster.speciesMismatchCount() > 0;

            if (clusterLogs.size() > rules.maxSize()) {
                details.addProperty("tree_too_large", true);
                details.addProperty("rejection", "too_large");
                details.addProperty("too_large_reason", "max_size");
                sawTooLarge = true;
                tooLargeTotal++;
                record(sink, details);
                continue;
            }
            if (canopy.treeParts() > rules.maxScanSize()) {
                details.addProperty("tree_too_large", true);
                details.addProperty("rejection", "too_large");
                details.addProperty("too_large_reason", "max_scan_size");
                sawTooLarge = true;
                tooLargeTotal++;
                record(sink, details);
                continue;
            }
            if (height < rules.minHeight()) {
                details.addProperty("rejection", "tree_too_short");
                record(sink, details);
                continue;
            }
            sawTall = true;
            if (canopy.topLeaves() < rules.minimumLeavesAroundTopLog()) {
                details.addProperty("rejection", "tree_without_canopy");
                record(sink, details);
                continue;
            }
            sawCanopy = true;

            boolean clusterStand = false;
            boolean clusterFov = false;
            boolean clusterVisible = false;
            double clusterBest = Double.POSITIVE_INFINITY;
            TreeTarget clusterTarget = null;
            Pos clusterStandPos = null;
            Aim clusterAim = bestAim(world, clusterLogs, clusterSet, player);

            for (Pos base : bases) {
                Pos stand = bestStand(world, player, base);
                if (stand == null) {
                    continue;
                }
                clusterStand = true;
                if (clusterStandPos == null) {
                    clusterStandPos = stand;
                }
                if (clusterAim == null || !clusterAim.inFov()) {
                    continue;
                }
                clusterFov = true;
                if (!clusterAim.visible()) {
                    continue;
                }
                clusterVisible = true;

                double distance = baseDistance(player, base);
                double angleScore = clusterAim.angleScore();
                double score = angleScore
                        + (maxDistance == 0 ? 0.0 : distance / (maxDistance * 2.0))
                        + Math.abs(base.y() + 0.5 - player.eyeY()) / 16.0 * 0.25;
                if (score < clusterBest) {
                    clusterBest = score;
                    clusterTarget = new TreeTarget(
                            "tree",
                            base.x(),
                            base.y(),
                            base.z(),
                            stand.x(),
                            stand.y(),
                            stand.z(),
                            world.idAt(base.x(), base.y(), base.z()),
                            distance,
                            clusterAim.yawDelta());
                }
            }

            sawStand |= clusterStand;
            sawFov |= clusterFov;
            sawOcclusion |= clusterVisible;

            if (clusterTarget != null && clusterBest < bestScore) {
                bestScore = clusterBest;
                best = clusterTarget;
                details.addProperty("selected", true);
            } else if (clusterTarget != null) {
                details.addProperty("not_selected", true);
            } else if (!clusterStand) {
                details.addProperty("rejection", "no_standable_side");
            } else if (!clusterFov) {
                details.addProperty("rejection", "tree_out_of_fov");
            } else if (!clusterVisible) {
                details.addProperty("rejection", "tree_occluded");
            } else {
                details.addProperty("rejection", "no_visible_tree");
            }
            if (clusterStandPos != null) {
                details.addProperty("stand_x", clusterStandPos.x());
                details.addProperty("stand_y", clusterStandPos.y());
                details.addProperty("stand_z", clusterStandPos.z());
            }
            if (clusterAim != null) {
                details.addProperty("aim_x", clusterAim.pos().x());
                details.addProperty("aim_y", clusterAim.pos().y());
                details.addProperty("aim_z", clusterAim.pos().z());
                details.addProperty("aim_yaw_delta", clusterAim.yawDelta());
                details.addProperty("aim_pitch_delta", clusterAim.pitchDelta());
                details.addProperty("aim_in_fov", clusterAim.inFov());
                details.addProperty("aim_visible", clusterAim.visible());
            }
            record(sink, details);
        }

        summary.addProperty("species_mismatch", speciesMismatchTotal);
        summary.addProperty("persistent_leaves", persistentLeavesTotal);
        summary.addProperty("bridge", bridgeTotal);
        summary.addProperty("tree_too_large", tooLargeTotal);

        String error;
        if (best != null) {
            error = null;
        } else if (!sawTall && sawTooLarge) {
            error = "too_large";
        } else if (!sawTall && sawSpeciesMismatch) {
            error = "species_mismatch";
        } else if (!sawTall) {
            error = "tree_too_short";
        } else if (!sawCanopy && sawTooLarge) {
            error = "too_large";
        } else if (!sawCanopy) {
            error = "tree_without_canopy";
        } else if (!sawStand) {
            error = "no_standable_side";
        } else if (!sawFov) {
            error = "tree_out_of_fov";
        } else if (!sawOcclusion) {
            error = "tree_occluded";
        } else if (sawTooLarge) {
            error = "too_large";
        } else {
            error = "no_visible_tree";
        }
        summary.addProperty("result", error == null ? "found" : error);
        if (best != null) {
            summary.addProperty("target_x", best.trunkX());
            summary.addProperty("target_y", best.trunkY());
            summary.addProperty("target_z", best.trunkZ());
            summary.addProperty("target_angle", best.angle());
        }
        record(sink, summary);
        return error == null ? TreeSearchResult.success(best) : TreeSearchResult.failure(error);
    }

    /**
     * 26-neighbour flood fill with the FallingTree same-species rule and the
     * passable vertical-gap bridge. Cluster membership is independent of scan
     * order, so v1 and v2 always see the same target for one snapshot.
     */
    private static List<Cluster> cluster(
            NavWorldSnapshot world,
            Map<Pos, CandidateLog> candidates,
            List<Pos> orderedLogs,
            TreeRules rules) {
        Set<Pos> remaining = new HashSet<>();
        for (Pos pos : orderedLogs) {
            if (!candidates.get(pos).playerPlaced()) {
                remaining.add(pos);
            }
        }
        List<Cluster> clusters = new ArrayList<>();
        for (Pos start : orderedLogs) {
            if (!remaining.remove(start)) {
                continue;
            }
            clusters.add(flood(world, start, candidates, remaining, rules));
        }
        return clusters;
    }

    private static Cluster flood(
            NavWorldSnapshot world,
            Pos start,
            Map<Pos, CandidateLog> candidates,
            Set<Pos> remaining,
            TreeRules rules) {
        List<Pos> ordered = new ArrayList<>();
        Set<Pos> logs = new HashSet<>();
        Deque<Pos> queue = new ArrayDeque<>();
        Set<Pos> bridges = new HashSet<>();
        Set<Pos> playerPlaced = new HashSet<>();
        Set<Pos> speciesMismatch = new HashSet<>();
        String species = candidates.get(start).blockId();
        logs.add(start);
        ordered.add(start);
        queue.addLast(start);

        while (!queue.isEmpty()) {
            Pos current = queue.removeFirst();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dy = -1; dy <= 1; dy++) {
                    for (int dz = -1; dz <= 1; dz++) {
                        if (dx == 0 && dy == 0 && dz == 0) {
                            continue;
                        }
                        Pos next = new Pos(current.x() + dx, current.y() + dy, current.z() + dz);
                        CandidateLog neighbor = candidates.get(next);
                        if (neighbor == null || logs.contains(next)) {
                            continue;
                        }
                        if (neighbor.playerPlaced()) {
                            playerPlaced.add(next);
                            continue;
                        }
                        if (!rules.allowMixedLogs() && !Objects.equals(species, neighbor.blockId())) {
                            speciesMismatch.add(next);
                            continue;
                        }
                        if (!remaining.remove(next)) {
                            continue;
                        }
                        logs.add(next);
                        ordered.add(next);
                        queue.addLast(next);
                    }
                }
            }
            if (rules.bridgeTwoAbove()) {
                addBridge(world, current, 2, species, candidates, remaining, logs, ordered, queue,
                        bridges, playerPlaced, speciesMismatch, rules);
                addBridge(world, current, -2, species, candidates, remaining, logs, ordered, queue,
                        bridges, playerPlaced, speciesMismatch, rules);
            }
        }

        ordered.sort(POS_ORDER);
        return new Cluster(List.copyOf(ordered), bridges.size(), speciesMismatch.size(),
                playerPlaced.size());
    }

    /**
     * Connects a same-species log one block further than the 26-neighbour
     * search can reach when the cell in between is passable. The downward
     * direction keeps the relation symmetric; otherwise a cluster started at
     * the higher log would miss the lower one.
     */
    private static void addBridge(
            NavWorldSnapshot world,
            Pos current,
            int deltaY,
            String species,
            Map<Pos, CandidateLog> candidates,
            Set<Pos> remaining,
            Set<Pos> logs,
            List<Pos> ordered,
            Deque<Pos> queue,
            Set<Pos> bridges,
            Set<Pos> playerPlaced,
            Set<Pos> speciesMismatch,
            TreeRules rules) {
        int targetY = current.y() + deltaY;
        Pos target = new Pos(current.x(), targetY, current.z());
        CandidateLog candidate = candidates.get(target);
        if (candidate == null || logs.contains(target)) {
            return;
        }
        if (candidate.playerPlaced()) {
            playerPlaced.add(target);
            return;
        }
        if (!rules.allowMixedLogs() && !Objects.equals(species, candidate.blockId())) {
            speciesMismatch.add(target);
            return;
        }
        int middleY = current.y() + deltaY / 2;
        if (!world.kindAt(current.x(), middleY, current.z()).isPassable()) {
            return;
        }
        if (!remaining.remove(target)) {
            return;
        }
        logs.add(target);
        ordered.add(target);
        queue.addLast(target);
        bridges.add(new Pos(current.x(), Math.min(current.y(), targetY), current.z()));
    }

    private static boolean hasFlag(NavWorldSnapshot world, Pos pos, int flag) {
        return (world.flagsAt(pos.x(), pos.y(), pos.z()) & flag) != 0;
    }

    private static CanopyScan scanCanopy(
            NavWorldSnapshot world, List<Pos> logs, int topY, TreeRules rules) {
        int maxLeafDistance = rules.maxLeafDistanceFromLog();
        if (maxLeafDistance < 1) {
            int top = 0;
            return new CanopyScan(0, top, 0, logs.size());
        }
        Map<Pos, Integer> distances = new HashMap<>();
        Deque<Pos> queue = new ArrayDeque<>();
        for (Pos log : logs) {
            for (int[] direction : SIX_DIRECTIONS) {
                Pos leaf = new Pos(
                        log.x() + direction[0], log.y() + direction[1], log.z() + direction[2]);
                if (!world.kindAt(leaf.x(), leaf.y(), leaf.z()).isLeaves()) {
                    continue;
                }
                if (distances.putIfAbsent(leaf, 1) == null) {
                    queue.addLast(leaf);
                }
            }
        }

        int countedLeaves = 0;
        int persistentLeaves = 0;
        while (!queue.isEmpty()) {
            Pos leaf = queue.removeFirst();
            int distance = distances.get(leaf);
            boolean persistentLeaf = hasFlag(world, leaf, NavCellFlags.PERSISTENT_LEAVES);
            if (persistentLeaf) {
                persistentLeaves++;
            }
            if (!persistentLeaf || rules.includePersistentLeaves()) {
                countedLeaves++;
            }
            if (distance >= maxLeafDistance) {
                continue;
            }
            for (int[] direction : SIX_DIRECTIONS) {
                Pos next = new Pos(
                        leaf.x() + direction[0], leaf.y() + direction[1], leaf.z() + direction[2]);
                if (!world.kindAt(next.x(), next.y(), next.z()).isLeaves()) {
                    continue;
                }
                if (distances.putIfAbsent(next, distance + 1) == null) {
                    queue.addLast(next);
                }
            }
        }

        Set<Pos> topLeaves = new LinkedHashSet<>();
        for (Pos log : logs) {
            if (log.y() != topY) {
                continue;
            }
            for (int[] direction : SIX_DIRECTIONS) {
                Pos leaf = new Pos(
                        log.x() + direction[0], log.y() + direction[1], log.z() + direction[2]);
                if (!distances.containsKey(leaf)) {
                    continue;
                }
                if (!rules.includePersistentLeaves()
                        && hasFlag(world, leaf, NavCellFlags.PERSISTENT_LEAVES)) {
                    continue;
                }
                topLeaves.add(leaf);
            }
        }
        return new CanopyScan(
                countedLeaves, topLeaves.size(), persistentLeaves, logs.size() + distances.size());
    }

    private static Pos bestStand(NavWorldSnapshot world, NavPlayerState player, Pos base) {
        Pos best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        int[][] directions = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        for (int offset : new int[] {0, 1, -1}) {
            for (int[] direction : directions) {
                int x = base.x() + direction[0];
                int z = base.z() + direction[1];
                int y = base.y() + offset;
                if (!NavGeometry.isStandable(world, x, y, z)) {
                    continue;
                }
                double score = horizontalDistanceSq(player, new Pos(x, y, z)) + Math.abs(offset) * 0.25;
                if (score < bestScore) {
                    bestScore = score;
                    best = new Pos(x, y, z);
                }
            }
        }
        return best;
    }

    private static Aim bestAim(
            NavWorldSnapshot world,
            List<Pos> cluster,
            Set<Pos> clusterSet,
            NavPlayerState player) {
        Aim bestVisible = null;
        Aim bestInFov = null;
        Aim bestAny = null;
        for (Pos pos : cluster) {
            double[] angles = angleTo(player, pos);
            Aim candidate = new Aim(
                    pos,
                    angles[0],
                    angles[1],
                    angles[0] <= HORIZONTAL_FOV && angles[1] <= VERTICAL_FOV,
                    false);
            if (bestAny == null || candidate.angleScore() < bestAny.angleScore()) {
                bestAny = candidate;
            }
            if (!candidate.inFov()) {
                continue;
            }
            boolean visible = isVisible(world, clusterSet, player, pos);
            Aim fovCandidate = new Aim(
                    pos, angles[0], angles[1], true, visible);
            if (bestInFov == null || fovCandidate.angleScore() < bestInFov.angleScore()) {
                bestInFov = fovCandidate;
            }
            if (visible && (bestVisible == null
                    || fovCandidate.angleScore() < bestVisible.angleScore())) {
                bestVisible = fovCandidate;
            }
        }
        if (bestVisible != null) {
            return bestVisible;
        }
        return bestInFov != null ? bestInFov : bestAny;
    }

    private static boolean isVisible(
            NavWorldSnapshot world, Set<Pos> cluster, NavPlayerState player, Pos target) {
        double startX = player.x();
        double startY = player.eyeY();
        double startZ = player.z();
        int x = (int) Math.floor(startX);
        int y = (int) Math.floor(startY);
        int z = (int) Math.floor(startZ);
        int tx = target.x();
        int ty = target.y();
        int tz = target.z();
        double dx = tx + 0.5 - startX;
        double dy = ty + 0.5 - startY;
        double dz = tz + 0.5 - startZ;

        int stepX = Integer.signum(tx - x);
        int stepY = Integer.signum(ty - y);
        int stepZ = Integer.signum(tz - z);
        double tDeltaX = stepX == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dx);
        double tDeltaY = stepY == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dy);
        double tDeltaZ = stepZ == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dz);
        double tMaxX = stepX == 0 ? Double.POSITIVE_INFINITY
                : (stepX > 0 ? (x + 1 - startX) / dx : (startX - x) / -dx);
        double tMaxY = stepY == 0 ? Double.POSITIVE_INFINITY
                : (stepY > 0 ? (y + 1 - startY) / dy : (startY - y) / -dy);
        double tMaxZ = stepZ == 0 ? Double.POSITIVE_INFINITY
                : (stepZ > 0 ? (z + 1 - startZ) / dz : (startZ - z) / -dz);

        boolean first = true;
        for (int step = 0; step < MAX_DDA_STEPS; step++) {
            if (x == tx && y == ty && z == tz) {
                return true;
            }
            if (!first) {
                NavBlockKind kind = world.kindAt(x, y, z);
                if (kind == NavBlockKind.UNLOADED) {
                    return false;
                }
                if (kind == NavBlockKind.LOG && cluster.contains(new Pos(x, y, z))) {
                    // The target tree's own logs are transparent for this test.
                } else if (kind == NavBlockKind.LEAVES) {
                    // Leaves may hide the trunk; they do not invalidate the target.
                } else if (kind.isOpaque()) {
                    return false;
                }
            }
            first = false;
            double next = Math.min(tMaxX, Math.min(tMaxY, tMaxZ));
            if (next > 1.0 || !Double.isFinite(next)) {
                return false;
            }
            if (next == tMaxX) {
                x += stepX;
                tMaxX += tDeltaX;
            } else if (next == tMaxY) {
                y += stepY;
                tMaxY += tDeltaY;
            } else {
                z += stepZ;
                tMaxZ += tDeltaZ;
            }
        }
        return false;
    }

    private static double[] angleTo(NavPlayerState player, Pos pos) {
        double dx = pos.x() + 0.5 - player.x();
        double dy = pos.y() + 0.5 - player.eyeY();
        double dz = pos.z() + 0.5 - player.z();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        double desiredYaw = Math.toDegrees(Math.atan2(-dx, dz));
        double desiredPitch = Math.toDegrees(-Math.atan2(dy, horizontal));
        return new double[] {
            Math.abs(wrapDegrees(desiredYaw - player.yaw())),
            Math.abs(wrapDegrees(desiredPitch - player.pitch()))
        };
    }

    private static double baseDistance(NavPlayerState player, Pos base) {
        double dx = base.x() + 0.5 - player.x();
        double dy = base.y() + 0.5 - player.eyeY();
        double dz = base.z() + 0.5 - player.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double horizontalDistanceSq(NavPlayerState player, Pos pos) {
        double dx = pos.x() + 0.5 - player.x();
        double dz = pos.z() + 0.5 - player.z();
        return dx * dx + dz * dz;
    }

    private static double wrapDegrees(double value) {
        double result = value % 360.0;
        if (result >= 180.0) {
            result -= 360.0;
        }
        if (result < -180.0) {
            result += 360.0;
        }
        return result;
    }

    private static JsonObject baseDetails(NavSnapshot snapshot, int maxDistance) {
        NavPlayerState player = snapshot.player();
        JsonObject details = new JsonObject();
        details.addProperty("max_distance", maxDistance);
        details.addProperty("snapshot_min_y", snapshot.world().minY());
        details.addProperty("snapshot_max_y", snapshot.world().maxY());
        details.addProperty("player_x", player.x());
        details.addProperty("player_y", player.y());
        details.addProperty("player_z", player.z());
        details.addProperty("player_yaw", player.yaw());
        details.addProperty("player_pitch", player.pitch());
        details.addProperty("eye_y", player.eyeY());
        return details;
    }

    private static void addSample(List<String> samples, String id) {
        if (id != null && samples.size() < 5 && !samples.contains(id)) {
            samples.add(id);
        }
    }

    private static void record(NavigationDiagnostics diagnostics, JsonObject details) {
        try {
            diagnostics.record(null, "navigation_landmark", details);
        } catch (Throwable ignored) {
            // Diagnostics must never break navigation.
        }
    }

    private record Pos(int x, int y, int z) {}

    private record CandidateLog(String blockId, boolean playerPlaced) {}

    private record Cluster(
            List<Pos> logs,
            int bridgeCount,
            int speciesMismatchCount,
            int playerPlacedSkipped) {}

    private record CanopyScan(
            int countedLeaves, int topLeaves, int persistentLeaves, int treeParts) {}

    private record Aim(Pos pos, double yawDelta, double pitchDelta, boolean inFov, boolean visible) {
        double angleScore() {
            return (yawDelta / HORIZONTAL_FOV + pitchDelta / VERTICAL_FOV) * 0.5;
        }
    }

    record TreeSearchResult(TreeTarget target, String error) {
        static TreeSearchResult success(TreeTarget target) {
            return new TreeSearchResult(target, null);
        }

        static TreeSearchResult failure(String error) {
            return new TreeSearchResult(null, error);
        }
    }
}
