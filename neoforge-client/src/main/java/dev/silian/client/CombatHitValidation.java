package dev.silian.client;

import java.util.Objects;

/**
 * C1b pre-swing hit validation. The controller's scan snapshot can be a few
 * ticks old and the target can move while the attack is in flight, so every
 * swing is re-checked against a fresh body read before it is issued.
 *
 * <p>Rules (all checked against the live target, never a silent reach/position
 * override):
 *
 * <ul>
 *   <li><b>Identity/moved</b>: the fresh read must still be the same entity
 *       id/uuid/type, alive, and its latency-projected AABB must stay inside the
 *       legal reach window. A vanished, replaced or fleeing target is
 *       {@code target_moved}.</li>
 *   <li><b>LOS</b>: the target must still be visible from the eye
 *       ({@link CombatTarget#hasLos()}); no attacking through a wall.</li>
 *   <li><b>AABB</b>: distance is measured from the player eye to the closest
 *       point of the target's real width/height box, matching the vanilla
 *       server's entity-interaction test. A centre-distance approximation can
 *       reject a legal edge hit on a wide body, so the corner distance is used
 *       instead.</li>
 *   <li><b>Height</b>: a target whose box is more than
 *       {@value #MAX_VERTICAL_GAP} blocks above or below the eye (for example a
 *       mob on a ledge) is rejected as {@code height} instead of being hit
 *       through the ledge face.</li>
 *   <li><b>Latency</b>: the fresh target centre is advanced by its sampled
 *       velocity for the bounded one-way latency (
 *       {@link CombatBody#serverPositionLagTicks()}). If the projected box
 *       leaves reach the swing is skipped as {@code target_moved}; the client
 *       never moves or extends its own attack range.</li>
 * </ul>
 *
 * <p>Vanilla attack reach is the player eye-to-AABB distance of
 * {@link CombatReach#PLAYER_MELEE_REACH}; {@link CombatReach#attackReach} stays
 * the earlier target-centre spacing/attack gate. The references for this shape
 * are Meteor's {@code KillAura} entity check (clamped player coordinate inside
 * the target AABB plus {@code canSeeEntity}) and mineflayer-pvp's
 * "look, then verify the target object did not change" rule. This class is a
 * clean-room local implementation: it does not spoof positions, does not send
 * extra reach, and uses no Minecraft types.
 */
final class CombatHitValidation {
    /** Maximum eye-to-box vertical gap that still counts as a melee hit. */
    static final double MAX_VERTICAL_GAP = 2.0;
    /** Maximum conservative target movement projection for latency. */
    static final int MAX_LATENCY_TICKS = 3;
    /** Tolerance for the server's strict AABB compare. */
    static final double REACH_EPSILON = 1.0E-4;

    enum Result {
        OK,
        OUT_OF_REACH,
        NO_LOS,
        TARGET_MOVED,
        HEIGHT
    }

    /**
     * Validation output. {@code reason} is a stable diagnostic token consumed
     * by the controller's package-private {@code hit_validation_reason} seam;
     * it never enters the RPC/status contract.
     */
    record Verdict(
            Result result,
            String reason,
            double surfaceDistance,
            double verticalGap,
            double projectedDistance) {
        Verdict {
            result = result == null ? Result.TARGET_MOVED : result;
            reason = reason == null ? "target_moved" : reason;
        }

        boolean ok() {
            return result == Result.OK;
        }
    }

    private CombatHitValidation() {}

    /**
     * Validates one swing against the fresh target snapshot.
     *
     * @param planned scan-time target the attack plan was built from
     * @param fresh fresh targeted lookup for the same entity, or {@code null}
     * @param latencyTicks bounded one-way latency in ticks (values outside
     *     {@code 0..MAX_LATENCY_TICKS} are clamped)
     */
    static Verdict validate(CombatTarget planned, CombatTarget fresh, int latencyTicks) {
        if (planned == null || fresh == null) {
            return moved();
        }
        if (planned.entityId() != fresh.entityId()) {
            return moved();
        }
        if (!Objects.equals(planned.uuid(), fresh.uuid())) {
            return moved();
        }
        if (!Objects.equals(planned.type(), fresh.type())) {
            return moved();
        }
        if (!fresh.alive() || fresh.health() <= 0.0F) {
            return moved();
        }
        if (!fresh.hasLos()) {
            return new Verdict(Result.NO_LOS, "no_los", 0.0, 0.0, 0.0);
        }
        Geometry current = geometry(fresh, 0.0, 0.0, 0.0);
        if (current.verticalGap() > MAX_VERTICAL_GAP + REACH_EPSILON) {
            return new Verdict(
                    Result.HEIGHT,
                    "height",
                    current.surfaceDistance(),
                    current.verticalGap(),
                    0.0);
        }
        double reach = CombatReach.PLAYER_MELEE_REACH + REACH_EPSILON;
        if (current.surfaceDistance() > reach) {
            return new Verdict(
                    Result.OUT_OF_REACH,
                    "out_of_reach",
                    current.surfaceDistance(),
                    current.verticalGap(),
                    0.0);
        }
        int latency = Math.max(0, Math.min(MAX_LATENCY_TICKS, latencyTicks));
        if (latency > 0) {
            Geometry projected = geometry(
                    fresh,
                    fresh.velocityX() * latency,
                    fresh.velocityY() * latency,
                    fresh.velocityZ() * latency);
            if (projected.surfaceDistance() > reach
                    || projected.verticalGap() > MAX_VERTICAL_GAP + REACH_EPSILON) {
                return new Verdict(
                        Result.TARGET_MOVED,
                        "target_moved",
                        current.surfaceDistance(),
                        current.verticalGap(),
                        projected.surfaceDistance());
            }
            return new Verdict(
                    Result.OK,
                    "ok",
                    current.surfaceDistance(),
                    current.verticalGap(),
                    projected.surfaceDistance());
        }
        return new Verdict(
                Result.OK,
                "ok",
                current.surfaceDistance(),
                current.verticalGap(),
                current.surfaceDistance());
    }

    /**
     * True when the scan-time target is already inside the eye-to-AABB reach
     * and vertical window. The controller uses this to avoid starting a crit
     * jump that could never legally land.
     */
    static boolean inAttackVolume(CombatTarget target) {
        if (target == null) {
            return false;
        }
        Geometry geometry = geometry(target, 0.0, 0.0, 0.0);
        return geometry.surfaceDistance() <= CombatReach.PLAYER_MELEE_REACH + REACH_EPSILON
                && geometry.verticalGap() <= MAX_VERTICAL_GAP + REACH_EPSILON;
    }

    /** Eye-to-box geometry in the target's eye-relative coordinate frame. */
    record Geometry(double surfaceDistance, double verticalGap, double horizontalDistance) {}

    static Geometry geometry(
            CombatTarget target, double offsetX, double offsetY, double offsetZ) {
        double halfWidth = Math.max(0.01, target.width()) / 2.0;
        double height = Math.max(0.01, target.height());
        double centreX = target.relativeX() + offsetX;
        double centreY = target.relativeY() + offsetY;
        double centreZ = target.relativeZ() + offsetZ;
        double minX = centreX - halfWidth;
        double maxX = centreX + halfWidth;
        double minZ = centreZ - halfWidth;
        double maxZ = centreZ + halfWidth;
        double minY = centreY - height / 2.0;
        double maxY = centreY + height / 2.0;
        double nearestX = clamp(0.0, minX, maxX);
        double nearestY = clamp(0.0, minY, maxY);
        double nearestZ = clamp(0.0, minZ, maxZ);
        double surface = Math.sqrt(
                nearestX * nearestX + nearestY * nearestY + nearestZ * nearestZ);
        double horizontal = Math.sqrt(nearestX * nearestX + nearestZ * nearestZ);
        return new Geometry(surface, Math.abs(nearestY), horizontal);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static Verdict moved() {
        // The controller diagnostic surface only exposes the stable token set;
        // the concrete cause (missing/dead/identity/projection) stays local to
        // this validator so the RPC/status contract cannot grow ad hoc values.
        return new Verdict(Result.TARGET_MOVED, "target_moved", 0.0, 0.0, 0.0);
    }
}
