package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Decision matrix for the damage-aware creeper blast escape. */
final class SimplePvePolicyTest {
    private static final double PLAYER = SimplePvePolicy.PLAYER_SPRINT_SPEED;
    private static final double CREEPER = SimplePvePolicy.DEFAULT_CREEPER_SPEED;
    private static final int COLD = SimplePvePolicy.EFFECTIVE_COLD_SHIELD_TICKS;

    private static SimplePvePolicy.Choice choice(
            boolean swelling,
            int fuse,
            double distance,
            boolean powered,
            boolean direct,
            boolean lateral,
            boolean shield,
            int startup,
            int transition) {
        return SimplePvePolicy.chooseEscape(
                swelling,
                fuse,
                distance,
                powered,
                PLAYER,
                CREEPER,
                direct,
                lateral,
                shield,
                startup,
                transition);
    }

    @Test
    void anUnlitCreeperIsNotAThreat() {
        SimplePvePolicy.Decision decision =
                SimplePvePolicy.creeper(false, -1, 2.0, false, false, true);
        assertFalse(decision.dangerous());
        assertFalse(decision.sprint());
        assertFalse(decision.shield());
    }

    @Test
    void farOrEarlyCreeperPrefersSprintEvenWhenAlreadyOutsideTheSpan() {
        SimplePvePolicy.Choice far = choice(true, 20, 8.0, false, true, true, true, COLD, 0);
        assertEquals("sprint", far.action());
        assertEquals(0.0, far.expectedDamage(), 1.0E-9);
        assertTrue(far.decision().sprint());
        assertFalse(far.decision().shield());

        // A four-block creeper is outside the old blast+1 margin but not
        // outside the real 2*radius damage span; sprinting still wins.
        SimplePvePolicy.Choice four = choice(true, 10, 4.0, false, true, true, true, COLD, 0);
        assertEquals("sprint", four.action());
        assertTrue(four.decision().sprint());
    }

    @Test
    void aColdShieldCannotCoverAFuseFiveButCoversFuseSixOrSeven() {
        SimplePvePolicy.Choice shortFuse =
                choice(true, 3, 0.5, false, true, true, true, COLD, 0);
        assertEquals("sprint", shortFuse.action());
        assertFalse(shortFuse.shieldEligible());

        SimplePvePolicy.Choice five =
                choice(true, 5, 0.5, false, true, true, true, COLD, 0);
        assertEquals("sprint", five.action(),
                "6-tick effective cold startup cannot finish in 5 ticks");
        assertFalse(five.shieldEligible());

        SimplePvePolicy.Choice six =
                choice(true, 6, 0.5, false, true, true, true, COLD, 0);
        assertTrue(six.shieldEligible());
        assertEquals("shield", six.action());

        SimplePvePolicy.Choice seven =
                choice(true, 7, 0.5, false, true, true, true, COLD, 0);
        assertTrue(seven.shieldEligible());
        assertTrue(
                "shield".equals(seven.action())
                        || "sprint_then_shield".equals(seven.action()));

        SimplePvePolicy.Choice ten =
                choice(true, 10, 0.5, false, true, true, true, COLD, 0);
        assertTrue(ten.shieldEligible());
        assertTrue(
                "shield".equals(ten.action())
                        || "sprint_then_shield".equals(ten.action()));
    }

    @Test
    void anAlreadyWarmedShieldIsImmediatelyAvailable() {
        SimplePvePolicy.Choice warmed = choice(true, 5, 0.5, false, true, true, true, 0, 0);
        assertTrue(warmed.shieldEligible(), "the 5-tick warmup is already paid");
        assertFalse("sprint".equals(warmed.action()),
                "a warmed shield is an immediate candidate: " + warmed.action());
        assertTrue(warmed.decision().shield() || warmed.decision().sprint());

        SimplePvePolicy.Choice lastTick =
                choice(true, 1, 0.5, false, true, true, true, 0, 0);
        assertEquals("shield", lastTick.action(),
                "on the final fuse tick an already-warmed shield stands immediately");
        assertTrue(lastTick.decision().shield());
        assertFalse(lastTick.decision().sprint());
    }

    @Test
    void aUsedButNotBlockingShieldNeedsOneSettleTick() {
        assertEquals(
                "shield",
                choice(true, 1, 0.5, false, true, true, true, 1, 0).action());
    }

    @Test
    void aLiveBowDrawAddsAUseLockTransitionTick() {
        assertEquals(
                "sprint",
                choice(true, 6, 0.5, false, true, true, true, COLD, 1).action(),
                "cold 6 + bow release 1 cannot finish in fuse 6");
        assertEquals(
                "shield",
                choice(true, 7, 0.5, false, true, true, true, COLD, 1).action());
    }

    @Test
    void aCreeperBehindTheFacingAddsATurnTickAndMakesSprintPreferred() {
        SimplePvePolicy.Choice sprint =
                choice(true, 6, 0.5, false, true, true, true, COLD, 1);
        SimplePvePolicy.Choice facing =
                choice(true, 6, 0.5, false, true, true, true, COLD, 0);
        assertEquals("sprint", sprint.action());
        assertEquals("shield", facing.action());
    }

    @Test
    void noShieldOrALateralHazardSprints() {
        assertTrue(
                choice(true, 6, 0.5, false, true, true, false, COLD, 0)
                        .decision()
                        .sprint(),
                "no shield means sprint");

        SimplePvePolicy.Choice lateral =
                choice(true, 20, 3.0, false, false, true, true, COLD, 0);
        assertEquals("sprint", lateral.action());
        assertTrue(lateral.decision().sprint());
        assertTrue(lateral.decision().lateral());
        assertFalse(lateral.decision().shield());
    }

    @Test
    void aWallTrappedCreeperKeepsSprintingBeforeTheShield() {
        SimplePvePolicy.Choice trapped =
                choice(true, 10, 2.0, false, false, false, true, COLD, 0);
        assertEquals("sprint_then_shield", trapped.action());
        assertTrue(trapped.decision().sprint());
        assertFalse(trapped.decision().shield());
        assertTrue(trapped.expectedDamage() > 0.0);
    }

    @Test
    void aPointBlankShortFuseWithNoWarmupSprints() {
        SimplePvePolicy.Choice decision = choice(true, 0, 0.5, false, true, true, true, COLD, 0);
        assertEquals("sprint", decision.action());
        assertTrue(decision.decision().sprint());
        assertFalse(decision.decision().shield());
    }

    @Test
    void poweredCreeperUsesTheTwiceRadiusSpan() {
        assertEquals(6.5, SimplePvePolicy.blastDamageSpan(false), 1.0E-9);
        assertEquals(12.5, SimplePvePolicy.blastDamageSpan(true), 1.0E-9);
        assertEquals(0.0, SimplePvePolicy.damageScore(6.5, false), 1.0E-9);
        assertTrue(SimplePvePolicy.damageScore(6.2, true) > 0.0,
                "powered damage reaches twice its radius");
        assertTrue(SimplePvePolicy.damageScore(6.2, true)
                > SimplePvePolicy.damageScore(6.2, false));
    }

    @Test
    void unknownFuseOnASwellingCreeperIsConservativeButStillMovable() {
        SimplePvePolicy.Choice unknown = choice(true, -1, 0.5, false, true, true, true, COLD, 0);
        assertTrue(unknown.decision().dangerous());
        assertTrue(unknown.decision().sprint() || unknown.decision().shield());
    }
}
