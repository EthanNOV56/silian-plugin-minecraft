package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * C1b sticky melee strafe: direction hold, hazard switch hysteresis, no safe
 * lateral cell, target reset and the melee/ranged/navigator eligibility rules.
 */
final class CombatStrafeTest {
    private static final ProjectileDefense.EvadeSpace BOTH_SAFE =
            new ProjectileDefense.EvadeSpace(true, true, true, true);

    @Test
    void keepsTheChosenSideWhileSafeInsteadOfFlippingPeriodically() {
        CombatStrafe strafe = new CombatStrafe();
        assertEquals(1, strafe.update(true, 1, 1, BOTH_SAFE, 0));
        for (int tick = 1; tick <= 120; tick++) {
            // The legacy policy would have reversed several times; the sticky
            // side must survive every tick while both cells are safe.
            assertEquals(1, strafe.update(true, 1, -1, BOTH_SAFE, tick));
        }
        assertEquals(1, strafe.direction());
    }

    @Test
    void hazardSwitchWaitsForTheMinimumCommitThenFlips() {
        CombatStrafe strafe = new CombatStrafe();
        ProjectileDefense.EvadeSpace leftOnly =
                new ProjectileDefense.EvadeSpace(true, false, false, false);
        ProjectileDefense.EvadeSpace rightOnly =
                new ProjectileDefense.EvadeSpace(false, true, false, false);
        assertEquals(1, strafe.update(true, 1, 1, leftOnly, 0));
        // The left cell becomes unsafe inside the commit window: do not step
        // into it, but also do not yet mirror the input.
        assertEquals(0, strafe.update(true, 1, 1, rightOnly, 3));
        assertEquals(0, strafe.update(true, 1, 1, rightOnly, 9));
        assertEquals(-1, strafe.update(true, 1, 1, rightOnly, 10));
    }

    @Test
    void doesNotImmediatelyFlipBackAfterASwitch() {
        CombatStrafe strafe = new CombatStrafe();
        ProjectileDefense.EvadeSpace leftOnly =
                new ProjectileDefense.EvadeSpace(true, false, false, false);
        ProjectileDefense.EvadeSpace rightOnly =
                new ProjectileDefense.EvadeSpace(false, true, false, false);
        assertEquals(1, strafe.update(true, 1, 1, leftOnly, 0));
        assertEquals(-1, strafe.update(true, 1, 1, rightOnly, 10));
        // Even if the old side becomes safe on the very next tick, the new side
        // is held for a full commit window.
        assertEquals(-1, strafe.update(true, 1, 1, BOTH_SAFE, 11));
        assertEquals(-1, strafe.update(true, 1, 1, BOTH_SAFE, 19));
    }

    @Test
    void bothLateralCellsUnsafeMeansNoSidewaysInput() {
        CombatStrafe strafe = new CombatStrafe();
        assertEquals(0, strafe.update(
                true, 1, 1, ProjectileDefense.EvadeSpace.UNSAFE, 0));
        assertEquals(0, strafe.direction());
    }

    @Test
    void requestedUnsafeSideFallsBackToTheSafeSide() {
        CombatStrafe strafe = new CombatStrafe();
        ProjectileDefense.EvadeSpace rightOnly =
                new ProjectileDefense.EvadeSpace(false, true, true, true);
        assertEquals(-1, strafe.update(true, 1, 1, rightOnly, 0));
    }

    @Test
    void ineligibleTickResetsTheStickySide() {
        CombatStrafe strafe = new CombatStrafe();
        assertEquals(1, strafe.update(true, 1, 1, BOTH_SAFE, 0));
        assertEquals(0, strafe.update(false, 1, 1, BOTH_SAFE, 1));
        assertEquals(0, strafe.direction());
        assertEquals(-1, strafe.update(true, 1, -1, BOTH_SAFE, 2));
    }

    @Test
    void targetChangeChoosesAFreshSide() {
        CombatStrafe strafe = new CombatStrafe();
        assertEquals(1, strafe.update(true, 1, 1, BOTH_SAFE, 0));
        assertEquals(-1, strafe.update(true, 2, -1, BOTH_SAFE, 1));
    }

    @Test
    void eligibilityIsMeleeOnlyAndHonorsRetreatEvadeAndNavigatorOwnership() {
        CombatTarget zombie = zombie(1);
        assertTrue(CombatStrafe.eligible(
                true,
                zombie,
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.MELEE,
                false,
                false,
                false));
        assertTrue(CombatStrafe.eligible(
                true,
                zombie,
                CombatPvpPolicy.Style.AXE,
                CombatPlan.Action.MELEE,
                false,
                false,
                false));
        assertFalse(CombatStrafe.eligible(
                true,
                zombie,
                CombatPvpPolicy.Style.RANGED,
                CombatPlan.Action.MELEE,
                false,
                false,
                false));
        assertFalse(CombatStrafe.eligible(
                false,
                zombie,
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.MELEE,
                false,
                false,
                false));
        assertFalse(CombatStrafe.eligible(
                true,
                zombie,
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.EVADE,
                false,
                false,
                false));
        assertFalse(CombatStrafe.eligible(
                true,
                zombie,
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.RETREAT,
                false,
                false,
                false));
        assertFalse(CombatStrafe.eligible(
                true,
                zombie,
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.MELEE,
                true,
                false,
                false));
        assertFalse(CombatStrafe.eligible(
                true,
                zombie,
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.MELEE,
                false,
                true,
                false));
        assertFalse(CombatStrafe.eligible(
                true,
                zombie,
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.MELEE,
                false,
                false,
                true));
        assertFalse(CombatStrafe.eligible(
                true,
                zombie(1, true),
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.MELEE,
                false,
                false,
                false));
        assertFalse(CombatStrafe.eligible(
                true,
                zombie(1, false, false),
                CombatPvpPolicy.Style.MELEE,
                CombatPlan.Action.MELEE,
                false,
                false,
                false));
    }

    private static CombatTarget zombie(int id) {
        return zombie(id, false);
    }

    private static CombatTarget zombie(int id, boolean creeper) {
        return zombie(id, creeper, true);
    }

    private static CombatTarget zombie(int id, boolean creeper, boolean alive) {
        return new CombatTarget(
                id,
                creeper ? "minecraft:creeper" : "minecraft:zombie",
                java.util.UUID.nameUUIDFromBytes(("strafe-" + id).getBytes()),
                0.0,
                0.0,
                2.8,
                2.8,
                alive ? 20.0F : 0.0F,
                alive,
                true,
                true,
                false,
                !creeper,
                creeper,
                false,
                false,
                false,
                creeper,
                false,
                false,
                false,
                0,
                false,
                0.0F,
                -1,
                false,
                0.23,
                0.0,
                0.0,
                0.0,
                false,
                false,
                0.6,
                1.95,
                false,
                false,
                0.0F);
    }
}
