package dev.silian.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.Direction;

/**
 * Pure finder for exposed mining targets, retained only for offline
 * PerceptionReplay fixtures after the mine RPC retirement. This is test-scope
 * diagnostic code and is not part of the production JAR. A target must have at
 * least one open face (no x-ray through solid rock), passable space above and
 * solid ground below so the player can collect the drop, not be flooded by
 * water/lava/fire next to it, and have a safe stand from which the block is
 * comfortably within interaction reach (with a precise-arrival margin).
 *
 * <p>Exposed coal up to {@link #MAX_TARGET_BELOW_FEET} blocks below the player's
 * feet is allowed when it has a side-exposed face; a deeper block exposed only
 * from above would just deepen a hole and is rejected. The column directly
 * under the player is always excluded. Each target carries ordered safe stands
 * so the controller can try the next one when the first navigation fails.
 */
final class MineTargetFinder {
    static final int MAX_TARGETS = 32;
    /** Reserve for the controller's precise final arrival (~0.75 blocks). */
    static final double STAND_REACH_MARGIN = 0.8;
    static final int MAX_STANDS = 4;
    /** Exposed side targets this far below the feet are still worth walking to. */
    static final int MAX_TARGET_BELOW_FEET = 3;
    private static final int STAND_RADIUS = 3;
    private static final int STAND_BELOW = 4;
    private static final int STAND_ABOVE = 2;

    private MineTargetFinder() {}

    static Result find(NavSnapshot snapshot, MineSpec spec, double reach) {
        NavWorldSnapshot world = snapshot.world();
        NavPlayerState player = snapshot.player();
        int maxDistanceSq = spec.maxDistance() * spec.maxDistance();
        List<MineTarget> targets = new ArrayList<>();
        int visible = 0;
        int safe = 0;
        int withFace = 0;
        int withStand = 0;
        for (int y = world.minY(); y <= world.maxY(); y++) {
            for (int x = world.minX(); x <= world.maxX(); x++) {
                for (int z = world.minZ(); z <= world.maxZ(); z++) {
                    String id = world.idAt(x, y, z);
                    if (!spec.kind().matchesBlockId(id)) {
                        continue;
                    }
                    double dx = x + 0.5 - player.x();
                    double dz = z + 0.5 - player.z();
                    if (dx * dx + dz * dz > maxDistanceSq) {
                        continue;
                    }
                    if (!GatherVisibility.isExposed(world, x, y, z)) {
                        continue;
                    }
                    visible++;
                    if (!safeToMine(world, player, x, y, z)) {
                        continue;
                    }
                    safe++;
                    GatherBlock block = new GatherBlock(x, y, z);
                    Direction face = bestFace(world, player, block);
                    if (face == null) {
                        continue;
                    }
                    withFace++;
                    List<NavPoint> stands = bestStands(
                            world,
                            player,
                            block,
                            reach,
                            y >= player.footY() - 1);
                    if (stands.isEmpty()) {
                        continue;
                    }
                    withStand++;
                    targets.add(new MineTarget(
                            block,
                            face,
                            stands,
                            surfaceStand(world, player, block, stands.get(0)),
                            Math.sqrt(dx * dx + dz * dz)));
                }
            }
        }
        targets.sort(Comparator.comparingDouble(MineTarget::distance)
                .thenComparingInt(target -> target.block().y()));
        if (targets.size() > MAX_TARGETS) {
            targets = new ArrayList<>(targets.subList(0, MAX_TARGETS));
        }
        if (targets.isEmpty()) {
            return new Result(
                    List.of(),
                    visible,
                    safe,
                    withFace,
                    withStand,
                    visible == 0 ? "no_visible_target" : "no_reachable_target");
        }
        return new Result(
                List.copyOf(targets), visible, safe, withFace, withStand, null);
    }

    private static boolean safeToMine(NavWorldSnapshot world, NavPlayerState player, int x, int y, int z) {
        // Exposed side targets below the player are legitimately reachable from a
        // lower stand; a target exposed only from above would just deepen a hole.
        if (y < player.footY() - MAX_TARGET_BELOW_FEET) {
            return false;
        }
        if (y < player.footY() - 1 && !hasSideExposedFace(world, x, y, z)) {
            return false;
        }
        // Never mine the block the player is standing on; that removes the floor.
        if (y < player.footY() && x == player.footX() && z == player.footZ()) {
            return false;
        }
        // Mining into a one-block pocket or over a hole makes the drop
        // uncollectable even when the block itself is exposed. Leaves above a
        // target are allowed: they are not a floor and can be cleared.
        NavBlockKind head = world.kindAt(x, y + 1, z);
        if (head != NavBlockKind.AIR
                && head != NavBlockKind.PASSABLE
                && head != NavBlockKind.LEAVES) {
            return false;
        }
        NavBlockKind floor = world.kindAt(x, y - 1, z);
        if (floor != NavBlockKind.SOLID && floor != NavBlockKind.OBSTACLE) {
            return false;
        }
        for (Direction direction : Direction.values()) {
            NavBlockKind kind = world.kindAt(
                    x + direction.getStepX(),
                    y + direction.getStepY(),
                    z + direction.getStepZ());
            if (kind == NavBlockKind.WATER
                    || kind == NavBlockKind.WATER_SOLID
                    || kind == NavBlockKind.LAVA
                    || kind == NavBlockKind.FIRE) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasSideExposedFace(
            NavWorldSnapshot world, int x, int y, int z) {
        for (Direction direction : GatherVisibility.exposedFaces(world, x, y, z)) {
            if (direction.getStepY() == 0) {
                return true;
            }
        }
        return false;
    }

    private static Direction bestFace(NavWorldSnapshot world, NavPlayerState player, GatherBlock block) {
        Direction best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (Direction direction : GatherVisibility.exposedFaces(
                world, block.x(), block.y(), block.z())) {
            double dx = block.x() + 0.5 + direction.getStepX() * 0.5 - player.x();
            double dy = block.y() + 0.5 + direction.getStepY() * 0.5 - player.eyeY();
            double dz = block.z() + 0.5 + direction.getStepZ() * 0.5 - player.z();
            double distance = dx * dx + dy * dy + dz * dz;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = direction;
            }
        }
        return best;
    }

    private static List<NavPoint> bestStands(
            NavWorldSnapshot world,
            NavPlayerState player,
            GatherBlock block,
            double reach,
            boolean allowTopStand) {
        List<ScoredStand> adjacent = collectStands(world, player, block, reach, false);
        if (!adjacent.isEmpty()) {
            List<NavPoint> result = new ArrayList<>(adjacent.size());
            for (ScoredStand stand : adjacent) {
                result.add(stand.point());
                if (result.size() >= MAX_STANDS) {
                    break;
                }
            }
            return List.copyOf(result);
        }
        // Standing directly on top of the target is a last resort; the caller
        // then has to climb back out after mining (the target becomes a hole).
        // For a target two or more blocks below the feet, a top stand would
        // leave a two-block hole that the +1-only follower cannot climb out of,
        // so only adjacent stands are accepted there.
        if (!allowTopStand) {
            return List.of();
        }
        List<ScoredStand> above = collectStands(world, player, block, reach, true);
        return above.isEmpty()
                ? List.of()
                : List.of(above.get(0).point());
    }

    private static List<ScoredStand> collectStands(
            NavWorldSnapshot world,
            NavPlayerState player,
            GatherBlock block,
            double reach,
            boolean allowDirectlyAbove) {
        List<ScoredStand> scored = new ArrayList<>();
        double reachLimit = Math.max(0.0, reach - STAND_REACH_MARGIN);
        Set<NavPoint> seen = new HashSet<>();
        for (int dx = -STAND_RADIUS; dx <= STAND_RADIUS; dx++) {
            for (int dz = -STAND_RADIUS; dz <= STAND_RADIUS; dz++) {
                for (int dy = -STAND_BELOW; dy <= STAND_ABOVE; dy++) {
                    int x = block.x() + dx;
                    int y = block.y() + dy;
                    int z = block.z() + dz;
                    boolean directlyAbove = x == block.x() && z == block.z() && y == block.y() + 1;
                    if (directlyAbove != allowDirectlyAbove) {
                        continue;
                    }
                    if (!NavGeometry.isStandable(world, x, y, z)) {
                        continue;
                    }
                    NavPoint point = new NavPoint(x, y, z);
                    if (!seen.add(point)) {
                        continue;
                    }
                    NavPlayerState standing = new NavPlayerState(
                            x + 0.5, y, z + 0.5, 0.0F, 0.0F, true, x, y, z);
                    if (!GatherPlanner.canReach(standing, block, reach)) {
                        continue;
                    }
                    double targetDistance = GatherPlanner.reachDistance(standing, block);
                    if (targetDistance > reachLimit) {
                        // Precise arrival still leaves a small offset; do not pick
                        // a stand that would land just outside interaction reach.
                        continue;
                    }
                    int yDistance = Math.abs(y - block.y());
                    double playerDistance = NavGeometry.distanceSq(player, point);
                    scored.add(new ScoredStand(
                            point, targetDistance, yDistance, playerDistance));
                }
            }
        }
        scored.sort(Comparator
                .comparingDouble(ScoredStand::targetDistance)
                .thenComparingInt(ScoredStand::yDistance)
                .thenComparingDouble(ScoredStand::playerDistance)
                .thenComparingInt(stand -> stand.point().x())
                .thenComparingInt(stand -> stand.point().y())
                .thenComparingInt(stand -> stand.point().z()));
        return scored;
    }

    /**
     * Where to climb back to after mining from directly on top of the target.
     * For an adjacent stand the stand itself is unaffected. For a top stand we
     * need another safe stand one block above the target; if none exists the
     * controller falls back to the player's pre-mine stand.
     */
    private static NavPoint surfaceStand(
            NavWorldSnapshot world, NavPlayerState player, GatherBlock block, NavPoint stand) {
        if (!isDirectlyAbove(block, stand)) {
            return stand;
        }
        NavPoint best = null;
        double bestTargetDistance = Double.POSITIVE_INFINITY;
        double bestPlayerDistance = Double.POSITIVE_INFINITY;
        int surfaceY = block.y() + 1;
        for (int dx = -STAND_RADIUS; dx <= STAND_RADIUS; dx++) {
            for (int dz = -STAND_RADIUS; dz <= STAND_RADIUS; dz++) {
                int x = block.x() + dx;
                int z = block.z() + dz;
                if (x == block.x() && z == block.z()) {
                    continue;
                }
                if (!NavGeometry.isStandable(world, x, surfaceY, z)) {
                    continue;
                }
                double targetDistance = Math.pow(x + 0.5 - (block.x() + 0.5), 2.0)
                        + Math.pow(z + 0.5 - (block.z() + 0.5), 2.0);
                double playerDistance = NavGeometry.distanceSq(player, new NavPoint(x, surfaceY, z));
                if (targetDistance < bestTargetDistance - 1.0E-9
                        || (Math.abs(targetDistance - bestTargetDistance) <= 1.0E-9
                                && playerDistance < bestPlayerDistance)) {
                    bestTargetDistance = targetDistance;
                    bestPlayerDistance = playerDistance;
                    best = new NavPoint(x, surfaceY, z);
                }
            }
        }
        return best;
    }

    private static boolean isDirectlyAbove(GatherBlock block, NavPoint stand) {
        return stand.x() == block.x()
                && stand.z() == block.z()
                && stand.y() == block.y() + 1;
    }

    private record ScoredStand(
            NavPoint point, double targetDistance, int yDistance, double playerDistance) {}

    /**
     * Aggregated scan result. {@code targets} are only candidates that passed
     * the visibility, safety, face and safe-stand checks; the finder does not
     * run A* and therefore does not guarantee that they are actionable.
     */
    record Result(
            List<MineTarget> targets,
            int visible,
            int safe,
            int withFace,
            int withStand,
            String error) {}
}
