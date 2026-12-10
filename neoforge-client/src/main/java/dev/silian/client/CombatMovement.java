package dev.silian.client;

/**
 * Pure combat movement policy. The controller supplies world facts each tick
 * and writes the returned input through {@link CombatBody#applyInput}.
 *
 * <p>Spacing: approach with sprint above 3.2, walk above 3.0, strafe inside the
 * 2.6..3.0 holding band, back off below 2.6 and retreat hard below 2.2. The
 * jump bit is only forwarded for a requested critical jump and is suppressed in
 * water/lava/climbing/hazard/creeper/leash contexts. {@code sprintRetreat} is
 * used by the creeper critical path when no shield is available.
 * {@code forceBackOff} is set by secondary-threat positioning and backs away
 * with a side-step, after retreat and hazard handling have had priority.
 */
final class CombatMovement {
    static final double HOLD_MIN = 2.6;
    static final double HOLD_MAX = 3.0;
    static final double BACKOFF_DISTANCE = 2.2;
    static final double SPRINT_DISTANCE = 3.2;
    static final double STRAFE_IMPULSE = 0.6;
    static final double NUDGE_IMPULSE = 0.25;
    static final double LEASH_MULTIPLIER = 1.25;

    private CombatMovement() {}

    record Observation(
            double distance,
            int radius,
            boolean retreating,
            int strafeDirection,
            boolean jumpRequested,
            boolean onGround,
            boolean inWater,
            boolean inLava,
            boolean onClimbable,
            boolean hazardAhead,
            boolean hazardBehind,
            boolean creeperNearby,
            boolean sprintRetreat,
            boolean forceBackOff) {
        /** Historical shape without the critical creeper sprint retreat. */
        Observation(
                double distance,
                int radius,
                boolean retreating,
                int strafeDirection,
                boolean jumpRequested,
                boolean onGround,
                boolean inWater,
                boolean inLava,
                boolean onClimbable,
                boolean hazardAhead,
                boolean hazardBehind,
                boolean creeperNearby) {
            this(
                    distance,
                    radius,
                    retreating,
                    strafeDirection,
                    jumpRequested,
                    onGround,
                    inWater,
                    inLava,
                    onClimbable,
                    hazardAhead,
                    hazardBehind,
                    creeperNearby,
                    false,
                    false);
        }

        /** Shape before secondary-threat backing off. */
        Observation(
                double distance,
                int radius,
                boolean retreating,
                int strafeDirection,
                boolean jumpRequested,
                boolean onGround,
                boolean inWater,
                boolean inLava,
                boolean onClimbable,
                boolean hazardAhead,
                boolean hazardBehind,
                boolean creeperNearby,
                boolean sprintRetreat) {
            this(
                    distance,
                    radius,
                    retreating,
                    strafeDirection,
                    jumpRequested,
                    onGround,
                    inWater,
                    inLava,
                    onClimbable,
                    hazardAhead,
                    hazardBehind,
                    creeperNearby,
                    sprintRetreat,
                    false);
        }
    }

    record Output(float forward, float left, boolean jump, boolean sprint, boolean leashExceeded) {
        static final Output IDLE = new Output(0.0F, 0.0F, false, false, false);
    }

    static Output decide(Observation observation) {
        if (observation == null) {
            return Output.IDLE;
        }
        double distance = observation.distance();
        int radius = observation.radius();
        boolean leashExceeded = radius > 0 && distance > radius * LEASH_MULTIPLIER;
        if (leashExceeded) {
            return new Output(0.0F, 0.0F, false, false, true);
        }
        if (observation.retreating() || observation.creeperNearby()) {
            if (observation.sprintRetreat()) {
                // Critical creeper without a shield: the controller has turned
                // the player away, so run forward along the new facing. Never
                // sprint into lava/fire/cactus/powder snow in that direction.
                if (observation.hazardAhead()) {
                    float left = clamp(observation.strafeDirection() * STRAFE_IMPULSE);
                    return new Output(0.0F, left, false, false, false);
                }
                return new Output(1.0F, 0.0F, false, true, false);
            }
            if (observation.hazardBehind()) {
                // Never back into lava/fire/cactus/powder snow. When the caller
                // supplies a strafe direction, side-step; a retreat passes 0
                // and therefore stays in place. The normal retreat timeout and
                // stuck checks still bound the session.
                float left = clamp(observation.strafeDirection() * STRAFE_IMPULSE);
                return new Output(0.0F, left, false, false, false);
            }
            return new Output(-1.0F, 0.0F, false, false, false);
        }
        if (observation.hazardAhead()) {
            float left = clamp(observation.strafeDirection() * STRAFE_IMPULSE);
            return new Output(0.0F, left, false, false, false);
        }
        if (observation.forceBackOff()) {
            float left = clamp(observation.strafeDirection() * STRAFE_IMPULSE);
            if (observation.hazardBehind()) {
                // Do not back into a hazard; side-step instead.
                return new Output(0.0F, left, false, false, false);
            }
            return new Output(-1.0F, left, false, false, false);
        }
        float forward;
        float left;
        boolean sprint = false;
        if (distance > SPRINT_DISTANCE) {
            forward = 1.0F;
            left = clamp(observation.strafeDirection() * NUDGE_IMPULSE);
            sprint = true;
        } else if (distance > HOLD_MAX) {
            forward = 1.0F;
            left = clamp(observation.strafeDirection() * NUDGE_IMPULSE);
        } else if (distance >= HOLD_MIN) {
            forward = 0.0F;
            left = clamp(observation.strafeDirection() * STRAFE_IMPULSE);
        } else if (distance >= BACKOFF_DISTANCE) {
            forward = -0.4F;
            left = clamp(observation.strafeDirection() * NUDGE_IMPULSE);
        } else {
            forward = -1.0F;
            left = 0.0F;
        }
        boolean jump = observation.jumpRequested()
                && observation.onGround()
                && !observation.inWater()
                && !observation.inLava()
                && !observation.onClimbable();
        return new Output(forward, left, jump, sprint, false);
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
}
