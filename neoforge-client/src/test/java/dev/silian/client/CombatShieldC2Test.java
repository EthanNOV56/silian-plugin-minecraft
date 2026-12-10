package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class CombatShieldC2Test {
    @Test
    void anAxeSwingAtCloseRangeRaisesTheShieldWhenNoAttackIsReady() {
        CombatShield.Decision decision =
                CombatShield.decide(obs().axe(true).targetSwinging(true).distance(2.9).build());
        assertTrue(decision.raise());
        assertFalse(decision.attackAllowed());
    }

    @Test
    void anAxeSwingInTheAttackWindowIsTradedInsteadOfEnteringTheDisable() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().axe(true).targetSwinging(true).distance(2.9).attackWindow(true).build());
        assertFalse(decision.raise());
        assertTrue(decision.attackAllowed());
    }

    @Test
    void anAxeHoldOutsideShieldReachIsNotGuarded() {
        CombatShield.Decision decision =
                CombatShield.decide(obs().axe(true).targetSwinging(true).distance(3.7).build());
        assertFalse(decision.raise());
    }

    @Test
    void aNearlyBrokenShieldIsPreservedAgainstAnAxeSwing() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().axe(true).targetSwinging(true).distance(2.9).durability(0.10).build());
        assertFalse(decision.raise());
        assertFalse(decision.attackAllowed());
    }

    @Test
    void aNearlyBrokenShieldStillParriesARealProjectile() {
        CombatShield.Decision decision = CombatShield.decide(
                obs().projectileImpact(4.0).durability(0.02).build());
        assertTrue(decision.raise());
    }

    @Test
    void aBackstabTargetIsNotAShieldBreakTarget() {
        CombatShield.Decision decision = CombatShield.decide(obs()
                .blocking(true)
                .shieldUseTicks(5)
                .opponentBlocking(true)
                .shieldFacingUs(false)
                .axeAvailable(true)
                .attackWindow(true)
                .build());
        // A raised shield must be released and the legal attack window must
        // survive; the point is that no axe shield-break is selected for a
        // backstab (the sword hits the unshielded side instead).
        assertTrue(decision.release());
        assertFalse(decision.useAxe());
        assertTrue(decision.attackAllowed());
    }

    @Test
    void aNonBlockingBackstabTargetCanBeAttackedImmediately() {
        CombatShield.Decision decision = CombatShield.decide(obs()
                .opponentBlocking(true)
                .shieldFacingUs(false)
                .axeAvailable(true)
                .attackWindow(true)
                .build());
        assertTrue(decision.attackAllowed());
        assertFalse(decision.useAxe());
        assertFalse(decision.raise());
    }

    @Test
    void aFrontFacingShieldIsStillAxeBreakable() {
        CombatShield.Decision decision = CombatShield.decide(obs()
                .blocking(true)
                .shieldUseTicks(5)
                .opponentBlocking(true)
                .shieldFacingUs(true)
                .axeAvailable(true)
                .attackWindow(true)
                .build());
        assertTrue(decision.useAxe());
    }

    @Test
    void aDisabledShieldNeverRaisesAndReleasesAStaleUse() {
        CombatShield.Decision disabled = CombatShield.decide(obs().disabled(true).build());
        assertFalse(disabled.raise());
        assertFalse(disabled.attackAllowed());

        CombatShield.Decision stale =
                CombatShield.decide(obs().disabled(true).blocking(true).build());
        assertTrue(stale.release());
    }

    @Test
    void latencyLeadStartsTheLateDrawGuardEarlier() {
        CombatShield.Decision early = CombatShield.decide(obs()
                .drawing(true)
                .drawTicks(CombatShield.LATE_DRAW_TICKS - 2)
                .latencyLead(2)
                .distance(18.0)
                .build());
        assertTrue(early.raise());
        assertFalse(CombatShield.decide(obs()
                        .drawing(true)
                        .drawTicks(CombatShield.LATE_DRAW_TICKS - 2)
                        .latencyLead(0)
                        .distance(18.0)
                        .build())
                .raise());
    }

    @Test
    void latencyLeadDoesNotChangeTheParryWarmupOrCrossbowRange() {
        assertFalse(CombatShield.decide(obs()
                        .crossbow(true)
                        .crossbowCharged(true)
                        .aimingAtPlayer(true)
                        .latencyLead(3)
                        .distance(CombatShield.CROSSBOW_GUARD_DISTANCE + 0.1)
                        .build())
                .raise());
    }

    @Test
    void blockHitHoldsTheShieldBetweenOwnSwings() {
        CombatShield.Decision decision =
                CombatShield.decide(obs().blockHit(true).distance(2.8).build());
        assertTrue(decision.raise());
    }

    @Test
    void blockHitReleasesForTheLegalAttackWindow() {
        CombatShield.Decision decision = CombatShield.decide(obs()
                .blocking(true)
                .shieldUseTicks(5)
                .blockHit(true)
                .distance(2.8)
                .attackWindow(true)
                .build());
        assertTrue(decision.release());
        assertTrue(decision.useAxe() || !decision.raise());
    }

    @Test
    void blockHitDoesNotRaiseAgainstABlockingOpponent() {
        assertFalse(CombatShield.decide(obs()
                        .blockHit(true)
                        .opponentBlocking(true)
                        .distance(2.8)
                        .build())
                .raise());
    }

    @Test
    void oldShapeObservationKeepsTheLegacyAxeDecision() {
        // The 15-arg constructor has no axe/backstab/durability/latency facts;
        // it must behave exactly like the pre-C2 policy.
        CombatShield.Observation legacy = new CombatShield.Observation(
                true, false, 0, 2.9, 0.0, false, false, false, 0, -1.0,
                false, false, true, true, true);
        CombatShield.Decision decision = CombatShield.decide(legacy);
        assertTrue(decision.attackAllowed());
        assertTrue(decision.useAxe());
    }

    private static ObservationBuilder obs() {
        return new ObservationBuilder();
    }

    private static final class ObservationBuilder {
        private boolean shieldAvailable = true;
        private boolean blocking;
        private int shieldUseTicks;
        private double distance = 2.8;
        private double bearing;
        private boolean swinging;
        private boolean recentlyHit;
        private boolean drawing;
        private int drawTicks;
        private double projectileImpact = -1.0;
        private boolean creeperNearby;
        private boolean creeperSwelling;
        private boolean attackWindow;
        private boolean opponentBlocking;
        private boolean axeAvailable;
        private boolean crossbow;
        private boolean aiming;
        private boolean crossbowCharged;
        private boolean axe;
        private boolean shieldFacingUs = true;
        private double durability = 1.0;
        private boolean disabled;
        private int latencyLead;
        private boolean blockHit;

        ObservationBuilder blocking(boolean value) {
            blocking = value;
            return this;
        }

        ObservationBuilder shieldUseTicks(int value) {
            shieldUseTicks = value;
            return this;
        }

        ObservationBuilder distance(double value) {
            distance = value;
            return this;
        }

        ObservationBuilder targetSwinging(boolean value) {
            swinging = value;
            return this;
        }

        ObservationBuilder recentlyHit(boolean value) {
            recentlyHit = value;
            return this;
        }

        ObservationBuilder drawing(boolean value) {
            drawing = value;
            return this;
        }

        ObservationBuilder drawTicks(int value) {
            drawTicks = value;
            return this;
        }

        ObservationBuilder projectileImpact(double value) {
            projectileImpact = value;
            return this;
        }

        ObservationBuilder attackWindow(boolean value) {
            attackWindow = value;
            return this;
        }

        ObservationBuilder opponentBlocking(boolean value) {
            opponentBlocking = value;
            return this;
        }

        ObservationBuilder axeAvailable(boolean value) {
            axeAvailable = value;
            return this;
        }

        ObservationBuilder crossbow(boolean value) {
            crossbow = value;
            return this;
        }

        ObservationBuilder aimingAtPlayer(boolean value) {
            aiming = value;
            return this;
        }

        ObservationBuilder crossbowCharged(boolean value) {
            crossbowCharged = value;
            return this;
        }

        ObservationBuilder axe(boolean value) {
            axe = value;
            return this;
        }

        ObservationBuilder shieldFacingUs(boolean value) {
            shieldFacingUs = value;
            return this;
        }

        ObservationBuilder durability(double value) {
            durability = value;
            return this;
        }

        ObservationBuilder disabled(boolean value) {
            disabled = value;
            return this;
        }

        ObservationBuilder latencyLead(int value) {
            latencyLead = value;
            return this;
        }

        ObservationBuilder blockHit(boolean value) {
            blockHit = value;
            return this;
        }

        CombatShield.Observation build() {
            return new CombatShield.Observation(
                    shieldAvailable,
                    blocking,
                    shieldUseTicks,
                    distance,
                    bearing,
                    swinging,
                    recentlyHit,
                    drawing,
                    drawTicks,
                    projectileImpact,
                    creeperNearby,
                    creeperSwelling,
                    attackWindow,
                    opponentBlocking,
                    axeAvailable,
                    crossbow,
                    aiming,
                    crossbowCharged,
                    axe,
                    shieldFacingUs,
                    durability,
                    disabled,
                    latencyLead,
                    blockHit);
        }
    }
}
