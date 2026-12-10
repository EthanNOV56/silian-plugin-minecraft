package dev.silian.client;

/** Pure gate for out-of-combat/safe-window auto eating. */
final class AutoEatPolicy {
    private AutoEatPolicy() {}

    static boolean shouldStart(
            boolean enabled,
            boolean autoEat,
            int food,
            boolean combatSafe,
            boolean actionBusy,
            boolean screenOpen,
            boolean paused,
            boolean dead,
            boolean creative,
            boolean spectator,
            boolean incomingProjectile) {
        return shouldStart(
                enabled,
                autoEat,
                food,
                combatSafe,
                actionBusy,
                screenOpen,
                paused,
                dead,
                creative,
                spectator,
                incomingProjectile,
                false);
    }

    /**
     * Combat right-click ownership (held shield, live bow/crossbow draw or an
     * unrelated item use) is a deferral, not a failed eat. The caller retries
     * after a short gap instead of surfacing {@code item_use_busy}.
     */
    static boolean shouldStart(
            boolean enabled,
            boolean autoEat,
            int food,
            boolean combatSafe,
            boolean actionBusy,
            boolean screenOpen,
            boolean paused,
            boolean dead,
            boolean creative,
            boolean spectator,
            boolean incomingProjectile,
            boolean combatUseBusy) {
        return enabled
                && autoEat
                && food < 20
                && combatSafe
                && !actionBusy
                && !screenOpen
                && !paused
                && !dead
                && !creative
                && !spectator
                && !incomingProjectile
                && !combatUseBusy;
    }
}
