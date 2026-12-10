package dev.silian.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Pure "stand near a dropped item" search. Unlike block targets, a drop can be
 * picked up from a stand that is on the drop's own block, so the radius is the
 * only reachability limit here. The closest stand to the drop wins; distance to
 * the player is only a tie-breaker.
 */
final class GatherPickupPlanner {
    static final int STAND_RADIUS = 3;
    static final int STAND_BELOW = 2;
    static final int STAND_ABOVE = 2;

    private GatherPickupPlanner() {}

    static NavPoint bestStand(
            NavWorldSnapshot world,
            NavPlayerState player,
            double dropX,
            double dropY,
            double dropZ,
            double pickupRadius) {
        List<NavPoint> stands = bestStands(
                world, player, dropX, dropY, dropZ, pickupRadius, 1);
        return stands.isEmpty() ? null : stands.get(0);
    }

    /**
     * Return all safe stands within the radius, nearest to the drop first.
     * Callers can try the next stand when a navigation attempt fails; a single
     * inaccessible hole floor must not make an otherwise reachable drop fail.
     */
    static List<NavPoint> bestStands(
            NavWorldSnapshot world,
            NavPlayerState player,
            double dropX,
            double dropY,
            double dropZ,
            double pickupRadius,
            int limit) {
        return bestStands(
                world, player, dropX, dropY, dropZ, pickupRadius, limit, true);
    }

    /**
     * @param requirePickupReach when true only stands whose inflated player box
     *     intersects the item box are returned; when false the same radius is an
     *     approach-only bound (used to walk closer before retrying).
     */
    static List<NavPoint> bestStands(
            NavWorldSnapshot world,
            NavPlayerState player,
            double dropX,
            double dropY,
            double dropZ,
            double pickupRadius,
            int limit,
            boolean requirePickupReach) {
        if (world == null
                || player == null
                || !Double.isFinite(pickupRadius)
                || pickupRadius < 0.0
                || limit <= 0) {
            return List.of();
        }
        int centerX = floor(dropX);
        int centerY = floor(dropY);
        int centerZ = floor(dropZ);
        List<ScoredStand> scored = new ArrayList<>();
        for (int dx = -STAND_RADIUS; dx <= STAND_RADIUS; dx++) {
            for (int dz = -STAND_RADIUS; dz <= STAND_RADIUS; dz++) {
                for (int dy = -STAND_BELOW; dy <= STAND_ABOVE; dy++) {
                    int x = centerX + dx;
                    int y = centerY + dy;
                    int z = centerZ + dz;
                    if (!NavGeometry.isStandable(world, x, y, z)) {
                        continue;
                    }
                    double ddx = x + 0.5 - dropX;
                    double ddy = y - dropY;
                    double ddz = z + 0.5 - dropZ;
                    double dropDistance = Math.sqrt(ddx * ddx + ddy * ddy + ddz * ddz);
                    if (dropDistance > pickupRadius) {
                        continue;
                    }
                    if (requirePickupReach
                            && !GatherPickupReach.standCanPickup(
                                    x, y, z, dropX, dropY, dropZ)) {
                        continue;
                    }
                    double playerDistance = NavGeometry.distanceSq(
                            player, new NavPoint(x, y, z));
                    scored.add(new ScoredStand(
                            new NavPoint(x, y, z), dropDistance, playerDistance));
                }
            }
        }
        scored.sort(Comparator
                .comparingDouble(ScoredStand::dropDistance)
                .thenComparingDouble(ScoredStand::playerDistance)
                .thenComparingInt(stand -> stand.point().x())
                .thenComparingInt(stand -> stand.point().y())
                .thenComparingInt(stand -> stand.point().z()));
        List<NavPoint> result = new ArrayList<>();
        for (ScoredStand stand : scored) {
            result.add(stand.point());
            if (result.size() >= limit) {
                break;
            }
        }
        return List.copyOf(result);
    }

    private record ScoredStand(
            NavPoint point, double dropDistance, double playerDistance) {}

    private static int floor(double value) {
        return (int) Math.floor(value);
    }
}
