package dev.silian.client;

import java.util.List;

/** Pure opt-in ambient PvE gate/selection. */
final class AutoPvePolicy {
    private AutoPvePolicy() {}

    static boolean canStart(
            boolean enabled,
            boolean autoPve,
            boolean combatIdle,
            boolean actionBusy,
            boolean screenOpen,
            boolean paused,
            boolean dead,
            boolean creative,
            boolean spectator,
            int cooldownTicks,
            boolean playerThreat,
            boolean scanReady) {
        return enabled
                && autoPve
                && combatIdle
                && !actionBusy
                && !screenOpen
                && !paused
                && !dead
                && !creative
                && !spectator
                && cooldownTicks <= 0
                && !playerThreat
                && scanReady;
    }

    static CombatTarget selectHostile(List<CombatTarget> targets, int radius) {
        if (targets == null || targets.isEmpty()) {
            return null;
        }
        CombatTarget best = null;
        for (CombatTarget target : targets) {
            if (target == null
                    || !target.alive()
                    || target.player()
                    || !target.monster()
                    || target.distance() > radius) {
                continue;
            }
            if (best == null || target.distance() < best.distance()) {
                best = target;
            }
        }
        return best;
    }
}
