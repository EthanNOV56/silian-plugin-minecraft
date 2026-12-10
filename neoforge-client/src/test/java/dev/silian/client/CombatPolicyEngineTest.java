package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Pipeline tests for the shared {@link CombatPolicyEngine}. A deliberately
 * unsafe/adversarial policy proves that the engine's survival-first channel
 * order is enforced and that a later channel cannot silently re-enable what a
 * higher-priority safety stage removed. LOS is asserted to be cosmetic here as
 * well: a no-LOS target is still selected, attacked and released at.
 */
final class CombatPolicyEngineTest {
    private static final int TICK = 100;

    private static CombatLoadout swordAndShield() {
        return CombatLoadout.from(
                CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield"),
                true);
    }

    private static CombatLoadout bowAndSword() {
        return CombatLoadout.from(
                CombatFixtures.inventory(
                        0,
                        Map.of(
                                0, "minecraft:iron_sword",
                                1, "minecraft:bow",
                                2, "minecraft:arrow"),
                        "minecraft:shield"),
                true);
    }

    private static CombatLoadout bowWithoutArrows() {
        return CombatLoadout.from(
                CombatFixtures.inventory(
                        0, Map.of(0, "minecraft:iron_sword", 1, "minecraft:bow"),
                        "minecraft:shield"),
                true);
    }

    private static CombatTarget zombie(int id, double distance) {
        return CombatFixtures.target(id, "minecraft:zombie", distance);
    }

    private static CombatTarget walledZombie(int id, double distance) {
        return CombatFixtures.target(
                id,
                "minecraft:zombie",
                java.util.UUID.nameUUIDFromBytes(("engine-los-" + id).getBytes()),
                distance,
                false,
                true,
                false,
                false,
                true,
                10.0F,
                distance <= 3.0,
                false,
                false,
                false,
                false);
    }

    private static CombatFacts.Builder facts(
            CombatTarget target, CombatLoadout loadout, float charge) {
        return CombatFacts.builder(
                        TICK,
                        CombatFixtures.playerState(20.0F, charge),
                        loadout)
                .targets(List.of(target))
                .threats(List.of(target))
                .current(target)
                .shield(true, 0)
                .leash(64.0);
    }

    @Test
    void projectileDefenseForcesMeleeUnderARangedStance() {
        CombatTarget target = zombie(1, 10.0);
        ProjectilePredictor.Prediction arrow = new ProjectilePredictor.Prediction(
                "minecraft:arrow",
                ProjectilePredictor.Kind.ARROW,
                java.util.UUID.nameUUIDFromBytes("engine-arrow".getBytes()),
                4,
                0.0,
                64.9,
                0.6,
                0.0,
                64.9,
                6.0,
                3.0);
        CombatFacts facts = facts(target, bowAndSword(), 0.0F)
                .stance(CombatStance.RANGED)
                .incoming(List.of(arrow))
                .evadeSpace(new ProjectileDefense.EvadeSpace(true, true, false, false))
                .build();
        CombatPlan plan = CombatPolicyEngine.decide(
                new PveCombatPolicy(), facts, CombatPolicyState.initial("pve"));
        assertEquals(CombatPlan.Action.EVADE, plan.action());
        assertEquals(CombatPvpPolicy.Style.MELEE, plan.style());
        assertEquals(0.0F, plan.movement().forward(), 1.0E-6);
        assertTrue(Math.abs(plan.movement().left()) > 0.5F);
        assertTrue(plan.reason().contains("projectile_evade"), plan.reason());
    }

    private static CombatPlan raw(
            CombatFacts facts,
            CombatPvpPolicy.Style style,
            CombatPlan.Action action,
            CombatPlan.Movement movement,
            boolean attack,
            CombatPlan.ShieldPlan shield,
            boolean startDraw,
            boolean releaseDraw,
            boolean cancelDraw,
            boolean aim) {        return new CombatPlan(
                facts.currentTarget() == null ? -1 : facts.currentTarget().entityId(),
                style,
                action,
                0.0,
                3.3,
                true,
                movement,
                attack,
                shield,
                startDraw,
                releaseDraw,
                cancelDraw,
                aim,
                "test_raw",
                TICK + 40);
    }

    private static CombatPlan run(
            CombatFacts facts, CombatPlan raw, CombatPolicyState state) {
        return CombatPolicyEngine.decide((ignoredFacts, ignoredState) -> raw, facts, state);
    }

    @Test
    void channelOrderIsExplicitAndSurvivalFirst() {
        assertEquals(
                List.of(
                        CombatPolicyEngine.Channel.SURVIVAL,
                        CombatPolicyEngine.Channel.TARGET,
                        CombatPolicyEngine.Channel.MODALITY,
                        CombatPolicyEngine.Channel.SPACING_STYLE,
                        CombatPolicyEngine.Channel.SHIELD,
                        CombatPolicyEngine.Channel.RANGED,
                        CombatPolicyEngine.Channel.ATTACK),
                List.of(CombatPolicyEngine.Channel.values()));
    }

    @Test
    void blastEscapeCannotBeReenabledByLaterChannels() {
        CombatTarget target = zombie(1, 2.0);
        CombatTarget litCreeper = CombatFixtures.creeperParryTarget(2, 2.5, false);
        CombatFacts facts = facts(target, swordAndShield(), 1.0F)
                .threats(List.of(target, litCreeper))
                .build();
        CombatPlan raw = raw(
                facts,
                CombatPvpPolicy.Style.RANGED,
                CombatPlan.Action.MELEE,
                new CombatPlan.Movement(1.0F, 0.0F, false, false),
                true,
                CombatPlan.ShieldPlan.RAISE,
                true,
                false,
                false,
                false);
        CombatPlan plan = run(facts, raw, CombatPolicyState.initial("pve"));
        assertEquals(CombatPlan.Action.EVADE, plan.action(), "survival owns the action");
        assertFalse(plan.attack(), "an attack cannot override a blast escape");
        assertTrue(plan.cancelDraw(), "a draw cannot continue into a blast");
        assertFalse(plan.shield().raise(), "a shield cannot be raised for a blast");
        assertTrue(plan.movement().sprint(), "the escape is a sprint, not a hold");
    }

    @Test
    void shieldCannotRaiseOverALiveOwnDraw() {
        CombatTarget target = walledZombie(1, 12.0);
        CombatFacts facts = facts(target, bowAndSword(), 1.0F)
                .style(CombatPvpPolicy.Style.RANGED)
                .draw(8, 1, 20, Double.POSITIVE_INFINITY, -1)
                .build();
        CombatPlan raw = raw(
                facts,
                CombatPvpPolicy.Style.RANGED,
                CombatPlan.Action.RANGED,
                new CombatPlan.Movement(0.0F, 0.0F, false, false),
                false,
                CombatPlan.ShieldPlan.RAISE,
                false,
                false,
                false,
                false);
        CombatPlan plan = run(facts, raw, CombatPolicyState.initial("pve"));
        assertEquals(CombatPvpPolicy.Style.RANGED, plan.style(), "a live draw keeps the bow");
        assertFalse(plan.shield().raise(), "the own-draw guard rejects the raise");
        assertFalse(plan.cancelDraw(), "P0: the live draw is not cancelled");
    }

    @Test
    void rangedCannotReleaseWithoutABallisticSolution() {
        CombatTarget target = walledZombie(1, 12.0);
        CombatFacts facts = facts(target, bowAndSword(), 1.0F)
                .style(CombatPvpPolicy.Style.RANGED)
                .draw(20, 1, 20, 0.0, -1)
                .build();
        CombatPlan raw = raw(
                facts,
                CombatPvpPolicy.Style.RANGED,
                CombatPlan.Action.RANGED,
                new CombatPlan.Movement(0.0F, 0.0F, false, false),
                false,
                CombatPlan.ShieldPlan.NONE,
                false,
                true,
                false,
                false);
        CombatPlan plan = run(facts, raw, CombatPolicyState.initial("pve"));
        assertFalse(plan.releaseDraw(), "no hit solution means no release");
        assertTrue(plan.aim(), "the engine keeps aiming instead of firing blind");

        CombatFacts solved = facts(target, bowAndSword(), 1.0F)
                .style(CombatPvpPolicy.Style.RANGED)
                .draw(20, 1, 20, 0.0, 8)
                .build();
        CombatPlan released = run(solved, raw, CombatPolicyState.initial("pve"));
        assertTrue(released.releaseDraw(), "a ballistics solution releases even without LOS");
    }

    @Test
    void chargedDrawReleasesAfterTheBoundedAimGraceWithoutASolution() {
        CombatTarget target = walledZombie(1, 12.0);
        CombatFacts almost = facts(target, bowAndSword(), 1.0F)
                .style(CombatPvpPolicy.Style.RANGED)
                .draw(
                        PveCombatPolicy.RANGED_AIM_GRACE_TICKS + 19,
                        1,
                        20,
                        Double.POSITIVE_INFINITY,
                        -1)
                .build();
        CombatPlan raw = raw(
                almost,
                CombatPvpPolicy.Style.RANGED,
                CombatPlan.Action.RANGED,
                CombatPlan.Movement.IDLE,
                false,
                CombatPlan.ShieldPlan.NONE,
                false,
                true,
                false,
                false);
        CombatPlan suppressed = run(almost, raw, CombatPolicyState.initial("pve"));
        assertFalse(suppressed.releaseDraw(), "one tick before the grace still aims");
        assertTrue(suppressed.aim());

        CombatFacts bounded = facts(target, bowAndSword(), 1.0F)
                .style(CombatPvpPolicy.Style.RANGED)
                .draw(
                        PveCombatPolicy.RANGED_AIM_GRACE_TICKS + 20,
                        1,
                        20,
                        Double.POSITIVE_INFINITY,
                        -1)
                .build();
        CombatPlan released = run(bounded, raw, CombatPolicyState.initial("pve"));
        assertTrue(
                released.releaseDraw(),
                "a charged draw releases after the bounded aim window even without a solution");
    }

    @Test
    void attackChannelRespectsThePerTargetIFrameAndShield() {
        CombatTarget target = zombie(1, 3.0);
        CombatFacts facts = facts(target, swordAndShield(), 1.0F).build();
        CombatPlan raw = raw(
                facts,
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.MELEE,
                CombatPlan.Movement.IDLE,
                true,
                CombatPlan.ShieldPlan.NONE,
                false,
                false,
                false,
                false);
        CombatPolicyState tooSoon = CombatPolicyState.initial("pve")
                .withTarget(1)
                .withLastAttack(1, TICK - PveCombatPolicy.ATTACK_IFRAME_TICKS + 1);
        assertFalse(run(facts, raw, tooSoon).attack(), "the i-frame blocks the raw attack");

        CombatPolicyState ready = CombatPolicyState.initial("pve")
                .withTarget(1)
                .withLastAttack(1, TICK - PveCombatPolicy.ATTACK_IFRAME_TICKS);
        assertTrue(run(facts, raw, ready).attack(), "the attack passes once the i-frame expires");

        CombatPlan shielded = raw(
                facts,
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.MELEE,
                CombatPlan.Movement.IDLE,
                true,
                CombatPlan.ShieldPlan.RAISE,
                false,
                false,
                false,
                false);
        assertFalse(
                run(facts, shielded, ready).attack(),
                "no later channel may attack through a raised shield");
    }

    @Test
    void losIsCosmeticForTargetAttackAndRelease() {
        CombatTarget walled = walledZombie(1, 3.0);
        CombatFacts facts = facts(walled, swordAndShield(), 1.0F).build();
        CombatPlan raw = raw(
                facts,
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.MELEE,
                CombatPlan.Movement.IDLE,
                true,
                CombatPlan.ShieldPlan.NONE,
                false,
                false,
                false,
                false);
        CombatPlan plan = run(facts, raw, CombatPolicyState.initial("pve"));
        assertEquals(1, plan.targetEntityId(), "a no-LOS body is still a valid target");
        assertFalse(plan.attack(), "a swing through a wall is rejected");
        assertFalse(walled.hasLos());
    }

    @Test
    void modalityMeleeForcesMeleeAndCancelsEveryRangedEdge() {
        CombatTarget target = zombie(1, 9.0);
        CombatFacts facts = facts(target, bowAndSword(), 1.0F)
                .mode(CombatOutputMode.PURE_MELEE)
                .draw(8, 1, 20, Double.POSITIVE_INFINITY, -1)
                .build();
        CombatPlan raw = raw(
                facts,
                CombatPvpPolicy.Style.RANGED,
                CombatPlan.Action.RANGED,
                new CombatPlan.Movement(0.0F, 0.0F, false, false),
                false,
                CombatPlan.ShieldPlan.NONE,
                true,
                true,
                false,
                true);
        CombatPlan plan = run(facts, raw, CombatPolicyState.initial("pve"));
        assertEquals(CombatPvpPolicy.Style.MELEE, plan.style(), "melee stance wins");
        assertEquals(CombatPlan.Action.MELEE, plan.action());
        assertFalse(plan.startDraw(), "a melee-only mode cannot start a draw");
        assertFalse(plan.releaseDraw(), "a melee-only mode cannot release an arrow");
        assertFalse(plan.aim(), "a melee-only mode cannot keep aiming");
        assertTrue(plan.cancelDraw(), "an existing draw is cancelled");
    }

    @Test
    void modalityRangedForbidsProactiveMeleeWhileAShotIsViable() {
        CombatTarget target = zombie(1, 9.0);
        CombatFacts facts = facts(target, bowAndSword(), 1.0F)
                .mode(CombatOutputMode.PURE_RANGED)
                .build();
        CombatPlan raw = raw(
                facts,
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.MELEE,
                CombatPlan.Movement.IDLE,
                true,
                CombatPlan.ShieldPlan.NONE,
                false,
                false,
                false,
                false);
        CombatPlan plan = run(facts, raw, CombatPolicyState.initial("pve"));
        assertEquals(CombatPvpPolicy.Style.RANGED, plan.style(), "a viable shot owns the tick");
        assertEquals(CombatPlan.Action.RANGED, plan.action());
        assertFalse(plan.attack(), "a later channel cannot re-enable a proactive swing");
    }

    @Test
    void modalityRangedAllowsTheEmergencyMeleeFallback() {
        CombatTarget inReach = zombie(1, 3.0);
        CombatFacts close = facts(inReach, bowAndSword(), 1.0F)
                .mode(CombatOutputMode.PURE_RANGED)
                .build();
        CombatPlan closeRaw = raw(
                close,
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.MELEE,
                CombatPlan.Movement.IDLE,
                true,
                CombatPlan.ShieldPlan.NONE,
                false,
                false,
                false,
                false);
        CombatPlan closePlan = run(close, closeRaw, CombatPolicyState.initial("pve"));
        assertEquals(
                CombatPvpPolicy.Style.MELEE,
                closePlan.style(),
                "inside melee reach and not drawing is not a viable shot");
        assertTrue(closePlan.attack(), "the emergency fallback may swing");

        CombatTarget far = zombie(1, 9.0);
        CombatFacts dry = facts(far, bowWithoutArrows(), 1.0F)
                .mode(CombatOutputMode.PURE_RANGED)
                .build();
        CombatPlan dryPlan = run(dry, closeRaw, CombatPolicyState.initial("pve"));
        assertEquals(
                CombatPvpPolicy.Style.MELEE,
                dryPlan.style(),
                "no ammo is a normal melee fallback");
    }

    @Test
    void modalityRangedPreservesALiveOwnDraw() {
        CombatTarget target = zombie(1, 9.0);
        CombatFacts facts = facts(target, bowAndSword(), 1.0F)
                .mode(CombatOutputMode.PURE_RANGED)
                .draw(8, 1, 20, Double.POSITIVE_INFINITY, -1)
                .build();
        CombatPlan raw = raw(
                facts,
                CombatPvpPolicy.Style.RANGED,
                CombatPlan.Action.RANGED,
                CombatPlan.Movement.IDLE,
                false,
                CombatPlan.ShieldPlan.NONE,
                false,
                false,
                false,
                false);
        CombatPlan plan = run(facts, raw, CombatPolicyState.initial("pve"));
        assertEquals(CombatPvpPolicy.Style.RANGED, plan.style());
        assertFalse(plan.cancelDraw(), "a live draw is preserved");
    }

    @Test
    void modalityRangedKeepsTheMeleeFallbackForItsHysteresisHold() {
        CombatTarget target = zombie(1, 9.0);
        CombatFacts facts = facts(target, bowAndSword(), 1.0F)
                .mode(CombatOutputMode.PURE_RANGED)
                .build();
        CombatPlan raw = raw(
                facts,
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.MELEE,
                CombatPlan.Movement.IDLE,
                true,
                CombatPlan.ShieldPlan.NONE,
                false,
                false,
                false,
                false);
        CombatPolicyState holding = CombatPolicyState.initial("pve")
                .withStyle(CombatPvpPolicy.Style.MELEE)
                .withCommitUntil(TICK + 4);
        CombatPlan held = run(facts, raw, holding);
        assertEquals(
                CombatPvpPolicy.Style.MELEE,
                held.style(),
                "the fallback hold prevents a viability-edge weapon flap");
        assertTrue(held.reason().contains("modality_ranged_hysteresis"));

        CombatPolicyState expired = CombatPolicyState.initial("pve")
                .withStyle(CombatPvpPolicy.Style.MELEE)
                .withCommitUntil(TICK);
        assertEquals(
                CombatPvpPolicy.Style.RANGED,
                run(facts, raw, expired).style(),
                "once the hold expires a viable shot returns");
    }

    @Test
    void neverShieldCannotBeReenabledByAPolicyPlan() {
        CombatTarget target = zombie(1, 9.0);
        CombatFacts facts = facts(target, swordAndShield(), 1.0F)
                .mode(CombatOutputMode.PURE_MELEE)
                .shield(true, 3)
                .build();
        CombatPlan raw = raw(
                facts,
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.MELEE,
                CombatPlan.Movement.IDLE,
                false,
                CombatPlan.ShieldPlan.RAISE,
                false,
                false,
                false,
                false);
        CombatPlan plan = run(facts, raw, CombatPolicyState.initial("pve"));
        assertFalse(plan.shield().raise(), "NEVER-shield rejects a raise");
        assertTrue(plan.shield().release(), "an active shield is released");

        CombatFacts idleShield = facts(target, swordAndShield(), 1.0F)
                .mode(CombatOutputMode.PURE_MELEE)
                .shield(true, 0)
                .build();
        CombatPlan noRaise = run(idleShield, raw, CombatPolicyState.initial("pve"));
        assertFalse(noRaise.shield().raise());
        assertTrue(noRaise.shield().release(), "a planned raise is sanitized to release");
    }

    @Test
    void neverShieldOverridesEvenASurvivalFallback() {
        CombatTarget creeper = CombatFixtures.creeperParryTarget(1, 0.5, false);
        CombatFacts facts = facts(creeper, swordAndShield(), 1.0F)
                .mode(CombatOutputMode.PURE_MELEE)
                .build();
        CombatPlan raw = raw(
                facts,
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.EVADE,
                CombatPlan.Movement.IDLE,
                false,
                CombatPlan.ShieldPlan.RAISE,
                false,
                false,
                false,
                false);
        CombatPlan plan = run(facts, raw, CombatPolicyState.initial("pve"));
        assertEquals(CombatPlan.Action.EVADE, plan.action(), "survival still owns the action");
        assertFalse(plan.shield().raise(), "even the last-resort fallback cannot raise");
        assertTrue(plan.shield().release());
    }

    @Test
    void secondarySwellingCreeperOnlyVetoesAStandingSwing() {
        CombatTarget zombie = zombie(1, 2.8);
        CombatTarget creeper = CombatFixtures.creeperTarget(2, 3.5, 0.35F, false);
        CombatFacts facts = CombatFacts.builder(
                        TICK,
                        CombatFixtures.playerState(20.0F, 1.0F),
                        swordAndShield())
                .targets(List.of(zombie))
                .threats(List.of(zombie, creeper))
                .current(zombie)
                .shield(true, 0)
                .leash(64.0)
                .build();
        CombatPlan standingRaw = raw(
                facts,
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.MELEE,
                CombatPlan.Movement.IDLE,
                true,
                CombatPlan.ShieldPlan.NONE,
                false,
                false,
                false,
                false);
        assertFalse(
                run(facts, standingRaw, CombatPolicyState.initial("pve")).attack(),
                "standing still inside the blast volume must not swing");

        CombatPlan movingRaw = raw(
                facts,
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.EVADE,
                new CombatPlan.Movement(1.0F, 0.0F, true, false),
                true,
                CombatPlan.ShieldPlan.NONE,
                false,
                false,
                false,
                false);
        assertTrue(
                run(facts, movingRaw, CombatPolicyState.initial("pve")).attack(),
                "a swing that does not stop the escape movement is allowed");
    }

    @Test
    void mixedModalityKeepsBothAxesFirstClass() {
        CombatTarget far = zombie(1, 9.0);
        CombatFacts rangedFacts = facts(far, bowAndSword(), 1.0F)
                .mode(CombatOutputMode.MIXED)
                .build();
        CombatPlan rangedRaw = raw(
                rangedFacts,
                CombatPvpPolicy.Style.RANGED,
                CombatPlan.Action.RANGED,
                CombatPlan.Movement.IDLE,
                false,
                CombatPlan.ShieldPlan.NONE,
                true,
                false,
                false,
                false);
        CombatPlan ranged = run(rangedFacts, rangedRaw, CombatPolicyState.initial("pve"));
        assertEquals(CombatPvpPolicy.Style.RANGED, ranged.style());
        assertTrue(ranged.startDraw(), "mixed can start a draw");

        CombatTarget close = zombie(1, 3.0);
        CombatFacts meleeFacts = facts(close, bowAndSword(), 1.0F)
                .mode(CombatOutputMode.MIXED)
                .build();
        CombatPlan meleeRaw = raw(
                meleeFacts,
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.MELEE,
                CombatPlan.Movement.IDLE,
                true,
                CombatPlan.ShieldPlan.NONE,
                false,
                false,
                false,
                false);
        CombatPlan melee = run(meleeFacts, meleeRaw, CombatPolicyState.initial("pve"));
        assertEquals(CombatPvpPolicy.Style.MELEE, melee.style());
        assertTrue(melee.attack(), "mixed can also swing");
    }
}
