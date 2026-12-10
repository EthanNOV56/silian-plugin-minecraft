package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

final class ManualMovementControllerTest {
    @Test
    void acceptsDirectionsAndDurationBounds() throws Exception {
        AtomicLong now = new AtomicLong(1_000L);
        ManualMovementController controller = new ManualMovementController(now::get);
        for (String direction : ManualMovementController.DIRECTIONS) {
            MovementStatus status = controller.start(direction, 200);
            assertEquals(MovementStatus.MOVING, status.state());
            assertEquals(direction, status.direction());
            assertEquals(200L, status.remainingMs());
            controller.stop();
        }

        MovementStatus longest = controller.start("back", 3_000);
        assertEquals(3_000L, longest.remainingMs());
    }

    @Test
    void rejectsBadDirectionAndDurationWithoutStarting() {
        AtomicInteger starts = new AtomicInteger();
        ManualMovementController controller =
                new ManualMovementController(() -> 1_000L, starts::incrementAndGet);

        ClientException direction = assertThrows(ClientException.class, () -> controller.start("up", 500));
        assertEquals(400, direction.httpStatus());
        assertEquals("invalid_move_direction", direction.code());

        ClientException tooShort = assertThrows(ClientException.class, () -> controller.start("forward", 199));
        assertEquals(400, tooShort.httpStatus());
        assertEquals("invalid_move_duration", tooShort.code());

        ClientException tooLong = assertThrows(ClientException.class, () -> controller.start("forward", 3_001));
        assertEquals(400, tooLong.httpStatus());
        assertEquals("invalid_move_duration", tooLong.code());
        assertEquals(0, starts.get());
        assertFalse(controller.isMoving());
    }

    @Test
    void duplicateStartIsMovementBusyAndDoesNotCancelFollowAgain() throws Exception {
        AtomicInteger starts = new AtomicInteger();
        ManualMovementController controller =
                new ManualMovementController(() -> 1_000L, starts::incrementAndGet);

        controller.start("forward", 1_000);
        ClientException busy = assertThrows(ClientException.class, () -> controller.start("back", 500));
        assertEquals(409, busy.httpStatus());
        assertEquals("movement_busy", busy.code());
        assertEquals(1, starts.get());
        assertEquals("forward", controller.status().direction());
        assertTrue(controller.blocksFollow());

        controller.stop();
        assertFalse(controller.blocksFollow());
        controller.start("back", 500);
        assertEquals(2, starts.get());
    }

    @Test
    void expiresByTimeAndClearsPlan() throws Exception {
        AtomicLong now = new AtomicLong(1_000L);
        ManualMovementController controller = new ManualMovementController(now::get);
        controller.start("left", 500);

        now.addAndGet(499L);
        assertTrue(controller.expireIfNeeded(true));
        assertEquals(1L, controller.status().remainingMs());

        now.addAndGet(1L);
        assertFalse(controller.expireIfNeeded(true));
        assertEquals(MovementStatus.IDLE, controller.status().state());
        assertNull(controller.status().direction());
        assertEquals(0L, controller.status().remainingMs());
        assertNull(controller.plan());
    }

    @Test
    void statusAlsoExpiresByTime() throws Exception {
        AtomicLong now = new AtomicLong(5_000L);
        ManualMovementController controller = new ManualMovementController(now::get);
        controller.start("right", 200);
        now.addAndGet(200L);
        assertEquals(MovementStatus.IDLE, controller.status().state());
        assertFalse(controller.isMoving());
    }

    @Test
    void ineligibleOrStopClearsMovement() throws Exception {
        ManualMovementController controller = new ManualMovementController(() -> 1_000L);
        controller.start("forward", 1_000);
        assertFalse(controller.expireIfNeeded(false));
        assertEquals(MovementStatus.IDLE, controller.status().state());

        controller.start("forward", 1_000);
        assertTrue(controller.isMoving());
        controller.stop();
        assertEquals(MovementStatus.IDLE, controller.status().state());
        assertFalse(controller.blocksFollow());
    }

    @Test
    void movementPlansUseOnlyTheRequestedAxis() {
        MovementPlan forward = MovementPlan.forDirection("forward");
        assertTrue(forward.up());
        assertFalse(forward.down());
        assertFalse(forward.left());
        assertFalse(forward.right());
        assertEquals(1.0F, forward.forwardImpulse());
        assertEquals(0.0F, forward.leftImpulse());

        MovementPlan back = MovementPlan.forDirection("back");
        assertTrue(back.down());
        assertEquals(-1.0F, back.forwardImpulse());

        MovementPlan left = MovementPlan.forDirection("left");
        assertTrue(left.left());
        assertEquals(1.0F, left.leftImpulse());

        MovementPlan right = MovementPlan.forDirection("right");
        assertTrue(right.right());
        assertEquals(-1.0F, right.leftImpulse());

        assertNull(MovementPlan.forDirection("jump"));
        assertNull(MovementPlan.forDirection(null));
    }
}
