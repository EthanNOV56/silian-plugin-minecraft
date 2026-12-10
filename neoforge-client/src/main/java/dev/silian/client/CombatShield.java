package dev.silian.client;

/**
 * Pure reactive projectile parry plus late-draw/axe guard. Vanilla shields need
 * five ticks of use before they block, so the controller asks this class every
 * tick and only applies the returned edges. A shield is raised for a creeper
 * shield-demand (the player is already blocking in the final two fuse ticks),
 * a melee threat, a non-owned projectile whose linear trajectory would
 * hit the player within {@link #PARRY_WINDOW_TICKS} ticks, a target that has
 * been drawing a ranged weapon for at least {@link #LATE_DRAW_TICKS} ticks in
 * the front arc within {@link #DRAW_GUARD_DISTANCE}, or a charged crossbow
 * aimed at the player. The late-draw trigger is aimed at the hard-difficulty
 * skeleton window (20-tick draw + 20-tick cooldown): it waits for the last ~6
 * draw ticks instead of pre-raising for the full draw, so the 1.9s safe window
 * stays mostly unshielded. Holding a bow without drawing, or the first 13 draw
 * ticks, is deliberately not a trigger.
 *
 * <p>C2 additions (all driven by explicit observation facts, so old-shape
 * observations keep the legacy behaviour):
 *
 * <ul>
 *   <li><b>Axe guard</b>: a frontal target holding an axe at
 *       {@link #AXE_GUARD_DISTANCE} that swings or just hit raises the shield
 *       only when no legal attack is available; when the attack window is open
 *       the controller trades instead of entering the vanilla axe shield
 *       disable. A nearly broken shield is preserved against ordinary melee
 *       chip damage.</li>
 *   <li><b>Backstab</b>: a blocking target whose shield does not face the
 *       player is not a shield-break target. The controller keeps the sword and
 *       attacks the unshielded side instead of switching to the axe.</li>
 *   <li><b>Shield durability/disable</b>: a disabled (axe-cooldown) shield never
 *       raises and a stale use is released; low durability suppresses
 *       pre-emptive holds but never a real projectile parry.</li>
 *   <li><b>Latency lead</b>: {@code latency_compensation} passes a bounded
 *       one-way lag so the late-draw/crossbow guard starts earlier; it can
 *       never finish the five-tick warmup faster than vanilla.</li>
 *   <li><b>Blockhit</b>: in a duel, hold the shield between our own swings when
 *       the opponent is close and no attack is ready; release exactly at the
 *       legal attack window. Default off.</li>
 * </ul>
 *
 * <p>P0 attack-first: a legal melee attack window outranks the reactive melee
 * guard, the post-hit blockhit hold and the duel blockhit guard. Those branches
 * return {@code attackAllowed=true, raise=false} (and release a shield already
 * up), so the shield can never starve our own swing. Only a real projectile
 * inside the parry window, a creeper demand, a late draw or an aimed crossbow
 * still outranks the attack. The controller additionally gates the post-hit
 * fact behind {@code duel_block_hit=true} in a duel; it is not a default
 * reaction to our own landed hit.
 *
 * <p>A shield already in use is kept for a creeper shield-demand, an imminent
 * projectile or a late draw, but is released before an attack or once no threat
 * remains. Duels additionally switch to an axe when the opponent is visibly
 * blocking and its shield faces the player.
 */
final class CombatShield {
    static final int WARMUP_TICKS = 5;
    static final double PARRY_WINDOW_TICKS = 6.0;
    static final int LATE_DRAW_TICKS = 14;
    static final double DRAW_GUARD_DISTANCE = 24.0;
    static final double SHIELD_DISTANCE = 3.6;
    static final double CROSSBOW_GUARD_DISTANCE = 16.0;
    static final double BLOCK_ARC_DEGREES = 90.0;
    /** An axe swing from a player inside this eye-to-centre distance is guarded. */
    static final double AXE_GUARD_DISTANCE = 3.0;
    /** At/below this remaining durability a melee hold is not pre-emptive. */
    static final double LOW_DURABILITY_RATIO = 0.12;

    private CombatShield() {}

    record Observation(
            boolean shieldAvailable,
            boolean blocking,
            int shieldUseTicks,
            double targetDistance,
            double targetBearingDegrees,
            boolean targetSwinging,
            boolean targetRecentlyHitByUs,
            boolean targetDrawingRanged,
            int targetDrawTicks,
            double projectileImpactTicks,
            boolean creeperNearby,
            boolean creeperSwelling,
            boolean attackWindow,
            boolean opponentBlocking,
            boolean axeAvailable,
            boolean targetCrossbow,
            boolean targetAimingAtPlayer,
            boolean targetCrossbowCharged,
            /** Target main hand is an axe. */
            boolean targetAxe,
            /**
             * The target's shield/look faces the player; false is a backstab
             * and suppresses the axe shield-break decision. Old-shape
             * observations default to true (legacy).
             */
            boolean targetShieldFacingUs,
            /** Remaining player shield durability ratio (1.0 when unknown). */
            double shieldDurabilityRatio,
            /** The player's shield is on the vanilla axe-disable cooldown. */
            boolean shieldDisabled,
            /** Bounded one-way lag used to start draw/crossbow guards earlier. */
            int latencyLeadTicks,
            /** C2 duel blockhit: hold the shield between own swings. */
            boolean blockHit) {
        /** Shape before the C2 axe/backstab/durability/latency/blockhit facts. */
        Observation(
                boolean shieldAvailable,
                boolean blocking,
                int shieldUseTicks,
                double targetDistance,
                double targetBearingDegrees,
                boolean targetSwinging,
                boolean targetRecentlyHitByUs,
                boolean targetDrawingRanged,
                int targetDrawTicks,
                double projectileImpactTicks,
                boolean creeperNearby,
                boolean creeperSwelling,
                boolean attackWindow,
                boolean opponentBlocking,
                boolean axeAvailable,
                boolean targetCrossbow,
                boolean targetAimingAtPlayer,
                boolean targetCrossbowCharged) {
            this(
                    shieldAvailable,
                    blocking,
                    shieldUseTicks,
                    targetDistance,
                    targetBearingDegrees,
                    targetSwinging,
                    targetRecentlyHitByUs,
                    targetDrawingRanged,
                    targetDrawTicks,
                    projectileImpactTicks,
                    creeperNearby,
                    creeperSwelling,
                    attackWindow,
                    opponentBlocking,
                    axeAvailable,
                    targetCrossbow,
                    targetAimingAtPlayer,
                    targetCrossbowCharged,
                    false,
                    true,
                    1.0,
                    false,
                    0,
                    false);
        }

        /** Shape before the charged-crossbow fact. */
        Observation(
                boolean shieldAvailable,
                boolean blocking,
                int shieldUseTicks,
                double targetDistance,
                double targetBearingDegrees,
                boolean targetSwinging,
                boolean targetRecentlyHitByUs,
                boolean targetDrawingRanged,
                int targetDrawTicks,
                double projectileImpactTicks,
                boolean creeperNearby,
                boolean creeperSwelling,
                boolean attackWindow,
                boolean opponentBlocking,
                boolean axeAvailable,
                boolean targetCrossbow,
                boolean targetAimingAtPlayer) {
            this(
                    shieldAvailable,
                    blocking,
                    shieldUseTicks,
                    targetDistance,
                    targetBearingDegrees,
                    targetSwinging,
                    targetRecentlyHitByUs,
                    targetDrawingRanged,
                    targetDrawTicks,
                    projectileImpactTicks,
                    creeperNearby,
                    creeperSwelling,
                    attackWindow,
                    opponentBlocking,
                    axeAvailable,
                    targetCrossbow,
                    targetAimingAtPlayer,
                    false);
        }

        /** Shape before crossbow guard facts. */
        Observation(
                boolean shieldAvailable,
                boolean blocking,
                int shieldUseTicks,
                double targetDistance,
                double targetBearingDegrees,
                boolean targetSwinging,
                boolean targetRecentlyHitByUs,
                boolean targetDrawingRanged,
                int targetDrawTicks,
                double projectileImpactTicks,
                boolean creeperNearby,
                boolean creeperSwelling,
                boolean attackWindow,
                boolean opponentBlocking,
                boolean axeAvailable) {
            this(
                    shieldAvailable,
                    blocking,
                    shieldUseTicks,
                    targetDistance,
                    targetBearingDegrees,
                    targetSwinging,
                    targetRecentlyHitByUs,
                    targetDrawingRanged,
                    targetDrawTicks,
                    projectileImpactTicks,
                    creeperNearby,
                    creeperSwelling,
                    attackWindow,
                    opponentBlocking,
                    axeAvailable,
                    false,
                    false);
        }
    }

    record Decision(boolean raise, boolean release, boolean warmed, boolean attackAllowed, boolean useAxe) {}

    static Decision decide(Observation observation) {
        if (observation == null) {
            return new Decision(false, false, false, false, false);
        }
        boolean warmed = observation.shieldUseTicks() >= WARMUP_TICKS;
        boolean opponentBlocking =
                observation.opponentBlocking() && observation.targetShieldFacingUs();
        boolean useAxe = observation.attackWindow()
                && opponentBlocking
                && observation.axeAvailable();
        if (!observation.shieldAvailable() || observation.shieldDisabled()) {
            // No usable shield: degrade to normal fighting, but release a stale
            // use state so the next item use starts cleanly.
            return new Decision(
                    false,
                    observation.blocking(),
                    false,
                    observation.attackWindow(),
                    useAxe);
        }
        boolean creeper = observation.creeperNearby() || observation.creeperSwelling();
        boolean frontal = blocksFrom(observation.targetBearingDegrees());
        int lead = Math.max(0, Math.min(CombatLatency.MAX_TICKS, observation.latencyLeadTicks()));
        // Late-draw guard: wait for the last ~6 ticks of the skeleton's 20-tick
        // draw instead of pre-raising for the whole hard-difficulty window. The
        // bounded latency lead only moves this edge earlier by the measured
        // one-way lag; vanilla still enforces the warmup.
        boolean drawingThreat = frontal
                && observation.targetDrawingRanged()
                && observation.targetDrawTicks() + lead >= LATE_DRAW_TICKS
                && observation.targetDistance() <= DRAW_GUARD_DISTANCE;
        // A crossbow can release quickly after charging; pre-raise while the
        // opponent is actually aiming at us, then release once it stops.
        boolean crossbowGuard = frontal
                && observation.targetCrossbow()
                && observation.targetCrossbowCharged()
                && observation.targetAimingAtPlayer()
                && observation.targetDistance() <= CROSSBOW_GUARD_DISTANCE;
        // Reactive parry: only a trajectory that would actually reach the
        // player inside the warmup window counts.
        boolean parryWindow = observation.projectileImpactTicks() >= 0.0
                && observation.projectileImpactTicks() <= PARRY_WINDOW_TICKS;
        boolean meleeThreat = observation.targetDistance() <= SHIELD_DISTANCE
                && frontal
                && (observation.targetSwinging() || observation.targetRecentlyHitByUs());
        boolean axeThreat = !observation.targetAxe()
                ? false
                : frontal
                        && observation.targetDistance() <= AXE_GUARD_DISTANCE
                        && (observation.targetSwinging() || observation.targetRecentlyHitByUs());
        boolean lowDurability =
                observation.shieldDurabilityRatio() > 0.0
                        && observation.shieldDurabilityRatio() <= LOW_DURABILITY_RATIO;
        boolean blockHitGuard = observation.blockHit()
                && frontal
                && !opponentBlocking
                && !observation.targetAxe()
                && observation.targetDistance() <= SHIELD_DISTANCE;
        // P0 attack-first rule: a legal melee swing outranks the post-hit
        // shield and the duel blockhit hold. Only a real projectile parry
        // still wins, because dropping the shield into an arrow loses the hit
        // and the health. The melee/blockhit branches below return this flag
        // instead of raising, so a shield hold can never starve the swing.
        // A sword cannot damage a raised shield. Paying the release tick is
        // only worth it when the axe can break it, or when the opponent is not
        // blocking at all.
        boolean attackPriority = observation.attackWindow()
                && !parryWindow
                && (!opponentBlocking || observation.axeAvailable());
        boolean threatened = creeper
                || meleeThreat
                || axeThreat
                || parryWindow
                || drawingThreat
                || crossbowGuard;
        if (observation.blocking()) {
            if (creeper) {
                return new Decision(false, false, warmed, false, false);
            }
            if (parryWindow) {
                // The projectile is about to land: do not drop the shield into
                // it just because a melee attack window happens to be open.
                return new Decision(false, false, warmed, false, false);
            }
            if (drawingThreat || crossbowGuard) {
                // The draw is in its final ticks, or a crossbow is aimed at
                // us; keep covering the warmup.
                return new Decision(false, false, warmed, false, false);
            }
            if (axeThreat) {
                if (observation.attackWindow()) {
                    // Trading is better than eating an axe hit that disables
                    // the shield for five seconds.
                    return new Decision(false, true, warmed, true, useAxe);
                }
                if (lowDurability) {
                    // Do not spend the last shield durability on a melee axe
                    // hit that will disable it anyway.
                    return new Decision(false, true, warmed, false, false);
                }
                return new Decision(false, false, warmed, false, false);
            }
            if (observation.attackWindow()) {
                // Attack first: release the shield and let the same attack
                // window swing instead of holding a shield that suppresses it.
                // A blocking opponent still needs the axe to make that swing
                // useful; otherwise release and wait for the shield to drop.
                return new Decision(false, true, warmed, attackPriority, useAxe);
            }
            if (!threatened) {
                return new Decision(false, true, warmed, false, false);
            }
            if (lowDurability && meleeThreat) {
                return new Decision(false, true, warmed, false, false);
            }
            return new Decision(false, false, warmed, false, false);
        }
        if (creeper) {
            return new Decision(true, false, warmed, false, false);
        }
        if (parryWindow) {
            return new Decision(true, false, warmed, false, false);
        }
        if (drawingThreat || crossbowGuard) {
            return new Decision(true, false, warmed, false, false);
        }
        if (axeThreat) {
            if (observation.attackWindow()) {
                return new Decision(false, false, warmed, true, useAxe);
            }
            if (lowDurability) {
                return new Decision(false, false, warmed, false, false);
            }
            return new Decision(true, false, warmed, false, false);
        }
        if (meleeThreat) {
            if (attackPriority) {
                // The target is swinging or we just hit it, but our own swing
                // is legal this tick: trade instead of raising the shield.
                return new Decision(false, false, warmed, true, useAxe);
            }
            if (lowDurability) {
                return new Decision(false, false, warmed, false, false);
            }
            return new Decision(true, false, warmed, false, false);
        }
        if (blockHitGuard) {
            if (attackPriority) {
                // Duel blockhit holds the shield only between swings.
                return new Decision(false, false, warmed, true, useAxe);
            }
            if (lowDurability) {
                return new Decision(false, false, warmed, false, false);
            }
            return new Decision(true, false, warmed, false, false);
        }
        boolean attack = observation.attackWindow()
                && (!opponentBlocking || observation.axeAvailable());
        return new Decision(false, false, warmed, attack, useAxe);
    }

    static boolean blocksFrom(double bearingDegrees) {
        return Math.abs(PlayerAim.wrapDegrees(bearingDegrees)) <= BLOCK_ARC_DEGREES;
    }

    static boolean warmed(int shieldUseTicks) {
        return shieldUseTicks >= WARMUP_TICKS;
    }
}
