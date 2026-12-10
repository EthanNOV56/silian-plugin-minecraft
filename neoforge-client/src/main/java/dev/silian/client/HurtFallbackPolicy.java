package dev.silian.client;

/** The nearest-player fallback is allowed only for a player damage source. */
final class HurtFallbackPolicy {
    private HurtFallbackPolicy() {}

    static boolean canUseNearestPlayer(boolean hurtChanged, boolean lastDamageFromPlayer) {
        return hurtChanged && lastDamageFromPlayer;
    }
}
