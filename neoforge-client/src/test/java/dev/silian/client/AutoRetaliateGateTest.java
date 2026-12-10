package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Config-to-observation wiring for auto retaliation safety fields. */
final class AutoRetaliateGateTest {

    private static final UUID ATTACKER =
            UUID.fromString("33333333-3333-3333-3333-333333333333");

    private static AutoRetaliatePolicy.Observation observation(boolean allowlistOnly) {
        CombatConfig config = new CombatConfig(
                true, List.of(), false, true, allowlistOnly);
        return AutoRetaliateGate.observation(
                config,
                true,
                false,
                false,
                false,
                false,
                false,
                false,
                ATTACKER,
                true,
                true,
                0);
    }

    @Test
    void allowlistOnlyRejectsAnUnlistedAttacker() {
        assertFalse(AutoRetaliatePolicy.shouldStart(observation(true)));
    }

    @Test
    void allowlistOnlyFalseStillStartsForAnUnlistedAttacker() {
        assertTrue(AutoRetaliatePolicy.shouldStart(observation(false)));
    }
}
