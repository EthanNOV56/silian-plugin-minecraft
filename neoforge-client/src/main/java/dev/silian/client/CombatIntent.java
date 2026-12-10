package dev.silian.client;

/**
 * Pure combat intent produced by {@link CombatThreatArbiter}. Lower
 * {@code priority} means more urgent. The reason is a short deterministic
 * explanation, never a rendered status string or a world object.
 */
record CombatIntent(
        Kind kind,
        int priority,
        String reason) {

    enum Kind {
        PARRY,
        SHIELD,
        KITE,
        ATTACK,
        APPROACH,
        SPRINT,
        SWITCH_AXE
    }

    CombatIntent {
        reason = reason == null ? "" : reason;
    }
}
