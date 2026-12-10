package dev.silian.client;

import java.util.UUID;

/**
 * One-shot guard for the death notification used by L1/L0. A null killer never
 * publishes; a death publishes at most once until {@link #reset()} is called on
 * respawn/login/return-to-alive. Kept pure so the death-path guard is testable
 * without a Minecraft client.
 */
final class DeathEventGate {
    private boolean published;

    boolean shouldPublish(UUID killer) {
        if (killer == null || published) {
            return false;
        }
        published = true;
        return true;
    }

    void reset() {
        published = false;
    }

    boolean published() {
        return published;
    }
}
