package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class CombatShieldTest {
    @Test
    void shieldNeedsFiveTicksOfWarmup() {
        assertFalse(CombatShield.warmed(4));
        assertTrue(CombatShield.warmed(5));
        assertFalse(CombatShield.decide(obs().shieldUseTicks(4).blocking(true).build()).warmed());
        assertTrue(CombatShield.decide(obs().shieldUseTicks(5).blocking(true).build()).warmed());
    }

    @Test
    void aFrontalSwingRaisesTheShield() {
        CombatShield.Decision decision = CombatShield.decide(obs().targetSwinging(true).build());
        assertTrue(decision.raise());
        assertFalse(decision.release());
        assertFalse(decision.attackAllowed());
    }

    @Test
    void aRecentlyHitTargetAlsoTriggersTheShield() {
        assertTrue(CombatShield.decide(obs().recentlyHit(true).build()).raise());
    }

    @Test
    void shieldStaysDownBeyondShieldDistance() {
        assertFalse(CombatShield.decide(obs().distance(3.61).targetSwinging(true).build()).raise());
    }

    @Test
    void shieldStaysDownForAnAttackOutsideTheFrontArc() {
        assertFalse(
                CombatShield.decide(obs().bearing(100.0).targetSwinging(true).build()).raise());
        assertTrue(CombatShield.blocksFrom(90.0));
        assertTrue(CombatShield.blocksFrom(-90.0));
        assertFalse(CombatShield.blocksFrom(90.1));
    }

    @Test
    void attackReleasesTheShieldForOneTick() {
        CombatShield.Decision holding = CombatShield.decide(
                obs().blocking(true).attackWindow(true).build());
        assertTrue(holding.release());
        assertTrue(holding.attackAllowed(),
                "a legal attack window must not be suppressed by the shield");

        CombatShield.Decision released = CombatShield.decide(
                obs().blocking(false).attackWindow(true).build());
        assertFalse(released.release());
        assertTrue(released.attackAllowed());
    }

    @Test
    void aMeleeThreatDoesNotRaiseInsideALegalAttackWindow() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().targetSwinging(true).attackWindow(true).build());
        assertFalse(decision.raise());
        assertTrue(decision.attackAllowed());
    }

    @Test
    void aPostHitShieldDoesNotRaiseInsideALegalAttackWindow() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().recentlyHit(true).attackWindow(true).build());
        assertFalse(decision.raise());
        assertTrue(decision.attackAllowed());
    }

    @Test
    void aLegalAttackWindowStillReleasesAPostHitShieldThatIsUp() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().blocking(true).recentlyHit(true).attackWindow(true).build());
        assertTrue(decision.release());
        assertTrue(decision.attackAllowed());
    }

    @Test
    void creeperWarningRaisesTheShieldAndNeverAttacks() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().creeperSwelling(true).attackWindow(true).build());
        assertTrue(decision.raise());
        assertFalse(decision.attackAllowed());
    }

    @Test
    void creeperWhileBlockingKeepsTheShieldRaised() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().blocking(true).creeperNearby(true).attackWindow(true).build());
        assertFalse(decision.release());
        assertFalse(decision.attackAllowed());
    }

    @Test
    void withoutAShieldCombatDegradesToNormalAttacks() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().shieldAvailable(false).targetSwinging(true).attackWindow(true).build());
        assertFalse(decision.raise());
        assertFalse(decision.warmed());
        assertTrue(decision.attackAllowed());

        CombatShield.Decision stale = CombatShield.decide(
                obs().shieldAvailable(false).blocking(true).build());
        assertTrue(stale.release());
    }

    @Test
    void axeBreaksAnOpponentsShield() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().opponentBlocking(true).axeAvailable(true).attackWindow(true).build());
        assertTrue(decision.useAxe());
        assertTrue(decision.attackAllowed());
    }

    @Test
    void withoutAnAxeABlockingOpponentIsNotAttacked() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().opponentBlocking(true).axeAvailable(false).attackWindow(true).build());
        assertFalse(decision.useAxe());
        assertFalse(decision.attackAllowed());
    }

    @Test
    void aBlockingOpponentIsNotSwungAtWithoutAnAxe() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().blocking(true).opponentBlocking(true).attackWindow(true).build());
        assertTrue(decision.release());
        assertFalse(decision.attackAllowed(),
                "a sword must not be spent on a raised shield without an axe");

        CombatShield.Decision notBlocking = CombatShield.decide(
                obs().opponentBlocking(true).attackWindow(true).build());
        assertFalse(notBlocking.attackAllowed());
        assertFalse(notBlocking.raise());
    }

    @Test
    void shieldDropsWhenTheThreatIsGone() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().blocking(true).targetSwinging(false).distance(8.0).build());
        assertTrue(decision.release());
        assertFalse(decision.attackAllowed());
    }

    @Test
    void aProjectileImpactInsideTheParryWindowRaisesTheShield() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().distance(12.0).impactTicks(5.5).build());
        assertTrue(decision.raise());
        assertFalse(decision.release());
        assertFalse(decision.attackAllowed());
    }

    @Test
    void aProjectileImpactAtTheParryWindowBoundaryRaisesTheShield() {
        assertTrue(CombatShield.decide(
                        obs().distance(12.0)
                                .impactTicks(CombatShield.PARRY_WINDOW_TICKS)
                                .build())
                .raise());
    }

    @Test
    void aProjectileImpactOutsideTheParryWindowDoesNotRaiseTheShield() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().distance(12.0).impactTicks(7.0).build());
        assertFalse(decision.raise());
        assertFalse(decision.release());
        assertFalse(decision.attackAllowed());
    }

    @Test
    void aProjectileMissDoesNotRaiseTheShield() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().distance(12.0).impactTicks(-1.0).build());
        assertFalse(decision.raise());
        assertFalse(decision.release());
        assertFalse(decision.attackAllowed());
    }

    @Test
    void aProjectileImpactWhileBlockingOverridesAnAttackWindow() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().blocking(true)
                        .distance(12.0)
                        .impactTicks(5.5)
                        .attackWindow(true)
                        .build());
        assertFalse(decision.raise());
        assertFalse(decision.release());
        assertFalse(decision.attackAllowed());
    }

    @Test
    void aDistantProjectileWhileBlockingReleasesForAnAttackWindow() {
        CombatShield.Decision release = CombatShield.decide(
                obs().blocking(true)
                        .distance(12.0)
                        .impactTicks(8.0)
                        .attackWindow(true)
                        .build());
        assertFalse(release.raise());
        assertTrue(release.release());
        assertTrue(release.attackAllowed());

        // Once the shield is down the distant projectile is outside the parry
        // window, so the attack window is allowed instead of re-raising.
        CombatShield.Decision attack = CombatShield.decide(
                obs().blocking(false)
                        .distance(12.0)
                        .impactTicks(8.0)
                        .attackWindow(true)
                        .build());
        assertFalse(attack.raise());
        assertFalse(attack.release());
        assertTrue(attack.attackAllowed());
    }

    @Test
    void aProjectileImpactStillRaisesWhenAnAttackWindowIsOpen() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().distance(12.0).impactTicks(5.5).attackWindow(true).build());
        assertTrue(decision.raise());
        assertFalse(decision.attackAllowed());
    }

    @Test
    void withoutAShieldAProjectileThreatStillAllowsAttacks() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().shieldAvailable(false)
                        .distance(12.0)
                        .impactTicks(5.5)
                        .attackWindow(true)
                        .build());
        assertFalse(decision.raise());
        assertFalse(decision.release());
        assertTrue(decision.attackAllowed());
    }

    @Test
    void aLateDrawInsideTwentyFourBlocksRaisesTheShield() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().distance(CombatShield.DRAW_GUARD_DISTANCE)
                        .drawingRanged(true)
                        .drawTicks(CombatShield.LATE_DRAW_TICKS)
                        .build());
        assertTrue(decision.raise());
        assertFalse(decision.release());
        assertFalse(decision.attackAllowed());
    }

    @Test
    void aLateDrawAtFifteenBlocksRaisesTheShield() {
        assertTrue(CombatShield.decide(
                        obs().distance(15.0).drawingRanged(true).drawTicks(24).build())
                .raise());
    }

    @Test
    void anEarlyDrawDoesNotRaiseTheShield() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().distance(15.0)
                        .drawingRanged(true)
                        .drawTicks(CombatShield.LATE_DRAW_TICKS - 1)
                        .build());
        assertFalse(decision.raise());
        assertFalse(decision.release());
        assertFalse(decision.attackAllowed());
    }

    @Test
    void aLateDrawBeyondTwentyFourBlocksDoesNotRaiseTheShield() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().distance(CombatShield.DRAW_GUARD_DISTANCE + 1.0)
                        .drawingRanged(true)
                        .drawTicks(20)
                        .build());
        assertFalse(decision.raise());
        assertFalse(decision.release());
    }

    @Test
    void aLateDrawBehindThePlayerDoesNotRaiseTheShield() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().distance(15.0)
                        .bearing(100.0)
                        .drawingRanged(true)
                        .drawTicks(20)
                        .build());
        assertFalse(decision.raise());
        assertFalse(decision.release());
    }

    @Test
    void aLateDrawWhileBlockingHoldsThroughAnAttackWindow() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().blocking(true)
                        .distance(15.0)
                        .drawingRanged(true)
                        .drawTicks(20)
                        .attackWindow(true)
                        .build());
        assertFalse(decision.raise());
        assertFalse(decision.release());
        assertFalse(decision.attackAllowed());
    }

    @Test
    void afterTheDrawEndsTheShieldReleasesForAnAttackWindow() {
        CombatShield.Decision release = CombatShield.decide(
                obs().blocking(true)
                        .distance(15.0)
                        .drawingRanged(false)
                        .drawTicks(0)
                        .attackWindow(true)
                        .build());
        assertFalse(release.raise());
        assertTrue(release.release());
        assertTrue(release.attackAllowed());

        CombatShield.Decision attack = CombatShield.decide(
                obs().blocking(false)
                        .distance(15.0)
                        .drawingRanged(false)
                        .drawTicks(0)
                        .attackWindow(true)
                        .build());
        assertFalse(attack.raise());
        assertFalse(attack.release());
        assertTrue(attack.attackAllowed());
    }

    @Test
    void merelyHoldingABowWithoutDrawingDoesNotRaiseTheShield() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().distance(15.0).drawingRanged(false).drawTicks(0).build());
        assertFalse(decision.raise());
        assertFalse(decision.release());
    }

    private static ObservationBuilder obs() {
        return new ObservationBuilder();
    }

    private static final class ObservationBuilder {
        private boolean shieldAvailable = true;
        private boolean blocking;
        private int shieldUseTicks;
        private double targetDistance = 3.0;
        private double targetBearingDegrees;
        private boolean targetSwinging;
        private boolean targetRecentlyHitByUs;
        private boolean targetDrawingRanged;
        private int targetDrawTicks;
        private double projectileImpactTicks = -1.0;
        private boolean creeperNearby;
        private boolean creeperSwelling;
        private boolean attackWindow;
        private boolean opponentBlocking;
        private boolean axeAvailable;
        private boolean targetCrossbow;
        private boolean targetAimingAtPlayer;
        private boolean targetCrossbowCharged = true;

        private ObservationBuilder shieldAvailable(boolean value) {
            shieldAvailable = value;
            return this;
        }

        private ObservationBuilder blocking(boolean value) {
            blocking = value;
            return this;
        }

        private ObservationBuilder shieldUseTicks(int value) {
            shieldUseTicks = value;
            return this;
        }

        private ObservationBuilder distance(double value) {
            targetDistance = value;
            return this;
        }

        private ObservationBuilder bearing(double value) {
            targetBearingDegrees = value;
            return this;
        }

        private ObservationBuilder targetSwinging(boolean value) {
            targetSwinging = value;
            return this;
        }

        private ObservationBuilder recentlyHit(boolean value) {
            targetRecentlyHitByUs = value;
            return this;
        }

        private ObservationBuilder drawingRanged(boolean value) {
            targetDrawingRanged = value;
            return this;
        }

        private ObservationBuilder drawTicks(int value) {
            targetDrawTicks = value;
            return this;
        }

        private ObservationBuilder impactTicks(double value) {
            projectileImpactTicks = value;
            return this;
        }

        private ObservationBuilder creeperNearby(boolean value) {
            creeperNearby = value;
            return this;
        }

        private ObservationBuilder creeperSwelling(boolean value) {
            creeperSwelling = value;
            return this;
        }

        private ObservationBuilder attackWindow(boolean value) {
            attackWindow = value;
            return this;
        }

        private ObservationBuilder opponentBlocking(boolean value) {
            opponentBlocking = value;
            return this;
        }

        private ObservationBuilder axeAvailable(boolean value) {
            axeAvailable = value;
            return this;
        }

        private ObservationBuilder crossbow(boolean value) {
            targetCrossbow = value;
            return this;
        }

        private ObservationBuilder aimingAtPlayer(boolean value) {
            targetAimingAtPlayer = value;
            return this;
        }

        private ObservationBuilder crossbowCharged(boolean value) {
            targetCrossbowCharged = value;
            return this;
        }

        private CombatShield.Observation build() {
            return new CombatShield.Observation(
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
                    targetCrossbowCharged);
        }
    }

    @Test
    void anAimedCrossbowWithinSixteenPreRaisesTheShield() {
        assertTrue(CombatShield.decide(
                        obs().crossbow(true).aimingAtPlayer(true).distance(16.0).build())
                .raise());
        assertFalse(CombatShield.decide(
                        obs().crossbow(true).aimingAtPlayer(true).distance(16.1).build())
                .raise());
        assertFalse(CombatShield.decide(
                        obs().crossbow(true).aimingAtPlayer(false).distance(10.0).build())
                .raise());
        assertFalse(CombatShield.decide(
                        obs().crossbow(false).aimingAtPlayer(true).distance(10.0).build())
                .raise());
        assertFalse(CombatShield.decide(
                        obs().crossbow(true).crossbowCharged(false)
                                .aimingAtPlayer(true).distance(10.0).build())
                .raise());
    }

    @Test
    void aRaisedCrossbowGuardIsHeldAndReleasedWhenTheThreatEnds() {
        CombatShield.Decision held = CombatShield.decide(
                obs().blocking(true).shieldUseTicks(5).crossbow(true)
                        .aimingAtPlayer(true).distance(12.0).build());
        assertFalse(held.raise());
        assertFalse(held.release());

        CombatShield.Decision released = CombatShield.decide(
                obs().blocking(true).shieldUseTicks(5).crossbow(false)
                        .aimingAtPlayer(false).distance(12.0).build());
        assertTrue(released.release());
    }
}
