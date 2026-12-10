package dev.silian.client;

import java.util.Set;
import java.util.UUID;

/**
 * Single assembly point for {@link AutoRetaliatePolicy.Observation}. Keeping
 * the config mapping here prevents a call site from silently dropping a safety
 * field (the live bug was {@code auto_retaliate_allowlist_only} hard-coded to
 * false in both auto-duel paths).
 */
final class AutoRetaliateGate {

    private AutoRetaliateGate() {}

    @SuppressWarnings("checkstyle:ParameterNumber")
    static AutoRetaliatePolicy.Observation observation(
            CombatConfig config,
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
        return new AutoRetaliatePolicy.Observation(
                config.enabled(),
                config.autoRetaliate(),
                config.autoRetaliateAllowlistOnly(),
                Set.copyOf(config.duelAllowlist()),
                combatIdle,
                actionBusy,
                screenOpen,
                paused,
                dead,
                creative,
                spectator,
                attacker,
                hurtChanged,
                attackObserved,
                cooldownTicks);
    }
}
