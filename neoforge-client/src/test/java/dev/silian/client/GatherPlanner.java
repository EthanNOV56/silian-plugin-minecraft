package dev.silian.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Pure test-scope reach/reposition/order rules for historical gather fixtures. */
final class GatherPlanner {
    private GatherPlanner() {}

    static boolean canReach(NavPlayerState player, GatherBlock log, double reach) {
        return reachDistance(player, log) <= reach;
    }

    /** Eye-to-block-AABB distance, shared by reach checks and stand scoring. */
    static double reachDistance(NavPlayerState player, GatherBlock log) {
        double eyeX = player.x();
        double eyeY = player.eyeY();
        double eyeZ = player.z();
        double minX = log.x();
        double maxX = log.x() + 1.0;
        double minY = log.y();
        double maxY = log.y() + 1.0;
        double minZ = log.z();
        double maxZ = log.z() + 1.0;
        double dx = Math.max(minX - eyeX, Math.max(0.0, eyeX - maxX));
        double dy = Math.max(minY - eyeY, Math.max(0.0, eyeY - maxY));
        double dz = Math.max(minZ - eyeZ, Math.max(0.0, eyeZ - maxZ));
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    static List<GatherBlock> reachable(
            GatherTree tree, Set<GatherBlock> chopped, NavPlayerState player, double reach) {
        List<GatherBlock> result = new ArrayList<>();
        for (GatherBlock log : tree.logs()) {
            if (!chopped.contains(log) && canReach(player, log, reach)) {
                result.add(log);
            }
        }
        result.sort(Comparator.comparingInt(GatherBlock::y)
                .thenComparingDouble(log -> log.distanceTo(player)));
        return result;
    }

    static List<GatherBlock> remaining(GatherTree tree, Set<GatherBlock> chopped) {
        List<GatherBlock> result = new ArrayList<>();
        for (GatherBlock log : tree.logs()) {
            if (!chopped.contains(log)) {
                result.add(log);
            }
        }
        result.sort(Comparator.comparingInt(GatherBlock::y)
                .thenComparingInt(GatherBlock::x)
                .thenComparingInt(GatherBlock::z));
        return result;
    }

    static List<NavPoint> standCandidates(
            NavWorldSnapshot world, List<GatherBlock> remaining, NavPlayerState player, int limit) {
        List<NavPoint> candidates = new ArrayList<>();
        Set<NavPoint> seen = new HashSet<>();
        for (GatherBlock log : remaining) {
            for (int offset : new int[] {0, 1, -1}) {
                for (int[] direction : new int[][] {{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
                    int x = log.x() + direction[0];
                    int y = log.y() + offset;
                    int z = log.z() + direction[1];
                    if (!NavGeometry.isStandable(world, x, y, z)) {
                        continue;
                    }
                    NavPoint point = new NavPoint(x, y, z);
                    if (seen.add(point)) {
                        candidates.add(point);
                    }
                }
            }
        }
        candidates.sort(Comparator.comparingDouble(point -> NavGeometry.distanceSq(player, point)));
        return candidates.size() > limit ? candidates.subList(0, limit) : candidates;
    }
}
