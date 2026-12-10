package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class CombatCritTest {
    private static final CombatCrit.State AIRBORNE =
            new CombatCrit.State(1.0F, 1.0, false, false, false, false, false, false, false, 2.5);

    @Test
    void fullyQualifiedAirborneAttackIsACrit() {
        assertTrue(CombatCrit.canCrit(AIRBORNE));
    }

    @Test
    void chargeMustBeAtLeastPointNine() {
        assertFalse(CombatCrit.canCrit(state(0.89F, 1.0, false, false, false, false, false, false, false, 2.5)));
        assertTrue(CombatCrit.canCrit(state(0.9F, 1.0, false, false, false, false, false, false, false, 2.5)));
    }

    @Test
    void critRequiresAFallAndAirborneState() {
        assertFalse(CombatCrit.canCrit(state(1.0F, 0.0, false, false, false, false, false, false, false, 2.5)));
        assertFalse(CombatCrit.canCrit(state(1.0F, 1.0, true, false, false, false, false, false, false, 2.5)));
    }

    @Test
    void sprintingBlocksCrits() {
        assertFalse(CombatCrit.canCrit(state(1.0F, 1.0, false, true, false, false, false, false, false, 2.5)));
    }

    @Test
    void waterLavaAndClimbingBlockCrits() {
        assertFalse(CombatCrit.canCrit(state(1.0F, 1.0, false, false, true, false, false, false, false, 2.5)));
        assertFalse(CombatCrit.canCrit(state(1.0F, 1.0, false, false, false, true, false, false, false, 2.5)));
        assertFalse(CombatCrit.canCrit(state(1.0F, 1.0, false, false, false, false, true, false, false, 2.5)));
    }

    @Test
    void blindnessAndPassengerBlockCrits() {
        assertFalse(CombatCrit.canCrit(state(1.0F, 1.0, false, false, false, false, false, true, false, 2.5)));
        assertFalse(CombatCrit.canCrit(state(1.0F, 1.0, false, false, false, false, false, false, true, 2.5)));
    }

    @Test
    void critDistanceWindowIsTwoPointTwoToThree() {
        assertTrue(CombatCrit.canCrit(state(1.0F, 1.0, false, false, false, false, false, false, false, 2.2)));
        assertTrue(CombatCrit.canCrit(state(1.0F, 1.0, false, false, false, false, false, false, false, 3.0)));
        assertFalse(CombatCrit.canCrit(state(1.0F, 1.0, false, false, false, false, false, false, false, 2.199)));
        assertFalse(CombatCrit.canCrit(state(1.0F, 1.0, false, false, false, false, false, false, false, 3.001)));
    }

    @Test
    void jumpIsRequestedOnlyFromTheGroundedChargedWindow() {
        CombatCrit.State grounded =
                new CombatCrit.State(1.0F, 0.0, true, false, false, false, false, false, false, 2.5);
        assertTrue(CombatCrit.shouldJump(grounded));
        assertFalse(CombatCrit.shouldJump(state(0.89F, 0.0, true, false, false, false, false, false, false, 2.5)));
        assertFalse(CombatCrit.shouldJump(state(1.0F, 0.0, false, false, false, false, false, false, false, 2.5)));
        assertFalse(CombatCrit.shouldJump(state(1.0F, 0.0, true, true, false, false, false, false, false, 2.5)));
        assertFalse(CombatCrit.shouldJump(state(1.0F, 0.0, true, false, true, false, false, false, false, 2.5)));
        assertFalse(CombatCrit.shouldJump(state(1.0F, 0.0, true, false, false, true, false, false, false, 2.5)));
        assertFalse(CombatCrit.shouldJump(state(1.0F, 0.0, true, false, false, false, true, false, false, 2.5)));
        assertFalse(CombatCrit.shouldJump(state(1.0F, 0.0, true, false, false, false, false, true, false, 2.5)));
        assertFalse(CombatCrit.shouldJump(state(1.0F, 0.0, true, false, false, false, false, false, true, 2.5)));
        assertFalse(CombatCrit.shouldJump(state(1.0F, 0.0, true, false, false, false, false, false, false, 2.1)));
        assertFalse(CombatCrit.shouldJump(state(1.0F, 0.0, true, false, false, false, false, false, false, 3.1)));
    }

    @Test
    void sprintOnlyBlocksTheJumpUntilTheControllerReleasesIt() {
        CombatCrit.State sprinting = state(
                1.0F, 0.0, true, true, false, false, false, false, false, 2.5);
        assertFalse(CombatCrit.shouldJump(sprinting),
                "real sprint at the decision point is not a legal crit jump");
        assertTrue(CombatCrit.canStartJumpWhileSprinting(sprinting),
                "every non-sprint jump gate is already satisfied");
        assertTrue(CombatCrit.shouldStopSprintForJump(sprinting));
        assertTrue(CombatCrit.shouldJump(state(
                1.0F, 0.0, true, false, false, false, false, false, false, 2.5)),
                "the same tick with sprint released must jump");
    }

    @Test
    void sprintReleaseIsNotSpentOnAnIllegalJump() {
        // Uncharged, airborne, in a fluid, climbing, blind or out of the crit
        // band: losing sprint would not enable a jump, so the controller must
        // keep the real sprint input.
        assertFalse(CombatCrit.shouldStopSprintForJump(state(
                0.89F, 0.0, true, true, false, false, false, false, false, 2.5)));
        assertFalse(CombatCrit.shouldStopSprintForJump(state(
                1.0F, 0.0, false, true, false, false, false, false, false, 2.5)));
        assertFalse(CombatCrit.shouldStopSprintForJump(state(
                1.0F, 0.0, true, true, true, false, false, false, false, 2.5)));
        assertFalse(CombatCrit.shouldStopSprintForJump(state(
                1.0F, 0.0, true, true, false, false, false, false, false, 3.1)));
    }

    @Test
    void waitsForTheFallingWindowWhileTheCritJumpRises() {
        CombatCrit.State rising =
                new CombatCrit.State(1.0F, 0.0, false, false, false, false, false, false, false, 2.5);
        assertTrue(CombatCrit.shouldWaitForCrit(rising, 0));
        assertTrue(CombatCrit.shouldWaitForCrit(rising, 1));
        assertTrue(CombatCrit.shouldWaitForCrit(rising, CombatCrit.CRIT_WINDOW_TICKS));
        assertFalse(CombatCrit.shouldWaitForCrit(
                rising, CombatCrit.CRIT_WINDOW_TICKS + 1));
        assertFalse(CombatCrit.shouldWaitForCrit(rising, -1));
    }

    @Test
    void doesNotWaitOnceFallingOrInvalid() {
        // Falling already enables canCrit; no reason to hold.
        assertFalse(CombatCrit.shouldWaitForCrit(
                state(1.0F, 0.5, false, false, false, false, false, false, false, 2.5), 2));
        // Grounded, uncharged, sprinting, fluid/climb, blind/passenger and out
        // of the crit band all fall through to the normal swing decision.
        assertFalse(CombatCrit.shouldWaitForCrit(
                state(1.0F, 0.0, true, false, false, false, false, false, false, 2.5), 2));
        assertFalse(CombatCrit.shouldWaitForCrit(
                state(0.89F, 0.0, false, false, false, false, false, false, false, 2.5), 2));
        assertFalse(CombatCrit.shouldWaitForCrit(
                state(1.0F, 0.0, false, true, false, false, false, false, false, 2.5), 2));
        assertFalse(CombatCrit.shouldWaitForCrit(
                state(1.0F, 0.0, false, false, true, false, false, false, false, 2.5), 2));
        assertFalse(CombatCrit.shouldWaitForCrit(
                state(1.0F, 0.0, false, false, false, true, false, false, false, 2.5), 2));
        assertFalse(CombatCrit.shouldWaitForCrit(
                state(1.0F, 0.0, false, false, false, false, true, false, false, 2.5), 2));
        assertFalse(CombatCrit.shouldWaitForCrit(
                state(1.0F, 0.0, false, false, false, false, false, true, false, 2.5), 2));
        assertFalse(CombatCrit.shouldWaitForCrit(
                state(1.0F, 0.0, false, false, false, false, false, false, true, 2.5), 2));
        assertFalse(CombatCrit.shouldWaitForCrit(
                state(1.0F, 0.0, false, false, false, false, false, false, false, 3.01), 2));
        assertFalse(CombatCrit.shouldWaitForCrit(
                state(1.0F, 0.0, false, false, false, false, false, false, false, 2.19), 2));
    }

    private static CombatCrit.State state(
            float charge,
            double fallDistance,
            boolean onGround,
            boolean sprinting,
            boolean inWater,
            boolean inLava,
            boolean onClimbable,
            boolean blind,
            boolean passenger,
            double distance) {
        return new CombatCrit.State(
                charge,
                fallDistance,
                onGround,
                sprinting,
                inWater,
                inLava,
                onClimbable,
                blind,
                passenger,
                distance);
    }
}
