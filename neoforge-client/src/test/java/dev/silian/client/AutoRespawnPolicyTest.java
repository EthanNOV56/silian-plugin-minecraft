package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class AutoRespawnPolicyTest {
    @Test
    void requestsOnlyWhileDeadOrOnDeathScreen() {
        assertTrue(AutoRespawnPolicy.shouldRequest(true, true, true, false, 0));
        assertTrue(AutoRespawnPolicy.shouldRequest(true, true, false, true, 0));
        assertFalse(AutoRespawnPolicy.shouldRequest(true, true, false, false, 0));
    }

    @Test
    void cooldownAndConfigGateTheRequest() {
        assertFalse(AutoRespawnPolicy.shouldRequest(true, true, true, true, 1));
        assertFalse(AutoRespawnPolicy.shouldRequest(true, false, true, true, 0));
        assertFalse(AutoRespawnPolicy.shouldRequest(false, true, true, true, 0));
    }
}
