package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class CombatLatencyTest {
    @Test
    void lagIsBoundedToTheSharedPredictionCap() {
        assertEquals(0, CombatLatency.clampTicks(-2));
        assertEquals(0, CombatLatency.clampTicks(0));
        assertEquals(3, CombatLatency.clampTicks(3));
        assertEquals(3, CombatLatency.clampTicks(99));
    }

    @Test
    void attackChargeDelayIsMonotoneAndReachable() {
        assertEquals(CombatCrit.MIN_CHARGE, CombatLatency.minAttackCharge(0), 1.0E-9);
        double one = CombatLatency.minAttackCharge(1);
        double three = CombatLatency.minAttackCharge(3);
        assertTrue(one > CombatCrit.MIN_CHARGE);
        assertTrue(three > one);
        assertTrue(three <= 1.0, "a charge threshold above 1.0 would stall forever");
        assertEquals(three, CombatLatency.minAttackCharge(99), 1.0E-9);
    }

    @Test
    void shieldLeadIsTheBoundedOneWayLag() {
        assertEquals(0, CombatLatency.shieldLeadTicks(0));
        assertEquals(2, CombatLatency.shieldLeadTicks(2));
        assertEquals(3, CombatLatency.shieldLeadTicks(9));
    }

    @Test
    void aimLeadIsMeleeSafeAndFarBounded() {
        assertEquals(0, CombatLatency.aimLeadTicks(3, 2.5));
        assertEquals(0, CombatLatency.aimLeadTicks(3, 5.9));
        assertEquals(2, CombatLatency.aimLeadTicks(3, 10.0));
        assertEquals(0, CombatLatency.aimLeadTicks(0, 10.0));
        assertEquals(2, CombatLatency.aimLeadTicks(9, 10.0));
    }
}
