package dev.silian.client;

/**
 * Deterministic execution of the combat decision pipeline. The same facts and
 * state always produce the same plan, and the pipeline order is explicit and
 * fixed:
 *
 * <pre>
 *   survival -> target -> modality -> spacing/style -> shield -> ranged -> attack
 * </pre>
 *
 * <p>Each stage returns exactly one intent. A later stage may only tighten the
 * accumulated plan: it can suppress a lower-priority action (for example a
 * blast escape forces {@link CombatPlan.Action#EVADE}, releases the shield and
 * cancels a draw) but it can never silently re-enable something a higher
 * priority safety stage removed. The policy itself supplies the substantive
 * decision; the engine enforces the invariants so a policy bug cannot produce
 * "draw while a creeper is about to explode" or "attack while the shield is
 * up".
 *
 * <p>The engine is pure: it never reads the body, the clock or telemetry.
 */
final class CombatPolicyEngine {
    /** Explicit channel order; tests pin this list. */
    enum Channel {
        SURVIVAL,
        TARGET,
        MODALITY,
        SPACING_STYLE,
        SHIELD,
        RANGED,
        ATTACK
    }

    record SurvivalIntent(
            boolean evade,
            CombatPlan.Action action,
            CombatPlan.Movement movement,
            boolean forceMovement,
            boolean cancelDraw,
            boolean releaseShield,
            boolean suppressAttack,
            String reason) {
        static SurvivalIntent neutral(CombatPlan plan) {
            return new SurvivalIntent(
                    false,
                    plan.action(),
                    plan.movement(),
                    false,
                    false,
                    false,
                    false,
                    "survival_ok");
        }
    }

    record TargetIntent(int targetEntityId, String reason) {}

    /**
     * Compulsory stance/shield guard. It runs after the target is fixed and
     * before spacing, so a policy bug cannot turn a melee-only mode into a
     * draw, a ranged-only mode into a proactive swing, or a NEVER-shield mode
     * into a shield hold. A RANGED fallback keeps a short hysteresis hold so a
     * target crossing the viability edge cannot flap the weapon every tick.
     */
    record ModalityIntent(
            CombatPvpPolicy.Style style,
            boolean proactiveMeleeAllowed,
            boolean shieldAllowed,
            boolean rangedCommit,
            String reason) {}

    record SpacingIntent(
            CombatPvpPolicy.Style style,
            CombatPlan.Action action,
            double bandInner,
            double bandOuter,
            boolean bandExists,
            CombatPlan.Movement movement,
            String reason) {}

    record ShieldIntent(CombatPlan.ShieldPlan plan, String reason) {}

    record RangedIntent(
            boolean startDraw,
            boolean releaseDraw,
            boolean cancelDraw,
            boolean aim,
            CombatPvpPolicy.Style forcedStyle,
            String reason) {}

    record AttackIntent(boolean attack, String reason) {}

    private CombatPolicyEngine() {}

    static CombatPlan decide(
            CombatPolicy policy, CombatFacts facts, CombatPolicyState state) {
        CombatPlan raw = policy.decide(facts, state);
        SurvivalIntent survival = survival(facts, raw);
        TargetIntent target = target(facts, raw);
        ModalityIntent modality = modality(facts, state, raw, target, survival);
        SpacingIntent spacing = spacing(facts, raw, modality, target);
        ShieldIntent shield = shield(facts, raw, modality, survival);
        RangedIntent ranged =
                ranged(facts, raw, modality, target, spacing, shield, survival);
        AttackIntent attack =
                attack(facts, state, raw, target, spacing, shield, survival);
        return compose(
                facts, raw, survival, target, modality, spacing, shield, ranged, attack);
    }

    // ------------------------------------------------------------------
    // Stage 1: survival
    // ------------------------------------------------------------------

    static SurvivalIntent survival(CombatFacts facts, CombatPlan raw) {
        CombatTarget blast = facts.blastCreeper();
        if (blast != null) {
            if (raw.action() == CombatPlan.Action.EVADE) {
                // The policy chose a specific escape (backpedal, lateral
                // sprint, last-resort shield or already-safe hold); keep its
                // movement and shield but still lock the safety intent.
                boolean fallbackShield = raw.shield().raise() || raw.shield().hold();
                return new SurvivalIntent(
                        true,
                        CombatPlan.Action.EVADE,
                        raw.movement(),
                        false,
                        true,
                        !fallbackShield,
                        true,
                        "engine_creeper_evade");
            }
            return new SurvivalIntent(
                    true,
                    CombatPlan.Action.EVADE,
                    new CombatPlan.Movement(1.0F, 0.0F, true, false),
                    true,
                    true,
                    true,
                    true,
                    "engine_blast_escape");
        }
        if (facts.projectileInsideWarmup()
                && facts.drawing()
                && facts.shieldAvailable()
                && facts.shieldAllowed()) {
            // A real projectile inside the five-tick warmup is the only thing
            // allowed to interrupt an own draw for a shield.
            return new SurvivalIntent(
                    false,
                    raw.action(),
                    raw.movement(),
                    false,
                    true,
                    false,
                    true,
                    "engine_projectile_parry");
        }
        return SurvivalIntent.neutral(raw);
    }

    // ------------------------------------------------------------------
    // Stage 2: target
    // ------------------------------------------------------------------

    static TargetIntent target(CombatFacts facts, CombatPlan raw) {
        CombatTarget requested = facts.targetById(raw.targetEntityId());
        if (requested != null && requested.alive() && requested.health() > 0.0F) {
            return new TargetIntent(requested.entityId(), "target_keep");
        }
        CombatTarget current = facts.currentTarget();
        if (current != null && current.alive() && current.health() > 0.0F) {
            return new TargetIntent(current.entityId(), "target_current");
        }
        CombatTarget nearest = null;
        for (CombatTarget candidate : facts.targets()) {
            if (candidate == null || !candidate.alive() || candidate.health() <= 0.0F) {
                continue;
            }
            if (nearest == null || candidate.distance() < nearest.distance()) {
                nearest = candidate;
            }
        }
        return new TargetIntent(
                nearest == null ? -1 : nearest.entityId(),
                nearest == null ? "target_none" : "target_nearest");
    }

    // ------------------------------------------------------------------
    // Stage 3: modality (compulsory stance/shield guard)
    // ------------------------------------------------------------------

    static ModalityIntent modality(
            CombatFacts facts,
            CombatPolicyState state,
            CombatPlan raw,
            TargetIntent targetIntent,
            SurvivalIntent survival) {
        boolean shieldAllowed = facts.shieldAllowed();
        if (survival.evade()) {
            // Survival owns the action; force melee so no later channel equips
            // or aims a bow during the escape. A NEVER-shield fallback is
            // stripped by the shield channel.
            return new ModalityIntent(
                    CombatPvpPolicy.Style.MELEE,
                    true,
                    shieldAllowed,
                    false,
                    "modality_survival_melee");
        }
        if (raw.action() == CombatPlan.Action.EVADE
                || ProjectileDefense.reasonIsProjectileDefense(raw.reason())) {
            // C1a projectile defense owns the tick. A RANGED stance must not
            // turn an evade or a shield fallback back into a draw/aim; the
            // policy already emitted a MELEE evasion plan.
            return new ModalityIntent(
                    CombatPvpPolicy.Style.MELEE,
                    true,
                    shieldAllowed,
                    false,
                    "modality_projectile_defense");
        }
        CombatStance stance = facts.stance();
        CombatTarget target = facts.targetById(targetIntent.targetEntityId());
        switch (stance) {
            case MELEE -> {
                return new ModalityIntent(
                        CombatPvpPolicy.Style.MELEE,
                        true,
                        shieldAllowed,
                        false,
                        "modality_melee_only");
            }
            case RANGED -> {
                boolean viable = PveCombatPolicy.rangedViable(facts, target);
                boolean fallbackHold = state.style() == CombatPvpPolicy.Style.MELEE
                        && state.commitUntilTick() > facts.tick();
                if (viable && !fallbackHold) {
                    return new ModalityIntent(
                            CombatPvpPolicy.Style.RANGED,
                            false,
                            shieldAllowed,
                            true,
                            "modality_ranged");
                }
                return new ModalityIntent(
                        CombatPvpPolicy.Style.MELEE,
                        true,
                        shieldAllowed,
                        false,
                        viable ? "modality_ranged_hysteresis" : "modality_ranged_fallback");
            }
            default -> {
                CombatPvpPolicy.Style style = raw.style()
                                == CombatPvpPolicy.Style.RANGED
                        ? CombatPvpPolicy.Style.RANGED
                        : CombatPvpPolicy.Style.MELEE;
                return new ModalityIntent(
                        style, true, shieldAllowed, false, "modality_mixed");
            }
        }
    }

    // ------------------------------------------------------------------
    // Stage 4: spacing/style
    // ------------------------------------------------------------------

    static SpacingIntent spacing(
            CombatFacts facts,
            CombatPlan raw,
            ModalityIntent modality,
            TargetIntent targetIntent) {
        CombatTarget target = facts.targetById(targetIntent.targetEntityId());
        CombatPvpPolicy.Style style = modality.style();
        if (target == null) {
            return new SpacingIntent(
                    CombatPvpPolicy.Style.MELEE,
                    CombatPlan.Action.MELEE,
                    0.0,
                    0.0,
                    false,
                    CombatPlan.Movement.IDLE,
                    "spacing_no_target");
        }
        boolean liveDraw = facts.drawingForCurrent()
                && target != null
                && !(target.creeper() && PveCombatPolicy.armedCreeperForDraw(target));
        if (style == CombatPvpPolicy.Style.RANGED
                && !modality.rangedCommit()
                && !drawFeasible(facts, target)
                && !liveDraw) {
            return new SpacingIntent(
                    CombatPvpPolicy.Style.MELEE,
                    CombatPlan.Action.MELEE,
                    CombatReach.meleeBand(target).inner(),
                    CombatReach.meleeBand(target).outer(),
                    CombatReach.meleeBand(target).exists(),
                    raw.movement(),
                    "spacing_ranged_infeasible");
        }
        CombatPlan.Action action = raw.action();
        if (style != CombatPvpPolicy.Style.RANGED
                && action == CombatPlan.Action.RANGED) {
            action = CombatPlan.Action.MELEE;
        }
        return new SpacingIntent(
                style,
                action,
                raw.bandInner(),
                raw.bandOuter(),
                raw.bandExists(),
                raw.movement(),
                "spacing_ok");
    }

    /** Safety-net feasibility check independent of the policy implementation. */
    static boolean drawFeasible(CombatFacts facts, CombatTarget target) {
        if (target == null || facts.loadout() == null) {
            return false;
        }
        if (!facts.loadout().hasRanged() || !facts.loadout().canShoot()) {
            return false;
        }
        CombatLoadout.RangedChoice choice = facts.loadout().rangedChoice();
        if (choice == CombatLoadout.RangedChoice.NONE) {
            return false;
        }
        if (facts.loadout().crossbowCharged()
                && choice == CombatLoadout.RangedChoice.CROSSBOW) {
            // A pre-charged crossbow is an instant edge, not a draw: no
            // draw-duration budget applies. LOS is cosmetic.
            return true;
        }
        CombatReach.Band band = CombatReach.rangedBand(target, choice);
        if (!band.exists()) {
            return false;
        }
        return CombatRangedBudget.expectedDistanceAllows(
                target, facts.chargeTicks(), PveCombatPolicy.closingSpeed(target), choice);
    }

    // ------------------------------------------------------------------
    // Stage 5: shield
    // ------------------------------------------------------------------

    static ShieldIntent shield(
            CombatFacts facts,
            CombatPlan raw,
            ModalityIntent modality,
            SurvivalIntent survival) {
        if (!modality.shieldAllowed()) {
            // NEVER-shield is compulsory: a policy bug cannot raise, hold or
            // inherit a shield. An active or explicitly planned shield is
            // released instead so the following attack/ranged channels see a
            // clean state.
            boolean active = raw.shield().active()
                    || facts.player() != null
                            && (facts.player().blocking() || facts.shieldUseTicks() > 0);
            return new ShieldIntent(
                    active ? CombatPlan.ShieldPlan.RELEASE : CombatPlan.ShieldPlan.NONE,
                    "shield_never");
        }
        if (survival.releaseShield()) {
            // A forced safety escape always drops the shield; this has to come
            // before the fallback branch so a policy bug cannot hide behind it.
            return new ShieldIntent(CombatPlan.ShieldPlan.RELEASE, "shield_evade_release");
        }
        if (survival.evade()) {
            if (raw.shield().raise() || raw.shield().hold()) {
                // Last-resort creeper shield fallback chosen by the policy:
                // the safety stage locks the intent but keeps the shield.
                return new ShieldIntent(raw.shield(), "shield_fallback_hold");
            }
            return new ShieldIntent(CombatPlan.ShieldPlan.RELEASE, "shield_evade_release");
        }
        CombatPlan.ShieldPlan plan = raw.shield();
        if (plan.raise() && !facts.shieldAvailable()) {
            return new ShieldIntent(CombatPlan.ShieldPlan.NONE, "shield_unavailable");
        }
        if (plan.raise()
                && facts.drawingForCurrent()
                && !facts.projectileInsideWarmup()
                && !survival.cancelDraw()) {
            // Preserve the P0 own-draw guard: a target late draw or a charged
            // crossbow must never cancel a bow draw that is already charging.
            return new ShieldIntent(CombatPlan.ShieldPlan.NONE, "shield_own_draw_guard");
        }
        if (survival.cancelDraw() && facts.drawing() && !plan.raise()) {
            return new ShieldIntent(plan, "shield_cancel_draw");
        }
        return new ShieldIntent(
                plan,
                plan.active() ? "shield_" + (plan.raise() ? "raise" : plan.release() ? "release" : "hold")
                        : "shield_none");
    }

    // ------------------------------------------------------------------
    // Stage 6: ranged
    // ------------------------------------------------------------------

    static RangedIntent ranged(
            CombatFacts facts,
            CombatPlan raw,
            ModalityIntent modality,
            TargetIntent targetIntent,
            SpacingIntent spacing,
            ShieldIntent shield,
            SurvivalIntent survival) {
        boolean drawing = facts.drawing();
        if (survival.evade()) {
            return new RangedIntent(
                    false, false, drawing, false, CombatPvpPolicy.Style.MELEE, "ranged_evade_cancel");
        }
        if (spacing.style() != CombatPvpPolicy.Style.RANGED) {
            return new RangedIntent(
                    false, false, drawing || raw.cancelDraw(), false, null, "ranged_melee_cancel");
        }
        boolean start = raw.startDraw();
        boolean release = raw.releaseDraw();
        boolean cancel = raw.cancelDraw();
        boolean aim = raw.aim();
        CombatPvpPolicy.Style forced = null;
        CombatTarget target = facts.targetById(targetIntent.targetEntityId());
        if (start && !modality.rangedCommit() && !drawFeasible(facts, target)) {
            start = false;
            forced = CombatPvpPolicy.Style.MELEE;
        }
        if (shield.plan().raise() && drawing) {
            // A shield cannot be used while drawing; the shield edge cancels
            // the draw rather than silently keeping both.
            cancel = true;
            start = false;
            release = false;
            forced = CombatPvpPolicy.Style.MELEE;
        }
        if (release) {
            boolean solution = facts.drawingForCurrent()
                    && target != null
                    && facts.ballisticHitTick() >= 0
                    && facts.aimErrorDegrees() <= PveCombatPolicy.AIM_TOLERANCE_DEGREES;
            boolean charged = facts.drawingForCurrent()
                    && facts.drawTicks() >= facts.chargeTicks();
            boolean boundedAim = charged
                    && facts.drawTicks()
                            >= facts.chargeTicks()
                                    + PveCombatPolicy.RANGED_AIM_GRACE_TICKS;
            if (!charged || (!solution && !boundedAim)) {
                // A release before the draw is charged, or before either a
                // solution or the bounded aim grace, is a policy bug. Once
                // charged, a solution or the grace window releases exactly
                // once; a later shield/aim/hold branch must not suppress it.
                release = false;
                aim = true;
            }
        }
        if (drawing
                && facts.drawTicks()
                        > facts.chargeTicks() + PveCombatPolicy.MAX_DRAW_HOLD_TICKS) {
            cancel = true;
            release = false;
            start = false;
            forced = CombatPvpPolicy.Style.MELEE;
        }
        String reason;
        if (release) {
            reason = "ranged_release";
        } else if (cancel) {
            reason = "ranged_cancel";
        } else if (start) {
            reason = "ranged_start";
        } else if (aim) {
            reason = "ranged_aim";
        } else {
            reason = "ranged_hold";
        }
        return new RangedIntent(start, release, cancel, aim, forced, reason);
    }

    // ------------------------------------------------------------------
    // Stage 7: attack
    // ------------------------------------------------------------------

    static AttackIntent attack(
            CombatFacts facts,
            CombatPolicyState state,
            CombatPlan raw,
            TargetIntent target,
            SpacingIntent spacing,
            ShieldIntent shield,
            SurvivalIntent survival) {
        if (!raw.attack() || survival.suppressAttack() || survival.evade()) {
            return new AttackIntent(false, "attack_suppressed");
        }
        if (spacing.style() == CombatPvpPolicy.Style.RANGED) {
            return new AttackIntent(false, "attack_ranged");
        }
        if (shield.plan().raise() || shield.plan().release()) {
            return new AttackIntent(false, "attack_shield");
        }
        CombatTarget body = facts.targetById(target.targetEntityId());
        if (body == null || !body.alive() || body.health() <= 0.0F) {
            return new AttackIntent(false, "attack_no_target");
        }
        CombatHitValidation.Verdict swing = CombatAttackability.swing(body, 0);
        if (!swing.ok()) {
            return new AttackIntent(false, attackabilityReason(swing.reason()));
        }
        if (facts.player().attackStrength() + 1.0E-6F < CombatCrit.MIN_CHARGE) {
            return new AttackIntent(false, "attack_not_charged");
        }
        if (facts.player().blocking() || facts.playerPaused()) {
            return new AttackIntent(false, "attack_blocked_or_paused");
        }
        if (facts.weaponChangedThisTick()) {
            return new AttackIntent(false, "attack_weapon_change");
        }
        CombatTarget swelling = facts.swellingCreeperNearby();
        if (swelling != null && !body.creeper()) {
            CombatPlan.Movement move = spacing.movement();
            boolean moving = move.sprint()
                    || move.jump()
                    || move.forward() != 0.0F
                    || move.left() != 0.0F;
            if (!moving) {
                // Standing inside the blast volume to swing is forbidden;
                // attacking while the escape/positioning movement continues is
                // allowed because the swing does not cancel the movement input.
                return new AttackIntent(false, "attack_blast_volume");
            }
        }
        if (body.creeper()
                && body.creeperSwell() > PveCombatPolicy.CREEPER_SWELL_ATTACK_MAX) {
            return new AttackIntent(false, "attack_creeper_swelling");
        }
        if (facts.tick() - state.lastAttackTick(body.entityId())
                < PveCombatPolicy.ATTACK_IFRAME_TICKS) {
            return new AttackIntent(false, "attack_iframe");
        }
        return new AttackIntent(true, "attack_ok");
    }

    // ------------------------------------------------------------------
    // Composition
    // ------------------------------------------------------------------

    static CombatPlan compose(
            CombatFacts facts,
            CombatPlan raw,
            SurvivalIntent survival,
            TargetIntent target,
            ModalityIntent modality,
            SpacingIntent spacing,
            ShieldIntent shield,
            RangedIntent ranged,
            AttackIntent attack) {
        CombatPvpPolicy.Style style = rangeStyle(raw, spacing, ranged, shield);
        CombatPlan.Action action = survival.evade() ? CombatPlan.Action.EVADE : spacing.action();
        if (style == CombatPvpPolicy.Style.RANGED) {
            action = CombatPlan.Action.RANGED;
        } else if (action == CombatPlan.Action.RANGED) {
            action = CombatPlan.Action.MELEE;
        }
        CombatPlan.Movement movement = survival.evade() && survival.forceMovement()
                ? survival.movement()
                : spacing.movement();
        CombatReach.Band band = bandFor(facts, target, style);
        CombatPlan.ShieldPlan shieldPlan = shield.plan();
        boolean cancelDraw = survival.cancelDraw()
                || ranged.cancelDraw()
                || (shieldPlan.raise() && facts.drawing())
                || (style != CombatPvpPolicy.Style.RANGED && facts.drawing());
        boolean startDraw = style == CombatPvpPolicy.Style.RANGED && ranged.startDraw();
        boolean releaseDraw = style == CombatPvpPolicy.Style.RANGED && ranged.releaseDraw();
        boolean aim = style == CombatPvpPolicy.Style.RANGED && ranged.aim();
        String reason = joinReasons(
                // Keep the policy's own diagnostic token (for example the C1a
                // "projectile_evade_lethal" / "projectile_shield" markers) in
                // the composed plan; channel reasons alone lose it.
                "policy:" + raw.reason(),
                "survival:" + survival.reason(),
                "target:" + target.reason(),
                "modality:" + modality.reason(),
                "spacing:" + spacing.reason(),
                "shield:" + shield.reason(),
                "ranged:" + ranged.reason(),
                "attack:" + attack.reason());
        int commitUntil = releaseDraw || cancelDraw
                ? 0
                : Math.max(0, raw.commitUntilTick());
        return new CombatPlan(
                target.targetEntityId(),
                style,
                action,
                band.inner(),
                band.outer(),
                band.exists(),
                movement,
                attack.attack(),
                shieldPlan,
                startDraw,
                releaseDraw,
                cancelDraw,
                aim,
                reason,
                commitUntil);
    }

    private static CombatPvpPolicy.Style rangeStyle(
            CombatPlan raw,
            SpacingIntent spacing,
            RangedIntent ranged,
            ShieldIntent shield) {
        if (ranged.forcedStyle() != null) {
            return ranged.forcedStyle();
        }
        if (spacing.style() != CombatPvpPolicy.Style.RANGED) {
            return spacing.style();
        }
        if (shield.plan().raise()) {
            return CombatPvpPolicy.Style.MELEE;
        }
        return spacing.style();
    }

    private static CombatReach.Band bandFor(
            CombatFacts facts, TargetIntent target, CombatPvpPolicy.Style style) {
        CombatTarget body = facts.targetById(target.targetEntityId());
        if (body == null) {
            return CombatReach.Band.NONE;
        }
        if (style == CombatPvpPolicy.Style.RANGED) {
            CombatLoadout.RangedChoice choice = facts.loadout() == null
                    ? CombatLoadout.RangedChoice.BOW
                    : facts.loadout().rangedChoice();
            if (choice == CombatLoadout.RangedChoice.NONE) {
                return CombatReach.Band.NONE;
            }
            return CombatReach.rangedBand(body, choice);
        }
        return CombatReach.meleeBand(body);
    }

    private static String joinReasons(String... reasons) {
        StringBuilder joined = new StringBuilder();
        for (String reason : reasons) {
            if (reason == null || reason.isEmpty()) {
                continue;
            }
            if (joined.length() > 0) {
                joined.append('|');
            }
            joined.append(reason);
        }
        return joined.toString();
    }
    private static String attackabilityReason(String reason) {
        if ("height".equals(reason)) {
            return "attack_height";
        }
        if ("no_los".equals(reason)) {
            return "attack_no_los";
        }
        if ("target_moved".equals(reason)) {
            return "attack_target_moved";
        }
        return "attack_out_of_reach";
    }

    // ------------------------------------------------------------------
    // Stage 8
}
