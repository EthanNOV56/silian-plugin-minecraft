package dev.silian.client;

/** Pure follower math: world direction -> local impulses, arrival and jump gates. */
final class NavigationMovement {
    static final double ARRIVAL_DISTANCE = 1.5;
    static final double INTERMEDIATE_VERTICAL = 0.6;
    static final double FINAL_VERTICAL = 1.0;
    /**
     * Pickup/climb targets must actually reach the target block's foot level.
     * 0.6 still accepts a slab/stairs offset but rejects a one-block-high rim.
     */
    static final double EXACT_FINAL_VERTICAL = 0.6;
    /** Precise arrivals (pickup/climb) must reach the stand, not 1.5 off. */
    static final double EXACT_ARRIVAL_DISTANCE = 0.75;
    static final double TREE_ARRIVAL_HORIZONTAL = 2.0;
    static final double TREE_ARRIVAL_VERTICAL = 1.5;
    /**
     * Historical off-path floor, measured to the next waypoint. v1 routes are
     * string-pulled, so the bare next-node distance is not the route distance:
     * after consuming a smoothed node the player may sit up to
     * {@link #ARRIVAL_DISTANCE} behind it. The effective budget is
     * {@link #offPathThreshold(NavPathNode, NavPathNode)}; the floor keeps the
     * pre-fix tolerance for ordinary one-step edges.
     */
    static final double OFF_PATH_DISTANCE = 6.0;
    /** Latency/steering slack added on top of the body half-width. */
    static final double OFF_PATH_BODY_MARGIN = 0.2;
    /**
     * A smoothed segment can span four diagonal A* cells (5.657 blocks). The
     * body is 0.6 wide and lag/steering needs another 0.2, so the segment
     * allowance is half-width + 0.2.
     */
    static final double OFF_PATH_SEGMENT_MARGIN =
            NavPlayerState.HALF_WIDTH + OFF_PATH_BODY_MARGIN;
    /** Float tolerance for the vanilla one-block step limit. */
    static final double STEP_EPSILON = 1.0e-6;
    /** Aim at the future eye position of the waypoint's foot block. */
    static final double WAYPOINT_LOOK_HEIGHT = 1.6;
    /** Bounded jump budget per navigation; stairs/terraces can need several. */
    static final int MAX_JUMPS = 12;
    /** A same-level jump node is a gap landing two or more blocks away. */
    static final double GAP_JUMP_MIN_DISTANCE = 1.2;
    static final double GAP_JUMP_MAX_DISTANCE = 2.35;
    static final double SAME_LEVEL_JUMP_TOLERANCE = 0.35;
    /**
     * Vanilla can gain at most one block with a single jump. 1.1 looked
     * tolerant but a player standing at a non-integer foot height (e.g.
     * 105.9) then treats a two-block ledge at y=107 (rise 1.1) as reachable
     * and retries an impossible jump until navigation reports stuck.
     */
    static final double MAX_STEP_UP = 1.0;

    private NavigationMovement() {}

    static NavProjection project(double dx, double dz, float yaw) {
        double length = Math.sqrt(dx * dx + dz * dz);
        if (length < 1.0e-6) {
            return new NavProjection(0.0F, 0.0F);
        }
        double nx = dx / length;
        double nz = dz / length;
        double radians = Math.toRadians(yaw);
        double sin = Math.sin(radians);
        double cos = Math.cos(radians);
        double forward = nx * -sin + nz * cos;
        double left = nx * cos + nz * sin;
        return new NavProjection(clamp(forward), clamp(left));
    }

    static double horizontalDistance(NavPlayerState player, NavPathNode node) {
        double dx = node.x() + 0.5 - player.x();
        double dz = node.z() + 0.5 - player.z();
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** N1 tree targets are satisfied near the trunk/stand, without stepping exactly onto it. */
    static boolean nearTreeTarget(NavPlayerState player, TreeTarget target) {
        if (target == null || !"tree".equals(target.kind())) {
            return false;
        }
        return nearBlock(player, target.standX(), target.standY(), target.standZ())
                || nearBlock(player, target.trunkX(), target.trunkY(), target.trunkZ());
    }

    private static boolean nearBlock(NavPlayerState player, int x, int y, int z) {
        double dx = x + 0.5 - player.x();
        double dz = z + 0.5 - player.z();
        double horizontal = Math.sqrt(dx * dx + dz * dz);
        return horizontal <= TREE_ARRIVAL_HORIZONTAL
                && Math.abs(player.y() - y) <= TREE_ARRIVAL_VERTICAL;
    }

    static boolean atWaypoint(NavPlayerState player, NavPathNode node, boolean finalWaypoint) {
        return atWaypoint(player, node, null, finalWaypoint, false);
    }

    static boolean atWaypoint(
            NavPlayerState player,
            NavPathNode node,
            boolean finalWaypoint,
            boolean exactFinalY) {
        return atWaypoint(player, node, null, finalWaypoint, exactFinalY);
    }

    /**
     * Arrival gate with the previous route node for the vertical-move
     * exceptions. A level waypoint is only consumed while the feet have
     * ground/water/climbable support: an airborne y that happens to be inside
     * the 0.6 tolerance (the 2026-11-12 10:35 log: y=105.797 while the route
     * still had y=106 and y=107) must not advance the route. Explicit
     * jump/fall waypoints may complete in the air once the feet reached the
     * landing level, so parkour, drops and water descents keep progressing.
     */
    static boolean atWaypoint(
            NavPlayerState player,
            NavPathNode node,
            NavPathNode previous,
            boolean finalWaypoint,
            boolean exactFinalY) {
        if (node.jump() && player.y() < node.y() - 0.1) {
            return false;
        }
        double dx = node.x() + 0.5 - player.x();
        double dz = node.z() + 0.5 - player.z();
        double arrival = finalWaypoint && exactFinalY
                ? EXACT_ARRIVAL_DISTANCE
                : ARRIVAL_DISTANCE;
        if (Math.sqrt(dx * dx + dz * dz) > arrival) {
            return false;
        }
        double tolerance;
        if (finalWaypoint) {
            tolerance = exactFinalY ? EXACT_FINAL_VERTICAL : FINAL_VERTICAL;
        } else {
            tolerance = INTERMEDIATE_VERTICAL;
        }
        if (Math.abs(player.y() - node.y()) > tolerance) {
            return false;
        }
        return canConsumeWaypoint(player, node, previous);
    }

    /**
     * Support/jump/fall gate. Airborne support facts do not exist in the old
     * {@link NavPlayerState} constructors, so the default is "no support"
     * (fail closed) and the live adapter supplies water/climbable.
     */
    private static boolean canConsumeWaypoint(
            NavPlayerState player, NavPathNode node, NavPathNode previous) {
        if (player.hasArrivalSupport()) {
            return true;
        }
        if (node.jump() && player.y() >= node.y() - 0.1) {
            // Jump landing (step-up, gap or parkour): the feet reached the
            // landing level; the next tick's step gate waits for ground.
            return true;
        }
        return previous != null
                && node.y() < previous.y()
                && player.y() >= node.y() - 0.1;
    }

    static boolean shouldJump(
            NavPlayerState player, NavPathNode node, boolean onGround, int cooldown, int jumpsUsed) {
        return node.jump()
                && onGround
                && cooldown <= 0
                && jumpsUsed < MAX_JUMPS
                && player.y() < node.y() - 0.1
                // A single vanilla jump cannot gain more than one block. If the
                // player fell or missed the landing, do not retry an impossible
                // +2 jump forever.
                && node.y() - player.y() <= MAX_STEP_UP
                && horizontalDistance(player, node) <= ARRIVAL_DISTANCE;
    }

    /**
     * Same-level gap jump: the planner marks the landing cell with jump=true.
     * The follower must launch from the launch block, before the normal 1.5
     * arrival gate would consider the player already there.
     */
    static boolean shouldGapJump(
            NavPlayerState player, NavPathNode node, boolean onGround, int cooldown, int jumpsUsed) {
        if (!node.jump() || !onGround || cooldown > 0 || jumpsUsed >= MAX_JUMPS) {
            return false;
        }
        if (Math.abs(player.y() - node.y()) > SAME_LEVEL_JUMP_TOLERANCE) {
            return false;
        }
        double distance = horizontalDistance(player, node);
        return distance >= GAP_JUMP_MIN_DISTANCE && distance <= GAP_JUMP_MAX_DISTANCE;
    }

    /**
     * Last-resort step-up assist: when the body is pressed against a block and
     * the current/next path point is one level up, jump instead of waiting for
     * the planner jump gate to fire at exactly 1.5 blocks. The jump budget and
     * cooldown keep this bounded. A same-level waypoint must not trigger a
     * collision jump, and a two-block ledge (+1.1 from a non-integer foot
     * height) is not a step-up.
     */
    static boolean shouldAssistJump(
            NavPlayerState player,
            NavPathNode node,
            boolean onGround,
            int cooldown,
            int jumpsUsed,
            boolean horizontalCollision) {
        if (!horizontalCollision || !onGround || cooldown > 0 || jumpsUsed >= MAX_JUMPS) {
            return false;
        }
        double rise = node.y() - player.y();
        if (rise <= 0.01 || rise > MAX_STEP_UP) {
            return false;
        }
        return horizontalDistance(player, node) <= 4.0;
    }

    static boolean offPath(NavPlayerState player, NavPathNode node) {
        return offPath(player, null, node);
    }

    private static double horizontalDistance(NavPathNode from, NavPathNode to) {
        double dx = to.x() - from.x();
        double dz = to.z() - from.z();
        return Math.sqrt(dx * dx + dz * dz);
    }

    /**
     * Off-path check for a string-pulled route. The next node may be several
     * cells away (up to four diagonal cells = 5.657 blocks) and the player may
     * have consumed the previous node while still inside its 1.5 arrival
     * radius. The budget is therefore:
     *
     * <pre>
     * max(6.0, previous-to-node distance + arrival 1.5 + body/lag 0.5)
     * </pre>
     *
     * which is at most 7.657 for a production-smoothed segment. A fixed 6.0
     * falsely reported the 6.6-6.75 distances seen on 2026-11-12 (and again
     * at 22:11 the day before).
     */
    static boolean offPath(
            NavPlayerState player, NavPathNode previous, NavPathNode node) {
        return horizontalDistance(player, node) > offPathThreshold(previous, node);
    }

    static double offPathThreshold(NavPathNode previous, NavPathNode node) {
        if (previous == null || node == null) {
            return OFF_PATH_DISTANCE;
        }
        double segment = horizontalDistance(previous, node);
        return Math.max(
                OFF_PATH_DISTANCE,
                segment + ARRIVAL_DISTANCE + OFF_PATH_SEGMENT_MARGIN);
    }

    /**
     * A path node more than one block above the supported feet cannot be
     * reached by a vanilla single jump. v1 reports this as
     * {@code step_too_high} instead of retrying an impossible two-block jump;
     * two-block traversal is v2.
     *
     * <p>The comparison is only meaningful while the feet are on the ground.
     * A mid-jump y=105.797 towards a y=107 node is not a 1.203-block ledge; the
     * controller waits for the landing (which may be y=106, a legal 1.0 step).
     * Water and ladders are excluded by the same on-ground gate because they
     * can rise without a ground jump.
     */
    static boolean stepTooHigh(NavPlayerState player, NavPathNode node) {
        return node != null
                && player.onGround()
                && node.y() - player.y() > MAX_STEP_UP + STEP_EPSILON;
    }

    private static float clamp(double value) {
        if (value > 1.0) {
            return 1.0F;
        }
        if (value < -1.0) {
            return -1.0F;
        }
        return (float) value;
    }

    record NavProjection(float forward, float left) {}
}
