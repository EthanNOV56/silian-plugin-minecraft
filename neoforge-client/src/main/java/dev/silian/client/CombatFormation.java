package dev.silian.client;

/**
 * Pure multi-threat formation for a ranged primary (for example a skeleton)
 * and one nearby non-creeper secondary (for example a zombie).
 *
 * <p>Two legal three-point lines are supported:
 *
 * <ul>
 *   <li>{@link Mode#FLANK}: zombie - skeleton - player. The player is on the
 *       far side of the primary, so the primary is between the two threats and
 *       the bot can pressure/kill it without the secondary body-blocking the
 *       swing. The path deliberately clears the secondary sideways before
 *       sprinting to the primary's back.
 *   <li>{@link Mode#SCREEN}: skeleton - zombie - player. The secondary is
 *       between the player and the primary, so its body is cover against the
 *       ranged primary; the bot keeps the three points nearly collinear and
 *       corrects laterally when the zombie drifts.
 * </ul>
 *
 * <p>{@link #select} returns an explicit {@link Mode} and {@link Decision}. A
 * legal, strictly collinear line is sticky: the mode is not flipped merely
 * because the other mode is a little closer. An L-shaped or pincered layout is
 * illegal; the decision reports it and steers out of it toward the nearest
 * legal mode. The controller still owns terrain, hazards, creeper and target
 * selection; this class only receives local facts (including the local hazard
 * probe) and never reads the world.
 */
final class CombatFormation {
    static final double SECONDARY_RANGE = 8.0;
    static final double MELEE_DESIRED_DISTANCE = 2.8;
    static final double RANGED_DESIRED_DISTANCE = 9.0;
    static final double KITE_RANGE = 8.0;
    static final double BLOCK_RADIUS = 1.2;
    static final double ARRIVE_RADIUS = 0.35;
    /** Three points within this angle of a straight line are legal. */
    static final double ALIGN_TOLERANCE_DEGREES = 20.0;
    /** Keep the previous mode unless the other correction is this much nearer. */
    static final double SWITCH_MARGIN = 1.5;
    /** Sideways clearance kept while passing a threat. */
    static final double SIDE_CLEARANCE = 1.4;
    /** Wider clearance before a flank sprint, so a chasing zombie cannot cut in. */
    static final double FLANK_CLEARANCE = 2.8;

    enum Mode {
        NONE,
        FLANK,
        SCREEN
    }

    record Output(
            float forward,
            float left,
            boolean backOff,
            boolean kite,
            boolean blocked,
            double desiredX,
            double desiredZ,
            boolean sprint,
            boolean detour,
            double waypointX,
            double waypointZ) {
        static final Output NONE =
                new Output(0.0F, 0.0F, false, false, false, 0.0, 0.0, false, false, 0.0, 0.0);

        /** Historical local-movement shape. */
        Output(
                float forward,
                float left,
                boolean backOff,
                boolean kite,
                boolean blocked,
                double desiredX,
                double desiredZ) {
            this(forward, left, backOff, kite, blocked, desiredX, desiredZ, false, false,
                    desiredX, desiredZ);
        }
    }

    /** Projection/angle facts behind a decision; kept package-private for tests. */
    record Geometry(
            double primaryLength,
            double secondaryLength,
            double angleDegrees,
            boolean aligned,
            boolean pincered,
            Order order) {}

    record Decision(
            Mode mode,
            Order order,
            boolean legal,
            boolean aligned,
            boolean lShape,
            boolean pincered,
            boolean switched,
            double angleDegrees,
            double correctionDistance,
            Output output) {
        static final Decision NONE = new Decision(
                Mode.NONE,
                Order.FREE,
                false,
                false,
                false,
                false,
                false,
                0.0,
                0.0,
                Output.NONE);

        boolean holdsLine() {
            return legal && aligned;
        }
    }

    private CombatFormation() {}

    /**
     * Existing flank steering used by the legacy spacing policy: the desired
     * point is {@code primary + normalize(primary - secondary) *
     * desiredDistance}, i.e. beyond the primary away from the secondary.
     */
    static Output decide(
            double primaryX,
            double primaryZ,
            double secondaryX,
            double secondaryZ,
            float yaw,
            double desiredDistance,
            boolean ranged) {
        double primaryDistance = Math.hypot(primaryX, primaryZ);
        if (primaryDistance < 1.0E-6) {
            return Output.NONE;
        }
        double secondaryDistance = Math.hypot(secondaryX, secondaryZ);
        double separationX = primaryX - secondaryX;
        double separationZ = primaryZ - secondaryZ;
        double separation = Math.hypot(separationX, separationZ);
        double dirX;
        double dirZ;
        if (separation > 1.0E-6) {
            dirX = separationX / separation;
            dirZ = separationZ / separation;
        } else {
            dirX = primaryX / primaryDistance;
            dirZ = primaryZ / primaryDistance;
        }
        double[] desired = desiredPoint(
                Mode.FLANK, primaryX, primaryZ, secondaryX, secondaryZ, desiredDistance);
        double desiredX = desired[0];
        double desiredZ = desired[1];
        double desiredLength = Math.hypot(desiredX, desiredZ);
        if (desiredLength < 1.0E-6) {
            return Output.NONE;
        }
        double moveX = desiredX / desiredLength;
        double moveZ = desiredZ / desiredLength;
        boolean blocked = secondaryDistance < BLOCK_RADIUS
                || blocksPath(primaryX, primaryZ, desiredX, desiredZ, secondaryX, secondaryZ);
        boolean kite = ranged && secondaryDistance < KITE_RANGE;
        boolean backOff = false;
        if (kite) {
            // Move directly away from the close secondary; add a small
            // tangential component so we do not back into a straight line.
            double awayX = -secondaryX / Math.max(1.0E-6, secondaryDistance);
            double awayZ = -secondaryZ / Math.max(1.0E-6, secondaryDistance);
            double tangent = 0.35;
            double cross = primaryX * secondaryZ - primaryZ * secondaryX;
            double side = cross >= 0.0 ? 1.0 : -1.0;
            moveX = awayX + (-awayZ) * tangent * side;
            moveZ = awayZ + awayX * tangent * side;
            double length = Math.hypot(moveX, moveZ);
            if (length > 1.0E-6) {
                moveX /= length;
                moveZ /= length;
            }
            backOff = true;
        } else if (blocked) {
            // Do not walk through the secondary. Face the desired side but
            // hold forward and side-step away from the blocker.
            double side = primaryX * secondaryZ - primaryZ * secondaryX >= 0.0 ? 1.0 : -1.0;
            moveX = -dirZ * side;
            moveZ = dirX * side;
            backOff = secondaryDistance < 2.0;
        } else if (desiredLength < ARRIVE_RADIUS) {
            return new Output(0.0F, 0.0F, false, false, blocked, desiredX, desiredZ);
        }
        double forward = -Math.sin(Math.toRadians(yaw)) * moveX
                + Math.cos(Math.toRadians(yaw)) * moveZ;
        double left = Math.cos(Math.toRadians(yaw)) * moveX
                + Math.sin(Math.toRadians(yaw)) * moveZ;
        return new Output(
                clamp(forward), clamp(left), backOff, kite, blocked, desiredX, desiredZ);
    }

    /**
     * Pure line-repair steering: walk an arc around the primary at roughly
     * {@code desiredDistance} until the player reaches the far side from the
     * secondary. The direct desired-point vector can pass through the primary
     * and melee knockback then keeps the player on the wrong side; an explicit
     * orbit lets the bot wait/side-step around instead of charging straight
     * through, without slowing the radial approach.
     */
    static Output orbitToLine(
            double primaryX,
            double primaryZ,
            double secondaryX,
            double secondaryZ,
            float yaw,
            double desiredDistance) {
        double primaryDistance = Math.hypot(primaryX, primaryZ);
        if (primaryDistance < 1.0E-6) {
            return Output.NONE;
        }
        double[] desired = desiredPoint(
                Mode.FLANK, primaryX, primaryZ, secondaryX, secondaryZ, desiredDistance);
        double desiredX = desired[0];
        double desiredZ = desired[1];
        // Vector from the primary to the player; the orbit target is
        // -primary + desired.
        double offsetX = -primaryX;
        double offsetZ = -primaryZ;
        double targetOffsetX = -primaryX + desiredX;
        double targetOffsetZ = -primaryZ + desiredZ;
        double cross = offsetX * targetOffsetZ - offsetZ * targetOffsetX;
        double dot = offsetX * targetOffsetX + offsetZ * targetOffsetZ;
        double offsetLength = Math.hypot(offsetX, offsetZ);
        double targetLength = Math.hypot(targetOffsetX, targetOffsetZ);
        double moveX = 0.0;
        double moveZ = 0.0;
        boolean aligned = offsetLength > 1.0E-6
                && targetLength > 1.0E-6
                && dot >= 0.95 * offsetLength * targetLength;
        if (!aligned && Math.abs(cross) > 1.0E-6) {
            // Counter-clockwise tangent around the primary: (pz, -px). Pick
            // the direction whose cross product turns toward the desired
            // offset, so this is the short way around.
            double side = cross >= 0.0 ? 1.0 : -1.0;
            moveX = primaryZ / primaryDistance * side;
            moveZ = -primaryX / primaryDistance * side;
        }
        double radial = primaryDistance - desiredDistance;
        if (radial > 0.15) {
            moveX += primaryX / primaryDistance;
            moveZ += primaryZ / primaryDistance;
        } else if (radial < -0.15) {
            moveX -= primaryX / primaryDistance;
            moveZ -= primaryZ / primaryDistance;
        }
        if (Math.abs(moveX) < 1.0E-6 && Math.abs(moveZ) < 1.0E-6) {
            return new Output(0.0F, 0.0F, false, false, false, desiredX, desiredZ);
        }
        double length = Math.hypot(moveX, moveZ);
        moveX /= length;
        moveZ /= length;
        double forward = -Math.sin(Math.toRadians(yaw)) * moveX
                + Math.cos(Math.toRadians(yaw)) * moveZ;
        double left = Math.cos(Math.toRadians(yaw)) * moveX
                + Math.sin(Math.toRadians(yaw)) * moveZ;
        return new Output(
                clamp(forward), clamp(left), false, false, false, desiredX, desiredZ);
    }

    /** Three-point line order of player, primary and secondary. */
    enum Order {
        /** zombie - skeleton - player: the primary is between. */
        ZOMBIE_SKELETON_PLAYER,
        /** skeleton - zombie - player: the secondary is between. */
        SKELETON_ZOMBIE_PLAYER,
        /** skeleton - player - zombie: the player is wedged between. */
        PLAYER_BETWEEN,
        /** Neither point is between the other two (off-axis, same side). */
        FREE
    }

    static Geometry geometry(
            double primaryX, double primaryZ, double secondaryX, double secondaryZ) {
        double primaryLength = Math.hypot(primaryX, primaryZ);
        double secondaryLength = Math.hypot(secondaryX, secondaryZ);
        if (primaryLength < 1.0E-6 || secondaryLength < 1.0E-6) {
            return new Geometry(
                    primaryLength, secondaryLength, 0.0, false, false, Order.FREE);
        }
        double cosine = (primaryX * secondaryX + primaryZ * secondaryZ)
                / (primaryLength * secondaryLength);
        double angle = Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, cosine))));
        boolean aligned = angle <= ALIGN_TOLERANCE_DEGREES;
        boolean pincered = cosine < -0.10;
        return new Geometry(
                primaryLength,
                secondaryLength,
                angle,
                aligned,
                pincered,
                order(primaryX, primaryZ, secondaryX, secondaryZ));
    }

    /**
     * Classifies the three-point order. {@code primary} is the skeleton-like
     * ranged primary, {@code secondary} the chasing zombie-like threat.
     * Pincered (the illegal player-between state) is any pair of threat vectors
     * more than ~96 degrees apart, so a slightly off-axis wedge is still
     * treated as the illegal state instead of being declared legal.
     */
    static Order order(
            double primaryX, double primaryZ, double secondaryX, double secondaryZ) {
        double primaryLength = Math.hypot(primaryX, primaryZ);
        double secondaryLength = Math.hypot(secondaryX, secondaryZ);
        if (primaryLength < 1.0E-6 || secondaryLength < 1.0E-6) {
            return Order.FREE;
        }
        double dot = primaryX * secondaryX + primaryZ * secondaryZ;
        if (dot < -0.10 * primaryLength * secondaryLength) {
            return Order.PLAYER_BETWEEN;
        }
        if (between(0.0, 0.0, primaryX, primaryZ, secondaryX, secondaryZ)) {
            return Order.ZOMBIE_SKELETON_PLAYER;
        }
        if (between(0.0, 0.0, secondaryX, secondaryZ, primaryX, primaryZ)) {
            return Order.SKELETON_ZOMBIE_PLAYER;
        }
        return Order.FREE;
    }

    /** True when point A lies on the segment from the player (origin) to B. */
    static boolean between(
            double playerX,
            double playerZ,
            double aX,
            double aZ,
            double bX,
            double bZ) {
        double pax = playerX - aX;
        double paz = playerZ - aZ;
        double bax = bX - aX;
        double baz = bZ - aZ;
        double dot = pax * bax + paz * baz;
        double pa = Math.hypot(pax, paz);
        double ba = Math.hypot(bax, baz);
        if (pa < 1.0E-6 || ba < 1.0E-6 || dot >= -0.05 * pa * ba) {
            return false;
        }
        double direct = Math.hypot(bX - playerX, bZ - playerZ);
        return pa + ba <= direct + 0.75;
    }

    /**
     * Explicit mode selection. {@code previous} is the mode held on the
     * previous tick; it makes a legal line and an ongoing correction sticky.
     * {@code pushPrimary} is true when the ranged primary is visible and still
     * far (the controller wants to keep advancing instead of trading with the
     * secondary); {@code forwardSafe}/{@code behindSafe} are the local hazard
     * probe facts standing in for future corridor data.
     */
    static Decision select(
            Mode previous,
            double primaryX,
            double primaryZ,
            double secondaryX,
            double secondaryZ,
            float yaw,
            double desiredDistance,
            boolean pushPrimary,
            boolean forwardSafe,
            boolean behindSafe) {
        return select(
                previous,
                primaryX,
                primaryZ,
                secondaryX,
                secondaryZ,
                yaw,
                desiredDistance,
                pushPrimary,
                forwardSafe,
                behindSafe,
                false);
    }

    /**
     * Screen-only selection used when the melee secondary became the primary
     * target (self-defence against the zombie while it body-blocks the
     * skeleton). The line must not turn into a flank run: the bot keeps the
     * zombie between itself and the skeleton while it attacks the zombie.
     */
    static Decision select(
            Mode previous,
            double primaryX,
            double primaryZ,
            double secondaryX,
            double secondaryZ,
            float yaw,
            double desiredDistance,
            boolean pushPrimary,
            boolean forwardSafe,
            boolean behindSafe,
            boolean screenOnly) {
        return select(
                previous,
                primaryX,
                primaryZ,
                secondaryX,
                secondaryZ,
                yaw,
                desiredDistance,
                pushPrimary,
                forwardSafe,
                behindSafe,
                screenOnly,
                FLANK_CLEARANCE,
                false);
    }

    static Decision select(
            Mode previous,
            double primaryX,
            double primaryZ,
            double secondaryX,
            double secondaryZ,
            float yaw,
            double desiredDistance,
            boolean pushPrimary,
            boolean forwardSafe,
            boolean behindSafe,
            boolean screenOnly,
            double flankClearance) {
        return select(
                previous,
                primaryX,
                primaryZ,
                secondaryX,
                secondaryZ,
                yaw,
                desiredDistance,
                pushPrimary,
                forwardSafe,
                behindSafe,
                screenOnly,
                flankClearance,
                false);
    }

    static Decision select(
            Mode previous,
            double primaryX,
            double primaryZ,
            double secondaryX,
            double secondaryZ,
            float yaw,
            double desiredDistance,
            boolean pushPrimary,
            boolean forwardSafe,
            boolean behindSafe,
            boolean screenOnly,
            double flankClearance,
            boolean meleePair) {
        Geometry geometry =
                geometry(primaryX, primaryZ, secondaryX, secondaryZ);
        if (geometry.primaryLength() < 1.0E-6 || geometry.secondaryLength() < 1.0E-6) {
            return Decision.NONE;
        }
        double[] flankPoint = desiredPoint(
                Mode.FLANK, primaryX, primaryZ, secondaryX, secondaryZ, desiredDistance);
        double[] screenPoint = desiredPoint(
                Mode.SCREEN, primaryX, primaryZ, secondaryX, secondaryZ, desiredDistance);
        double flankCost = Math.hypot(flankPoint[0], flankPoint[1]);
        double screenCost = Math.hypot(screenPoint[0], screenPoint[1]);
        boolean flankLegal = geometry.aligned()
                && geometry.order() == Order.ZOMBIE_SKELETON_PLAYER;
        boolean screenLegal = geometry.aligned()
                && geometry.order() == Order.SKELETON_ZOMBIE_PLAYER;

        Mode mode;
        if (screenOnly) {
            mode = Mode.SCREEN;
        } else if (previous == Mode.FLANK && flankLegal) {
            // A legal, strictly collinear line is held as-is.
            mode = Mode.FLANK;
        } else if (previous == Mode.SCREEN && screenLegal) {
            mode = Mode.SCREEN;
        } else if (previous == Mode.FLANK && pushPrimary && forwardSafe) {
            // An in-progress flank against a visible, far skeleton keeps its
            // correction even if the chasing zombie momentarily becomes the
            // nearest legal screen line. Flipping modes there retreats into
            // the zombie and stalls the push.
            mode = Mode.FLANK;
        } else if (flankLegal) {
            mode = Mode.FLANK;
        } else if (screenLegal) {
            mode = Mode.SCREEN;
        } else {
            mode = correctionMode(
                    previous,
                    geometry,
                    flankCost,
                    screenCost,
                    pushPrimary,
                    forwardSafe,
                    behindSafe,
                    meleePair);
        }

        boolean legal = mode == Mode.FLANK ? flankLegal : mode == Mode.SCREEN && screenLegal;
        boolean lShape = !geometry.pincered() && !geometry.aligned() && mode != Mode.NONE;
        double correctionDistance = mode == Mode.FLANK ? flankCost : screenCost;
        Output output;
        if (geometry.pincered()) {
            output = escape(
                    mode,
                    primaryX,
                    primaryZ,
                    secondaryX,
                    secondaryZ,
                    yaw,
                    desiredDistance,
                    escapeSide(primaryX, primaryZ, secondaryX, secondaryZ));
        } else if (meleePair && mode == Mode.FLANK && !legal) {
            // Two melee attackers close in while the primary is knocked back.
            // A straight run to the far-side point cuts through the primary's
            // reach; orbit at the desired radius instead, which keeps attacking
            // range and lets the primary end up between the two threats.
            output = orbitToLine(
                    primaryX, primaryZ, secondaryX, secondaryZ, yaw, desiredDistance);
        } else {
            output = approach(
                    mode,
                    primaryX,
                    primaryZ,
                    secondaryX,
                    secondaryZ,
                    yaw,
                    desiredDistance,
                    forwardSafe,
                    flankClearance);
        }
        return new Decision(
                mode,
                geometry.order(),
                legal,
                geometry.aligned(),
                lShape,
                geometry.pincered(),
                previous != null && previous != Mode.NONE && previous != mode,
                geometry.angleDegrees(),
                correctionDistance,
                output);
    }

    /**
     * Pure corridor steering to the desired point of one mode. A direct path
     * that would pass within {@link #SIDE_CLEARANCE} of the secondary is
     * replaced by a sideways waypoint around it; sprint is only requested on
     * the clear flank run, matching "clear the zombie sideways, then sprint to
     * the skeleton's back".
     */
    static Output approach(
            Mode mode,
            double primaryX,
            double primaryZ,
            double secondaryX,
            double secondaryZ,
            float yaw,
            double desiredDistance,
            boolean forwardSafe) {
        return approach(
                mode,
                primaryX,
                primaryZ,
                secondaryX,
                secondaryZ,
                yaw,
                desiredDistance,
                forwardSafe,
                FLANK_CLEARANCE);
    }

    static Output approach(
            Mode mode,
            double primaryX,
            double primaryZ,
            double secondaryX,
            double secondaryZ,
            float yaw,
            double desiredDistance,
            boolean forwardSafe,
            double flankClearance) {
        if (mode == Mode.NONE) {
            return Output.NONE;
        }
        double[] desired = desiredPoint(
                mode, primaryX, primaryZ, secondaryX, secondaryZ, desiredDistance);
        double desiredX = desired[0];
        double desiredZ = desired[1];
        double desiredLength = Math.hypot(desiredX, desiredZ);
        if (desiredLength < 1.0E-6) {
            return Output.NONE;
        }
        double moveX = desiredX / desiredLength;
        double moveZ = desiredZ / desiredLength;
        boolean detour = false;
        double waypointX = desiredX;
        double waypointZ = desiredZ;
        // The flank run must not shave the zombie: it sprints at player speed,
        // so a corridor that looks clear at this tick closes quickly when the
        // zombie chases. Keep a wider clearance before resuming the sprint.
        double clearanceThreshold =
                mode == Mode.FLANK ? flankClearance : SIDE_CLEARANCE;
        double clearance = pointSegmentDistance(
                0.0, 0.0, desiredX, desiredZ, secondaryX, secondaryZ);
        if (clearance <= clearanceThreshold
                || (mode == Mode.FLANK
                        && Math.hypot(secondaryX, secondaryZ) <= clearanceThreshold)) {
            // The direct line grazes the secondary: pass it on the side that
            // needs the least lateral correction before resuming the run.
            double perpX = -desiredZ / desiredLength;
            double perpZ = desiredX / desiredLength;
            double side = detourSide(desiredX, desiredZ, secondaryX, secondaryZ,
                    primaryX, primaryZ);
            if (mode == Mode.FLANK) {
                // A fixed sideways waypoint relative to the player, not the
                // chasing zombie: a zombie-relative point is re-computed onto
                // the zombie every tick and makes the bot orbit it instead of
                // clearing the corridor.
                waypointX = perpX * side * (clearanceThreshold + 0.4);
                waypointZ = perpZ * side * (clearanceThreshold + 0.4);
            } else {
                waypointX = secondaryX + perpX * side * (clearanceThreshold + 0.4);
                waypointZ = secondaryZ + perpZ * side * (clearanceThreshold + 0.4);
            }
            double waypointLength = Math.hypot(waypointX, waypointZ);
            if (waypointLength > 1.0E-6) {
                moveX = waypointX / waypointLength;
                moveZ = waypointZ / waypointLength;
            }
            detour = true;
        } else if (desiredLength <= ARRIVE_RADIUS) {
            return new Output(0.0F, 0.0F, false, false, false, desiredX, desiredZ);
        }
        double forward = -Math.sin(Math.toRadians(yaw)) * moveX
                + Math.cos(Math.toRadians(yaw)) * moveZ;
        double left = Math.cos(Math.toRadians(yaw)) * moveX
                + Math.sin(Math.toRadians(yaw)) * moveZ;
        boolean sprint = mode == Mode.FLANK
                && !detour
                && forward > 0.0
                && desiredLength > CombatMovement.SPRINT_DISTANCE
                && forwardSafe;
        return new Output(
                clamp(forward),
                clamp(left),
                false,
                false,
                detour,
                desiredX,
                desiredZ,
                sprint,
                detour,
                waypointX,
                waypointZ);
    }

    /**
     * Escapes the illegal player-between wedge on a caller-held side. The
     * side comes from {@link #escapeSide} so the pure decision does not shiver
     * across the line; the controller additionally latches its historical
     * lateral-escape side for the live tick path.
     */
    static Output escape(
            Mode mode,
            double primaryX,
            double primaryZ,
            double secondaryX,
            double secondaryZ,
            float yaw,
            double desiredDistance,
            int side) {
        double lineX = secondaryX - primaryX;
        double lineZ = secondaryZ - primaryZ;
        double length = Math.hypot(lineX, lineZ);
        if (length < 1.0E-6 || mode == Mode.NONE) {
            return Output.NONE;
        }
        double[] desired = desiredPoint(
                mode, primaryX, primaryZ, secondaryX, secondaryZ, desiredDistance);
        double nx = -lineZ / length;
        double nz = lineX / length;
        double chosen = side >= 0 ? 1.0 : -1.0;
        double moveX = nx * chosen;
        double moveZ = nz * chosen;
        double forward = -Math.sin(Math.toRadians(yaw)) * moveX
                + Math.cos(Math.toRadians(yaw)) * moveZ;
        double left = Math.cos(Math.toRadians(yaw)) * moveX
                + Math.sin(Math.toRadians(yaw)) * moveZ;
        return new Output(
                clamp(forward),
                clamp(left),
                false,
                false,
                false,
                desired[0],
                desired[1]);
    }

    /**
     * The outward side of the primary->secondary line at the player origin.
     * When the player is exactly on the line, use a stable side rather than a
     * zero-length normal.
     */
    static int escapeSide(
            double primaryX, double primaryZ, double secondaryX, double secondaryZ) {
        double lineX = secondaryX - primaryX;
        double lineZ = secondaryZ - primaryZ;
        double lengthSquared = lineX * lineX + lineZ * lineZ;
        if (lengthSquared < 1.0E-9) {
            return 1;
        }
        double t = (-primaryX * lineX - primaryZ * lineZ) / lengthSquared;
        double closestX = primaryX + lineX * t;
        double closestZ = primaryZ + lineZ * t;
        double nx = -lineZ / Math.sqrt(lengthSquared);
        double nz = lineX / Math.sqrt(lengthSquared);
        double outward = -closestX * nx - closestZ * nz;
        if (Math.abs(outward) > 1.0E-6) {
            return outward >= 0.0 ? 1 : -1;
        }
        double cross = primaryX * secondaryZ - primaryZ * secondaryX;
        return cross >= 0.0 ? -1 : 1;
    }

    private static Mode correctionMode(
            Mode previous,
            Geometry geometry,
            double flankCost,
            double screenCost,
            boolean pushPrimary,
            boolean forwardSafe,
            boolean behindSafe,
            boolean meleePair) {
        Mode mode;
        if (meleePair && previous != null && previous != Mode.NONE) {
            // Two melee attackers: once a correction is under way it keeps its
            // mode until it becomes legal (or the pincer escape takes over).
            // Re-picking the nominally nearer line on every knockback tick
            // made the bot shiver between flank and screen and never reach
            // either. The ranged skeleton line keeps its historical
            // correction/hysteresis below.
            mode = previous;
        } else if (geometry.pincered()) {
            mode = flankCost <= screenCost ? Mode.FLANK : Mode.SCREEN;
        } else if (pushPrimary && forwardSafe && previous != Mode.SCREEN) {
            // The skeleton is visible and far. Do not settle into a sideways
            // screen correction while it keeps shooting: push along the flank
            // line and take the primary out. The path still clears the zombie.
            // A screen line already held is handled by the legal/sticky case
            // above and is never abandoned just because the primary is visible.
            mode = Mode.FLANK;
        } else if (geometry.order() == Order.ZOMBIE_SKELETON_PLAYER) {
            mode = Mode.FLANK;
        } else if (geometry.order() == Order.SKELETON_ZOMBIE_PLAYER) {
            // The zombie is already between player and skeleton; correcting
            // to the screen line is the shorter, safer fix.
            mode = Mode.SCREEN;
        } else {
            mode = flankCost <= screenCost ? Mode.FLANK : Mode.SCREEN;
            if (!forwardSafe && screenCost <= flankCost + 2.0 * SWITCH_MARGIN) {
                mode = Mode.SCREEN;
            }
            if (!behindSafe && flankCost <= screenCost + 2.0 * SWITCH_MARGIN) {
                mode = Mode.FLANK;
            }
        }
        if (previous != null && previous != Mode.NONE && previous != mode) {
            double previousCost = previous == Mode.FLANK ? flankCost : screenCost;
            double chosenCost = mode == Mode.FLANK ? flankCost : screenCost;
            if (previousCost <= chosenCost + SWITCH_MARGIN) {
                // Hysteresis: a small improvement is not worth a lateral flip.
                mode = previous;
            }
        }
        return mode;
    }

    private static double[] desiredPoint(
            Mode mode,
            double primaryX,
            double primaryZ,
            double secondaryX,
            double secondaryZ,
            double desiredDistance) {
        double separationX = primaryX - secondaryX;
        double separationZ = primaryZ - secondaryZ;
        double separation = Math.hypot(separationX, separationZ);
        if (mode == Mode.SCREEN) {
            if (separation > 1.0E-6) {
                return new double[] {
                    secondaryX - separationX / separation * desiredDistance,
                    secondaryZ - separationZ / separation * desiredDistance
                };
            }
            double secondaryLength = Math.hypot(secondaryX, secondaryZ);
            if (secondaryLength < 1.0E-6) {
                return new double[] {secondaryX, secondaryZ};
            }
            return new double[] {
                secondaryX + secondaryX / secondaryLength * desiredDistance,
                secondaryZ + secondaryZ / secondaryLength * desiredDistance
            };
        }
        if (separation > 1.0E-6) {
            return new double[] {
                primaryX + separationX / separation * desiredDistance,
                primaryZ + separationZ / separation * desiredDistance
            };
        }
        double primaryLength = Math.hypot(primaryX, primaryZ);
        if (primaryLength < 1.0E-6) {
            return new double[] {primaryX, primaryZ};
        }
        return new double[] {
            primaryX + primaryX / primaryLength * desiredDistance,
            primaryZ + primaryZ / primaryLength * desiredDistance
        };
    }

    private static double detourSide(
            double desiredX,
            double desiredZ,
            double secondaryX,
            double secondaryZ,
            double primaryX,
            double primaryZ) {
        double cross = desiredX * secondaryZ - desiredZ * secondaryX;
        if (Math.abs(cross) > 1.0E-6) {
            // Pass on the opposite side of the secondary from the current ray.
            return cross < 0.0 ? 1.0 : -1.0;
        }
        double separationCross = primaryX * secondaryZ - primaryZ * secondaryX;
        return separationCross >= 0.0 ? 1.0 : -1.0;
    }

    private static double pointSegmentDistance(
            double startX,
            double startZ,
            double endX,
            double endZ,
            double pointX,
            double pointZ) {
        double dx = endX - startX;
        double dz = endZ - startZ;
        double lengthSquared = dx * dx + dz * dz;
        if (lengthSquared < 1.0E-9) {
            return Math.hypot(pointX - startX, pointZ - startZ);
        }
        double t = ((pointX - startX) * dx + (pointZ - startZ) * dz) / lengthSquared;
        t = Math.max(0.0, Math.min(1.0, t));
        return Math.hypot(pointX - (startX + dx * t), pointZ - (startZ + dz * t));
    }

    private static boolean blocksPath(
            double primaryX,
            double primaryZ,
            double desiredX,
            double desiredZ,
            double secondaryX,
            double secondaryZ) {
        double dx = desiredX;
        double dz = desiredZ;
        double lengthSquared = dx * dx + dz * dz;
        if (lengthSquared < 1.0E-9) {
            return false;
        }
        double t = (secondaryX * dx + secondaryZ * dz) / lengthSquared;
        if (t <= 0.0 || t >= 1.0) {
            return false;
        }
        double closestX = dx * t;
        double closestZ = dz * t;
        return Math.hypot(secondaryX - closestX, secondaryZ - closestZ) <= BLOCK_RADIUS;
    }

    private static float clamp(double value) {
        return (float) Math.max(-1.0, Math.min(1.0, value));
    }
}
