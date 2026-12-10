package dev.silian.client;

import java.util.List;

/**
 * Pure PvE combat policy. It is the first (and currently only) consumer of the
 * shared decision kernel: the same {@link CombatFacts} + {@link CombatPolicyState}
 * always produce one {@link CombatPlan}, with no Minecraft access and no
 * mutation.
 *
 * <p>Target choice is nearest-legal plus commitment: the current target is
 * kept while it is alive and legal under the profile/leash; it is only replaced
 * by a new body already in attack reach while the current one is not, or by a
 * closing melee body that will reach us first. There is no creeper focus: an
 * unarmed creeper is an ordinary candidate, while an armed one triggers
 * {@link CombatPlan.Action#EVADE}. Line of sight is deliberately not a target
 * input; {@code hasLos} is only an aiming/telemetry fact.
 *
 * <p>Both sides of the exchange use {@link CombatReach}. Melee uses the
 * {@code [enemyThreat + margin, attackReach]} band, where
 * {@link CombatReach#attackReach} is the single shared attack gate (not the
 * legacy 2.95 + {@code inReach}), so a normal zombie at its safe 3.05-3.3 band
 * is attackable and a band that exists is always swingable at its outer edge; a
 * target that out-reaches us produces an empty band and is answered with
 * ranged, retreat or a hit-and-run trade, never a stand-still. Bow/crossbow
 * style is only entered when {@link CombatRangedBudget} proves the draw can
 * finish and no armed creeper/blast exists, with a hard no-progress latch.
 *
 * <p>Movement is an engagement ring plus repulsion from other threats and a
 * hazard side-step; attack is orthogonal to it (a charged in-reach swing fires
 * while retreating or strafing) with a per-target 10-tick i-frame and a
 * weapon-change gate. The shield channel is inter-swing (raise while an attack
 * is not ready and a melee threat is inside the danger radius, release into the
 * attack) plus real projectile parry and late-draw/crossbow guard, but an
 * already-charging own draw is never cancelled by a target late draw. During a
 * PvE draw the policy does not aim every tick: {@code aim} is set only for the
 * last two charge ticks and a release needs an actual ballistics solution.
 */
final class PveCombatPolicy implements CombatPolicy {
    /** Desired melee spacing margin inside the safe band. */
    static final double SPACING_MARGIN = 0.25;
    /** Bow ring style: hold 8..12 while a draw is possible. */
    static final double RANGED_RING_MIN = 8.0;
    static final double RANGED_RING_MAX = 12.0;
    /** A body inside this radius forbids a fresh PvE draw (legacy guard). */
    static final double CLOSE_GUARD_DISTANCE = 6.0;
    /** Minimum time held in a style before an ordinary switch is allowed. */
    static final int STYLE_MIN_HOLD_TICKS = 12;
    /** Ranged commits without damage/shots give up for the latch cooldown. */
    static final int RANGED_NO_PROGRESS_LATCH_TICKS = 40;
    static final int RANGED_GIVE_UP_TICKS = 40;
    /** A charged draw may hold this long before it is cancelled. */
    static final int MAX_DRAW_HOLD_TICKS = 10;
    /**
     * After the draw is charged, aim for at most this many ticks waiting for a
     * perfect ballistic solution; then release anyway. A live server can keep
     * the sampled yaw/pitch one tick behind the aim write, and a full draw must
     * never become a zero-shot hold because the alignment never settles.
     */
    static final int RANGED_AIM_GRACE_TICKS = 3;
    /** Per-target swing i-frame. */
    static final int ATTACK_IFRAME_TICKS = 10;
    static final double AIM_TOLERANCE_DEGREES = 1.0;
    static final double REPULSION_RADIUS = 6.0;
    static final double STRAFE_IMPULSE = 0.6;
    static final int STRAFE_FLIP_TICKS = 40;
    static final int CREEPER_KITE_TICKS = 20;
    static final double CREEPER_REENGAGE_DISTANCE = 4.0;
    static final double CREEPER_SWELL_ATTACK_MAX = 0.15F;
    static final double CREEPER_DESIRED_DISTANCE = 2.85;
    /**
     * Minimum time a RANGED session stays in its emergency melee fallback
     * after the shot becomes viable again, so a target crossing the viability
     * edge cannot flap the hotbar every tick.
     */
    static final int RANGED_FALLBACK_HOLD_TICKS = 4;
    /** Conservative one-swing kill threshold for the mixed finish rule. */
    static final float PROACTIVE_FINISH_HEALTH = 4.0F;
    /**
     * A non-creeper target this low can be finished before a swelling secondary
     * creeper becomes critical; keep committing to it while using movement to
     * stay out of the blast volume instead of starting a full retreat.
     */
    static final float FINISH_COMMIT_HEALTH = 16.0F;
    /** Tick alignment slack for the finishing window estimate. */
    static final int FINISH_TOLERANCE_TICKS = 2;
    /** Allow the mixed finish swing just beyond the attack gate. */
    static final double PROACTIVE_FINISH_MARGIN = 1.0;
    /** A closer swinging body inside this radius counts as a melee threat. */
    static final double PROACTIVE_THREAT_DISTANCE = RANGED_RING_MIN;
    static final double PROACTIVE_THREAT_CLOSER_MARGIN = 1.0;

    /** Creeper sub-state; {@code EVADE} is a hard survival action. */
    enum CreeperMode {
        INACTIVE,
        APPROACH,
        ATTACK,
        KITE,
        EVADE
    }

    record CreeperIntent(
            CreeperMode mode,
            boolean attack,
            boolean sprint,
            boolean backpedal,
            boolean shieldFallback,
            boolean lateral) {
        static final CreeperIntent INACTIVE =
                new CreeperIntent(CreeperMode.INACTIVE, false, false, false, false, false);

        boolean evading() {
            return mode == CreeperMode.EVADE;
        }
    }

    record RangedIntent(
            boolean startDraw,
            boolean releaseDraw,
            boolean cancelDraw,
            boolean aim,
            String reason) {
        static final RangedIntent NONE = new RangedIntent(false, false, false, false, "");
    }

    @Override
    public CombatPlan decide(CombatFacts facts, CombatPolicyState state) {
        // LOS is a cosmetic aiming hint: it never decides the target.
        CombatTarget target = chooseTarget(facts.targets(), facts.currentTarget());
        CombatTarget swelling = facts.swellingCreeperNearby();
        if (target != null
                && target.creeper()
                && swelling != null
                && facts.currentTarget() != null
                && !facts.currentTarget().creeper()
                && facts.currentTarget().alive()
                && facts.currentTarget().health() > 0.0F
                && facts.currentTarget().health() <= FINISH_COMMIT_HEALTH) {
            CombatTarget committed = find(facts.targets(), facts.currentTarget().entityId());
            if (committed != null) {
                // Finish the low-health non-creeper instead of switching to the
                // creeper merely because it walked into reach first.
                target = committed;
            }
        }
        if (target == null) {
            return CombatPlan.idle("no_target");
        }
        boolean finishWindow = swelling != null
                && !target.creeper()
                && target.health() > 0.0F
                && target.health() <= FINISH_COMMIT_HEALTH
                && canFinishBeforeCreeperCritical(facts, target, swelling);
        CreeperIntent targetCreeper = creeperIntent(facts, state, target);
        // A creeper other than the current target can also own survival. The
        // survival intent is computed against that body so a backpedal/shield
        // fallback never points at the wrong mob. A target that is not a
        // creeper yields to any swelling creeper inside its blast envelope; a
        // target creeper keeps its hit-and-run logic until the fuse is final.
        CombatTarget critical = facts.blastCreeper();
        CreeperIntent survival;
        if (targetCreeper.mode() == CreeperMode.EVADE) {
            survival = targetCreeper;
        } else if (critical != null && !finishWindow) {
            survival = evade(facts, critical);
        } else if (target != null && !target.creeper()) {
            survival = swelling != null && !finishWindow
                    ? evade(facts, swelling)
                    : targetCreeper;
        } else {
            survival = targetCreeper;
        }
        boolean blast = !finishWindow && (survival.evading() || critical != null);
        // C1a projectile defense owns the tick before style/spacing when a
        // predicted hit is actionable. A creeper blast still wins (survival
        // above), and a non-lethal arrow yields to a real crit/kill window.
        // The controller already faced a shield source before this decision.
        ProjectileDefense.Decision projectile = projectileDefense(facts, target);
        if (projectile.active()) {
            CombatReach.Band meleeBand = CombatReach.meleeBand(target);
            boolean evading = projectile.evading();
            boolean cancelDraw = facts.drawing()
                    && (evading || projectile.shield().raise());
            return new CombatPlan(
                    target.entityId(),
                    CombatPvpPolicy.Style.MELEE,
                    evading ? CombatPlan.Action.EVADE : CombatPlan.Action.MELEE,
                    meleeBand.inner(),
                    meleeBand.outer(),
                    meleeBand.exists(),
                    projectile.movement(),
                    false,
                    projectile.shield(),
                    false,
                    false,
                    cancelDraw,
                    false,
                    projectile.reason(),
                    0);
        }
        if (lowHealth(facts) && !survival.evading() && !blast) {
            // Survival now belongs to the policy kernel: the controller no
            // longer pre-empts the policy with the legacy retreat state. A
            // creeper blast/projectile still wins above this branch.
            CombatReach.Band meleeBand = CombatReach.meleeBand(target);
            CombatPlan.ShieldPlan retreatShield =
                    shieldPlan(facts, state, target, survival, blast,
                            CombatPvpPolicy.Style.MELEE);
            return new CombatPlan(
                    target.entityId(),
                    CombatPvpPolicy.Style.MELEE,
                    CombatPlan.Action.RETREAT,
                    meleeBand.inner(),
                    meleeBand.outer(),
                    meleeBand.exists(),
                    facts.hazardBehind()
                            ? CombatPlan.Movement.IDLE
                            : new CombatPlan.Movement(-1.0F, 0.0F, true, false),
                    false,
                    retreatShield,
                    false,
                    false,
                    facts.drawing(),
                    false,
                    "policy:low_health",
                    0);
        }
        CombatPvpPolicy.Style style = chooseStyle(facts, state, target, survival, blast);
        CombatPlan.ShieldPlan shield =
                shieldPlan(facts, state, target, survival, blast, style);
        if (shield.raise() && style == CombatPvpPolicy.Style.RANGED) {
            // A raised shield and a fresh draw cannot coexist. The late-draw /
            // crossbow guard wins for this tick and the bow is put away; a
            // live own draw is handled inside the shield channel (it returns
            // NONE unless a real projectile is inside the warmup).
            style = CombatPvpPolicy.Style.MELEE;
        }
        CombatReach.Band meleeBand = CombatReach.meleeBand(target);
        CombatReach.Band band = style == CombatPvpPolicy.Style.RANGED
                ? rangedBand(facts, target)
                : meleeBand;
        CombatPlan.Action action;
        CombatPlan.Movement movement;
        String actionReason;
        if (survival.evading()) {
            action = CombatPlan.Action.EVADE;
            movement = evadeMovement(survival, facts.tick());
            actionReason = survival.shieldFallback()
                    ? "blast_shield_fallback"
                    : survival.backpedal() ? "blast_backpedal" : "blast_escape";
        } else if (targetCreeper.mode() != CreeperMode.INACTIVE) {
            action = targetCreeper.mode() == CreeperMode.KITE
                    ? CombatPlan.Action.RETREAT
                    : CombatPlan.Action.MELEE;
            movement = creeperMovement(facts, target, targetCreeper);
            actionReason =
                    "creeper_" + targetCreeper.mode().name().toLowerCase(java.util.Locale.ROOT);
        } else if (style == CombatPvpPolicy.Style.RANGED) {
            action = CombatPlan.Action.RANGED;
            movement = rangedMovement(facts, target);
            actionReason = "ranged_ring";
        } else {
            boolean emptyBand = !meleeBand.exists();
            action = emptyBand ? CombatPlan.Action.RETREAT : CombatPlan.Action.MELEE;
            movement = meleeMovement(facts, target, meleeBand);
            actionReason = emptyBand ? "melee_band_empty_trade" : "melee_ring";
        }
        RangedIntent ranged = rangedIntent(facts, state, target, style, blast);
        boolean attack = attack(facts, state, target, survival, style, shield, blast);
        int commitUntil = commitDeadline(facts, style, action, ranged);
        if (facts.stance() == CombatStance.RANGED
                && style == CombatPvpPolicy.Style.MELEE
                && !rangedViable(facts, target)) {
            // The emergency fallback owns a short hysteresis hold. Reuse the
            // previous deadline while it is still live so the hold cannot be
            // extended forever by recomputing tick + hold every tick.
            commitUntil = state.style() == CombatPvpPolicy.Style.MELEE
                            && state.commitUntilTick() > facts.tick()
                    ? state.commitUntilTick()
                    : facts.tick() + RANGED_FALLBACK_HOLD_TICKS;
        }
        String reason = actionReason + ":" + styleReason(facts, state, target, targetCreeper, blast);
        if (ranged.reason() != null && !ranged.reason().isEmpty()) {
            reason = reason + ":" + ranged.reason();
        }
        return new CombatPlan(
                target.entityId(),
                style,
                action,
                band.inner(),
                band.outer(),
                band.exists(),
                movement,
                attack,
                shield,
                ranged.startDraw(),
                ranged.releaseDraw(),
                ranged.cancelDraw(),
                ranged.aim(),
                reason,
                commitUntil);
    }

    // ------------------------------------------------------------------
    // Target commitment
    // ------------------------------------------------------------------

    /**
     * Nearest legal plus commitment. {@code current} may be outside
     * {@code candidates} (dead, profiled out or beyond the leash); that is the
     * "no longer fightable" case and falls through to the nearest candidate.
     *
     * <p>Line of sight is deliberately absent here. Silian fights from client
     * knowledge, so a wall does not make a body a non-target; no LOS-based
     * grace window is needed.
     */
    static CombatTarget chooseTarget(
            List<CombatTarget> candidates, CombatTarget current) {
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        CombatTarget legalCurrent = current == null ? null : find(candidates, current.entityId());
        if (legalCurrent != null && legalCurrent.alive() && legalCurrent.health() > 0.0F) {
            if (!meleeAttackable(legalCurrent)) {
                CombatTarget inReach = nearestAttackable(candidates);
                if (inReach != null && inReach.entityId() != legalCurrent.entityId()) {
                    return inReach;
                }
                // "New target in reach" also covers a closing melee body that
                // will reach us first: a body inside the close-guard radius and
                // meaningfully nearer replaces an unattackable far target. The
                // 1.0 margin prevents same-distance churn.
                CombatTarget closing = nearestClosingThreat(candidates, legalCurrent);
                if (closing != null) {
                    return closing;
                }
            }
            return legalCurrent;
        }
        return nearest(candidates);
    }

    /**
     * In our melee reach and actually worth swinging at: an armed creeper is
     * a survival problem, not a melee target, so it never counts as
     * "attackable" for target commitment.
     */
    private static boolean meleeAttackable(CombatTarget candidate) {
        // Target commitment uses the melee AABB volume, not LOS (a wall does
        // not make a body a non-target). The actual swing/HOLD path uses
        // CombatAttackability.swing, which adds LOS and is checked separately.
        return CombatAttackability.inVolume(candidate)
                && !(candidate.creeper() && armedCreeperForDraw(candidate));
    }

    private static CombatTarget nearestClosingThreat(
            List<CombatTarget> candidates, CombatTarget current) {
        CombatTarget best = null;
        for (CombatTarget candidate : candidates) {
            if (candidate == null
                    || !candidate.alive()
                    || candidate.health() <= 0.0F
                    || candidate.distance() > CLOSE_GUARD_DISTANCE
                    || candidate.distance() > current.distance() - 1.0) {
                continue;
            }
            if (best == null || closer(candidate, best)) {
                best = candidate;
            }
        }
        return best;
    }

    private static CombatTarget nearestAttackable(List<CombatTarget> candidates) {
        CombatTarget best = null;
        for (CombatTarget candidate : candidates) {
            if (candidate == null
                    || !candidate.alive()
                    || candidate.health() <= 0.0F
                    || !meleeAttackable(candidate)) {
                continue;
            }
            if (best == null || closer(candidate, best)) {
                best = candidate;
            }
        }
        return best;
    }

    private static CombatTarget nearest(List<CombatTarget> candidates) {
        CombatTarget best = null;
        for (CombatTarget candidate : candidates) {
            if (candidate == null || !candidate.alive() || candidate.health() <= 0.0F) {
                continue;
            }
            if (best == null || closer(candidate, best)) {
                best = candidate;
            }
        }
        return best;
    }

    private static boolean closer(CombatTarget candidate, CombatTarget best) {
        return candidate.distance() < best.distance()
                || (candidate.distance() == best.distance()
                        && candidate.entityId() < best.entityId());
    }

    private static CombatTarget find(List<CombatTarget> candidates, int entityId) {
        for (CombatTarget candidate : candidates) {
            if (candidate != null && candidate.entityId() == entityId) {
                return candidate;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------
    // Creeper sub-policy (P0 hit-and-run semantics, re-expressed purely)
    // ------------------------------------------------------------------

    static CreeperIntent creeperIntent(
            CombatFacts facts, CombatPolicyState state, CombatTarget target) {
        if (target == null || !target.creeper()) {
            return CreeperIntent.INACTIVE;
        }
        if (criticalCreeper(target)) {
            return evade(facts, target);
        }
        boolean armed = target.swelling() || target.creeperFuseTicks() >= 0;
        if (armed && target.creeperSwell() > CREEPER_SWELL_ATTACK_MAX) {
            // Swelling above the hit-and-run ceiling: use the shared
            // SimplePvePolicy survival geometry (stand still outside the blast,
            // backpedal, lateral sprint or the last-resort shield).
            return evade(facts, target);
        }
        boolean canAttack = target.distance() <= CombatReach.attackReach(target)
                && facts.player().attackStrength() + 1.0E-6F >= CombatCrit.MIN_CHARGE
                && target.creeperSwell() <= CREEPER_SWELL_ATTACK_MAX;
        int lastAttack = state.lastAttackTick(target.entityId());
        int sinceAttack = facts.tick() - lastAttack;
        boolean attackedRecently = sinceAttack >= 0 && sinceAttack <= CREEPER_KITE_TICKS;
        boolean kiting = target.creeperSwell() > CombatCreeperPolicy.KITE_SWELL
                || attackedRecently;
        if (kiting) {
            boolean safeToApproach = target.creeperSwell()
                            <= CombatCreeperPolicy.KITE_SWELL
                    && !attackedRecently
                    && target.distance() > CREEPER_REENGAGE_DISTANCE;
            if (!safeToApproach) {
                return new CreeperIntent(CreeperMode.KITE, false, false, false, false, false);
            }
        }
        if (canAttack) {
            return new CreeperIntent(CreeperMode.ATTACK, true, false, false, false, false);
        }
        return new CreeperIntent(CreeperMode.APPROACH, false, false, false, false, false);
    }

    /**
     * True only when the fuse is close enough to hurt us now. A merely lit
     * creeper outside the final fuse window is a normal (if dangerous) target:
     * the hit-and-run kite keeps it out of the final window until it is killed.
     * This distinction is what lets PvE actually attack a creeper instead of
     * evading forever.
     */
    static boolean criticalCreeper(CombatTarget creeper) {
        if (creeper == null || !creeper.creeper()) {
            return false;
        }
        double blast = CombatCreeperPolicy.blastRadius(creeper.creeperPowered());
        int fuse = creeper.creeperFuseTicks();
        if (fuse >= 0) {
            return fuse <= CombatCreeperPolicy.PARRY_WINDOW_TICKS
                    && creeper.distance() <= blast + CombatCreeperPolicy.CRITICAL_MARGIN;
        }
        return creeper.swelling()
                && creeper.distance()
                        <= blast + CombatCreeperPolicy.CRITICAL_SWELLING_MARGIN;
    }

    /**
     * Planning-only shield startup in ticks. A cold shield needs the effective
     * 6 ticks (5 warmup + 1 settle); a partially warmed shield keeps only the
     * remaining startup, a shield past warmup but not yet blocking needs one
     * settle tick, and a blocking shield needs none.
     */
    static int shieldStartupTicks(CombatFacts facts) {
        if (facts == null || !facts.shieldAvailable()) {
            return 0;
        }
        if (facts.player() != null && facts.player().blocking()) {
            return 0;
        }
        int used = Math.max(0, facts.shieldUseTicks());
        if (used >= CombatShield.WARMUP_TICKS) {
            return SimplePvePolicy.SHIELD_SETTLE_TICKS;
        }
        return Math.max(0, SimplePvePolicy.EFFECTIVE_COLD_SHIELD_TICKS - used);
    }

    /**
     * Survival creeper intent. {@link SimplePvePolicy} compares sprinting,
     * standing behind a shield after its real startup, and sprinting before
     * raising the shield. The shield startup includes the 6-tick effective cold
     * cost (5 warmup + 1 settle), a use-lock transition when a bow is drawing,
     * and a facing transition when the creeper is outside the front arc. The
     * engine treats {@code EVADE} as a hard safety intent that no later channel
     * may override.
     */
    static CreeperIntent evade(CombatFacts facts, CombatTarget creeper) {
        if (creeper == null) {
            return CreeperIntent.INACTIVE;
        }
        double observedCreeperSpeed = Math.max(0.0, creeper.movementSpeed());
        double creeperSpeed = observedCreeperSpeed > 0.0
                ? Math.min(0.5, observedCreeperSpeed)
                : SimplePvePolicy.DEFAULT_CREEPER_SPEED;
        int shieldStartup = shieldStartupTicks(facts);
        boolean frontal = true;
        if (facts.player() != null) {
            double bearing = CombatAim.bearingDegrees(
                    facts.player().yaw(), creeper.relativeX(), creeper.relativeZ());
            frontal = CombatShield.blocksFrom(bearing);
        }
        int shieldTransition = 0;
        if (facts.drawing()) {
            // The bow owns the use and must be released before the shield can
            // be acquired on a later tick.
            shieldTransition += SimplePvePolicy.USE_LOCK_TRANSITION_TICKS;
        }
        if (!frontal) {
            shieldTransition += SimplePvePolicy.FACING_TRANSITION_TICKS;
        }
        SimplePvePolicy.Choice choice = SimplePvePolicy.chooseEscape(
                creeper.swelling(),
                creeper.creeperFuseTicks(),
                creeper.distance(),
                creeper.creeperPowered(),
                SimplePvePolicy.PLAYER_SPRINT_SPEED,
                creeperSpeed,
                !facts.hazardAhead(),
                true,
                facts.shieldAvailable(),
                shieldStartup,
                shieldTransition);
        SimplePvePolicy.Decision decision = choice.decision();
        if (!decision.dangerous()) {
            // Not inside a danger envelope: fall back to the normal hit-and-run
            // kite instead of freezing on an EVADE with no movement.
            return new CreeperIntent(CreeperMode.KITE, false, false, false, false, false);
        }
        return new CreeperIntent(
                CreeperMode.EVADE,
                false,
                decision.sprint(),
                false,
                decision.shield(),
                decision.lateral());
    }

    /**
     * True when the current non-creeper target can be finished in the time the
     * swelling secondary creeper still needs to reach its critical blast
     * window. This lets the policy finish the kill while positioning rather
     * than retreating at the first swell.
     */
    static boolean canFinishBeforeCreeperCritical(
            CombatFacts facts, CombatTarget target, CombatTarget creeper) {
        if (target == null
                || target.creeper()
                || !target.alive()
                || target.health() <= 0.0F
                || target.health() > FINISH_COMMIT_HEALTH
                || creeper == null
                || !creeper.creeper()) {
            return false;
        }
        if (target.health() <= 2.0F * PROACTIVE_FINISH_HEALTH) {
            // Two sword hits finish this body; spend the remaining window on
            // the kill even if the creeper is already in its final fuse.
            return true;
        }
        int fuse = creeper.creeperFuseTicks();
        if (fuse < 0) {
            return false;
        }
        int hits = (int) Math.ceil(target.health() / 4.0);
        int neededTicks = Math.max(0, (hits - 1) * ATTACK_IFRAME_TICKS);
        // Two ticks of tolerance for attack-charge, shield-release and scan
        // alignment; beyond that the kill cannot land before the blast window.
        return fuse + FINISH_TOLERANCE_TICKS >= neededTicks;
    }

    // ------------------------------------------------------------------
    // Style
    // ------------------------------------------------------------------

    static CombatPvpPolicy.Style chooseStyle(
            CombatFacts facts,
            CombatPolicyState state,
            CombatTarget target,
            CreeperIntent creeper,
            boolean blast) {
        if (target == null || blast) {
            return CombatPvpPolicy.Style.MELEE;
        }
        if (creeper.mode() == CreeperMode.EVADE) {
            return CombatPvpPolicy.Style.MELEE;
        }
        CombatStance stance = facts.stance();
        if (stance == CombatStance.MELEE) {
            // Melee-only is compulsory even when a bow is in the hotbar.
            return CombatPvpPolicy.Style.MELEE;
        }
        if (stance == CombatStance.MIXED && state.rangedLatched(facts.tick())) {
            // The legacy anti-stall latch owns mixed mode even over a live
            // draw; RANGED is ranged-only and ignores it.
            return CombatPvpPolicy.Style.MELEE;
        }
        if (facts.drawingForCurrent()) {
            // A live draw keeps the bow: only an exhausted hold may end it.
            // A target late draw must not cancel our own draw.
            if (facts.drawTicks() > facts.chargeTicks() + MAX_DRAW_HOLD_TICKS) {
                return CombatPvpPolicy.Style.MELEE;
            }
            return CombatPvpPolicy.Style.RANGED;
        }
        if (stance == CombatStance.MIXED) {
            if (facts.rangedSafeWindow()) {
                // The post-shot window is for closing and swinging. A live
                // draw above is still preserved.
                return CombatPvpPolicy.Style.MELEE;
            }
            if (target.creeper() && armedCreeperForDraw(target)) {
                return CombatPvpPolicy.Style.MELEE;
            }
            if (proactiveMelee(facts, target)) {
                return CombatPvpPolicy.Style.MELEE;
            }
            if (facts.style() == CombatPvpPolicy.Style.RANGED
                    && state.ticksInMode() < STYLE_MIN_HOLD_TICKS
                    && canHoldRanged(facts, target)) {
                return CombatPvpPolicy.Style.RANGED;
            }
            return canStartDraw(facts, target)
                    ? CombatPvpPolicy.Style.RANGED
                    : CombatPvpPolicy.Style.MELEE;
        }
        // RANGED stance: ranged is the only proactive offense. Melee is the
        // emergency fallback when no shot is viable, plus a short hysteresis
        // hold after viability returns.
        if (!rangedViable(facts, target)) {
            return CombatPvpPolicy.Style.MELEE;
        }
        if (state.style() == CombatPvpPolicy.Style.MELEE
                && state.commitUntilTick() > facts.tick()) {
            return CombatPvpPolicy.Style.MELEE;
        }
        return CombatPvpPolicy.Style.RANGED;
    }

    /**
     * Mixed-stance proactive-melee rule. Melee is first-class only when it is
     * the better immediate output: an attackable charged target, a one-hit
     * finish just past the attack gate, or a closer swinging melee threat.
     * Otherwise a viable shot stays ranged.
     */
    static boolean proactiveMelee(CombatFacts facts, CombatTarget target) {
        if (facts == null
                || facts.player() == null
                || target == null
                || !target.alive()
                || target.health() <= 0.0F) {
            return false;
        }
        boolean charged = facts.player().attackStrength() + 1.0E-6F
                >= CombatCrit.MIN_CHARGE;
        double reach = CombatReach.attackReach(target);
        if (charged && target.distance() <= reach) {
            return true;
        }
        if (target.health() <= PROACTIVE_FINISH_HEALTH
                && target.distance() <= reach + PROACTIVE_FINISH_MARGIN) {
            return true;
        }
        for (CombatTarget threat : facts.threats()) {
            if (threat == null
                    || !threat.alive()
                    || threat.health() <= 0.0F
                    || threat.entityId() == target.entityId()
                    || threat.creeper()
                    || !threat.swinging()
                    || threat.distance() > PROACTIVE_THREAT_DISTANCE) {
                continue;
            }
            if (threat.distance() <= target.distance() - PROACTIVE_THREAT_CLOSER_MARGIN) {
                return true;
            }
        }
        return false;
    }

    private static String styleReason(
            CombatFacts facts,
            CombatPolicyState state,
            CombatTarget target,
            CreeperIntent creeper,
            boolean blast) {
        if (blast || creeper.mode() == CreeperMode.EVADE) {
            return "blast";
        }
        if (target == null) {
            return "no_target";
        }
        CombatStance stance = facts.stance();
        if (stance == CombatStance.MELEE) {
            return "melee_only";
        }
        if (stance == CombatStance.MIXED && state.rangedLatched(facts.tick())) {
            return "ranged_no_progress_latch";
        }
        if (facts.drawingForCurrent()) {
            return facts.drawTicks() > facts.chargeTicks() + MAX_DRAW_HOLD_TICKS
                    ? "max_hold"
                    : "live_draw";
        }
        if (stance == CombatStance.RANGED) {
            if (!rangedViable(facts, target)) {
                return "ranged_fallback";
            }
            if (state.style() == CombatPvpPolicy.Style.MELEE
                    && state.commitUntilTick() > facts.tick()) {
                return "ranged_hysteresis";
            }
            return "ranged_viable";
        }
        if (facts.rangedSafeWindow()) {
            return "safe_window";
        }
        if (target.creeper() && armedCreeperForDraw(target)) {
            return "armed_creeper";
        }
        if (proactiveMelee(facts, target)) {
            return "mixed_proactive_melee";
        }
        if (canStartDraw(facts, target)) {
            return "draw_feasible";
        }
        return "draw_infeasible";
    }

    /**
     * Any lit creeper in the scan vetoes a fresh draw: a fuse shorter than the
     * draw would force a cancel mid-animation. Distance does not matter here;
     * the conservative veto is inherited from the P0 draw budget.
     */
    static boolean armedCreeperAnywhere(CombatFacts facts) {
        for (CombatTarget candidate : facts.threats()) {
            if (candidate == null || !candidate.alive() || !candidate.creeper()) {
                continue;
            }
            int fuse = candidate.creeperFuseTicks();
            if (candidate.swelling()
                    || (fuse >= 0 && fuse <= facts.chargeTicks() + 2)) {
                return true;
            }
        }
        return false;
    }

    static boolean armedCreeperForDraw(CombatTarget target) {
        return target != null
                && target.creeper()
                && (target.swelling() || target.creeperFuseTicks() >= 0);
    }

    /**
     * True when a ranged action is a viable proactive offense for this tick:
     * a live draw for the current target is always viable; otherwise the
     * target must be outside melee reach and either a charged crossbow is
     * ready or a full draw passes {@link #canStartDraw}. This single predicate
     * is shared by the policy and the engine's MODALITY guard so a pure-ranged
     * session cannot melee while a shot is actually possible.
     */
    static boolean rangedViable(CombatFacts facts, CombatTarget target) {
        if (facts == null || target == null) {
            return false;
        }
        if (facts.drawingForCurrent()) {
            return true;
        }
        if (target.distance() <= CombatReach.attackReach(target)) {
            // Inside our swing reach and not already drawing: the bow cannot
            // finish before the exchange, so melee is the emergency fallback.
            return false;
        }
        if (facts.loadout() != null
                && facts.loadout().crossbowCharged()
                && facts.loadout().rangedChoice() == CombatLoadout.RangedChoice.CROSSBOW) {
            return true;
        }
        return canStartDraw(facts, target);
    }

    /** True when a full draw can finish outside the target's threat reach. */
    static boolean canStartDraw(CombatFacts facts, CombatTarget target) {
        if (facts == null || target == null || facts.loadout() == null) {
            return false;
        }
        if (!facts.loadout().hasRanged() || !facts.loadout().canShoot()) {
            return false;
        }
        CombatLoadout.RangedChoice choice = facts.loadout().rangedChoice();
        if (choice == CombatLoadout.RangedChoice.NONE) {
            return false;
        }
        if (target.creeper() && armedCreeperForDraw(target)) {
            return false;
        }
        if (facts.blastCreeper() != null || closeGuard(facts) || armedCreeperAnywhere(facts)) {
            return false;
        }
        CombatReach.Band band = CombatReach.rangedBand(target, choice);
        if (!band.exists()) {
            return false;
        }
        return CombatRangedBudget.expectedDistanceAllows(
                target, facts.chargeTicks(), closingSpeed(target), choice);
    }

    private static boolean canHoldRanged(CombatFacts facts, CombatTarget target) {
        if (!canStartDraw(facts, target)) {
            return false;
        }
        CombatReach.Band band = rangedBand(facts, target);
        return band.exists() && target.distance() >= band.inner() - 1.0;
    }

    private static boolean closeGuard(CombatFacts facts) {
        // A fresh draw is forbidden while a non-creeper melee threat is inside
        // the legacy six-block guard (the P0 close-bow rule).
        for (CombatTarget candidate : facts.threats()) {
            if (candidate == null
                    || !candidate.alive()
                    || candidate.creeper()
                    || candidate.distance() >= CLOSE_GUARD_DISTANCE
                    || !(candidate.monster() || candidate.player())) {
                continue;
            }
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Shield
    // ------------------------------------------------------------------

    /**
     * C1a projectile defense facts. The controller builds the predicted hits
     * and the local dodge space; this method only turns them into the same
     * {@link ProjectileDefense.Observation} the pure policy unit-tests use.
     * Empty predictions keep the legacy shield/projectile path untouched.
     */
    static ProjectileDefense.Decision projectileDefense(CombatFacts facts, CombatTarget target) {
        if (facts == null
                || target == null
                || facts.player() == null
                || facts.incomingProjectiles().isEmpty()) {
            return ProjectileDefense.Decision.NONE;
        }
        CombatBody.PlayerState player = facts.player();
        boolean charged = player.attackStrength() + 1.0E-6F >= CombatCrit.MIN_CHARGE;
        return ProjectileDefense.decide(new ProjectileDefense.Observation(
                facts.incomingProjectiles(),
                player.x(),
                player.y(),
                player.z(),
                player.yaw(),
                player.health(),
                player.onGround(),
                player.inWater(),
                player.inLava(),
                player.onClimbable(),
                facts.shieldAvailable(),
                facts.shieldAllowed(),
                player.blocking(),
                facts.shieldUseTicks(),
                charged && target.distance() <= CombatReach.attackReach(target),
                criticalAttackWindow(facts, target),
                facts.evadeSpace()));
    }

    /**
     * A real falling crit or a charged one-swing finish. Non-lethal projectiles
     * must not cancel this window; a lethal arrow still does.
     */
    static boolean criticalAttackWindow(CombatFacts facts, CombatTarget target) {
        if (facts == null || facts.player() == null || target == null) {
            return false;
        }
        return criticalAttackWindow(facts.player(), target);
    }

    /**
     * Same crit/finish window without a CombatFacts snapshot. The duel C1a
     * adapter consumes this overload so non-lethal projectiles cannot cancel a
     * real falling crit or a one-swing finish there either.
     */
    static boolean criticalAttackWindow(CombatBody.PlayerState player, CombatTarget target) {
        if (player == null || target == null) {
            return false;
        }
        if (player.blocking()
                || player.attackStrength() + 1.0E-6F < CombatCrit.MIN_CHARGE
                || !CombatAttackability.swing(target, 0).ok()) {
            return false;
        }
        if (target.health() > 0.0F && target.health() <= ProjectileDefense.KILL_SWING_HEALTH) {
            return true;
        }
        CombatCrit.State crit = new CombatCrit.State(
                player.attackStrength(),
                player.fallDistance(),
                player.onGround(),
                player.sprinting(),
                player.inWater(),
                player.inLava(),
                player.onClimbable(),
                player.blind(),
                player.passenger(),
                target.distance());
        // canCrit = the falling swing itself; shouldJump = the grounded crit
        // setup that would otherwise be cancelled before it starts.
        return CombatCrit.canCrit(crit) || CombatCrit.shouldJump(crit);
    }

    static CombatPlan.ShieldPlan shieldPlan(
            CombatFacts facts,
            CombatPolicyState state,
            CombatTarget target,
            CreeperIntent creeper,
            boolean blast,
            CombatPvpPolicy.Style style) {
        if (!facts.shieldAllowed()) {
            // NEVER-shield is compulsory: never raise, and release a shield
            // that is still active (including the creeper last-resort use).
            boolean using = facts.player() != null
                    && (facts.player().blocking() || facts.shieldUseTicks() > 0);
            return using ? CombatPlan.ShieldPlan.RELEASE : CombatPlan.ShieldPlan.NONE;
        }
        if (creeper.mode() == CreeperMode.EVADE) {
            if (creeper.shieldFallback()) {
                return facts.player().blocking() || facts.shieldUseTicks() > 0
                        ? CombatPlan.ShieldPlan.HOLD
                        : CombatPlan.ShieldPlan.RAISE;
            }
            return CombatPlan.ShieldPlan.RELEASE;
        }
        if (blast) {
            return CombatPlan.ShieldPlan.RELEASE;
        }
        if (!facts.shieldAvailable()) {
            return CombatPlan.ShieldPlan.NONE;
        }
        boolean using = facts.player().blocking() || facts.shieldUseTicks() > 0;
        if (facts.projectileImminent()) {
            // A real projectile in the warmup is the only thing allowed to
            // interrupt an own draw for a shield.
            if (using) {
                return CombatPlan.ShieldPlan.HOLD;
            }
            return CombatPlan.ShieldPlan.RAISE;
        }
        if (facts.drawing()) {
            // No shield while drawing (an own live draw is protected); real
            // projectile warmup and creeper blast above still win.
            return CombatPlan.ShieldPlan.NONE;
        }
        if (target != null && target.creeper()) {
            // A shield never stops an explosion; do not hide behind it.
            return using ? CombatPlan.ShieldPlan.RELEASE : CombatPlan.ShieldPlan.NONE;
        }
        double bearing = target == null
                ? 0.0
                : CombatAim.bearingDegrees(
                        facts.player().yaw(), target.relativeX(), target.relativeZ());
        boolean frontal = CombatShield.blocksFrom(bearing);
        boolean lateDraw = target != null
                && target.drawingRanged()
                && target.rangedDrawTicks() >= CombatShield.LATE_DRAW_TICKS
                && target.distance() <= CombatShield.DRAW_GUARD_DISTANCE
                && frontal;
        boolean crossbowGuard = target != null
                && target.crossbowWeapon()
                && target.crossbowCharged()
                && target.aimingAtPlayer()
                && target.distance() <= CombatShield.CROSSBOW_GUARD_DISTANCE
                && frontal;
        if (lateDraw || crossbowGuard) {
            // Final ~6 draw ticks only: the earlier safe-window ticks are for
            // sprint/approach/output, but eating the next arrow is not output.
            return using ? CombatPlan.ShieldPlan.HOLD : CombatPlan.ShieldPlan.RAISE;
        }
        if (facts.rangedSafeWindow()) {
            // Post-shot window: keep the earlier part unshielded for movement
            // and output; a genuine melee swing/player still wins.
            boolean genuineMelee = false;
            for (CombatTarget threat : facts.threats()) {
                if (threat == null
                        || !threat.alive()
                        || threat.distance() > CombatShield.SHIELD_DISTANCE) {
                    continue;
                }
                double threatBearing = CombatAim.bearingDegrees(
                        facts.player().yaw(), threat.relativeX(), threat.relativeZ());
                if (CombatShield.blocksFrom(threatBearing)
                        && (threat.swinging() || threat.player())) {
                    genuineMelee = true;
                    break;
                }
            }
            if (using) {
                if (!genuineMelee) {
                    return CombatPlan.ShieldPlan.RELEASE;
                }
            } else if (!genuineMelee) {
                return CombatPlan.ShieldPlan.NONE;
            }
        }
        boolean attackReady = facts.player().attackStrength() + 1.0E-6F
                >= CombatCrit.MIN_CHARGE;
        boolean meleeThreat = target != null
                && target.distance() <= CombatShield.SHIELD_DISTANCE
                && frontal
                && (target.swinging() || target.monster() || target.player());
        if (meleeThreat && !attackReady && facts.shieldUseTicks() < 10) {
            return using ? CombatPlan.ShieldPlan.HOLD : CombatPlan.ShieldPlan.RAISE;
        }
        if (using && (attackReady || !meleeThreat || facts.shieldUseTicks() >= 10)) {
            return CombatPlan.ShieldPlan.RELEASE;
        }
        return CombatPlan.ShieldPlan.NONE;
    }

    // ------------------------------------------------------------------
    // Ranged
    // ------------------------------------------------------------------

    static RangedIntent rangedIntent(
            CombatFacts facts,
            CombatPolicyState state,
            CombatTarget target,
            CombatPvpPolicy.Style style,
            boolean blast) {
        boolean drawing = facts.drawing();
        if (blast || target == null) {
            return new RangedIntent(false, false, drawing, false, "blast_veto");
        }
        if (style != CombatPvpPolicy.Style.RANGED) {
            return drawing
                    ? new RangedIntent(false, false, true, false, "cancel_melee")
                    : RangedIntent.NONE;
        }
        if (facts.drawingForCurrent()) {
            int charge = facts.chargeTicks();
            if (facts.drawTicks() > charge + MAX_DRAW_HOLD_TICKS) {
                return new RangedIntent(false, false, true, false, "max_hold");
            }
            boolean nearRelease = facts.drawTicks() >= charge - 2;
            if (!nearRelease) {
                // Deliberately do not aim during the bulk of a PvE draw.
                return new RangedIntent(false, false, false, false, "drawing");
            }
            boolean solution = facts.ballisticHitTick() >= 0
                    && facts.aimErrorDegrees() <= AIM_TOLERANCE_DEGREES;
            boolean chargedLongEnough =
                    facts.drawTicks() >= charge + RANGED_AIM_GRACE_TICKS;
            if (facts.drawTicks() >= charge && (solution || chargedLongEnough)) {
                return new RangedIntent(false, true, false, true, "release");
            }
            return new RangedIntent(false, false, false, true, "aim");
        }
        if (drawing) {
            // Stale draw for another item/target: cancel it.
            return new RangedIntent(false, false, true, false, "stale_draw");
        }
        if (!canStartDraw(facts, target)) {
            return new RangedIntent(false, false, false, false, "draw_infeasible");
        }
        boolean quickShot = facts.loadout().crossbowCharged()
                && facts.loadout().rangedChoice() == CombatLoadout.RangedChoice.CROSSBOW;
        return new RangedIntent(true, false, false, quickShot, "start_draw");
    }

    // ------------------------------------------------------------------
    // Attack
    // ------------------------------------------------------------------

    static boolean attack(
            CombatFacts facts,
            CombatPolicyState state,
            CombatTarget target,
            CreeperIntent creeper,
            CombatPvpPolicy.Style style,
            CombatPlan.ShieldPlan shield,
            boolean blast) {
        if (facts == null || target == null || style == CombatPvpPolicy.Style.RANGED) {
            return false;
        }
        boolean escaping = blast || creeper.mode() == CreeperMode.EVADE;
        if (escaping
                && !(target != null
                        && !target.creeper()
                        && target.health() <= PROACTIVE_FINISH_HEALTH)) {
            // A swelling secondary creeper may no longer veto every swing:
            // attacking does not stop the escape movement. Only a one-hit
            // finish may be added while the safety channel owns the tick.
            return false;
        }
        if (shield.raise() || shield.release()) {
            return false;
        }
        if (facts.player().blocking()) {
            return false;
        }
        if (!target.alive() || target.health() <= 0.0F) {
            return false;
        }
        if (!CombatAttackability.swing(target, 0).ok()) {
            return false;
        }
        if (facts.player().attackStrength() + 1.0E-6F < CombatCrit.MIN_CHARGE) {
            return false;
        }
        if (facts.weaponChangedThisTick()) {
            return false;
        }
        if (facts.playerPaused()) {
            return false;
        }
        int lastAttack = state.lastAttackTick(target.entityId());
        if (facts.tick() - lastAttack < ATTACK_IFRAME_TICKS) {
            return false;
        }
        if (target.creeper() && target.creeperSwell() > CREEPER_SWELL_ATTACK_MAX) {
            return false;
        }
        return true;
    }

    // ------------------------------------------------------------------
    // Movement
    // ------------------------------------------------------------------

    static CombatPlan.Movement meleeMovement(
            CombatFacts facts, CombatTarget target, CombatReach.Band band) {
        double distance = target.distance();
        if (facts.rangedSafeWindow()
                && distance > CombatReach.attackReach(target)) {
            // Post-shot output window: sprint into attack reach instead of
            // holding the old ring or backing off. The attack gate is applied
            // independently once we are close enough.
            return localInput(facts, toward(target), 0.0, true);
        }
        double desired;
        boolean empty = !band.exists();
        if (empty) {
            // Out-reaching target: hit-and-run trade. Close to our own attack
            // reach, back out during the swing cooldown; never idle.
            desired = CombatReach.attackReach(target);
            boolean charged = facts.player().attackStrength() + 1.0E-6F
                    >= CombatCrit.MIN_CHARGE;
            if (distance > desired) {
                return localInput(
                        facts, toward(target), 0.0, distance > desired + 1.0);
            }
            if (!charged) {
                return localInput(facts, away(target), 0.0, false);
            }
            return localInput(facts, sideDirection(target, facts.tick()), STRAFE_IMPULSE, false);
        }
        desired = Math.max(band.inner(), Math.min(band.outer(), (band.inner() + band.outer()) / 2.0));
        if (distance <= band.outer() && pressured(facts, target)) {
            // Pincer back-off: another body is already inside the danger
            // radius and we are inside (or just outside) our own safe band.
            // Yield ground fully instead of a small diagonal nudge.
            return localInput(facts, away(target), 0.0, false);
        }
        double[] direction;
        if (distance > desired + 0.15) {
            direction = toward(target);
        } else if (distance < desired - 0.15) {
            direction = away(target);
        } else {
            direction = sideDirection(target, facts.tick());
        }
        direction = repel(facts, target, direction);
        return localInput(
                facts,
                direction,
                STRAFE_IMPULSE,
                distance > desired + 0.75 && forwardOf(facts, direction) > 0.5);
    }

    static CombatPlan.Movement rangedMovement(CombatFacts facts, CombatTarget target) {
        CombatReach.Band band = rangedBand(facts, target);
        if (!band.exists()) {
            return meleeMovement(facts, target, CombatReach.meleeBand(target));
        }
        double ringMin = Math.max(RANGED_RING_MIN, band.inner());
        double ringMax = Math.min(RANGED_RING_MAX, band.outer());
        if (ringMax < ringMin) {
            ringMax = ringMin;
        }
        double distance = target.distance();
        double[] direction;
        boolean sprint = false;
        if (distance < ringMin) {
            direction = away(target);
        } else if (distance > ringMax) {
            direction = toward(target);
            sprint = distance > ringMax + 1.0;
        } else {
            direction = sideDirection(target, facts.tick());
        }
        direction = repel(facts, target, direction);
        return localInput(facts, direction, STRAFE_IMPULSE, sprint);
    }

    static CombatPlan.Movement creeperMovement(
            CombatFacts facts, CombatTarget target, CreeperIntent creeper) {
        switch (creeper.mode()) {
            case EVADE -> {
                return new CombatPlan.Movement(1.0F, 0.0F, true, false);
            }
            case KITE -> {
                // P0 hit-and-run: keep opening the gap for the whole kite
                // window. Orbiting at 4.1 would let the fuse catch up again.
                return localInput(facts, away(target), 0.0, false);
            }
            case ATTACK, APPROACH -> {
                if (target.distance() > CREEPER_DESIRED_DISTANCE + 0.15) {
                    return localInput(facts, toward(target), 0.0, false);
                }
                if (target.distance() < CREEPER_DESIRED_DISTANCE - 0.35) {
                    return localInput(facts, away(target), 0.0, false);
                }
                return localInput(
                        facts, sideDirection(target, facts.tick()), STRAFE_IMPULSE, false);
            }
            default -> {
                return localInput(facts, toward(target), 0.0, false);
            }
        }
    }

    /**
     * Translates a survival creeper intent into local input. The controller
     * faces the creeper for a backpedal/shield hold and faces away for a
     * sprint; the local vector is the same either way (the facing step makes
     * forward -1 a real retreat and +1 a real escape).
     */
    static CombatPlan.Movement evadeMovement(CreeperIntent survival, int tick) {
        double side = ((tick / STRAFE_FLIP_TICKS) & 1) == 0 ? 1.0 : -1.0;
        if (survival.backpedal()) {
            return new CombatPlan.Movement(
                    -1.0F,
                    survival.lateral() ? (float) (STRAFE_IMPULSE * 0.6 * side) : 0.0F,
                    false,
                    true);
        }
        if (survival.sprint()) {
            return new CombatPlan.Movement(
                    1.0F,
                    survival.lateral() ? (float) (STRAFE_IMPULSE * side) : 0.0F,
                    true,
                    false);
        }
        // Last-resort shield fallback or "already outside the blast": hold
        // position. The controller faces the creeper so a raised shield stays
        // frontal.
        return CombatPlan.Movement.IDLE;
    }

    /** Converts a world-space direction into the player's local input frame. */
    static CombatPlan.Movement localInput(
            CombatFacts facts, double[] direction, double sideImpulse, boolean sprint) {
        double length = Math.hypot(direction[0], direction[1]);
        if (length < 1.0E-6) {
            return CombatPlan.Movement.IDLE;
        }
        double dx = direction[0] / length;
        double dz = direction[1] / length;
        double yaw = Math.toRadians(facts.player().yaw());
        double forward = -Math.sin(yaw) * dx + Math.cos(yaw) * dz;
        double left = -Math.cos(yaw) * dx - Math.sin(yaw) * dz;
        if (Math.abs(forward) < 1.0E-4 && Math.abs(left) < 1.0E-4) {
            forward = 0.05;
        }
        double impulse = sideImpulse > 0.0 ? sideImpulse : STRAFE_IMPULSE;
        if (forward > 0.0 && facts.hazardAhead()) {
            forward = 0.0;
            left = left >= 0.0 ? impulse : -impulse;
        } else if (forward < 0.0 && facts.hazardBehind()) {
            forward = 0.0;
            left = left >= 0.0 ? impulse : -impulse;
        }
        boolean sprintNow = sprint
                && forward > 0.0
                && !facts.hazardAhead()
                && !facts.player().inWater()
                && !facts.player().inLava()
                && !facts.player().onClimbable();
        return new CombatPlan.Movement(
                (float) forward, (float) left, sprintNow, false);
    }

    private static double forwardOf(CombatFacts facts, double[] direction) {
        double length = Math.hypot(direction[0], direction[1]);
        if (length < 1.0E-6) {
            return 0.0;
        }
        double yaw = Math.toRadians(facts.player().yaw());
        return (-Math.sin(yaw) * direction[0] + Math.cos(yaw) * direction[1]) / length;
    }

    private static boolean pressured(CombatFacts facts, CombatTarget target) {
        for (CombatTarget threat : facts.threats()) {
            if (threat == null
                    || !threat.alive()
                    || threat.entityId() == target.entityId()
                    || threat.distance() > 3.0) {
                continue;
            }
            return true;
        }
        return false;
    }

    private static double[] repel(
            CombatFacts facts, CombatTarget target, double[] base) {
        double[] result = {base[0], base[1]};
        for (CombatTarget threat : facts.threats()) {
            if (threat == null
                    || !threat.alive()
                    || target.entityId() == threat.entityId()
                    || threat.distance() > REPULSION_RADIUS) {
                continue;
            }
            double length = Math.hypot(threat.relativeX(), threat.relativeZ());
            if (length < 1.0E-6) {
                continue;
            }
            double weight = (REPULSION_RADIUS - threat.distance()) / REPULSION_RADIUS;
            if (threat.creeper()) {
                weight *= 2.0;
            }
            result[0] -= threat.relativeX() / length * weight;
            result[1] -= threat.relativeZ() / length * weight;
        }
        return result;
    }

    private static double[] toward(CombatTarget target) {
        return new double[] {target.relativeX(), target.relativeZ()};
    }

    private static double[] away(CombatTarget target) {
        return new double[] {-target.relativeX(), -target.relativeZ()};
    }

    /**
     * Deterministic strafe side: perpendicular to the target bearing, flipping
     * every {@link #STRAFE_FLIP_TICKS} ticks so a kite does not wall-pin.
     */
    static double[] sideDirection(CombatTarget target, int tick) {
        double length = Math.hypot(target.relativeX(), target.relativeZ());
        if (length < 1.0E-6) {
            return new double[] {1.0, 0.0};
        }
        double side = ((tick / STRAFE_FLIP_TICKS) & 1) == 0 ? 1.0 : -1.0;
        return new double[] {
            -target.relativeZ() / length * side, target.relativeX() / length * side
        };
    }

    private static boolean lowHealth(CombatFacts facts) {
        Double threshold = facts == null ? null : facts.retreatHealth();
        return threshold != null
                && facts.player() != null
                && facts.player().health() > 0.0F
                && facts.player().health() <= threshold;
    }

    private static CombatReach.Band rangedBand(CombatFacts facts, CombatTarget target) {
        CombatLoadout.RangedChoice choice = facts.loadout() == null
                ? CombatLoadout.RangedChoice.BOW
                : facts.loadout().rangedChoice();
        if (choice == CombatLoadout.RangedChoice.NONE) {
            return CombatReach.Band.NONE;
        }
        return CombatReach.rangedBand(target, choice);
    }

    /** Closing speed from the sampled target velocity (0 when unreadable). */
    static double closingSpeed(CombatTarget target) {
        double length = Math.hypot(target.relativeX(), target.relativeZ());
        if (length <= 1.0E-6) {
            return 0.0;
        }
        double dirX = target.relativeX() / length;
        double dirZ = target.relativeZ() / length;
        return Math.max(0.0, -(target.velocityX() * dirX + target.velocityZ() * dirZ));
    }

    private static int commitDeadline(
            CombatFacts facts,
            CombatPvpPolicy.Style style,
            CombatPlan.Action action,
            RangedIntent ranged) {
        if (ranged.startDraw() || facts.drawingForCurrent()) {
            return facts.tick() + facts.chargeTicks() + MAX_DRAW_HOLD_TICKS;
        }
        if (action == CombatPlan.Action.RETREAT) {
            return facts.tick() + CREEPER_KITE_TICKS;
        }
        if (style == CombatPvpPolicy.Style.RANGED) {
            return facts.tick() + STYLE_MIN_HOLD_TICKS;
        }
        return 0;
    }
}
