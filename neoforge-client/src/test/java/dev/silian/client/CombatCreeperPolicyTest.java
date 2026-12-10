package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class CombatCreeperPolicyTest {
    private static final int TICK = 100;

    @Test
    void inactiveForANonCreeperTarget() {
        CombatCreeperPolicy.Outcome outcome = CombatCreeperPolicy.decide(
                obs().targetCreeper(false).build(), CombatCreeperPolicy.State.initial());
        assertEquals(CombatCreeperPolicy.Action.INACTIVE, outcome.decision().action());
        assertFalse(outcome.decision().attack());
        assertFalse(outcome.decision().retreat());
    }

    @Test
    void inactiveWhenTheProfileDoesNotAllowCreepers() {
        CombatCreeperPolicy.Outcome outcome = CombatCreeperPolicy.decide(
                obs().profileAllowsCreeper(false).build(), CombatCreeperPolicy.State.initial());
        assertEquals(CombatCreeperPolicy.Action.INACTIVE, outcome.decision().action());
        assertFalse(outcome.decision().attack());
    }

    @Test
    void attacksADormantCreeperInsideReachWithAChargedSwing() {
        CombatCreeperPolicy.Outcome outcome = CombatCreeperPolicy.decide(
                obs().distance(2.5).build(), CombatCreeperPolicy.State.initial());
        assertEquals(CombatCreeperPolicy.Action.ATTACK, outcome.decision().action());
        assertTrue(outcome.decision().attack());
        assertFalse(outcome.decision().retreat());
        assertTrue(outcome.state().kiting());
        assertEquals(TICK, outcome.state().lastAttackTick());
    }

    @Test
    void doesNotAttackWithoutChargeOrReachAndIgnoresLos() {
        assertEquals(
                CombatCreeperPolicy.Action.APPROACH,
                CombatCreeperPolicy.decide(
                                obs().distance(2.5).charged(false).build(),
                                CombatCreeperPolicy.State.initial())
                        .decision()
                        .action());
        // LOS is cosmetic: a clear client-side attack must still fire.
        CombatCreeperPolicy.Outcome noLos = CombatCreeperPolicy.decide(
                obs().distance(2.5).los(false).build(), CombatCreeperPolicy.State.initial());
        assertEquals(CombatCreeperPolicy.Action.ATTACK, noLos.decision().action());
        assertTrue(noLos.decision().attack(), "a wall must not block a creeper swing");
        CombatCreeperPolicy.Outcome outOfReach = CombatCreeperPolicy.decide(
                obs().distance(3.1).inReach(false).build(), CombatCreeperPolicy.State.initial());
        assertEquals(CombatCreeperPolicy.Action.APPROACH, outOfReach.decision().action());
        assertFalse(outOfReach.decision().attack());
    }

    @Test
    void afterAnAttackItKitesForTwentyTicks() {
        CombatCreeperPolicy.State state =
                new CombatCreeperPolicy.State(true, TICK);
        CombatCreeperPolicy.Outcome during = CombatCreeperPolicy.decide(
                obs().tick(TICK + 20).distance(5.0).build(), state);
        assertEquals(CombatCreeperPolicy.Action.KITE, during.decision().action());
        assertTrue(during.decision().retreat());
        assertFalse(during.decision().sprintRetreat(), "normal kite keeps backing off");
        assertFalse(during.decision().attack());

        CombatCreeperPolicy.Outcome after = CombatCreeperPolicy.decide(
                obs().tick(TICK + 21).distance(5.0).build(), state);
        assertEquals(CombatCreeperPolicy.Action.APPROACH, after.decision().action());
        assertFalse(after.state().kiting());
    }

    @Test
    void afterKiteTicksItStillWaitsForDistanceAndAFuseClear() {
        CombatCreeperPolicy.State state =
                new CombatCreeperPolicy.State(true, TICK);
        CombatCreeperPolicy.Outcome tooClose = CombatCreeperPolicy.decide(
                obs().tick(TICK + 30).distance(4.0).build(), state);
        assertEquals(CombatCreeperPolicy.Action.KITE, tooClose.decision().action());
        assertTrue(tooClose.decision().retreat());
        assertFalse(tooClose.decision().sprintRetreat());

        CombatCreeperPolicy.Outcome fuse = CombatCreeperPolicy.decide(
                obs().tick(TICK + 30).distance(5.0).swell(0.10F).build(), state);
        assertEquals(CombatCreeperPolicy.Action.KITE, fuse.decision().action());
        assertTrue(fuse.decision().retreat());
        assertFalse(fuse.decision().sprintRetreat());
        assertFalse(fuse.decision().attack());
    }

    @Test
    void aSwellAboveTwoPercentStartsAKiteWithoutAnAttack() {
        CombatCreeperPolicy.Outcome outcome = CombatCreeperPolicy.decide(
                obs().distance(5.0).swell(0.03F).build(), CombatCreeperPolicy.State.initial());
        assertEquals(CombatCreeperPolicy.Action.KITE, outcome.decision().action());
        assertTrue(outcome.decision().retreat());
        assertFalse(outcome.decision().sprintRetreat());
        assertTrue(outcome.state().kiting());
    }

    @Test
    void aClearFuseAndOpenDistanceEndsTheKite() {
        CombatCreeperPolicy.Outcome outcome = CombatCreeperPolicy.decide(
                obs().distance(4.1).swell(0.02F).build(),
                new CombatCreeperPolicy.State(true, Integer.MIN_VALUE / 2));
        assertEquals(CombatCreeperPolicy.Action.APPROACH, outcome.decision().action());
        assertFalse(outcome.decision().attack());
    }

    @Test
    void kitingStillAttacksALowFuseCreeperInReach() {
        CombatCreeperPolicy.State state = new CombatCreeperPolicy.State(true, TICK);
        CombatCreeperPolicy.Outcome outcome = CombatCreeperPolicy.decide(
                obs().tick(TICK + 1).distance(2.5).swell(0.10F).build(), state);
        assertEquals(CombatCreeperPolicy.Action.ATTACK, outcome.decision().action());
        assertTrue(outcome.decision().attack());
        assertTrue(outcome.state().kiting());
        assertEquals(TICK + 1, outcome.state().lastAttackTick());
    }

    @Test
    void kitingWithoutChargeStillKitesAndLosIsCosmetic() {
        CombatCreeperPolicy.State state = new CombatCreeperPolicy.State(true, TICK);
        assertEquals(
                CombatCreeperPolicy.Action.KITE,
                CombatCreeperPolicy.decide(
                                obs().tick(TICK + 1)
                                        .distance(2.5)
                                        .swell(0.10F)
                                        .charged(false)
                                        .build(),
                                state)
                        .decision()
                        .action());
        CombatCreeperPolicy.Outcome noLos = CombatCreeperPolicy.decide(
                obs().tick(TICK + 1)
                        .distance(2.5)
                        .swell(0.10F)
                        .los(false)
                        .build(),
                state);
        assertEquals(
                CombatCreeperPolicy.Action.ATTACK,
                noLos.decision().action(),
                "LOS must not suppress a legal low-fuse creeper hit");
        assertTrue(noLos.decision().attack());
    }

    @Test
    void kitingWithAHighFuseDoesNotAttack() {
        CombatCreeperPolicy.Outcome outcome = CombatCreeperPolicy.decide(
                obs().tick(TICK + 1)
                        .distance(2.5)
                        .swell(0.50F)
                        .build(),
                new CombatCreeperPolicy.State(true, TICK));
        assertEquals(CombatCreeperPolicy.Action.KITE, outcome.decision().action());
        assertFalse(outcome.decision().attack());
        assertTrue(outcome.decision().retreat());
    }

    @Test
    void aFinalTickFuseWithoutBlockingSprintsInsteadOfShielding() {
        CombatCreeperPolicy.Outcome outcome = CombatCreeperPolicy.decide(
                obs().distance(3.0)
                        .swell(0.89F)
                        .fuseTicks(5)
                        .shieldAvailable(true)
                        .build(),
                CombatCreeperPolicy.State.initial());
        assertEquals(CombatCreeperPolicy.Action.CRITICAL, outcome.decision().action());
        assertTrue(outcome.decision().critical());
        assertFalse(outcome.decision().shieldPriority());
        assertTrue(outcome.decision().retreat());
        assertTrue(outcome.decision().sprintRetreat());
        assertFalse(outcome.decision().attack());
        assertTrue(outcome.state().kiting());
    }

    @Test
    void onlyTheLastSixFuseTicksAreAParryWindow() {
        CombatCreeperPolicy.Outcome boundary = CombatCreeperPolicy.decide(
                obs().distance(3.0).swell(0.86F).fuseTicks(6).build(),
                CombatCreeperPolicy.State.initial());
        assertEquals(CombatCreeperPolicy.Action.CRITICAL, boundary.decision().action());

        CombatCreeperPolicy.Outcome tooEarly = CombatCreeperPolicy.decide(
                obs().distance(3.0).swell(0.82F).fuseTicks(7).build(),
                CombatCreeperPolicy.State.initial());
        assertEquals(CombatCreeperPolicy.Action.KITE, tooEarly.decision().action());
        assertFalse(tooEarly.decision().critical());
        assertFalse(tooEarly.decision().shieldPriority());
        assertTrue(tooEarly.decision().retreat());
    }

    @Test
    void aFinalTickFuseOutsideTheBlastRadiusDoesNotParry() {
        CombatCreeperPolicy.Outcome outcome = CombatCreeperPolicy.decide(
                obs().distance(4.0)
                        .swell(0.89F)
                        .fuseTicks(5)
                        .shieldAvailable(true)
                        .build(),
                CombatCreeperPolicy.State.initial());
        assertEquals(CombatCreeperPolicy.Action.KITE, outcome.decision().action());
        assertFalse(outcome.decision().critical());
        assertFalse(outcome.decision().shieldPriority());
        assertTrue(outcome.decision().retreat());
    }

    @Test
    void poweredParryUsesTheLargerBlastRadius() {
        CombatCreeperPolicy.Outcome inside = CombatCreeperPolicy.decide(
                obs().distance(6.74)
                        .swell(0.89F)
                        .fuseTicks(5)
                        .powered(true)
                        .shieldAvailable(true)
                        .build(),
                CombatCreeperPolicy.State.initial());
        assertEquals(CombatCreeperPolicy.Action.CRITICAL, inside.decision().action());

        CombatCreeperPolicy.Outcome outside = CombatCreeperPolicy.decide(
                obs().distance(6.80)
                        .swell(0.89F)
                        .fuseTicks(5)
                        .powered(true)
                        .shieldAvailable(true)
                        .build(),
                CombatCreeperPolicy.State.initial());
        assertEquals(CombatCreeperPolicy.Action.KITE, outside.decision().action());
        assertFalse(outside.decision().critical());
    }

    @Test
    void parryWithoutAShieldSprintsAway() {
        CombatCreeperPolicy.Outcome outcome = CombatCreeperPolicy.decide(
                obs().distance(2.5).swell(0.89F).fuseTicks(5).shieldAvailable(false).build(),
                CombatCreeperPolicy.State.initial());
        assertEquals(CombatCreeperPolicy.Action.CRITICAL, outcome.decision().action());
        assertFalse(outcome.decision().shieldPriority());
        assertTrue(outcome.decision().retreat());
        assertTrue(outcome.decision().sprintRetreat());
    }

    @Test
    void finalFuseAlwaysSprintsWithoutAShieldEvenWhileBlocking() {
        CombatCreeperPolicy.Outcome outcome = CombatCreeperPolicy.decide(
                obs().distance(2.5)
                        .swell(0.89F)
                        .fuseTicks(2)
                        .shieldAvailable(true)
                        .blocking(true)
                        .build(),
                CombatCreeperPolicy.State.initial());
        assertEquals(CombatCreeperPolicy.Action.CRITICAL, outcome.decision().action());
        assertFalse(outcome.decision().shieldPriority());
        assertTrue(outcome.decision().sprintRetreat());
        assertFalse(outcome.decision().attack());
    }

    @Test
    void blockingWithThreeFuseTicksReleasesTheShieldAndSprints() {
        CombatCreeperPolicy.Outcome outcome = CombatCreeperPolicy.decide(
                obs().distance(2.5)
                        .swell(0.89F)
                        .fuseTicks(3)
                        .shieldAvailable(true)
                        .blocking(true)
                        .build(),
                CombatCreeperPolicy.State.initial());
        assertEquals(CombatCreeperPolicy.Action.CRITICAL, outcome.decision().action());
        assertFalse(outcome.decision().shieldPriority());
        assertTrue(outcome.decision().retreat());
        assertTrue(outcome.decision().sprintRetreat());
    }

    @Test
    void halfFuseNearbyOnlyKitesWithoutShield() {
        CombatCreeperPolicy.Outcome outcome = CombatCreeperPolicy.decide(
                obs().distance(2.5)
                        .swell(0.50F)
                        .fuseTicks(16)
                        .shieldAvailable(true)
                        .build(),
                CombatCreeperPolicy.State.initial());
        assertEquals(CombatCreeperPolicy.Action.KITE, outcome.decision().action());
        assertFalse(outcome.decision().critical());
        assertFalse(outcome.decision().shieldPriority());
        assertTrue(outcome.decision().retreat());
        assertFalse(outcome.decision().sprintRetreat());
    }

    @Test
    void unreadableFuseWithALitDirectionSprintsWhenNotBlocking() {
        CombatCreeperPolicy.Outcome inside = CombatCreeperPolicy.decide(
                obs().distance(3.9)
                        .swell(0.0F)
                        .fuseTicks(-1)
                        .swelling(true)
                        .shieldAvailable(true)
                        .build(),
                CombatCreeperPolicy.State.initial());
        assertEquals(CombatCreeperPolicy.Action.CRITICAL, inside.decision().action());
        assertTrue(inside.decision().critical());
        assertFalse(inside.decision().shieldPriority());
        assertTrue(inside.decision().retreat());
        assertTrue(inside.decision().sprintRetreat());
        assertFalse(inside.decision().attack());

        CombatCreeperPolicy.Outcome outside = CombatCreeperPolicy.decide(
                obs().distance(4.1)
                        .swell(0.0F)
                        .fuseTicks(-1)
                        .swelling(true)
                        .build(),
                CombatCreeperPolicy.State.initial());
        assertFalse(outside.decision().critical());
    }

    @Test
    void unreadableFuseWhileBlockingStillSprintsWithoutAShield() {
        CombatCreeperPolicy.Outcome outcome = CombatCreeperPolicy.decide(
                obs().distance(3.9)
                        .swell(0.0F)
                        .fuseTicks(-1)
                        .swelling(true)
                        .shieldAvailable(true)
                        .blocking(true)
                        .build(),
                CombatCreeperPolicy.State.initial());
        assertEquals(CombatCreeperPolicy.Action.CRITICAL, outcome.decision().action());
        assertFalse(outcome.decision().shieldPriority());
        assertTrue(outcome.decision().sprintRetreat());
    }

    @Test
    void aLitFuseDirectionUsesThePoweredFallbackRadius() {
        CombatCreeperPolicy.Outcome inside = CombatCreeperPolicy.decide(
                obs().distance(6.9)
                        .swell(0.0F)
                        .fuseTicks(-1)
                        .swelling(true)
                        .powered(true)
                        .build(),
                CombatCreeperPolicy.State.initial());
        assertEquals(CombatCreeperPolicy.Action.CRITICAL, inside.decision().action());
        assertTrue(inside.decision().critical());

        CombatCreeperPolicy.Outcome outside = CombatCreeperPolicy.decide(
                obs().distance(7.1)
                        .swell(0.0F)
                        .fuseTicks(-1)
                        .swelling(true)
                        .powered(true)
                        .build(),
                CombatCreeperPolicy.State.initial());
        assertFalse(outside.decision().critical());
        assertEquals(CombatCreeperPolicy.Action.APPROACH, outside.decision().action());
    }

    @Test
    void theFuseDirectionFallbackDoesNotPreemptALowFuseKite() {
        CombatCreeperPolicy.Outcome outcome = CombatCreeperPolicy.decide(
                obs().distance(5.0)
                        .swell(0.10F)
                        .fuseTicks(-1)
                        .swelling(true)
                        .build(),
                CombatCreeperPolicy.State.initial());
        assertEquals(CombatCreeperPolicy.Action.KITE, outcome.decision().action());
        assertFalse(outcome.decision().critical());
        assertFalse(outcome.decision().shieldPriority());
        assertTrue(outcome.decision().retreat());
    }

    @Test
    void kiteLatchRequiresAClearFuseBeforeApproaching() {
        CombatCreeperPolicy.State state =
                new CombatCreeperPolicy.State(true, Integer.MIN_VALUE / 2);
        CombatCreeperPolicy.Outcome waiting = CombatCreeperPolicy.decide(
                obs().distance(5.0).swell(0.01F).build(), state);
        // swell 0.01 is below the kite threshold, but the latch is still on
        // until a full tick has passed with a clear fuse; the very next clear
        // tick may approach because the lastAttackTick is ancient.
        assertEquals(CombatCreeperPolicy.Action.APPROACH, waiting.decision().action());
        assertFalse(waiting.state().kiting());
    }

    private static ObservationBuilder obs() {
        return new ObservationBuilder();
    }

    private static final class ObservationBuilder {
        private boolean targetCreeper = true;
        private boolean profileAllowsCreeper = true;
        private float swell;
        private int fuseTicks = -1;
        private boolean swelling;
        private boolean powered;
        private double distance = 2.5;
        private boolean inReach = true;
        private boolean charged = true;
        private boolean hasLos = true;
        private int tick = TICK;
        private boolean shieldAvailable;
        private boolean blocking;

        private ObservationBuilder targetCreeper(boolean value) {
            targetCreeper = value;
            return this;
        }

        private ObservationBuilder profileAllowsCreeper(boolean value) {
            profileAllowsCreeper = value;
            return this;
        }

        private ObservationBuilder swell(float value) {
            swell = value;
            return this;
        }

        private ObservationBuilder fuseTicks(int value) {
            fuseTicks = value;
            return this;
        }

        private ObservationBuilder swelling(boolean value) {
            swelling = value;
            return this;
        }

        private ObservationBuilder powered(boolean value) {
            powered = value;
            return this;
        }

        private ObservationBuilder distance(double value) {
            distance = value;
            inReach = value <= 3.0;
            return this;
        }

        private ObservationBuilder inReach(boolean value) {
            inReach = value;
            return this;
        }

        private ObservationBuilder charged(boolean value) {
            charged = value;
            return this;
        }

        private ObservationBuilder los(boolean value) {
            hasLos = value;
            return this;
        }

        private ObservationBuilder tick(int value) {
            tick = value;
            return this;
        }

        private ObservationBuilder shieldAvailable(boolean value) {
            shieldAvailable = value;
            return this;
        }

        private ObservationBuilder blocking(boolean value) {
            blocking = value;
            return this;
        }

        private CombatCreeperPolicy.Observation build() {
            return new CombatCreeperPolicy.Observation(
                    targetCreeper,
                    profileAllowsCreeper,
                    swell,
                    fuseTicks,
                    swelling,
                    powered,
                    distance,
                    inReach,
                    charged,
                    hasLos,
                    tick,
                    shieldAvailable,
                    blocking);
        }
    }
}
