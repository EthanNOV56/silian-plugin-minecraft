package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Pure regression for the duel line geometry. The PvE arena creeper-line
 * scenarios were removed with the PvE formation/containment path: PvE is now
 * owned by the shared policy kernel and never runs the duel line policy.
 */
final class CombatCreeperLineDiagnosisTest {
    @Test
    void legalCreeperZombiePlayerScreenHasTheRequiredAngle() {
        CombatFormation.Decision decision = CombatFormation.select(
                null, 0.0, 6.0, 0.0, 4.0, 0.0F, 2.8, false, true, true, true);
        assertEquals(CombatFormation.Mode.SCREEN, decision.mode());
        assertEquals(CombatFormation.Order.SKELETON_ZOMBIE_PLAYER, decision.order());
        assertTrue(decision.legal());
        assertTrue(decision.aligned());
        assertEquals(0.0, decision.angleDegrees(), 1.0E-6);
    }
}
