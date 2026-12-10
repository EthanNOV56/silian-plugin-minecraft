package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class NavFollowerSettingsTest {

    @Test
    void defaultsMatchTheDocumentedM2b1Values() {
        NavFollowerSettings settings = NavFollowerSettings.defaults();
        assertEquals(0.25, settings.waypointTolerance());
        assertEquals(0.25, settings.finalTolerance());
        assertEquals(1.0, settings.verticalTolerance());
        assertEquals(40, settings.stuckTicks());
        assertEquals(6.0, settings.offPathDistance());
        assertEquals(5, settings.jumpCooldownTicks());
        assertEquals(12, settings.jumpBudget());
        assertTrue(settings.sprintEnabled());
    }

    @Test
    void withersReturnNewInstancesAndDoNotMutateTheOriginal() {
        NavFollowerSettings original = NavFollowerSettings.defaults();
        NavFollowerSettings changed = original
                .withWaypointTolerance(0.9)
                .withFinalTolerance(0.5)
                .withVerticalTolerance(0.7)
                .withStuckTicks(12)
                .withOffPathDistance(4.0)
                .withJumpCooldownTicks(3)
                .withJumpBudget(2)
                .withSprintEnabled(false);
        assertEquals(0.25, original.waypointTolerance());
        assertEquals(0.9, changed.waypointTolerance());
        assertEquals(0.5, changed.finalTolerance());
        assertEquals(0.7, changed.verticalTolerance());
        assertEquals(12, changed.stuckTicks());
        assertEquals(4.0, changed.offPathDistance());
        assertEquals(3, changed.jumpCooldownTicks());
        assertEquals(2, changed.jumpBudget());
        assertFalse(changed.sprintEnabled());
    }

    @Test
    void nonPositiveTolerancesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> NavFollowerSettings.defaults()
                .withWaypointTolerance(0.0));
        assertThrows(IllegalArgumentException.class, () -> NavFollowerSettings.defaults()
                .withFinalTolerance(-0.1));
        assertThrows(IllegalArgumentException.class, () -> NavFollowerSettings.defaults()
                .withVerticalTolerance(0.0));
        assertThrows(IllegalArgumentException.class, () -> NavFollowerSettings.defaults()
                .withOffPathDistance(0.0));
    }

    @Test
    void nonFiniteToleranceIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> NavFollowerSettings.defaults()
                .withWaypointTolerance(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> NavFollowerSettings.defaults()
                .withOffPathDistance(Double.POSITIVE_INFINITY));
    }

    @Test
    void finalToleranceMayNotExceedWaypointTolerance() {
        assertThrows(IllegalArgumentException.class, () -> NavFollowerSettings.defaults()
                .withWaypointTolerance(0.2));
    }

    @Test
    void badCountersAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> NavFollowerSettings.defaults()
                .withStuckTicks(0));
        assertThrows(IllegalArgumentException.class, () -> NavFollowerSettings.defaults()
                .withJumpCooldownTicks(-1));
        assertThrows(IllegalArgumentException.class, () -> NavFollowerSettings.defaults()
                .withJumpBudget(-1));
    }
}
