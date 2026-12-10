package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class AutoEatPolicyTest {
    @Test
    void startsWhenHungryIdleAndNoThreat() {
        assertTrue(AutoEatPolicy.shouldStart(
                true, true, 10, true, false, false, false, false, false, false, false));
    }

    @Test
    void notHungryOrDisabledSkips() {
        assertFalse(AutoEatPolicy.shouldStart(
                true, true, 20, true, false, false, false, false, false, false, false));
        assertFalse(AutoEatPolicy.shouldStart(
                true, false, 10, true, false, false, false, false, false, false, false));
        assertFalse(AutoEatPolicy.shouldStart(
                false, true, 10, true, false, false, false, false, false, false, false));
    }

    @Test
    void combatBusyScreenProjectileAndBadStatesSkip() {
        assertFalse(AutoEatPolicy.shouldStart(
                true, true, 10, false, false, false, false, false, false, false, false));
        assertFalse(AutoEatPolicy.shouldStart(
                true, true, 10, true, true, false, false, false, false, false, false));
        assertFalse(AutoEatPolicy.shouldStart(
                true, true, 10, true, false, true, false, false, false, false, false));
        assertFalse(AutoEatPolicy.shouldStart(
                true, true, 10, true, false, false, true, false, false, false, false));
        assertFalse(AutoEatPolicy.shouldStart(
                true, true, 10, true, false, false, false, true, false, false, false));
        assertFalse(AutoEatPolicy.shouldStart(
                true, true, 10, true, false, false, false, false, false, false, true));
    }

    @Test
    void combatRightClickOwnerDefersEating() {
        assertFalse(AutoEatPolicy.shouldStart(
                true, true, 10, true, false, false, false, false, false, false, false, true));
        assertTrue(AutoEatPolicy.shouldStart(
                true, true, 10, true, false, false, false, false, false, false, false, false));
    }
}
