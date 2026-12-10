package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Pure tests for the shared PvE policy kernel. Everything here runs without a
 * fake world: a facts snapshot plus a state snapshot is the whole input, so
 * target commitment, both-side reach, style feasibility, the no-progress latch,
 * attack-while-moving, shield edges, creeper evade, the per-target i-frame and
 * the aim/release window are pinned deterministically.
 */
final class PveCombatPolicyTest {
    private static final int TICK = 100;

    private final PveCombatPolicy policy = new PveCombatPolicy();

    // ------------------------------------------------------------------
    // Inputs
    // ------------------------------------------------------------------

    private static CombatLoadout swordAndShield() {
        return CombatLoadout.from(
                CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword"), "minecraft:shield"),
                true);
    }

    private static CombatLoadout swordOnly() {
        return CombatLoadout.from(
                CombatFixtures.inventory(0, Map.of(0, "minecraft:iron_sword")), false);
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
                CombatFixtures.inventory(0, Map.of(1, "minecraft:bow")), false);
    }

    private static CombatFacts.Builder facts(
            CombatTarget target, CombatLoadout loadout, float attackStrength) {
        return CombatFacts.builder(
                        TICK,
                        CombatFixtures.playerState(20.0F, attackStrength),
                        loadout)
                .targets(List.of(target))
                .threats(List.of(target))
                .current(target)
                .shield(loadout.offhandShield, 0)
                .leash(64.0);
    }

    private static CombatFacts.Builder facts(
            List<CombatTarget> targets, CombatTarget current, CombatLoadout loadout, float charge) {
        return CombatFacts.builder(
                        TICK,
                        CombatFixtures.playerState(20.0F, charge),
                        loadout)
                .targets(targets)
                .threats(targets)
                .current(current)
                .shield(loadout.offhandShield, 0)
                .leash(64.0);
    }

    private static CombatPlan decide(CombatFacts facts) {
        return new PveCombatPolicy().decide(facts, CombatPolicyState.initial("pve"));
    }

    private static CombatPlan decide(CombatFacts facts, CombatPolicyState state) {
        return new PveCombatPolicy().decide(facts, state);
    }

    private static CombatTarget zombie(int id, double distance) {
        return CombatFixtures.target(id, "minecraft:zombie", distance);
    }

    private static CombatTarget zombieWithoutLos(int id, double distance) {
        return CombatFixtures.target(
                id,
                "minecraft:zombie",
                UUID.nameUUIDFromBytes(("los-" + id).getBytes()),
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

    private static CombatTarget swingingZombie(int id, double distance) {
        return CombatFixtures.target(
                id,
                "minecraft:zombie",
                UUID.nameUUIDFromBytes(("swing-" + id).getBytes()),
                distance,
                false,
                true,
                false,
                false,
                true,
                10.0F,
                distance <= 3.0,
                true,
                true,
                false,
                false);
    }

    private static CombatTarget lateDrawingSkeleton(int id, double distance) {
        return CombatFixtures.drawingRangedTarget(id, "minecraft:skeleton", distance, 20);
    }

    // ------------------------------------------------------------------
    // Target commitment
    // ------------------------------------------------------------------

    @Test
    void targetCommitmentKeepsTheCurrentBodyUntilANewOneIsAttackable() {
        CombatTarget current = zombie(1, 6.0);
        CombatTarget slightlyCloser = zombie(2, 5.5);
        CombatPlan held = decide(
                facts(List.of(current, slightlyCloser), current, swordOnly(), 1.0F).build());
        assertEquals(1, held.targetEntityId(),
                "a nearer but still unattackable body must not churn the target");

        CombatTarget inReach = zombie(2, 3.0);
        CombatPlan switched = decide(
                facts(List.of(current, inReach), current, swordOnly(), 1.0F).build());
        assertEquals(2, switched.targetEntityId(),
                "a body already in attack reach replaces an unattackable current target");
    }

    @Test
    void targetCommitmentHoldsThroughWallsAndSwitchesOnlyOnRealLoss() {
        CombatTarget walled = zombieWithoutLos(1, 6.0);
        CombatTarget other = zombie(2, 7.0);
        CombatPlan held = decide(
                facts(List.of(walled, other), walled, swordOnly(), 1.0F).build());
        assertEquals(1, held.targetEntityId(),
                "LOS is cosmetic: a wall never drops the current target");

        CombatPlan dead = decide(
                facts(List.of(other), walled, swordOnly(), 1.0F).build());
        assertEquals(2, dead.targetEntityId(), "a dead/out-of-profile current target is dropped");
    }

    @Test
    void nearestUnarmedCreeperIsAnOrdinaryTarget() {
        CombatTarget creeper = CombatFixtures.creeperTarget(1, 4.0, 0.0F, false);
        CombatTarget zombie = zombie(2, 8.0);
        CombatPlan plan = decide(
                facts(List.of(creeper, zombie), null, swordOnly(), 1.0F).build());
        assertEquals(1, plan.targetEntityId(), "no creeper focus: nearest legal wins");
        assertNotEquals(CombatPlan.Action.EVADE, plan.action());
    }

    // ------------------------------------------------------------------
    // Both-side reach and attack gate
    // ------------------------------------------------------------------

    @Test
    void normalZombieAtTheSafeMeleeBandIsAttackable() {
        CombatTarget target = zombie(1, 3.15);
        CombatFacts facts = facts(target, swordOnly(), 1.0F).build();
        CombatPlan plan = decide(facts);
        assertTrue(plan.bandExists());
        assertEquals(
                CombatReach.attackReach(target),
                plan.bandOuter(),
                1.0E-6,
                "the outer band is the shared attack gate");
        assertEquals(3.2, plan.bandOuter(), 1.0E-6);
        assertTrue(
                plan.bandInner() < plan.bandOuter(),
                "inner=" + plan.bandInner() + " outer=" + plan.bandOuter());
        assertTrue(plan.attack(), "3.15 must be an attackable safe-band distance");
    }

    @Test
    void targetCommitmentIgnoresLosButTheSwingRequiresIt() {
        CombatTarget walled = zombieWithoutLos(1, 3.0);
        assertFalse(walled.hasLos(), "fixture must report no LOS");
        CombatPlan plan = decide(facts(walled, swordOnly(), 1.0F).build());
        assertEquals(1, plan.targetEntityId(), "a no-LOS body is still the target");
        assertFalse(plan.attack(), "a swing through a wall must be rejected");
    }

    @Test
    void lowHealthProducesAPolicyRetreatPlan() {
        CombatTarget target = zombie(1, 3.0);
        CombatFacts facts = CombatFacts.builder(
                        TICK,
                        CombatFixtures.playerState(5.0F, 1.0F),
                        swordOnly())
                .targets(List.of(target))
                .threats(List.of(target))
                .current(target)
                .leash(64.0)
                .retreatHealth(6.0)
                .build();
        CombatPlan plan = decide(facts);
        assertEquals(CombatPlan.Action.RETREAT, plan.action());
        assertFalse(plan.attack());
        assertTrue(plan.reason().contains("low_health"));
        assertTrue(plan.movement().forward() < 0.0F);
    }

    @Test
    void heightOutsideTheSharedVolumeDoesNotAttack() {
        CombatTarget above = CombatFixtures.targetVolume(2.9, 3.1, true, 0.6, 1.8);
        CombatPlan plan = decide(facts(above, swordOnly(), 1.0F).build());
        assertFalse(plan.attack(), "the centre band cannot bypass the vertical AABB gate");
    }

    @Test
    void rangedReleaseIsNotHeldForLineOfSight() {
        CombatTarget walled = CombatFixtures.drawingRangedTarget(
                1, "minecraft:skeleton", 12.0, 0);
        CombatTarget noLos = CombatFixtures.target(
                1,
                "minecraft:skeleton",
                UUID.nameUUIDFromBytes("nolos-ranged".getBytes()),
                12.0,
                false,
                true,
                false,
                false,
                true,
                10.0F,
                false,
                false,
                false,
                false,
                false);
        CombatFacts facts = facts(noLos, bowAndSword(), 1.0F)
                .style(CombatPvpPolicy.Style.RANGED)
                .draw(20, 1, 20, 0.0, 8)
                .build();
        CombatPlan plan = decide(facts);
        assertTrue(plan.releaseDraw(), "release follows ballistics/feasibility, not LOS");
        assertNotEquals(walled, noLos);
    }

    @Test
    void wideTargetGrowsOurReachAndStaysAttackable() {
        CombatTarget wide = CombatFixtures.targetWithWidth(1, "minecraft:zombie", 3.8, 2.0);
        CombatPlan plan = decide(facts(wide, swordOnly(), 1.0F).build());
        assertTrue(plan.bandExists(), "a width-2 body has a non-empty safe band");
        assertEquals(3.9, plan.bandOuter(), 1.0E-6);
        assertTrue(plan.attack(), "3.8 is inside the 3.9 attack gate for a wide body");
    }

    @Test
    void widthFourTargetIsAnExplicitTradeAndMovementStaysAttackable() {
        CombatTarget widthFour = CombatFixtures.targetWithWidth(
                1, "minecraft:zombie", 4.965, 4.0);
        assertEquals(5.0, CombatReach.myMeleeReach(widthFour), 1.0E-6);
        assertEquals(4.9, CombatReach.attackReach(widthFour), 1.0E-6);
        assertEquals(
                CombatReach.attackReach(widthFour),
                CombatReach.meleeBand(widthFour).outer(),
                1.0E-6);
        assertFalse(
                CombatReach.meleeBand(widthFour).exists(),
                "width 4: 4.933 inner > 4.9 attack reach, so the band is empty");

        CombatPlan approach = decide(facts(widthFour, swordOnly(), 1.0F).build());
        assertFalse(approach.bandExists());
        assertTrue(
                approach.attack(),
                "the AABB surface of a width-4 body is inside reach at centre 4.965");
        assertTrue(
                approach.movement().forward() > 0.0F || approach.attack(),
                "an empty centre band must not stand still when the AABB is swingable");

        CombatTarget insideGate = CombatFixtures.targetWithWidth(
                1, "minecraft:zombie", 4.85, 4.0);
        CombatPlan trade = decide(facts(insideGate, swordOnly(), 1.0F).build());
        assertFalse(trade.bandExists());
        assertTrue(trade.attack(), "the movement target and the attack gate agree at 4.85");
        assertTrue(
                Math.abs(trade.movement().forward()) > 0.0F
                        || Math.abs(trade.movement().left()) > 0.0F,
                "the trade still moves");
    }

    @Test
    void mediumWideBandMovementAndAttackUseTheSameOuterEdge() {
        CombatTarget medium = CombatFixtures.targetWithWidth(
                1, "minecraft:zombie", 4.35, 3.0);
        CombatPlan plan = decide(facts(medium, swordOnly(), 1.0F).build());
        assertTrue(plan.bandExists());
        assertEquals(CombatReach.attackReach(medium), plan.bandOuter(), 1.0E-6);
        assertEquals(4.4, plan.bandOuter(), 1.0E-6);
        assertTrue(plan.bandInner() < plan.bandOuter());
        assertTrue(plan.attack(), "inside the band means inside the attack gate");
        assertTrue(
                Math.abs(plan.movement().forward()) > 0.0F
                        || Math.abs(plan.movement().left()) > 0.0F,
                "band spacing is active, not idle");
    }

    @Test
    void outReachingTargetHasAnEmptyBandAndNeverStandsStill() {
        CombatTarget outReaching = CombatFixtures.targetWithWidth(
                1, "minecraft:zombie", 5.0, 6.0);
        CombatFacts facts = facts(outReaching, swordOnly(), 0.2F).build();
        CombatPlan plan = decide(facts);
        assertFalse(plan.bandExists(), "a width-6 body out-reaches our 6.0 reach envelope");
        assertEquals(CombatPlan.Action.RETREAT, plan.action());
        assertTrue(
                Math.abs(plan.movement().forward()) > 0.0F
                        || Math.abs(plan.movement().left()) > 0.0F,
                "an empty band must be answered with movement, not standing still");
        assertFalse(plan.attack(), "outside our attack reach while uncharged");
    }

    // ------------------------------------------------------------------
    // Style feasibility and the hard latch
    // ------------------------------------------------------------------

    @Test
    void rangedStyleRequiresAFeasibleDraw() {
        CombatPlan far = decide(facts(zombie(1, 9.0), bowAndSword(), 1.0F).build());
        assertEquals(CombatPvpPolicy.Style.RANGED, far.style());
        assertTrue(far.startDraw(), "a nine-block zombie allows a full draw");

        CombatPlan close = decide(facts(zombie(1, 3.0), bowAndSword(), 1.0F).build());
        assertEquals(CombatPvpPolicy.Style.MELEE, close.style());
        assertFalse(close.startDraw(), "three blocks has no draw budget");

        CombatPlan dry = decide(facts(zombie(1, 9.0), bowWithoutArrows(), 1.0F).build());
        assertEquals(CombatPvpPolicy.Style.MELEE, dry.style(), "no arrows means melee");
    }

    @Test
    void noProgressLatchForcesMeleeEvenAtARangedDistance() {
        CombatTarget target = zombie(1, 9.0);
        CombatPolicyState latched =
                CombatPolicyState.initial("pve").withRangedGiveUpUntil(TICK + 10);
        CombatPlan plan = decide(facts(target, bowAndSword(), 1.0F).build(), latched);
        assertEquals(CombatPvpPolicy.Style.MELEE, plan.style());
        assertTrue(
                plan.reason().contains("ranged_no_progress_latch"),
                "reason must name the latch: " + plan.reason());
    }

    @Test
    void anyArmedCreeperVetoesAFreshDraw() {
        CombatTarget target = zombie(1, 9.0);
        CombatTarget litCreeper = CombatFixtures.creeperTarget(2, 14.0, 0.4F, false);
        CombatFacts facts = facts(List.of(target, litCreeper), target, bowAndSword(), 1.0F)
                .build();
        CombatPlan plan = decide(facts);
        assertEquals(CombatPvpPolicy.Style.MELEE, plan.style(),
                "a lit creeper anywhere in the scan vetoes a new draw");
    }

    // ------------------------------------------------------------------
    // Attack orthogonality and the per-target i-frame
    // ------------------------------------------------------------------

    @Test
    void attackIsOrthogonalToMovement() {
        CombatTarget target = zombie(1, 2.0);
        CombatPlan plan = decide(facts(target, swordOnly(), 1.0F).build());
        assertTrue(plan.attack(), "a charged in-reach swing fires even while backing off");
        assertTrue(plan.movement().forward() < 0.0F,
                "inside the safe band the spacing backs away");
    }

    @Test
    void perTargetIFrameBlocksTheSecondSwing() {
        CombatTarget target = zombie(1, 3.0);
        CombatFacts facts = facts(target, swordOnly(), 1.0F).build();
        CombatPlan tooSoon = decide(
                facts,
                CombatPolicyState.initial("pve")
                        .withTarget(1)
                        .withLastAttack(1, TICK - PveCombatPolicy.ATTACK_IFRAME_TICKS + 1));
        assertFalse(tooSoon.attack(), "the per-target i-frame blocks an early re-swing");

        CombatPlan ready = decide(
                facts,
                CombatPolicyState.initial("pve")
                        .withTarget(1)
                        .withLastAttack(1, TICK - PveCombatPolicy.ATTACK_IFRAME_TICKS));
        assertTrue(ready.attack(), "the i-frame expires after ten ticks");
    }

    // ------------------------------------------------------------------
    // Shield: inter-swing, own draw, projectile parry
    // ------------------------------------------------------------------

    @Test
    void interSwingShieldRaisesOnlyWhileTheSwingIsNotReady() {
        CombatTarget swing = swingingZombie(1, 3.0);
        CombatPlan uncharged = decide(facts(swing, swordAndShield(), 0.2F).build());
        assertTrue(uncharged.shield().raise(), "an uncharged swing raises the shield");
        assertFalse(uncharged.attack(), "a raised shield suppresses the attack");

        CombatPlan charged = decide(facts(swing, swordAndShield(), 1.0F).build());
        assertFalse(charged.shield().raise(), "an attack-ready swing releases into the attack");
        assertTrue(charged.attack());
    }

    @Test
    void ownDrawIsNeverCancelledByATargetLateDraw() {
        CombatTarget target = lateDrawingSkeleton(1, 12.0);
        CombatFacts facts = facts(target, bowAndSword(), 1.0F)
                .style(CombatPvpPolicy.Style.RANGED)
                .draw(8, 1, 20, Double.POSITIVE_INFINITY, -1)
                .shield(true, 0)
                .build();
        CombatPlan plan = decide(facts);
        assertEquals(CombatPvpPolicy.Style.RANGED, plan.style());
        assertFalse(plan.shield().raise(), "a late draw must not raise the shield over a live draw");
        assertFalse(plan.cancelDraw(), "P0: a live draw is preserved");
    }

    @Test
    void safeWindowOnlyShieldsTheFinalLateDrawTicks() {
        CombatTarget early = CombatFixtures.drawingRangedTarget(
                1, "minecraft:skeleton", 12.0, CombatShield.LATE_DRAW_TICKS - 1);
        CombatPlan earlyPlan = decide(
                facts(early, swordAndShield(), 1.0F).safeWindow(true).build());
        assertFalse(
                earlyPlan.shield().raise(),
                "the earlier ~32 safe-window ticks must stay free for output");

        CombatTarget late = lateDrawingSkeleton(1, 12.0);
        CombatPlan latePlan = decide(
                facts(late, swordAndShield(), 1.0F).safeWindow(true).build());
        assertTrue(
                latePlan.shield().raise(),
                "the final ~6 draw ticks still raise inside the safe window");

        CombatTarget crossbow = CombatFixtures.aimedChargedCrossbowTarget(1, 12.0);
        CombatPlan crossbowPlan = decide(
                facts(crossbow, swordAndShield(), 1.0F).safeWindow(true).build());
        assertTrue(
                crossbowPlan.shield().raise(),
                "a charged aimed crossbow raises inside the window too");

        CombatTarget afterShot = CombatFixtures.rangedWeaponTarget(
                1, "minecraft:skeleton", 12.0);
        CombatPlan afterShotPlan = decide(
                facts(afterShot, swordAndShield(), 1.0F).safeWindow(true).build());
        assertFalse(
                afterShotPlan.shield().raise(),
                "after the shot a merely held bow must not keep the shield up");
    }

    @Test
    void safeWindowReleasesAnExistingShieldAfterTheShot() {
        CombatTarget afterShot = CombatFixtures.rangedWeaponTarget(
                1, "minecraft:skeleton", 12.0);
        CombatPlan inside = decide(
                facts(afterShot, swordAndShield(), 1.0F)
                        .shield(true, 3)
                        .safeWindow(true)
                        .build());
        assertTrue(inside.shield().release(),
                "an existing shield is released once the shot has left");

        CombatTarget late = lateDrawingSkeleton(1, 12.0);
        CombatPlan hold = decide(
                facts(late, swordAndShield(), 1.0F)
                        .shield(true, 3)
                        .safeWindow(true)
                        .build());
        assertTrue(hold.shield().hold(),
                "an already-raised shield covers the final late-draw ticks");
        assertFalse(hold.shield().release(), "do not drop the shield into the shot");
    }

    @Test
    void safeWindowStillHonoursARealProjectile() {
        CombatTarget skeleton = lateDrawingSkeleton(1, 12.0);
        CombatPlan plan = decide(
                facts(skeleton, swordAndShield(), 1.0F)
                        .safeWindow(true)
                        .projectile(4.0, null)
                        .build());
        assertTrue(plan.shield().raise(), "a real projectile inside the warmup still wins");
    }

    @Test
    void safeWindowSprintsIntoAttackReachAndKeepsTheSwingIndependent() {
        CombatTarget zombie = zombie(1, 3.4);
        CombatPlan before = decide(facts(zombie, swordOnly(), 1.0F).build());
        assertFalse(before.movement().sprint(), "outside the window 3.4 is a walk-in");

        CombatPlan after = decide(
                facts(zombie, swordOnly(), 1.0F).safeWindow(true).build());
        assertTrue(after.movement().sprint(), "the window sprints outside attack reach");
        assertTrue(after.movement().forward() > 0.0F);

        CombatTarget inReach = zombie(1, 3.0);
        CombatPlan attack = decide(
                facts(inReach, swordOnly(), 1.0F).safeWindow(true).build());
        assertTrue(attack.attack(), "the attack gate stays independent inside the window");
    }

    @Test
    void safeWindowPrefersMeleeUnlessALiveDrawExists() {
        CombatTarget far = zombie(1, 12.0);
        CombatPlan before = decide(facts(far, bowAndSword(), 1.0F).build());
        assertEquals(CombatPvpPolicy.Style.RANGED, before.style(),
                "outside the window a feasible draw is still selected");

        CombatPlan after = decide(facts(far, bowAndSword(), 1.0F).safeWindow(true).build());
        assertEquals(CombatPvpPolicy.Style.MELEE, after.style(),
                "the post-shot window closes instead of starting another draw");
        assertTrue(after.movement().sprint());

        CombatPlan liveDraw = decide(
                facts(far, bowAndSword(), 1.0F)
                        .style(CombatPvpPolicy.Style.RANGED)
                        .draw(8, 1, 20, Double.POSITIVE_INFINITY, -1)
                        .safeWindow(true)
                        .build());
        assertEquals(CombatPvpPolicy.Style.RANGED, liveDraw.style(),
                "a live draw is never cancelled by the safe window");
        assertFalse(liveDraw.cancelDraw());
    }

    @Test
    void realProjectileInsideTheWarmupCancelsTheOwnDrawIntoAParry() {
        CombatTarget target = zombie(1, 12.0);
        CombatFacts facts = facts(target, bowAndSword(), 1.0F)
                .style(CombatPvpPolicy.Style.RANGED)
                .draw(8, 1, 20, Double.POSITIVE_INFINITY, -1)
                .shield(true, 0)
                .projectile(4.0, null)
                .build();
        CombatPlan plan = decide(facts);
        assertTrue(plan.shield().raise(), "the real projectile parry raises the shield");
        assertTrue(plan.cancelDraw(), "a shield and a draw cannot coexist");
        assertEquals(CombatPvpPolicy.Style.MELEE, plan.style());
    }

    // ------------------------------------------------------------------
    // Creeper evade
    // ------------------------------------------------------------------

    @Test
    void armedCreeperAtTheFinalFuseForcesEvadeAndSuppressesTheAttack() {
        CombatTarget creeper = CombatFixtures.creeperParryTarget(1, 2.5, false);
        CombatFacts facts = facts(creeper, swordOnly(), 1.0F).build();
        CombatPlan plan = CombatEngine.decide(facts);
        assertEquals(CombatPlan.Action.EVADE, plan.action());
        assertFalse(plan.attack(), "an armed creeper is never meleed");
        assertTrue(
                plan.movement().sprint() || plan.movement().forward() != 0.0F,
                "evade must move, not stand in the fuse");
    }

    @Test
    void swellingCreeperAboveTheHitCeilingEvadesWithSimplePveGeometry() {
        CombatTarget creeper = CombatFixtures.creeperTarget(1, 3.0, 0.4F, false);
        CombatPlan plan = decide(facts(creeper, swordOnly(), 1.0F).build());
        // swell 0.4 is above the 0.15 hit-and-run ceiling: the armed creeper
        // owns the survival channel and the movement must not freeze.
        assertEquals(CombatPlan.Action.EVADE, plan.action());
        assertFalse(plan.attack(), "no swing through a swelling creeper");
        assertTrue(
                plan.movement().sprint() || plan.movement().forward() != 0.0F,
                "the evade geometry must move");
    }

    @Test
    void pointBlankShortFuseKeepsMovingInsteadOfRaisingAShield() {
        CombatTarget creeper = CombatFixtures.creeperTarget(1, 0.5, 0.89F, false);
        CombatFacts facts = facts(creeper, swordAndShield(), 1.0F).build();
        CombatPlan plan = CombatEngine.decide(facts);
        assertEquals(CombatPlan.Action.EVADE, plan.action());
        assertFalse(
                plan.shield().raise(),
                "a shield does not stop the geometric blast hit");
        assertTrue(
                plan.movement().sprint() || plan.movement().forward() > 0.0F,
                "the point-blank last resort must still move");
    }

    @Test
    void secondarySwellingCreeperForcesMovementNotAShieldForAHealthyTarget() {
        CombatTarget healthy = CombatFixtures.target(
                1,
                "minecraft:zombie",
                java.util.UUID.nameUUIDFromBytes("healthy-creeper-target".getBytes()),
                2.5,
                false,
                true,
                false,
                false,
                true,
                20.0F,
                true,
                true,
                false,
                false,
                false);
        // Fuse ~20: well before the final six ticks, but the creeper is
        // already blinking inside the blast+margin envelope.
        CombatTarget creeper = CombatFixtures.creeperTarget(2, 3.5, 0.35F, false);
        CombatFacts facts = facts(List.of(healthy, creeper), healthy, swordAndShield(), 1.0F)
                .build();
        CombatPlan plan = CombatEngine.decide(facts);
        assertEquals(CombatPlan.Action.EVADE, plan.action(),
                "a secondary swelling creeper must own survival for a non-finishable target");
        assertFalse(plan.shield().raise(), "shield modes must not shield a blast");
        assertTrue(
                plan.movement().sprint()
                        || plan.movement().jump()
                        || plan.movement().forward() != 0.0F,
                "the escape must move (sprint/backpedal/lateral), not hold");
    }

    @Test
    void lowHealthZombieIsFinishedWhileTheSecondaryCreeperSwells() {
        CombatTarget zombie = lowHealthZombie(1, 2.5, 12.0F);
        CombatTarget creeper = CombatFixtures.creeperTarget(2, 3.5, 0.35F, false);
        CombatFacts facts = facts(List.of(zombie, creeper), zombie, swordAndShield(), 1.0F)
                .build();
        CombatPlan plan = CombatEngine.decide(facts);
        assertEquals(CombatPlan.Action.MELEE, plan.action(),
                "the finishable zombie keeps the offense while the creeper swells");
        assertTrue(plan.attack(), "the finishing hit is allowed while moving");
        assertFalse(plan.shield().raise(), "do not stand shield while finishing");
    }

    private static CombatFacts shieldWarmupFacts(int shieldUseTicks) {
        return facts(zombie(1, 3.0), swordAndShield(), 1.0F)
                .shield(true, shieldUseTicks)
                .build();
    }

    @Test
    void partialShieldWarmupUsesOnlyTheRemainingStartup() {
        assertEquals(6, PveCombatPolicy.shieldStartupTicks(shieldWarmupFacts(0)));
        assertEquals(3, PveCombatPolicy.shieldStartupTicks(shieldWarmupFacts(3)));
        assertEquals(2, PveCombatPolicy.shieldStartupTicks(shieldWarmupFacts(4)));
        assertEquals(1, PveCombatPolicy.shieldStartupTicks(shieldWarmupFacts(5)));
        assertEquals(
                0,
                PveCombatPolicy.shieldStartupTicks(
                        new CombatFacts(
                                100,
                                CombatFixtures.playerState(20.0F, false, false, false,
                                        true, true, false, 0.0, 0.0F, 0.0F,
                                        "minecraft:iron_sword", 1),
                                swordAndShield(),
                                CombatPvpPolicy.Style.MELEE,
                                List.of(zombie(1, 3.0)),
                                List.of(zombie(1, 3.0)),
                                zombie(1, 3.0),
                                Map.of(),
                                -1.0,
                                null,
                                true,
                                5,
                                0,
                                -1,
                                20,
                                Double.POSITIVE_INFINITY,
                                -1,
                                false,
                                false,
                                false,
                                64.0,
                                false,
                                false,
                                CombatStance.MIXED,
                                ShieldPolicy.ALLOWED,
                                List.of(),
                                ProjectileDefense.EvadeSpace.UNSAFE,
                                null)));
    }

    @Test
    void partialWarmupFuseMatrixKeepsTheCandidateDecisionConsistent() {
        for (int used : new int[] {0, 3, 4, 5}) {
            CombatFacts facts = shieldWarmupFacts(used);
            int startup = PveCombatPolicy.shieldStartupTicks(facts);
            for (int fuse : new int[] {5, 6, 7}) {
                SimplePvePolicy.Choice choice = SimplePvePolicy.chooseEscape(
                        true,
                        fuse,
                        0.5,
                        false,
                        SimplePvePolicy.PLAYER_SPRINT_SPEED,
                        SimplePvePolicy.DEFAULT_CREEPER_SPEED,
                        true,
                        true,
                        true,
                        startup,
                        0);
                boolean eligible = fuse >= startup;
                assertEquals(
                        eligible,
                        choice.shieldEligible(),
                        "used=" + used + " fuse=" + fuse + " startup=" + startup);
                if (eligible) {
                    assertTrue(
                            "shield".equals(choice.action())
                                    || "sprint_then_shield".equals(choice.action()),
                            "used=" + used + " fuse=" + fuse + " action=" + choice.action());
                } else {
                    assertEquals("sprint", choice.action(),
                            "used=" + used + " fuse=" + fuse);
                    assertTrue(choice.decision().sprint());
                }
            }
        }
    }

    @Test
    void coldShieldTransitionDecidesBetweenShieldAndSprint() {
        CombatTarget zombie = zombie(1, 3.0);
        CombatTarget pointBlank = CombatFixtures.creeperTarget(
                2, 0.5, true, 20.0F, 0.8F, true, 6, false);
        CombatFacts withoutDraw = CombatFacts.builder(
                        TICK,
                        CombatFixtures.playerState(20.0F, false, false, false,
                                false, true, false, 0.0, 0.0F, 0.0F,
                                "minecraft:iron_sword", 1),
                        swordAndShield())
                .targets(List.of(zombie))
                .threats(List.of(zombie, pointBlank))
                .current(zombie)
                .shield(true, 0)
                .leash(64.0)
                .build();
        CombatPlan shieldPlan = decide(withoutDraw);
        assertEquals(CombatPlan.Action.EVADE, shieldPlan.action());
        assertTrue(shieldPlan.shield().raise(),
                "a cold shield with a 6-tick fuse is a valid minimum-damage candidate");

        CombatFacts withBowDraw = CombatFacts.builder(
                        TICK,
                        CombatFixtures.playerState(20.0F, false, false, false,
                                false, true, false, 0.0, 0.0F, 0.0F,
                                "minecraft:iron_sword", 1),
                        swordAndShield())
                .targets(List.of(zombie))
                .threats(List.of(zombie, pointBlank))
                .current(zombie)
                .shield(true, 0)
                .draw(8, 1, 20, Double.POSITIVE_INFINITY, -1)
                .leash(64.0)
                .build();
        CombatPlan sprintPlan = decide(withBowDraw);
        assertEquals(CombatPlan.Action.EVADE, sprintPlan.action());
        assertFalse(sprintPlan.shield().raise(),
                "the bow use lock adds a tick; fuse 6 is then too short for a cold shield");
        assertTrue(sprintPlan.movement().sprint(), sprintPlan.reason());
    }

    @Test
    void aShieldPastWarmupButNotBlockingNeedsOnlyTheSettleTick() {
        CombatTarget zombie = zombie(1, 3.0);
        CombatTarget pointBlank = CombatFixtures.creeperTarget(
                2, 0.5, true, 20.0F, 0.8F, true, 1, false);
        CombatFacts facts = CombatFacts.builder(
                        TICK,
                        CombatFixtures.playerState(20.0F, false, false, false,
                                false, true, false, 0.0, 0.0F, 0.0F,
                                "minecraft:iron_sword", 1),
                        swordAndShield())
                .targets(List.of(zombie))
                .threats(List.of(zombie, pointBlank))
                .current(zombie)
                .shield(true, CombatShield.WARMUP_TICKS)
                .leash(64.0)
                .build();
        CombatPlan plan = decide(facts);
        assertEquals(CombatPlan.Action.EVADE, plan.action());
        assertTrue(
                plan.shield().raise() || plan.shield().hold(),
                "used-but-not-blocking shield needs only one settle tick for fuse 1");
    }

    @Test
    void creeperBehindTheFacingCannotBeShieldedInTimeAtFuseSix() {
        CombatTarget zombie = zombie(1, 3.0);
        CombatTarget pointBlank = CombatFixtures.creeperTarget(
                2, 0.5, true, 20.0F, 0.8F, true, 6, false);
        CombatFacts facts = CombatFacts.builder(
                        TICK,
                        CombatFixtures.playerState(20.0F, false, false, false,
                                false, true, false, 0.0, 180.0F, 0.0F,
                                "minecraft:iron_sword", 1),
                        swordAndShield())
                .targets(List.of(zombie))
                .threats(List.of(zombie, pointBlank))
                .current(zombie)
                .shield(true, 0)
                .leash(64.0)
                .build();
        CombatPlan plan = decide(facts);
        assertEquals(CombatPlan.Action.EVADE, plan.action());
        assertFalse(plan.shield().raise(),
                "a creeper outside the front arc adds a turn tick, so fuse 6 is too short");
        assertTrue(plan.movement().sprint(), plan.reason());
    }

    @Test
    void dormantSecondaryCreeperDoesNotForceEvade() {
        CombatTarget zombie = zombie(1, 2.5);
        CombatTarget dormant = CombatFixtures.creeperTarget(2, 3.5, 0.0F, false);
        CombatFacts facts = facts(List.of(zombie, dormant), zombie, swordAndShield(), 1.0F)
                .build();
        CombatPlan plan = CombatEngine.decide(facts);
        assertNotEquals(CombatPlan.Action.EVADE, plan.action());
    }

    // ------------------------------------------------------------------
    // Ranged aim/release window
    // ------------------------------------------------------------------

    @Test
    void aimIsOnlyRequestedInTheLastTwoDrawTicks() {
        CombatTarget target = zombie(1, 12.0);
        CombatPlan early = decide(
                facts(target, bowAndSword(), 1.0F)
                        .style(CombatPvpPolicy.Style.RANGED)
                        .draw(5, 1, 20, 0.0, 8)
                        .build());
        assertFalse(early.aim(), "the bulk of the draw must not aim every tick");
        assertFalse(early.releaseDraw());

        CombatPlan late = decide(
                facts(target, bowAndSword(), 1.0F)
                        .style(CombatPvpPolicy.Style.RANGED)
                        .draw(19, 1, 20, 0.0, 8)
                        .build());
        assertTrue(late.aim(), "the last two ticks aim precisely");
        assertFalse(late.releaseDraw(), "the draw is not complete yet");
    }

    @Test
    void releaseNeedsACompletedDrawAndABallisticSolution() {
        CombatTarget target = zombie(1, 12.0);
        CombatPlan noSolution = decide(
                facts(target, bowAndSword(), 1.0F)
                        .style(CombatPvpPolicy.Style.RANGED)
                        .draw(20, 1, 20, 0.0, -1)
                        .build());
        assertFalse(noSolution.releaseDraw(), "no hit solution means no release");

        CombatPlan solution = decide(
                facts(target, bowAndSword(), 1.0F)
                        .style(CombatPvpPolicy.Style.RANGED)
                        .draw(20, 1, 20, 0.0, 8)
                        .build());
        assertTrue(solution.releaseDraw(), "a complete draw plus hit tick releases");
        assertTrue(solution.aim());
    }

    @Test
    void chargedDrawReleasesWithinTheBoundedAimWindowWithoutASolution() {
        CombatTarget target = zombie(1, 12.0);
        CombatPlan aiming = decide(
                facts(target, bowAndSword(), 1.0F)
                        .style(CombatPvpPolicy.Style.RANGED)
                        .draw(
                                20 + PveCombatPolicy.RANGED_AIM_GRACE_TICKS - 1,
                                1,
                                20,
                                Double.POSITIVE_INFINITY,
                                -1)
                        .build());
        assertFalse(aiming.releaseDraw(), "the grace window is not over yet");
        assertTrue(aiming.aim());

        CombatPlan released = decide(
                facts(target, bowAndSword(), 1.0F)
                        .style(CombatPvpPolicy.Style.RANGED)
                        .draw(
                                20 + PveCombatPolicy.RANGED_AIM_GRACE_TICKS,
                                1,
                                20,
                                Double.POSITIVE_INFINITY,
                                -1)
                        .build());
        assertTrue(
                released.releaseDraw(),
                "a charged draw must release after the bounded aim window");
        assertTrue(released.aim());
    }

    @Test
    void maxHoldCancelsAStuckDraw() {
        CombatTarget target = zombie(1, 12.0);
        CombatPlan plan = decide(
                facts(target, bowAndSword(), 1.0F)
                        .style(CombatPvpPolicy.Style.RANGED)
                        .draw(
                                20 + PveCombatPolicy.MAX_DRAW_HOLD_TICKS + 1,
                                1,
                                20,
                                Double.POSITIVE_INFINITY,
                                -1)
                        .build());
        assertEquals(CombatPvpPolicy.Style.MELEE, plan.style());
        assertTrue(plan.cancelDraw(), "a draw that cannot release is cancelled");
    }

    // ------------------------------------------------------------------
    // Compulsory stance/shield modalities
    // ------------------------------------------------------------------

    private static CombatLoadout emptyHands() {
        return CombatLoadout.from(CombatFixtures.inventory(0, Map.of()), false);
    }

    private static CombatTarget lowHealthZombie(int id, double distance, float health) {
        return new CombatTarget(
                id,
                "minecraft:zombie",
                UUID.nameUUIDFromBytes(("low-health-" + id).getBytes()),
                0.0,
                0.0,
                distance,
                distance,
                health,
                true,
                distance <= 3.0,
                true,
                false,
                true,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                0,
                false,
                0.0F,
                -1,
                false,
                0.23);
    }

    @Test
    void meleeOnlyNeverTradesTheSwordForABow() {
        CombatTarget target = zombie(1, 12.0);
        CombatPlan plan = decide(
                facts(target, bowAndSword(), 1.0F)
                        .mode(CombatOutputMode.PURE_MELEE)
                        .build());
        assertEquals(CombatPvpPolicy.Style.MELEE, plan.style(), "a bow cannot change melee-only");
        assertFalse(plan.startDraw(), "melee-only never starts a draw");
        assertTrue(plan.reason().contains("melee_only"), plan.reason());

        CombatPlan liveDraw = decide(
                facts(target, bowAndSword(), 1.0F)
                        .mode(CombatOutputMode.PURE_MELEE)
                        .draw(8, 1, 20, Double.POSITIVE_INFINITY, -1)
                        .build());
        assertEquals(CombatPvpPolicy.Style.MELEE, liveDraw.style());
        assertTrue(liveDraw.cancelDraw(), "an inherited draw is cancelled");
    }

    @Test
    void pureRangedUsesTheBowAndFallsBackWithoutAFiringSolution() {
        CombatTarget far = zombie(1, 12.0);
        CombatPlan shot = decide(
                facts(far, bowAndSword(), 1.0F)
                        .mode(CombatOutputMode.PURE_RANGED)
                        .build());
        assertEquals(CombatPvpPolicy.Style.RANGED, shot.style());
        assertTrue(shot.startDraw(), "a viable shot is the only proactive offense");
        assertTrue(shot.reason().contains("ranged_viable"), shot.reason());

        CombatPlan dry = decide(
                facts(far, bowWithoutArrows(), 1.0F)
                        .mode(CombatOutputMode.PURE_RANGED)
                        .build());
        assertEquals(CombatPvpPolicy.Style.MELEE, dry.style(), "no ammo falls back");
        assertTrue(dry.reason().contains("ranged_fallback"), dry.reason());

        CombatTarget inReach = zombie(1, 3.0);
        CombatPlan close = decide(
                facts(inReach, bowAndSword(), 1.0F)
                        .mode(CombatOutputMode.PURE_RANGED)
                        .build());
        assertEquals(CombatPvpPolicy.Style.MELEE, close.style(),
                "inside melee reach and not drawing is not a viable shot");

        CombatPlan empty = decide(
                facts(inReach, emptyHands(), 1.0F)
                        .mode(CombatOutputMode.PURE_RANGED)
                        .build());
        assertEquals(CombatPvpPolicy.Style.MELEE, empty.style(),
                "no ranged weapon also falls back to the empty hand");
        assertTrue(empty.attack(), "an empty hand still counts as melee");
    }

    @Test
    void pureMeleeWithNoSwordStillUsesTheEmptyHand() {
        CombatTarget target = zombie(1, 3.0);
        CombatPlan plan = decide(
                facts(target, emptyHands(), 1.0F)
                        .mode(CombatOutputMode.PURE_MELEE)
                        .build());
        assertEquals(CombatPvpPolicy.Style.MELEE, plan.style());
        assertTrue(plan.attack(), "an empty hand counts as melee");
        assertFalse(plan.startDraw());
    }

    @Test
    void pureRangedPreservesALiveDrawAndNeverProactivelyMeleesAtRange() {
        CombatTarget target = zombie(1, 9.0);
        CombatPlan live = decide(
                facts(target, bowAndSword(), 1.0F)
                        .mode(CombatOutputMode.PURE_RANGED)
                        .draw(8, 1, 20, Double.POSITIVE_INFINITY, -1)
                        .build());
        assertEquals(CombatPvpPolicy.Style.RANGED, live.style());
        assertFalse(live.cancelDraw(), "a live own draw is preserved");

        CombatPlan fresh = decide(
                facts(target, bowAndSword(), 1.0F)
                        .mode(CombatOutputMode.PURE_RANGED)
                        .build());
        assertEquals(CombatPvpPolicy.Style.RANGED, fresh.style());
        assertFalse(fresh.attack(), "no proactive melee at a ranged distance");
    }

    @Test
    void pureRangedReturnsToTheBowOnlyAfterTheFallbackHysteresis() {
        CombatTarget target = zombie(1, 12.0);
        CombatFacts facts = facts(target, bowAndSword(), 1.0F)
                .mode(CombatOutputMode.PURE_RANGED)
                .build();
        CombatPolicyState holding = CombatPolicyState.initial("pve")
                .withStyle(CombatPvpPolicy.Style.MELEE)
                .withCommitUntil(TICK + PveCombatPolicy.RANGED_FALLBACK_HOLD_TICKS);
        CombatPlan held = decide(facts, holding);
        assertEquals(CombatPvpPolicy.Style.MELEE, held.style());
        assertTrue(held.reason().contains("ranged_hysteresis"), held.reason());

        CombatPolicyState expired = CombatPolicyState.initial("pve")
                .withStyle(CombatPvpPolicy.Style.MELEE)
                .withCommitUntil(TICK);
        assertEquals(CombatPvpPolicy.Style.RANGED, decide(facts, expired).style());

        // The fallback itself reserves the hold deadline.
        CombatTarget close = zombie(1, 3.0);
        CombatPlan fallback = decide(
                facts(close, bowAndSword(), 1.0F)
                        .mode(CombatOutputMode.PURE_RANGED)
                        .build(),
                CombatPolicyState.initial("pve"));
        assertTrue(fallback.commitUntilTick() > TICK,
                "the emergency fallback reserves a hysteresis deadline");
    }

    @Test
    void mixedProactiveMeleeIsDistinguishableFromPureRangedOnTheSameFacts() {
        CombatTarget current = zombie(1, 9.0);
        CombatTarget closerSwing = CombatFixtures.zombieAt(2, 0.0, 6.2, true);
        CombatFacts.Builder base = facts(List.of(current), current, bowAndSword(), 1.0F)
                .threats(List.of(current, closerSwing));
        CombatPlan mixed = decide(base.mode(CombatOutputMode.MIXED).build());
        assertEquals(CombatPvpPolicy.Style.MELEE, mixed.style(),
                "a closer swinging melee threat is proactive melee for mixed");
        assertTrue(mixed.reason().contains("mixed_proactive_melee"), mixed.reason());

        CombatPlan pure = decide(base.mode(CombatOutputMode.PURE_RANGED).build());
        assertEquals(CombatPvpPolicy.Style.RANGED, pure.style(),
                "the same facts keep pure_ranged on the bow");

        CombatTarget finish = lowHealthZombie(1, 4.0, 3.0F);
        CombatPlan mixedFinish = decide(
                facts(finish, bowAndSword(), 1.0F)
                        .mode(CombatOutputMode.MIXED)
                        .build());
        assertEquals(CombatPvpPolicy.Style.MELEE, mixedFinish.style(),
                "a one-swing finish just past the attack gate is proactive melee");
        assertTrue(mixedFinish.reason().contains("mixed_proactive_melee"));

        CombatPlan pureFinish = decide(
                facts(finish, bowAndSword(), 1.0F)
                        .mode(CombatOutputMode.PURE_RANGED)
                        .build());
        assertEquals(
                CombatPvpPolicy.Style.MELEE,
                pureFinish.style(),
                "pure_ranged reaches the same target only through the emergency fallback");
        assertTrue(pureFinish.reason().contains("ranged_fallback"), pureFinish.reason());
    }

    @Test
    void shieldModesKeepTheReactiveParryAndPureModesNeverRaise() {
        CombatTarget late = lateDrawingSkeleton(1, 12.0);
        CombatPlan meleeShield = decide(
                facts(late, swordAndShield(), 1.0F)
                        .mode(CombatOutputMode.MELEE_SHIELD)
                        .build());
        assertTrue(meleeShield.shield().raise(), "melee_shield keeps the late-draw guard");

        CombatPlan rangedShield = decide(
                facts(late, bowAndSword(), 1.0F)
                        .mode(CombatOutputMode.RANGED_SHIELD)
                        .safeWindow(true)
                        .build());
        assertTrue(rangedShield.shield().raise(),
                "ranged_shield still covers the final draw ticks");

        CombatPlan pure = decide(
                facts(late, swordAndShield(), 1.0F)
                        .mode(CombatOutputMode.PURE_MELEE)
                        .shield(true, 3)
                        .build());
        assertFalse(pure.shield().raise(), "a pure mode never raises");
        assertTrue(pure.shield().release(), "an active shield is released");

        CombatPlan mixedShield = decide(
                facts(late, swordAndShield(), 1.0F)
                        .mode(CombatOutputMode.MIXED_SHIELD)
                        .shield(true, 0)
                        .build());
        assertTrue(mixedShield.shield().raise(), "mixed_shield is shield-allowed");
    }

    @Test
    void noModalityFailsBecauseTheRequestedWeaponOrAmmoIsMissing() {
        CombatTarget inReach = zombie(1, 3.0);
        for (CombatOutputMode mode : new CombatOutputMode[] {
            CombatOutputMode.PURE_MELEE,
            CombatOutputMode.MELEE_SHIELD,
            CombatOutputMode.PURE_RANGED,
            CombatOutputMode.RANGED_SHIELD,
            CombatOutputMode.MIXED,
            CombatOutputMode.MIXED_SHIELD
        }) {
            CombatPlan plan = decide(
                    facts(inReach, emptyHands(), 1.0F).mode(mode).build());
            assertEquals(CombatPvpPolicy.Style.MELEE, plan.style(), mode.id());
            assertTrue(plan.attack(), mode.id() + " must swing with an empty hand");
        }

        CombatPlan dry = decide(
                facts(zombie(1, 9.0), bowWithoutArrows(), 1.0F)
                        .mode(CombatOutputMode.RANGED_SHIELD)
                        .build());
        assertEquals(CombatPvpPolicy.Style.MELEE, dry.style(),
                "a bow with no arrows degrades to melee in a ranged mode");
    }

    /** Convenience alias so the intent of engine-validated plans is explicit. */
    private static final class CombatEngine {
        private CombatEngine() {}

        static CombatPlan decide(CombatFacts facts) {
            return CombatPolicyEngine.decide(
                    new PveCombatPolicy(), facts, CombatPolicyState.initial("pve"));
        }
    }
}
