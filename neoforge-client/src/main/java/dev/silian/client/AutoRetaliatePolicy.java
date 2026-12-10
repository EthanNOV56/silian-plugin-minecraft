package dev.silian.client;

import java.util.Set;
import java.util.UUID;

/**
 * Pure gate for idle PvP auto-retaliation. The caller supplies the already
 * sampled world/action facts, attacker UUID and hurt edge; this class only
 * decides whether temporary aggro may act. The tracker then chooses the
 * immediate counter-attack or the second-hit duel. It never reads files,
 * starts a session or logs.
 */
final class AutoRetaliatePolicy {
    private AutoRetaliatePolicy() {}

    record Observation(
            boolean enabled,
            boolean autoRetaliate,
            boolean allowlistOnly,
            Set<UUID> allowlist,
            boolean combatIdle,
            boolean actionBusy,
            boolean screenOpen,
            boolean paused,
            boolean dead,
            boolean creative,
            boolean spectator,
            UUID attacker,
            boolean hurtChanged,
            boolean attackObserved,
            int cooldownTicks) {
        Observation {
            allowlist = allowlist == null ? Set.of() : Set.copyOf(allowlist);
        }
    }

    static boolean shouldStart(Observation observation) {
        if (observation == null
                || !observation.enabled()
                || !observation.autoRetaliate()
                || !observation.combatIdle()
                || observation.actionBusy()
                || observation.screenOpen()
                || observation.paused()
                || observation.dead()
                || observation.creative()
                || observation.spectator()
                || observation.attacker() == null
                || (!observation.hurtChanged() && !observation.attackObserved())
                || observation.cooldownTicks() > 0) {
            return false;
        }
        return !observation.allowlistOnly()
                || observation.allowlist().contains(observation.attacker());
    }
}
