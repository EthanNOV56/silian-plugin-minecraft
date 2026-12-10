package dev.silian.client;

import com.google.gson.JsonObject;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Benchmark counters exposed under {@code attack.stats}. The type map is
 * ordered and capped at {@link #MAX_KILL_TYPES} keys; only entity type ids and
 * numbers are present, never coordinates, UUIDs, player names or entity ids.
 *
 * <p>{@code lastKillMs} is null until the session records a normal kill (a
 * creeper explosion is not a kill). {@code attacks} counts every successful
 * {@code body.attack} call (one per swing, any target type); an attack that
 * throws or a vanished target is not counted. {@code attacksReceived} counts
 * observed opponent attack attempts on the same target: a ranged
 * drawing -> not-drawing edge (a released shot; a cancelled draw is
 * indistinguishable) and a melee swinging false -> true edge. It is a client
 * tick approximation, includes blocked/parried/missed attacks and requires no
 * damage. {@code hitsTaken} is the separate rising-edge count of
 * {@code Player.hurtTime} (a fully absorbed damage-0 hit still counts), while
 * {@code blockedHits} is the approximate subset where the player was blocking
 * on that same tick. {@code shieldTicks} counts every session tick with
 * {@code isBlocking()}; {@code shieldGuards} counts observed incoming
 * shot/swing attempts while the player was blocking or using the shield
 * (a client-side coverage approximation, not a server block event);
 * {@code safeWindowTicks} counts fighting ticks inside the post-shot ranged
 * safe window. {@code explosionHits} counts creeper explosions whose last
 * known target distance was inside the blast radius plus
 * {@code PLAYER_HITBOX_MARGIN}; it is a geometric approximation, independent of
 * health, resistance or damage packets. {@code explosionsWithShield} remains
 * the separate blocking subset of explosions. {@code rangedShots} counts every
 * bow/crossbow release, including a pre-charged crossbow quick shot;
 * {@code arrowsUsed} counts inventory arrow consumption (bow release or
 * crossbow reload release), so a charged crossbow opener increments only
 * {@code rangedShots}. {@code damageDealt} accumulates
 * positive target-health drops for the current entity, {@code axeHits} counts
 * axe swings that landed, {@code shieldBreaks} counts axe hits followed by a
 * blocking end within ten ticks, and {@code styleSwitches} counts melee/ranged/
 * axe policy transitions.
 */
public record CombatStats(
        Map<String, Integer> killsByType,
        int attacks,
        int attacksReceived,
        int hitsTaken,
        int blockedHits,
        int shieldTicks,
        int shieldGuards,
        int safeWindowTicks,
        int creeperExplosions,
        int explosionHits,
        int explosionsWithShield,
        Long lastKillMs,
        int rangedShots,
        int arrowsUsed,
        double damageDealt,
        int axeHits,
        int shieldBreaks,
        int styleSwitches) {
    static final int MAX_KILL_TYPES = 16;

    /** Shape before ranged/axe telemetry was added. */
    public CombatStats(
            Map<String, Integer> killsByType,
            int attacks,
            int attacksReceived,
            int hitsTaken,
            int blockedHits,
            int shieldTicks,
            int shieldGuards,
            int safeWindowTicks,
            int creeperExplosions,
            int explosionHits,
            int explosionsWithShield,
            Long lastKillMs) {
        this(
                killsByType,
                attacks,
                attacksReceived,
                hitsTaken,
                blockedHits,
                shieldTicks,
                shieldGuards,
                safeWindowTicks,
                creeperExplosions,
                explosionHits,
                explosionsWithShield,
                lastKillMs,
                0,
                0,
                0.0,
                0,
                0,
                0);
    }

    public CombatStats {
        Map<String, Integer> ordered = new LinkedHashMap<>();
        if (killsByType != null) {
            for (Map.Entry<String, Integer> entry : killsByType.entrySet()) {
                if (entry == null
                        || entry.getKey() == null
                        || entry.getKey().isBlank()
                        || entry.getValue() == null
                        || entry.getValue() <= 0) {
                    continue;
                }
                if (ordered.size() >= MAX_KILL_TYPES) {
                    break;
                }
                ordered.put(entry.getKey(), entry.getValue());
            }
        }
        killsByType = Collections.unmodifiableMap(ordered);
    }

    static CombatStats empty() {
        return new CombatStats(Map.of(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, null, 0, 0, 0.0, 0, 0, 0);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        JsonObject types = new JsonObject();
        for (Map.Entry<String, Integer> entry : killsByType.entrySet()) {
            types.addProperty(entry.getKey(), entry.getValue());
        }
        json.add("kills_by_type", types);
        json.addProperty("attacks", attacks);
        json.addProperty("attacks_received", attacksReceived);
        json.addProperty("hits_taken", hitsTaken);
        json.addProperty("blocked_hits", blockedHits);
        json.addProperty("shield_ticks", shieldTicks);
        json.addProperty("shield_guards", shieldGuards);
        json.addProperty("safe_window_ticks", safeWindowTicks);
        json.addProperty("creeper_explosions", creeperExplosions);
        json.addProperty("explosion_hits", explosionHits);
        json.addProperty("explosions_with_shield", explosionsWithShield);
        json.addProperty("last_kill_ms", lastKillMs);
        json.addProperty("ranged_shots", rangedShots);
        json.addProperty("arrows_used", arrowsUsed);
        json.addProperty("damage_dealt", damageDealt);
        json.addProperty("axe_hits", axeHits);
        json.addProperty("shield_breaks", shieldBreaks);
        json.addProperty("style_switches", styleSwitches);
        return json;
    }
}
