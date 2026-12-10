package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

final class DeathEventGateTest {
    @Test
    void nullKillerNeverPublishesAndDeathPublishesOnceUntilReset() {
        DeathEventGate gate = new DeathEventGate();
        UUID killer = UUID.randomUUID();

        assertFalse(gate.shouldPublish(null));
        assertFalse(gate.published());
        assertTrue(gate.shouldPublish(killer));
        assertTrue(gate.published());
        assertFalse(gate.shouldPublish(killer));

        gate.reset();
        assertFalse(gate.published());
        assertTrue(gate.shouldPublish(killer));
    }
}
