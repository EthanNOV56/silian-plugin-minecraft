package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

final class CombatPositioningTest {
    @Test
    void noOtherHostileProducesNoSpacingInput() {
        CombatPositioning.Output output = decide(0.0, 3.0, 1);
        assertEquals(0, output.strafeDirection());
        assertFalse(output.backOff());
    }

    @Test
    void anOtherOnTheLeftMakesThePlayerStrafeRight() {
        CombatPositioning.Output output = decide(
                0.0, 3.0, 1, new CombatPositioning.Other(2.0, 3.0, 3.7));
        assertEquals(-1, output.strafeDirection());
        assertFalse(output.backOff());
    }

    @Test
    void anOtherOnTheRightMakesThePlayerStrafeLeft() {
        CombatPositioning.Output output = decide(
                0.0, 3.0, -1, new CombatPositioning.Other(-2.0, 3.0, 3.7));
        assertEquals(1, output.strafeDirection());
    }

    @Test
    void anOtherBeyondThePrimaryOnTheSameLineDoesNotForceASideStep() {
        CombatPositioning.Output output = decide(
                0.0, 3.0, 0, new CombatPositioning.Other(0.0, 6.0, 6.0));
        assertEquals(0, output.strafeDirection());
    }

    @Test
    void multipleOthersUseDistanceWeightedLateralOffsets() {
        CombatPositioning.Output output = decide(
                0.0,
                3.0,
                0,
                new CombatPositioning.Other(2.0, 3.0, 3.6),
                new CombatPositioning.Other(-1.0, 3.0, 3.1));
        assertEquals(-1, output.strafeDirection());
    }

    @Test
    void backOffRequiresBothPrimaryAndNearestOtherInsideTheBoundary() {
        CombatPositioning.Output inside = decide(
                0.0, 3.2, 0, new CombatPositioning.Other(0.0, 2.9, 3.6));
        assertTrue(inside.backOff());

        CombatPositioning.Output primaryTooFar = decide(
                0.0, 3.21, 0, new CombatPositioning.Other(0.0, 2.9, 3.6));
        assertFalse(primaryTooFar.backOff());

        CombatPositioning.Output otherTooFar = decide(
                0.0, 3.2, 0, new CombatPositioning.Other(0.0, 2.9, 3.61));
        assertFalse(otherTooFar.backOff());
    }

    private static CombatPositioning.Output decide(
            double primaryX,
            double primaryZ,
            int strafe,
            CombatPositioning.Other... others) {
        return CombatPositioning.decide(new CombatPositioning.Observation(
                primaryX, primaryZ, strafe, 0, List.of(others)));
    }
}
