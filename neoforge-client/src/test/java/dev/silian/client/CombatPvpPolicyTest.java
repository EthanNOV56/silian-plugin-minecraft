package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class CombatPvpPolicyTest {
    private static CombatPvpPolicy.Observation obs(
            double distance,
            boolean blocking,
            boolean hasRanged,
            int ammo,
            boolean hasAxe) {
        return new CombatPvpPolicy.Observation(
                true,
                true,
                CombatPvpPolicy.Style.AUTO,
                CombatPvpPolicy.Style.MELEE,
                0,
                distance,
                blocking,
                false,
                hasRanged,
                ammo,
                hasAxe,
                false,
                false,
                true);
    }

    private static CombatPvpPolicy.Observation pve(
            double distance,
            boolean blocking,
            boolean hasRanged,
            int ammo,
            boolean hasAxe,
            boolean hasLos) {
        return new CombatPvpPolicy.Observation(
                true,
                false,
                CombatPvpPolicy.Style.AUTO,
                CombatPvpPolicy.Style.MELEE,
                0,
                distance,
                blocking,
                false,
                hasRanged,
                ammo,
                hasAxe,
                false,
                false,
                hasLos);
    }

    private static CombatPvpPolicy.Observation requested(
            CombatPvpPolicy.Style requested,
            double distance,
            boolean hasRanged,
            int ammo,
            boolean hasLos) {
        return new CombatPvpPolicy.Observation(
                true,
                true,
                requested,
                CombatPvpPolicy.Style.MELEE,
                0,
                distance,
                false,
                false,
                hasRanged,
                ammo,
                false,
                false,
                false,
                hasLos);
    }

    @Test
    void farTargetWithAmmoUsesRanged() {
        CombatPvpPolicy.Decision decision =
                CombatPvpPolicy.decide(obs(10.0, false, true, 8, true));
        assertEquals(CombatPvpPolicy.Style.RANGED, decision.style());
        assertEquals(9.0, decision.desiredDistance());
        assertFalse(decision.shield());
    }

    @Test
    void theRangedBandStartsAtSixBlocks() {
        assertEquals(
                CombatPvpPolicy.Style.MELEE,
                CombatPvpPolicy.decide(obs(5.9, false, true, 8, true)).style());
        assertEquals(
                CombatPvpPolicy.Style.RANGED,
                CombatPvpPolicy.decide(obs(6.0, false, true, 8, true)).style());
    }

    @Test
    void rangedRequiresRealLineOfSight() {
        assertEquals(
                CombatPvpPolicy.Style.MELEE,
                CombatPvpPolicy.decide(pve(10.0, false, true, 8, true, false)).style(),
                "a wall must remove the bow, not make the bot draw into it");
        assertEquals(
                CombatPvpPolicy.Style.RANGED,
                CombatPvpPolicy.decide(pve(10.0, false, true, 8, true, true)).style());
        assertEquals(
                CombatPvpPolicy.Style.MELEE,
                CombatPvpPolicy.decide(
                                requested(CombatPvpPolicy.Style.RANGED, 10.0, true, 8, false))
                        .style(),
                "an explicit ranged request also soft-falls back without LOS");
    }

    @Test
    void rangedHasAnEffectiveMaximumRange() {
        assertEquals(
                CombatPvpPolicy.Style.RANGED,
                CombatPvpPolicy.decide(obs(CombatPvpPolicy.RANGED_MAX_RANGE, false, true, 8, false))
                        .style());
        assertEquals(
                CombatPvpPolicy.Style.MELEE,
                CombatPvpPolicy.decide(
                                obs(CombatPvpPolicy.RANGED_MAX_RANGE + 0.01, false, true, 8, false))
                        .style(),
                "beyond the effective range the policy must close for melee");
    }

    @Test
    void aCurrentRangedStyleFallsBackAtFivePointNine() {
        CombatPvpPolicy.Observation observation = new CombatPvpPolicy.Observation(
                true,
                true,
                CombatPvpPolicy.Style.AUTO,
                CombatPvpPolicy.Style.RANGED,
                5,
                5.9,
                false,
                false,
                true,
                8,
                false,
                false,
                false,
                true);
        assertEquals(CombatPvpPolicy.Style.MELEE, CombatPvpPolicy.decide(observation).style());
    }

    @Test
    void closeTargetUsesMeleeEvenWithAmmo() {
        CombatPvpPolicy.Decision decision =
                CombatPvpPolicy.decide(obs(2.0, false, true, 8, true));
        assertEquals(CombatPvpPolicy.Style.MELEE, decision.style());
        assertEquals(2.8, decision.desiredDistance());
    }

    @Test
    void blockingOpponentAtMeleeRangeUsesAxe() {
        CombatPvpPolicy.Decision decision =
                CombatPvpPolicy.decide(obs(2.8, true, true, 8, true));
        assertEquals(CombatPvpPolicy.Style.AXE, decision.style());
        assertTrue(decision.useAxe());
    }

    @Test
    void anExplicitMeleeRequestStillBreaksAThreateningShieldWithTheAxe() {
        CombatPvpPolicy.Decision decision = CombatPvpPolicy.decide(
                new CombatPvpPolicy.Observation(
                        true,
                        true,
                        CombatPvpPolicy.Style.MELEE,
                        CombatPvpPolicy.Style.MELEE,
                        0,
                        2.8,
                        true,
                        false,
                        false,
                        0,
                        true,
                        false,
                        false,
                        true));
        assertEquals(CombatPvpPolicy.Style.AXE, decision.style());
        assertTrue(decision.useAxe());
    }

    @Test
    void anExplicitRangedRequestFallsToAxeAgainstAMeleeShield() {
        CombatPvpPolicy.Decision decision = CombatPvpPolicy.decide(
                new CombatPvpPolicy.Observation(
                        true,
                        true,
                        CombatPvpPolicy.Style.RANGED,
                        CombatPvpPolicy.Style.RANGED,
                        0,
                        2.8,
                        true,
                        false,
                        true,
                        8,
                        true,
                        false,
                        false,
                        true));
        assertEquals(CombatPvpPolicy.Style.AXE, decision.style());
    }

    @Test
    void blockingOpponentWithoutAxeStaysMelee() {
        CombatPvpPolicy.Decision decision =
                CombatPvpPolicy.decide(obs(2.8, true, true, 8, false));
        assertEquals(CombatPvpPolicy.Style.MELEE, decision.style());
        assertFalse(decision.useAxe());
    }

    @Test
    void noAmmoFallsBackToMelee() {
        assertEquals(
                CombatPvpPolicy.Style.MELEE,
                CombatPvpPolicy.decide(obs(10.0, false, true, 0, false)).style());
    }

    @Test
    void noLineOfSightFallsBackToMelee() {
        assertEquals(
                CombatPvpPolicy.Style.MELEE,
                CombatPvpPolicy.decide(pve(10.0, false, true, 8, true, false)).style());
    }

    @Test
    void requestedRangedIsHonouredOnlyWhenUsable() {
        assertEquals(
                CombatPvpPolicy.Style.RANGED,
                CombatPvpPolicy.decide(requested(CombatPvpPolicy.Style.RANGED, 10.0, true, 4, true))
                        .style());
        assertEquals(
                CombatPvpPolicy.Style.MELEE,
                CombatPvpPolicy.decide(requested(CombatPvpPolicy.Style.RANGED, 10.0, false, 4, true))
                        .style());
        assertEquals(
                CombatPvpPolicy.Style.MELEE,
                CombatPvpPolicy.decide(requested(CombatPvpPolicy.Style.RANGED, 10.0, true, 0, true))
                        .style());
        assertEquals(
                CombatPvpPolicy.Style.MELEE,
                CombatPvpPolicy.decide(requested(CombatPvpPolicy.Style.RANGED, 2.0, true, 4, true))
                        .style());
        assertEquals(
                CombatPvpPolicy.Style.MELEE,
                CombatPvpPolicy.decide(requested(CombatPvpPolicy.Style.RANGED, 10.0, true, 4, false))
                        .style());
    }

    @Test
    void pveUsesRangedAtDistanceButNeverTheAxe() {
        CombatPvpPolicy.Decision ranged = CombatPvpPolicy.decide(
                pve(10.0, true, true, 8, true, true));
        assertEquals(
                CombatPvpPolicy.Style.RANGED,
                ranged.style(),
                "a non-player blocking fact must not suppress PvE ranged");

        CombatPvpPolicy.Decision melee =
                CombatPvpPolicy.decide(pve(2.8, true, false, 0, true, true));
        assertEquals(CombatPvpPolicy.Style.MELEE, melee.style());
        assertFalse(melee.useAxe(), "axe shield-break is duel-only");
    }

    @Test
    void combatDisabledStaysMelee() {
        CombatPvpPolicy.Observation observation = new CombatPvpPolicy.Observation(
                false,
                true,
                CombatPvpPolicy.Style.AUTO,
                CombatPvpPolicy.Style.MELEE,
                0,
                10.0,
                false,
                false,
                true,
                8,
                true,
                false,
                false,
                true);
        assertEquals(CombatPvpPolicy.Style.MELEE, CombatPvpPolicy.decide(observation).style());
    }

    @Test
    void incomingProjectileRaisesShieldOnlyInMelee() {
        CombatPvpPolicy.Observation melee = new CombatPvpPolicy.Observation(
                true,
                true,
                CombatPvpPolicy.Style.AUTO,
                CombatPvpPolicy.Style.MELEE,
                0,
                2.0,
                false,
                true,
                true,
                8,
                false,
                true,
                false,
                true);
        assertTrue(CombatPvpPolicy.decide(melee).shield());
        assertFalse(CombatPvpPolicy.decide(obs(10.0, false, true, 8, true)).shield());
    }
}
