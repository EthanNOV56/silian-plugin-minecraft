package dev.silian.client;

/**
 * Pure hit-and-run policy for an engaged creeper. It only activates when the
 * current target is a creeper and the active target profile allows creepers
 * ({@code creeper}/{@code test_all}); a non-target creeper keeps the older
 * 6-block pause / 4-block retreat / shield rules in the controller.
 *
 * <p>The loop is built around killing the creeper while retreating: in reach
 * (<= 3.0), attack charged, line of sight and {@code creeperSwell <= 0.15} is
 * enough to attack, even while a kite is latched and even before the 20-tick /
 * 4-block re-approach conditions are met. After a hit the policy latches into a
 * kite until the fuse has cleared ({@code swell <= 0.02}), the kite timeout is
 * over ({@link #KITE_TICKS}) and the distance is greater than
 * {@link #REENGAGE_DISTANCE}. The shield is the last resort, not an early
 * guard: a shield parry only starts in the final
 * {@link #PARRY_WINDOW_TICKS} fuse ticks (estimated from
 * {@code getSwelling(0)}) and only while still inside the blast radius plus
 * {@link #CRITICAL_MARGIN}. A lit fuse with unreadable progress conservatively
 * falls back to the older swell-direction guard inside the blast radius plus
 * {@link #CRITICAL_SWELLING_MARGIN}. The shield is only held by a player who is
 * already blocking in the final {@link #SHIELD_HOLD_FUSE_TICKS} ticks (or when
 * an unreadable fuse prevents a sprint decision); otherwise the policy sprints
 * away instead of walking backwards behind a shield that does not stop the
 * blast.
 */
final class CombatCreeperPolicy {
    static final double ATTACK_REACH = 3.0;
    static final float ATTACK_MAX_SWELL = 0.15F;
    static final float KITE_SWELL = 0.02F;
    static final int KITE_TICKS = 20;
    static final int PARRY_WINDOW_TICKS = 6;
    static final int SHIELD_HOLD_FUSE_TICKS = 2;
    static final double CRITICAL_MARGIN = 0.75;
    static final double CRITICAL_SWELLING_MARGIN = 1.0;
    static final double NORMAL_BLAST_RADIUS = 3.0;
    static final double POWERED_BLAST_RADIUS = 6.0;
    static final double REENGAGE_DISTANCE = 4.0;

    enum Action {
        INACTIVE,
        APPROACH,
        ATTACK,
        KITE,
        CRITICAL
    }

    record State(boolean kiting, int lastAttackTick) {
        static State initial() {
            return new State(false, Integer.MIN_VALUE / 2);
        }
    }

    record Observation(
            boolean targetCreeper,
            boolean profileAllowsCreeper,
            float creeperSwell,
            int fuseTicks,
            boolean creeperSwelling,
            boolean creeperPowered,
            double distance,
            boolean inReach,
            boolean attackCharged,
            boolean hasLos,
            int tick,
            boolean shieldAvailable,
            boolean blocking) {}

    record Decision(
            Action action,
            boolean attack,
            boolean retreat,
            boolean sprintRetreat,
            boolean shieldPriority,
            boolean critical) {
        static Decision inactive() {
            return new Decision(Action.INACTIVE, false, false, false, false, false);
        }
    }

    record Outcome(Decision decision, State state) {}

    private CombatCreeperPolicy() {}

    static Outcome decide(Observation observation, State previous) {
        State state = previous == null ? State.initial() : previous;
        if (observation == null
                || !observation.targetCreeper()
                || !observation.profileAllowsCreeper()) {
            return new Outcome(Decision.inactive(), state);
        }
        float swell = Math.max(0.0F, observation.creeperSwell());
        double blastRadius = observation.creeperPowered()
                ? POWERED_BLAST_RADIUS
                : NORMAL_BLAST_RADIUS;
        boolean blastEscape = inParryWindow(observation, blastRadius)
                // A lit creeper that is already inside the damage envelope is
                // an immediate blast threat even when the fuse estimate is
                // still high: attack and shield must yield to the sprint.
                || (observation.creeperSwelling()
                        && observation.distance()
                                <= blastRadius + CRITICAL_SWELLING_MARGIN);
        if (blastEscape) {
            // A shield never stops the explosion and takes five ticks to warm
            // up. Even an already-raised shield is released here: holding it
            // only halves the escape speed. Always sprint out, regardless of
            // the old shield state or an open attack window.
            return new Outcome(
                    new Decision(Action.CRITICAL, false, true, true, false, true),
                    new State(true, state.lastAttackTick()));
        }
        // Attack first: kiting must not suppress a legal low-fuse hit. In the
        // real client the attack cooldown resets attackCharged, so this still
        // produces one hit per charge rather than an attack every tick.
        // LOS is intentionally ignored: it is a cosmetic aiming hint only.
        boolean canAttack = observation.inReach()
                && observation.distance() <= ATTACK_REACH
                && observation.attackCharged()
                && swell <= ATTACK_MAX_SWELL;
        if (canAttack) {
            return new Outcome(
                    new Decision(Action.ATTACK, true, false, false, false, false),
                    new State(true, observation.tick()));
        }
        boolean kiting = state.kiting() || swell > KITE_SWELL;
        if (kiting) {
            int sinceAttack = observation.tick() - state.lastAttackTick();
            boolean attackedRecently = sinceAttack >= 0 && sinceAttack <= KITE_TICKS;
            boolean safeToApproach = swell <= KITE_SWELL
                    && !attackedRecently
                    && observation.distance() > REENGAGE_DISTANCE;
            if (!safeToApproach) {
                return new Outcome(
                        new Decision(Action.KITE, false, true, false, false, false),
                        new State(true, state.lastAttackTick()));
            }
            kiting = false;
        }
        return new Outcome(
                new Decision(Action.APPROACH, false, false, false, false, false),
                new State(kiting, state.lastAttackTick()));
    }

    /**
     * Shield parry only in the last few fuse ticks while the player is still
     * inside the blast radius plus a small margin. Unreadable fuse progress on a
     * lit fuse falls back to the older conservative swell-direction guard.
     */
    private static boolean inParryWindow(Observation observation, double blastRadius) {
        if (observation.fuseTicks() >= 0) {
            return observation.fuseTicks() <= PARRY_WINDOW_TICKS
                    && observation.distance() <= blastRadius + CRITICAL_MARGIN;
        }
        return observation.creeperSwelling()
                && observation.distance() <= blastRadius + CRITICAL_SWELLING_MARGIN;
    }

    static double blastRadius(boolean powered) {
        return powered ? POWERED_BLAST_RADIUS : NORMAL_BLAST_RADIUS;
    }
}
