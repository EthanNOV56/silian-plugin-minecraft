package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class FollowControllerTest {
    @Test
    void movesOnlyOutsideTheRequestedDistance() {
        assertTrue(FollowMovement.shouldMove(6.0, 3.0));
        assertFalse(FollowMovement.shouldMove(3.2, 3.0));
        assertFalse(FollowMovement.shouldMove(3.0, 3.0));
    }

    @Test
    void jumpsForStepsCollisionsAndWater() {
        assertTrue(FollowMovement.shouldJump(false, true, false));
        assertTrue(FollowMovement.shouldJump(true, false, false));
        assertTrue(FollowMovement.shouldJump(false, false, true));
        assertFalse(FollowMovement.shouldJump(false, false, false));
    }
}
