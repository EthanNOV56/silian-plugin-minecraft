package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class AutoShieldPolicyTest {
    @Test
    void incomingProjectileWithOffhandShieldStartsWhenIdle() {
        assertTrue(policy(true, true, true, false));
    }

    @Test
    void missingShieldOrIncomingProjectileSkips() {
        assertFalse(policy(true, false, true, false));
        assertFalse(policy(false, true, true, false));
    }

    @Test
    void activeCombatScreenPauseDeathAndBusySkip() {
        assertFalse(policy(true, true, false, false));
        assertFalse(policy(true, true, true, true));
        assertFalse(policy(true, true, true, false, true));
    }

    private static boolean policy(
            boolean incoming, boolean combatIdle, boolean offhand, boolean busy) {
        return AutoShieldPolicy.canDefend(
                incoming,
                combatIdle,
                false,
                false,
                false,
                false,
                false,
                busy,
                true,
                true,
                offhand,
                false);
    }

    private static boolean policy(
            boolean incoming,
            boolean combatIdle,
            boolean offhand,
            boolean busy,
            boolean dead) {
        return AutoShieldPolicy.canDefend(
                incoming,
                combatIdle,
                false,
                false,
                dead,
                false,
                false,
                busy,
                true,
                true,
                offhand,
                false);
    }
}
