package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * M3c mode rules: CHASE outside the melee band, HOLD inside it, KITE for
 * ranged/creeper hit-and-run, RETREAT for low health, and complete local
 * fallback for blast/leash/range/invalid targets.
 */
final class CombatNavModeSelectorTest {

    private static final double REACH = 3.2;
    private static final double MAX = 24.0;

    @Test
    void meleeOutsideTheBandChases() {
        assertEquals(
                CombatNavModeSelector.Mode.CHASE,
                select(false, false, false, 8.0, CombatPvpPolicy.Style.MELEE,
                        CombatPlan.Action.MELEE, true, MAX));
    }

    @Test
    void meleeInsideTheBandHolds() {
        assertEquals(
                CombatNavModeSelector.Mode.HOLD,
                select(false, false, false, REACH, CombatPvpPolicy.Style.MELEE,
                        CombatPlan.Action.MELEE, true, MAX));
        assertEquals(
                CombatNavModeSelector.Mode.CHASE,
                select(false, false, false, REACH + 0.01,
                        CombatPvpPolicy.Style.MELEE, CombatPlan.Action.MELEE, true, MAX),
                "HOLD must not stop the bot outside the shared swing gate");
    }

    @Test
    void attackabilityFalseForcesChaseEvenInsideTheCentreBand() {
        assertEquals(
                CombatNavModeSelector.Mode.CHASE,
                CombatNavModeSelector.select(new CombatNavModeSelector.Input(
                        false,
                        true,
                        false,
                        false,
                        false,
                        CombatPvpPolicy.Style.MELEE,
                        CombatPlan.Action.MELEE,
                        REACH,
                        REACH,
                        MAX,
                        true,
                        true,
                        false)),
                "centre distance must not HOLD when the AABB/vertical/LOS swing gate rejects");
    }

    @Test
    void visibleMeleeInsideTheBandHoldsButNoLosChases() {
        assertEquals(
                CombatNavModeSelector.Mode.HOLD,
                selectWithLos(REACH, CombatPvpPolicy.Style.MELEE,
                        CombatPlan.Action.MELEE, true));
        assertEquals(
                CombatNavModeSelector.Mode.CHASE,
                selectWithLos(REACH, CombatPvpPolicy.Style.MELEE,
                        CombatPlan.Action.MELEE, false),
                "a wall between us and an in-reach target needs a LOS route");
    }

    @Test
    void axeUsesTheSameMeleeChaseAndHoldModes() {
        assertEquals(
                CombatNavModeSelector.Mode.HOLD,
                selectWithLos(REACH, CombatPvpPolicy.Style.AXE,
                        CombatPlan.Action.MELEE, true));
        assertEquals(
                CombatNavModeSelector.Mode.CHASE,
                selectWithLos(8.0, CombatPvpPolicy.Style.AXE,
                        CombatPlan.Action.MELEE, true));
    }

    @Test
    void rangedWithoutLosChasesToRestoreVisibility() {
        assertEquals(
                CombatNavModeSelector.Mode.KITE,
                selectWithLos(10.0, CombatPvpPolicy.Style.RANGED,
                        CombatPlan.Action.RANGED, true));
        assertEquals(
                CombatNavModeSelector.Mode.CHASE,
                selectWithLos(10.0, CombatPvpPolicy.Style.RANGED,
                        CombatPlan.Action.RANGED, false),
                "kiting along a wall never restores a shot");
    }

    @Test
    void rangedMaintainsTheKiteStandoff() {
        assertEquals(
                CombatNavModeSelector.Mode.KITE,
                select(false, false, false, 8.0, CombatPvpPolicy.Style.RANGED,
                        CombatPlan.Action.RANGED, true, MAX));
        assertEquals(
                CombatNavModeSelector.Mode.KITE,
                select(false, false, false, 2.0, CombatPvpPolicy.Style.RANGED,
                        CombatPlan.Action.RANGED, true, MAX));
    }

    @Test
    void creeperHitAndRunKitesButApproachAndAttackStayLocal() {
        assertEquals(
                CombatNavModeSelector.Mode.KITE,
                select(false, true, false, 3.0, CombatPvpPolicy.Style.MELEE,
                        CombatPlan.Action.RETREAT, true, MAX));
        assertEquals(
                CombatNavModeSelector.Mode.NONE,
                select(false, true, false, 3.0, CombatPvpPolicy.Style.MELEE,
                        CombatPlan.Action.MELEE, true, MAX));
        assertEquals(
                CombatNavModeSelector.Mode.NONE,
                select(false, true, false, 3.0, CombatPvpPolicy.Style.MELEE,
                        CombatPlan.Action.EVADE, true, MAX));
    }

    @Test
    void lowHealthRetreatsButCreeperAndBlastKeepLocalMovement() {
        assertEquals(
                CombatNavModeSelector.Mode.RETREAT,
                select(true, false, false, 6.0, CombatPvpPolicy.Style.MELEE,
                        CombatPlan.Action.MELEE, true, MAX));
        assertEquals(
                CombatNavModeSelector.Mode.NONE,
                select(true, true, false, 6.0, CombatPvpPolicy.Style.MELEE,
                        CombatPlan.Action.RETREAT, true, MAX));
        assertEquals(
                CombatNavModeSelector.Mode.NONE,
                select(false, false, true, 6.0, CombatPvpPolicy.Style.MELEE,
                        CombatPlan.Action.EVADE, true, MAX));
    }

    @Test
    void leashCaptureCapAndInvalidTargetFallBackLocally() {
        assertEquals(
                CombatNavModeSelector.Mode.NONE,
                select(false, false, false, 8.0, CombatPvpPolicy.Style.MELEE,
                        CombatPlan.Action.MELEE, false, MAX));
        assertEquals(
                CombatNavModeSelector.Mode.NONE,
                select(false, false, false, MAX + 0.1, CombatPvpPolicy.Style.MELEE,
                        CombatPlan.Action.MELEE, true, MAX));
    }

    @Test
    void swellingCreeperNearbyVetoesNavigatorMovement() {
        assertEquals(
                CombatNavModeSelector.Mode.NONE,
                CombatNavModeSelector.select(new CombatNavModeSelector.Input(
                        false, true, false, false, true,
                        CombatPvpPolicy.Style.MELEE, CombatPlan.Action.MELEE,
                        2.4, REACH, MAX, true)));
        // Even a low-health RETREAT stays local while a swelling creeper can
        // hurt the player inside the blast envelope.
        assertEquals(
                CombatNavModeSelector.Mode.NONE,
                CombatNavModeSelector.select(new CombatNavModeSelector.Input(
                        true, true, false, false, true,
                        CombatPvpPolicy.Style.MELEE, CombatPlan.Action.MELEE,
                        6.0, REACH, MAX, true)));
    }

    @Test
    void deadTargetAndNonMeleeActionFallBack() {
        assertEquals(
                CombatNavModeSelector.Mode.NONE,
                CombatNavModeSelector.select(new CombatNavModeSelector.Input(
                        false, false, false, false, false,
                        CombatPvpPolicy.Style.MELEE, CombatPlan.Action.MELEE,
                        2.0, REACH, MAX, true)));
        assertEquals(
                CombatNavModeSelector.Mode.NONE,
                select(false, false, false, 2.0, CombatPvpPolicy.Style.MELEE,
                        CombatPlan.Action.RETREAT, true, MAX));
    }

    private static CombatNavModeSelector.Mode selectWithLos(
            double distance,
            CombatPvpPolicy.Style style,
            CombatPlan.Action action,
            boolean targetHasLos) {
        return CombatNavModeSelector.select(new CombatNavModeSelector.Input(
                false,
                true,
                false,
                false,
                false,
                style,
                action,
                distance,
                REACH,
                MAX,
                true,
                targetHasLos));
    }

    private static CombatNavModeSelector.Mode select(
            boolean retreating,
            boolean creeper,
            boolean blast,
            double distance,
            CombatPvpPolicy.Style style,
            CombatPlan.Action action,
            boolean withinLeash,
            double maxDistance) {
        return CombatNavModeSelector.select(new CombatNavModeSelector.Input(
                retreating,
                true,
                creeper,
                blast,
                false,
                style,
                action,
                distance,
                REACH,
                maxDistance,
                withinLeash));
    }
}
