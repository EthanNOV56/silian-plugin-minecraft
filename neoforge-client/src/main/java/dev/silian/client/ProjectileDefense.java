package dev.silian.client;

import java.util.List;

/**
 * Pure defensive response to incoming projectiles. It is the decision layer on
 * top of {@link ProjectilePredictor}: given the predicted hits, the player's
 * local dodge space and the current shield state it returns exactly one
 * action — lateral/back/jump evade, shield, or nothing.
 *
 * <p>Rules (C1a):
 *
 * <ul>
 *   <li><b>Priority</b>: lethal arrow/trident &gt; ordinary arrow/trident &gt;
 *       throwable (snowball/egg/potion/pearl). A single evade is chosen for the
 *       highest-ranked threat so a snowball never hides a lethal arrow.</li>
 *   <li><b>Evade first</b>: prefer a lateral strafe; backpedal only when the
 *       projectile comes from the front half and the lateral sides are unsafe.
 *       A low hit adds a jump when the probe reports headroom. The supplied
 *       {@link EvadeSpace} already folds deep water, cliffs and choke points
 *       from the body probe, so an unsafe side is never chosen.</li>
 *   <li><b>Shield fallback</b>: when no safe evade exists, raise the shield and
 *       face the projectile source. A shield already in use is held (and
 *       turned) instead of being lowered into the arrow.</li>
 *   <li><b>Critical window</b>: a non-lethal projectile never interrupts a
 *       real falling crit or a one-swing finish. A lethal arrow always
 *       does.</li>
 *   <li><b>NEVER-shield</b>: the shield policy can never be bypassed; without a
 *       shield the decision degrades to a best-effort brace/backpedal.</li>
 * </ul>
 *
 * <p>The class is deterministic, allocation-light and Minecraft-free. Shield
 * timing is expressed with the same {@link CombatShield#WARMUP_TICKS} and
 * {@link CombatShield#PARRY_WINDOW_TICKS} constants the rest of combat uses.
 */
final class ProjectileDefense {
    /** Only projectiles inside this window own movement/shield this tick. */
    static final int REACT_WINDOW_TICKS = 10;
    /** Conservative minimum arrow damage used for the lethal classification. */
    static final double MIN_ARROW_DAMAGE = 4.0;
    /** Vanilla arrow base damage multiplier per block/tick. */
    static final double ARROW_DAMAGE_PER_SPEED = 2.0;
    /** A charged swing at or below this health can finish the target. */
    static final float KILL_SWING_HEALTH = 4.0F;
    /** Hit this low is worth jumping over; chest hits are not. */
    static final double LOW_HIT_HEIGHT = 0.75;

    static final String REASON_EVADE = "projectile_evade";
    static final String REASON_EVADE_LETHAL = "projectile_evade_lethal";
    static final String REASON_SHIELD = "projectile_shield";
    static final String REASON_SHIELD_LATE = "projectile_shield_late";
    static final String REASON_SHIELD_HOLD = "projectile_shield_hold";
    static final String REASON_CRIT_WINDOW = "projectile_crit_window";
    static final String REASON_BRACE = "projectile_brace_no_shield";
    static final String REASON_NONE = "projectile_none";

    private ProjectileDefense() {}

    enum Mode {
        NONE,
        EVADE,
        SHIELD
    }

    /**
     * Local dodge space in the player's current facing frame. The body probe
     * is responsible for folding terrain hazards into these booleans: a
     * lateral/back cell that needs a deep-water swim, a cliff drop or a
     * crawl-only choke is reported unsafe. {@code jump} is headroom for a
     * normal jump.
     */
    record EvadeSpace(boolean left, boolean right, boolean back, boolean jump) {
        static final EvadeSpace UNSAFE = new EvadeSpace(false, false, false, false);

        boolean anyLateral() {
            return left || right;
        }
    }

    record Observation(
            List<ProjectilePredictor.Prediction> predictions,
            double feetX,
            double feetY,
            double feetZ,
            float yaw,
            float health,
            boolean onGround,
            boolean inWater,
            boolean inLava,
            boolean onClimbable,
            boolean shieldAvailable,
            boolean shieldAllowed,
            boolean blocking,
            int shieldUseTicks,
            boolean attackWindow,
            boolean criticalAttackWindow,
            EvadeSpace space) {
        Observation {
            predictions = predictions == null ? List.of() : List.copyOf(predictions);
            space = space == null ? EvadeSpace.UNSAFE : space;
        }
    }

    record Decision(
            Mode mode,
            CombatPlan.Movement movement,
            CombatPlan.ShieldPlan shield,
            ProjectilePredictor.Prediction threat,
            boolean faceSource,
            String reason) {
        static final Decision NONE =
                new Decision(Mode.NONE, CombatPlan.Movement.IDLE, CombatPlan.ShieldPlan.NONE,
                        null, false, REASON_NONE);

        Decision {
            movement = movement == null ? CombatPlan.Movement.IDLE : movement;
            shield = shield == null ? CombatPlan.ShieldPlan.NONE : shield;
            reason = reason == null ? "" : reason;
        }

        boolean active() {
            return mode != Mode.NONE;
        }

        boolean evading() {
            return mode == Mode.EVADE;
        }

        boolean shielding() {
            return mode == Mode.SHIELD;
        }
    }

    static Decision decide(Observation observation) {
        if (observation == null) {
            return Decision.NONE;
        }
        ProjectilePredictor.Prediction threat =
                mostUrgent(observation.predictions(), observation.health());
        if (threat == null || threat.impactTicks() > REACT_WINDOW_TICKS) {
            return Decision.NONE;
        }
        boolean lethal = lethal(threat, observation.health());
        if (observation.criticalAttackWindow() && !lethal) {
            return new Decision(
                    Mode.NONE,
                    CombatPlan.Movement.IDLE,
                    CombatPlan.ShieldPlan.NONE,
                    threat,
                    false,
                    REASON_CRIT_WINDOW);
        }
        if (observation.blocking()) {
            boolean frontal = frontal(observation, threat);
            return new Decision(
                    Mode.SHIELD,
                    CombatPlan.Movement.IDLE,
                    CombatPlan.ShieldPlan.HOLD,
                    threat,
                    !frontal,
                    REASON_SHIELD_HOLD);
        }
        MovementCandidate evade = chooseEvade(observation, threat);
        if (evade != null) {
            return new Decision(
                    Mode.EVADE,
                    evade.movement(),
                    CombatPlan.ShieldPlan.NONE,
                    threat,
                    false,
                    lethal ? REASON_EVADE_LETHAL : REASON_EVADE);
        }
        if (observation.shieldAvailable() && observation.shieldAllowed()) {
            int startup = Math.max(
                    0,
                    CombatShield.WARMUP_TICKS - Math.max(0, observation.shieldUseTicks()));
            String reason = startup > threat.impactTicks()
                    ? REASON_SHIELD_LATE
                    : REASON_SHIELD;
            return new Decision(
                    Mode.SHIELD,
                    CombatPlan.Movement.IDLE,
                    CombatPlan.ShieldPlan.RAISE,
                    threat,
                    true,
                    reason);
        }
        return new Decision(
                Mode.EVADE,
                CombatPlan.Movement.IDLE,
                CombatPlan.ShieldPlan.NONE,
                threat,
                false,
                REASON_BRACE);
    }

    /**
     * Highest-priority threat inside {@link #REACT_WINDOW_TICKS}: rank first
     * (lethal arrow, arrow, throwable), then earliest impact, then stable type.
     */
    static ProjectilePredictor.Prediction mostUrgent(
            List<ProjectilePredictor.Prediction> predictions, float health) {
        ProjectilePredictor.Prediction best = null;
        int bestRank = Integer.MIN_VALUE;
        if (predictions == null) {
            return null;
        }
        for (ProjectilePredictor.Prediction prediction : predictions) {
            if (prediction == null || prediction.impactTicks() > REACT_WINDOW_TICKS) {
                continue;
            }
            int rank = rank(prediction, health);
            if (best == null
                    || rank > bestRank
                    || (rank == bestRank
                            && prediction.impactTicks() < best.impactTicks())
                    || (rank == bestRank
                            && prediction.impactTicks() == best.impactTicks()
                            && typeOf(prediction).compareTo(typeOf(best)) < 0)) {
                best = prediction;
                bestRank = rank;
            }
        }
        return best;
    }

    static int rank(ProjectilePredictor.Prediction prediction, float health) {
        if (prediction == null || prediction.kind() == null) {
            return 0;
        }
        if (prediction.arrowLike()) {
            return lethal(prediction, health) ? 3 : 2;
        }
        return 1;
    }

    /** True when a hit is expected to kill: conservative arrow damage estimate. */
    static boolean lethal(ProjectilePredictor.Prediction prediction, float health) {
        if (prediction == null || !prediction.arrowLike() || !Float.isFinite(health)) {
            return false;
        }
        return health <= estimatedArrowDamage(prediction);
    }

    static double estimatedArrowDamage(ProjectilePredictor.Prediction prediction) {
        if (prediction == null || prediction.kind() == null) {
            return 0.0;
        }
        double damage;
        if (prediction.kind() == ProjectilePredictor.Kind.TRIDENT) {
            damage = Math.max(8.0, Math.ceil(prediction.speed() * 3.0));
        } else {
            damage = Math.max(
                    MIN_ARROW_DAMAGE,
                    Math.ceil(prediction.speed() * ARROW_DAMAGE_PER_SPEED));
        }
        return damage;
    }

    static boolean reasonIsProjectileDefense(String reason) {
        return reason != null
                && (reason.contains(REASON_EVADE)
                        || reason.contains(REASON_SHIELD)
                        || reason.contains(REASON_BRACE));
    }

    static boolean reasonIsShield(String reason) {
        return reason != null && reason.contains(REASON_SHIELD);
    }

    private static boolean frontal(
            Observation observation, ProjectilePredictor.Prediction threat) {
        double bearing = CombatAim.bearingDegrees(
                observation.yaw(),
                threat.sourceX() - observation.feetX(),
                threat.sourceZ() - observation.feetZ());
        return CombatShield.blocksFrom(bearing);
    }

    private static MovementCandidate chooseEvade(
            Observation observation, ProjectilePredictor.Prediction threat) {
        EvadeSpace space = observation.space();
        if (!space.anyLateral() && !space.back()) {
            return null;
        }
        double bearing = CombatAim.bearingDegrees(
                observation.yaw(),
                threat.sourceX() - observation.feetX(),
                threat.sourceZ() - observation.feetZ());
        // Positive yaw is left in vanilla. Dodge away from the source side.
        boolean preferLeft = bearing <= 0.0;
        boolean lateralLeft;
        if (preferLeft && space.left()) {
            lateralLeft = true;
        } else if (!preferLeft && space.right()) {
            lateralLeft = false;
        } else if (space.left() && !space.right()) {
            lateralLeft = true;
        } else if (space.right() && !space.left()) {
            lateralLeft = false;
        } else if (space.left() || space.right()) {
            // Both sides are safe but the preferred side is not: the other one
            // is still a valid lateral dodge.
            lateralLeft = space.left();
        } else {
            lateralLeft = false;
        }
        boolean lateral = lateralLeft ? space.left() : space.right();
        if (lateral) {
            boolean jump = shouldJump(observation, threat);
            return new MovementCandidate(new CombatPlan.Movement(
                    0.0F, lateralLeft ? 1.0F : -1.0F, false, jump));
        }
        boolean front = Math.abs(PlayerAim.wrapDegrees(bearing)) <= 90.0;
        if (space.back() && front) {
            boolean jump = shouldJump(observation, threat);
            return new MovementCandidate(
                    new CombatPlan.Movement(-1.0F, 0.0F, false, jump));
        }
        return null;
    }

    private static boolean shouldJump(
            Observation observation, ProjectilePredictor.Prediction threat) {
        if (!observation.space().jump()
                || !observation.onGround()
                || observation.inWater()
                || observation.inLava()
                || observation.onClimbable()) {
            return false;
        }
        return threat.impactY() < observation.feetY() + LOW_HIT_HEIGHT;
    }

    private static String typeOf(ProjectilePredictor.Prediction prediction) {
        return prediction.type() == null ? "" : prediction.type();
    }

    private record MovementCandidate(CombatPlan.Movement movement) {}
}
