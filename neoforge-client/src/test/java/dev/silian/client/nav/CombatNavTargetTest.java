package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CombatNavTargetTest {

    @Test
    void exposesEverySnapshotField() {
        CombatNavTarget target =
                new CombatNavTarget(10.25, 64.0, -3.5, 0.1, -0.2, 0.3, 18.5, true, "skeleton");

        assertEquals(10.25, target.x());
        assertEquals(64.0, target.y());
        assertEquals(-3.5, target.z());
        assertEquals(0.1, target.vx());
        assertEquals(-0.2, target.vy());
        assertEquals(0.3, target.vz());
        assertEquals(18.5, target.health());
        assertTrue(target.alive());
        assertEquals("skeleton", target.type());
    }

    @Test
    void typeIsOptionalOnTheEightArgumentConstructor() {
        CombatNavTarget target = new CombatNavTarget(1.0, 2.0, 3.0, 0.0, 0.0, 0.0, 20.0, true);

        assertNull(target.type());
    }

    @Test
    void blankTypeNormalizesToNull() {
        CombatNavTarget target = new CombatNavTarget(1.0, 2.0, 3.0, 20.0, true, "   ");

        assertNull(target.type());
    }

    @Test
    void fiveArgumentConstructorCreatesStationaryTarget() {
        CombatNavTarget target = new CombatNavTarget(1.0, 2.0, 3.0, 20.0, true);

        assertEquals(0.0, target.vx());
        assertEquals(0.0, target.vy());
        assertEquals(0.0, target.vz());
        assertNull(target.type());
    }

    @Test
    void sixArgumentConstructorCarriesType() {
        CombatNavTarget target = new CombatNavTarget(1.0, 2.0, 3.0, 20.0, true, "creeper");

        assertEquals("creeper", target.type());
    }

    @Test
    void distanceHelpersUseFeetCoordinates() {
        CombatNavTarget target = new CombatNavTarget(3.0, 4.0, 12.0, 20.0, true);

        assertEquals(13.0, target.distanceTo(0.0, 0.0, 0.0), 1.0e-9);
        assertEquals(3.0, target.horizontalDistanceTo(0.0, 12.0), 1.0e-9);
        assertEquals(0.0, target.distanceTo(3.0, 4.0, 12.0), 1.0e-9);
    }

    @Test
    void speedHelpersUseVelocityComponents() {
        CombatNavTarget target =
                new CombatNavTarget(0.0, 0.0, 0.0, 0.3, 0.4, 0.0, 20.0, true);

        assertEquals(0.3, target.horizontalSpeed(), 1.0e-9);
        assertEquals(0.5, target.speed(), 1.0e-9);
    }

    @Test
    void deadWhenAliveFlagIsFalse() {
        assertTrue(new CombatNavTarget(0.0, 0.0, 0.0, 20.0, false).dead());
    }

    @Test
    void deadWhenHealthIsNonPositive() {
        assertTrue(new CombatNavTarget(0.0, 0.0, 0.0, 0.0, true).dead());
        assertTrue(new CombatNavTarget(0.0, 0.0, 0.0, -1.0, true).dead());
    }

    @Test
    void aliveWithPositiveHealthAndAliveFlag() {
        assertFalse(new CombatNavTarget(0.0, 0.0, 0.0, 0.5, true).dead());
    }

    @Test
    void rejectsNonFiniteCoordinates() {
        assertThrows(IllegalArgumentException.class,
                () -> new CombatNavTarget(Double.NaN, 0.0, 0.0, 20.0, true));
        assertThrows(IllegalArgumentException.class,
                () -> new CombatNavTarget(0.0, Double.POSITIVE_INFINITY, 0.0, 20.0, true));
        assertThrows(IllegalArgumentException.class,
                () -> new CombatNavTarget(0.0, 0.0, Double.NEGATIVE_INFINITY, 20.0, true));
    }

    @Test
    void rejectsNonFiniteVelocities() {
        assertThrows(IllegalArgumentException.class,
                () -> new CombatNavTarget(0.0, 0.0, 0.0, Double.NaN, 0.0, 0.0, 20.0, true));
        assertThrows(IllegalArgumentException.class,
                () -> new CombatNavTarget(0.0, 0.0, 0.0, 0.0, Double.NaN, 0.0, 20.0, true));
        assertThrows(IllegalArgumentException.class,
                () -> new CombatNavTarget(0.0, 0.0, 0.0, 0.0, 0.0, Double.NaN, 20.0, true));
    }

    @Test
    void rejectsNonFiniteHealth() {
        assertThrows(IllegalArgumentException.class,
                () -> new CombatNavTarget(0.0, 0.0, 0.0, Double.NaN, true));
    }

    @Test
    void equalityIncludesEverySnapshotField() {
        CombatNavTarget first =
                new CombatNavTarget(1.0, 2.0, 3.0, 0.1, 0.2, 0.3, 20.0, true, "zombie");
        CombatNavTarget same =
                new CombatNavTarget(1.0, 2.0, 3.0, 0.1, 0.2, 0.3, 20.0, true, "zombie");
        CombatNavTarget moved =
                new CombatNavTarget(1.5, 2.0, 3.0, 0.1, 0.2, 0.3, 20.0, true, "zombie");

        assertEquals(first, same);
        assertEquals(first.hashCode(), same.hashCode());
        assertFalse(first.equals(moved));
    }
}
