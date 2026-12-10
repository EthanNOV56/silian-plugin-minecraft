package dev.silian.client;

import java.util.List;

/**
 * Pure secondary-threat positioning. The controller supplies the primary's
 * relative position plus other nearby hostile targets; this class keeps the
 * primary between the player and those threats by strafing away from the
 * weighted lateral offset. An other that is already beyond the primary along
 * the same line is not a flank threat and does not force a side-step. The
 * output is advisory: the controller only overrides its random strafe flip
 * when {@code strafeDirection} is non-zero, and movement still owns hazard,
 * creeper-retreat and leash handling.
 *
 * <p>{@code backOff} is true when the primary is within 3.2 blocks and the
 * nearest other hostile is within 3.6 blocks, so the controller can stop
 * pushing into a two-target pile. {@code tick} is accepted for future temporal
 * smoothing and does not affect the current result.
 */
final class CombatPositioning {
    static final double BACKOFF_PRIMARY_DISTANCE = 3.2;
    static final double BACKOFF_OTHER_DISTANCE = 3.6;
    static final double BEYOND_LATERAL_MARGIN = 1.0;
    static final double LATERAL_DEADBAND = 0.1;

    record Other(double relativeX, double relativeZ, double distance) {}

    record Observation(
            double primaryX,
            double primaryZ,
            int currentStrafe,
            int tick,
            List<Other> others) {
        Observation {
            others = others == null ? List.of() : List.copyOf(others);
        }
    }

    record Output(int strafeDirection, boolean backOff) {
        static final Output NONE = new Output(0, false);
    }

    private CombatPositioning() {}

    static Output decide(Observation observation) {
        if (observation == null) {
            return Output.NONE;
        }
        double primaryDistance = Math.hypot(observation.primaryX(), observation.primaryZ());
        double nearestOther = Double.POSITIVE_INFINITY;
        for (Other other : observation.others()) {
            if (other != null) {
                nearestOther = Math.min(nearestOther, other.distance());
            }
        }
        boolean backOff = primaryDistance <= BACKOFF_PRIMARY_DISTANCE
                && nearestOther <= BACKOFF_OTHER_DISTANCE;
        if (primaryDistance < 1.0E-6) {
            return new Output(0, backOff);
        }

        double ux = observation.primaryX() / primaryDistance;
        double uz = observation.primaryZ() / primaryDistance;
        double lateralSum = 0.0;
        double weightSum = 0.0;
        for (Other other : observation.others()) {
            if (other == null) {
                continue;
            }
            double ox = other.relativeX();
            double oz = other.relativeZ();
            double along = ox * ux + oz * uz;
            double lateral = ox * uz - oz * ux;
            if (along <= 0.0) {
                // Behind the player: it is not a flank to put the primary
                // between; the backOff rule still sees its distance.
                continue;
            }
            double lateralLimit = Math.max(BEYOND_LATERAL_MARGIN, primaryDistance * 0.35);
            if (along > primaryDistance && Math.abs(lateral) <= lateralLimit) {
                // Already in the primary's direction beyond it.
                continue;
            }
            double weight = 1.0 / Math.max(1.0, other.distance());
            lateralSum += lateral * weight;
            weightSum += weight;
        }
        if (weightSum <= 0.0) {
            return new Output(0, backOff);
        }
        double net = lateralSum / weightSum;
        if (Math.abs(net) < LATERAL_DEADBAND) {
            return new Output(clampStrafe(observation.currentStrafe()), backOff);
        }
        // Positive lateral means the other is to the left, so strafe right.
        return new Output(net > 0.0 ? -1 : 1, backOff);
    }

    private static int clampStrafe(int strafe) {
        if (strafe > 1) {
            return 1;
        }
        if (strafe < -1) {
            return -1;
        }
        return strafe;
    }
}
