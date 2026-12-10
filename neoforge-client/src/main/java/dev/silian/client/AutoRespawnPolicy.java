package dev.silian.client;

/** Pure auto-respawn gate; the body owns the actual packet. */
final class AutoRespawnPolicy {
    static final int COOLDOWN_TICKS = 40;

    private AutoRespawnPolicy() {}

    static boolean shouldRequest(
            boolean enabled, boolean autoRespawn, boolean dead, boolean deathScreen, int cooldownTicks) {
        return enabled
                && autoRespawn
                && (dead || deathScreen)
                && cooldownTicks <= 0;
    }
}
