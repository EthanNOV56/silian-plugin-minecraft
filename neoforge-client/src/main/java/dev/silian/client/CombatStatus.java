package dev.silian.client;

import com.google.gson.JsonObject;

/**
 * Read-only status of the L2 tick combat session. The shape is frozen by the
 * fight contract: the L1 driver classifies on {@code state}/{@code stop_reason}
 * and must never receive a world coordinate, a UUID, a player name or an entity
 * id. {@code target_type} is the only target fact exposed and it is an entity
 * type id such as {@code minecraft:zombie}; {@code stats} carries aggregate
 * counters only; {@code style} is the active melee/ranged/axe policy and idle
 * sessions report {@code auto}. {@code outputMode} is the additive concrete
 * modality id (one of the six {@link CombatOutputMode} modes); an idle session
 * reports {@code auto} and a starting session may already report the requested
 * or derived mode.
 */
public record CombatStatus(
        String state,
        String mode,
        String targetType,
        int targets,
        int kills,
        double damageTaken,
        double health,
        boolean shieldReady,
        String weapon,
        String stopReason,
        String error,
        String targetProfile,
        CombatStats stats,
        String style,
        String outputMode,
        /** True when this request attached to an already-running duel. */
        boolean attached,
        /** api | auto_retaliate; null for idle/legacy status. */
        String duelSource) {
    public static final String IDLE = "idle";
    public static final String STARTING = "starting";
    public static final String FIGHTING = "fighting";
    public static final String RETREATING = "retreating";
    public static final String DONE = "done";
    public static final String FAILED = "failed";
    public static final String CANCELLED = "cancelled";

    public CombatStatus {
        if (stats == null) {
            stats = CombatStats.empty();
        }
        if (outputMode == null) {
            outputMode = CombatOutputMode.AUTO_ID;
        }
    }

    /** Shape before the additive attach/source fields were exposed. */
    public CombatStatus(
            String state,
            String mode,
            String targetType,
            int targets,
            int kills,
            double damageTaken,
            double health,
            boolean shieldReady,
            String weapon,
            String stopReason,
            String error,
            String targetProfile,
            CombatStats stats,
            String style,
            String outputMode) {
        this(state, mode, targetType, targets, kills, damageTaken, health, shieldReady,
                weapon, stopReason, error, targetProfile, stats, style, outputMode,
                false, null);
    }

    /** Shape before the additive output_mode field was exposed. */
    public CombatStatus(
            String state,
            String mode,
            String targetType,
            int targets,
            int kills,
            double damageTaken,
            double health,
            boolean shieldReady,
            String weapon,
            String stopReason,
            String error,
            String targetProfile,
            CombatStats stats,
            String style) {
        this(
                state,
                mode,
                targetType,
                targets,
                kills,
                damageTaken,
                health,
                shieldReady,
                weapon,
                stopReason,
                error,
                targetProfile,
                stats,
                style,
                CombatOutputMode.AUTO_ID);
    }

    /** Historical eleven-field shape: no session profile and empty stats. */
    public CombatStatus(
            String state,
            String mode,
            String targetType,
            int targets,
            int kills,
            double damageTaken,
            double health,
            boolean shieldReady,
            String weapon,
            String stopReason,
            String error) {
        this(
                state,
                mode,
                targetType,
                targets,
                kills,
                damageTaken,
                health,
                shieldReady,
                weapon,
                stopReason,
                error,
                null,
                CombatStats.empty(),
                null,
                CombatOutputMode.AUTO_ID);
    }

    /** Shape before the active style was exposed. */
    public CombatStatus(
            String state,
            String mode,
            String targetType,
            int targets,
            int kills,
            double damageTaken,
            double health,
            boolean shieldReady,
            String weapon,
            String stopReason,
            String error,
            String targetProfile,
            CombatStats stats) {
        this(
                state,
                mode,
                targetType,
                targets,
                kills,
                damageTaken,
                health,
                shieldReady,
                weapon,
                stopReason,
                error,
                targetProfile,
                stats,
                null,
                CombatOutputMode.AUTO_ID);
    }

    static CombatStatus idle() {
        return new CombatStatus(
                IDLE, null, null, 0, 0, 0.0, 20.0, false, null, null, null, null,
                CombatStats.empty(), CombatSpec.STYLE_AUTO, CombatOutputMode.AUTO_ID);
    }

    /** Historical starting fixture: hostile profile, no explicit stats. */
    static CombatStatus starting(String mode, String weapon, double health) {
        return starting(mode, CombatTargetProfile.HOSTILE.id(), weapon, health);
    }

    static CombatStatus starting(
            String mode, String targetProfile, String weapon, double health) {
        return new CombatStatus(
                STARTING,
                mode,
                null,
                0,
                0,
                0.0,
                health,
                false,
                weapon,
                null,
                null,
                targetProfile,
                CombatStats.empty(),
                CombatSpec.STYLE_AUTO,
                CombatOutputMode.AUTO_ID);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("state", state);
        json.addProperty("mode", mode);
        json.addProperty("target_type", targetType);
        json.addProperty("targets", targets);
        json.addProperty("kills", kills);
        json.addProperty("damage_taken", damageTaken);
        json.addProperty("health", health);
        json.addProperty("shield_ready", shieldReady);
        json.addProperty("weapon", weapon);
        json.addProperty("stop_reason", stopReason);
        json.addProperty("error", error);
        json.addProperty("target_profile", targetProfile);
        json.addProperty("style", style);
        json.addProperty("output_mode", outputMode);
        json.addProperty("attached", attached);
        json.addProperty("duel_source", duelSource);
        json.add("stats", stats.toJson());
        return json;
    }

    @Override
    public String toString() {
        return "CombatStatus[state=" + state
                + ", mode=" + mode
                + ", targetType=" + targetType
                + ", targets=" + targets
                + ", kills=" + kills
                + ", damageTaken=" + damageTaken
                + ", health=" + health
                + ", shieldReady=" + shieldReady
                + ", weapon=" + weapon
                + ", stopReason=" + stopReason
                + ", error=" + error
                + ", targetProfile=" + targetProfile
                + ", stats=" + stats
                + ", style=" + style
                + ", outputMode=" + outputMode
                + ", attached=" + attached
                + ", duelSource=" + duelSource
                + "]";
    }
}
