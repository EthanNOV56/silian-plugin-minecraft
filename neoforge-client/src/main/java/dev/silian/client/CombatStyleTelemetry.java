package dev.silian.client;

import com.google.gson.JsonObject;

/** Local-only style/weapon/draw telemetry. It must never affect control. */
@FunctionalInterface
interface CombatStyleTelemetry {
    CombatStyleTelemetry NONE = event -> {};

    void record(Event event);

    enum Reason {
        REQUESTED("requested"),
        CLOSE_GUARD("close_guard"),
        NO_AMMO("no_ammo"),
        NO_RANGED("no_ranged"),
        TARGET_SWITCH("target_switch"),
        CREEPER_DANGER("creeper_danger"),
        SHIELD("shield"),
        BUDGET("budget"),
        BLOCKED_RETREAT("blocked_retreat"),
        OTHER("other");

        private final String wire;

        Reason(String wire) {
            this.wire = wire;
        }

        String wire() {
            return wire;
        }
    }

    record Event(
            String kind,
            Reason reason,
            int tick,
            String oldStyle,
            String newStyle,
            String oldWeapon,
            String newWeapon,
            String targetType,
            int distance,
            double targetSpeed,
            int ammoRemaining,
            double distanceExact,
            double closingSpeed,
            int drawTicks,
            String rangedChoice,
            double retreatSpeed,
            boolean hasRanged,
            boolean usingItem,
            boolean shieldRequested,
            boolean creeperDanger,
            int drawBlockedCount,
            String fallbackReason,
            /** Look suggestion only; never a server hit condition. */
            boolean aimReady,
            /** P0 gate token: allow/TARGET/NAV/LOS/REACH/... or idle. */
            String attackGate,
            /** Same as attackGate when denied, null when allowed. */
            String denyReason,
            /** Why the most recent style switch happened. */
            String styleSwitchReason,
            /** Last explicit ranged-draw cancel token, or null. */
            String drawCancelReason,
            /** Measured client tick rate and gap; null-safe integers. */
            int tps,
            int tickGapMs) {
        JsonObject toJson() {
            JsonObject details = new JsonObject();
            details.addProperty("kind", kind);
            details.addProperty("reason", reason == null ? Reason.OTHER.wire() : reason.wire());
            details.addProperty("tick", tick);
            details.addProperty("old_style", oldStyle);
            details.addProperty("new_style", newStyle);
            details.addProperty("old_weapon", oldWeapon);
            details.addProperty("new_weapon", newWeapon);
            details.addProperty("target_type", targetType);
            details.addProperty("distance", distance);
            details.addProperty("target_speed", targetSpeed);
            details.addProperty("ammo_remaining", ammoRemaining);
            details.addProperty("distance_exact", distanceExact);
            details.addProperty("closing_speed", closingSpeed);
            details.addProperty("draw_ticks", drawTicks);
            details.addProperty("ranged_choice", rangedChoice);
            details.addProperty("retreat_speed", retreatSpeed);
            details.addProperty("has_ranged", hasRanged);
            details.addProperty("using_item", usingItem);
            details.addProperty("shield_requested", shieldRequested);
            details.addProperty("creeper_danger", creeperDanger);
            details.addProperty("draw_blocked_count", drawBlockedCount);
            details.addProperty("fallback_reason", fallbackReason);
            details.addProperty("aim_ready", aimReady);
            details.addProperty("attack_gate", attackGate);
            details.addProperty("deny_reason", denyReason);
            details.addProperty("style_switch_reason", styleSwitchReason);
            details.addProperty("draw_cancel_reason", drawCancelReason);
            details.addProperty("tps", tps);
            details.addProperty("tick_gap_ms", tickGapMs);
            return details;
        }
    }
}
