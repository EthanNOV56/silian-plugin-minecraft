package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class NavInputTest {

    @Test
    void nonStoppingFactoryKeepsDirectionAndKeys() {
        NavInput input = NavInput.of(0.6, -0.8, true, true);
        assertEquals(0.6, input.dx());
        assertEquals(-0.8, input.dz());
        assertTrue(input.jump());
        assertTrue(input.sprint());
        assertFalse(input.stop());
        assertFalse(input.sneak());
        assertTrue(input.moving());
    }

    @Test
    void sneakFactoryKeepsTheSneakIntent() {
        NavInput input = NavInput.of(0.0, 0.0, false, false, true);
        assertFalse(input.stop());
        assertFalse(input.moving());
        assertTrue(input.sneak());

        NavInput moving = NavInput.of(-1.0, 0.0, false, false, true);
        assertTrue(moving.sneak());
        assertTrue(moving.moving());
    }

    @Test
    void preB4aConstructorNeverSneaks() {
        NavInput input = new NavInput(0.0, 0.0, false, false, false);
        assertFalse(input.sneak());
        assertFalse(NavInput.NONE.sneak());
        assertFalse(NavInput.STOP.sneak());
    }

    @Test
    void noneHasNoMovementAndNoStop() {
        assertFalse(NavInput.NONE.moving());
        assertFalse(NavInput.NONE.jump());
        assertFalse(NavInput.NONE.sprint());
        assertFalse(NavInput.NONE.stop());
    }

    @Test
    void stopRequestsTerminalInput() {
        assertTrue(NavInput.STOP.stop());
        assertFalse(NavInput.STOP.moving());
        assertFalse(NavInput.STOP.jump());
        assertFalse(NavInput.STOP.sprint());
    }

    @Test
    void zeroDirectionIsAllowedAndNotMoving() {
        NavInput input = new NavInput(0.0, 0.0, false, true, false);
        assertFalse(input.moving());
        assertTrue(input.sprint());
    }

    @Test
    void nonFiniteDirectionIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> NavInput.of(Double.NaN, 0.0, false, false));
        assertThrows(IllegalArgumentException.class,
                () -> NavInput.of(0.0, Double.POSITIVE_INFINITY, false, false));
    }

    @Test
    void nonUnitDirectionIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> NavInput.of(0.5, 0.5, false, false));
        assertThrows(IllegalArgumentException.class,
                () -> NavInput.of(0.0, 2.0, false, false));
    }

    @Test
    void diagonalUnitDirectionIsAccepted() {
        double component = Math.sqrt(0.5);
        NavInput input = NavInput.of(component, component, true, false);
        assertEquals(1.0, Math.hypot(input.dx(), input.dz()), 1.0e-12);
    }
}
