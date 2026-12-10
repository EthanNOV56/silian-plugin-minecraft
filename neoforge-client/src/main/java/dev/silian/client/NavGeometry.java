package dev.silian.client;

/** Pure standability/safety rules shared by landmark finding and A*. */
final class NavGeometry {
    private NavGeometry() {}

    /**
     * Start-only tolerance for standing at the edge of a slab/stairs/other
     * non-full obstacle. Mid-path nodes still require isStandable/full-block
     * ground; this only validates the captured start position.
     */
    static boolean isSafeStart(NavBlockView world, NavPlayerState player, int x, int y, int z) {
        return startFailureReason(world, player, x, y, z) == null;
    }

    /** Null when safe; start_not_standable/start_unsafe otherwise. */
    static String startFailureReason(NavBlockView world, NavPlayerState player, int x, int y, int z) {
        if (!world.isWithin(x, y, z) || !world.isWithin(x, y + 1, z)) {
            return "start_not_standable";
        }
        NavBlockKind foot = world.kindAt(x, y, z);
        NavBlockKind head = world.kindAt(x, y + 1, z);
        NavBlockKind below = world.kindAt(x, y - 1, z);
        if (foot == NavBlockKind.UNLOADED
                || head == NavBlockKind.UNLOADED
                || below == NavBlockKind.UNLOADED) {
            return "start_not_standable";
        }
        if (foot.isDangerous()
                || head.isDangerous()
                || below.isDangerous()
                || dangerAdjacent(world, x, y, z)) {
            return "start_unsafe";
        }
        if (!player.onGround()) {
            return "start_not_standable";
        }
        if (!head.isPassable()) {
            return "start_not_standable";
        }
        if (foot.isPassable()) {
            return hasStartSupport(world, x, y, z) ? null : "start_not_standable";
        }
        if (foot == NavBlockKind.OBSTACLE) {
            // Slab/stairs/carpet-style support. It must still have something
            // non-air below it; there is no teleport recovery.
            return (below == NavBlockKind.AIR || below == NavBlockKind.PASSABLE)
                    ? "start_not_standable"
                    : null;
        }
        return "start_not_standable";
    }

    /**
     * Whether the start position is carried by ground beneath its 3x3 footprint.
     * A player standing on the edge of a slab/stairs can have air in the block
     * directly under their centre while the AABB rests on an adjacent block at
     * the same y-1 layer, so the centre is included and the four cardinal and
     * four diagonal neighbours are scanned too. Only full blocks (SOLID) and
     * non-full collision shapes (OBSTACLE) support the player; air, leaves,
     * liquids, fire and unloaded cells do not.
     */
    static boolean hasStartSupport(NavBlockView world, int x, int y, int z) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                NavBlockKind below = world.kindAt(x + dx, y - 1, z + dz);
                if (below == NavBlockKind.SOLID || below == NavBlockKind.OBSTACLE) {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean isStandable(NavBlockView world, int x, int y, int z) {
        if (!world.isWithin(x, y, z) || !world.isWithin(x, y + 1, z)) {
            return false;
        }
        if (!world.kindAt(x, y - 1, z).isGround()) {
            return false;
        }
        if (!world.kindAt(x, y, z).isPassable() || !world.kindAt(x, y + 1, z).isPassable()) {
            return false;
        }
        return !dangerAdjacent(world, x, y, z);
    }

    static boolean dangerAdjacent(NavBlockView world, int x, int y, int z) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                NavBlockKind foot = world.kindAt(x + dx, y, z + dz);
                NavBlockKind head = world.kindAt(x + dx, y + 1, z + dz);
                if (foot == NavBlockKind.UNLOADED
                        || head == NavBlockKind.UNLOADED
                        || foot.isDangerous()
                        || head.isDangerous()) {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean isDangerous(NavBlockView world, int x, int y, int z) {
        return world.kindAt(x, y, z).isDangerous();
    }

    /** Squared distance from the player position to a stand block centre. */
    static double distanceSq(NavPlayerState player, NavPoint point) {
        double dx = point.x() + 0.5 - player.x();
        double dy = point.y() - player.y();
        double dz = point.z() + 0.5 - player.z();
        return dx * dx + dy * dy + dz * dz;
    }

    static boolean canJumpUp(NavBlockView world, int fromX, int fromY, int fromZ, int toX, int toY, int toZ) {
        if (toY != fromY + 1 || !isStandable(world, toX, toY, toZ)) {
            return false;
        }
        return world.kindAt(fromX, fromY + 2, fromZ).isPassable()
                && world.kindAt(toX, toY + 2, toZ).isPassable();
    }
}
