package dev.silian.client;

/** Pure idle reaction-shield gate. */
final class AutoShieldPolicy {
    private AutoShieldPolicy() {}

    static boolean canDefend(
            boolean incomingProjectile,
            boolean combatIdle,
            boolean screenOpen,
            boolean paused,
            boolean dead,
            boolean creative,
            boolean spectator,
            boolean actionBusy,
            boolean enabled,
            boolean autoRetaliate,
            boolean offhandShield,
            boolean alreadyDone) {
        return incomingProjectile
                && combatIdle
                && !screenOpen
                && !paused
                && !dead
                && !creative
                && !spectator
                && !actionBusy
                && enabled
                && autoRetaliate
                && offhandShield
                && !alreadyDone;
    }
}
