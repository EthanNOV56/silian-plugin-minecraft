package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class CombatStatsTest {
    @Test
    void emptyStatsSerializesEveryNullSafeKey() {
        JsonObject json = CombatStats.empty().toJson();
        assertEquals(
                java.util.Set.of(
                        "kills_by_type",
                        "attacks",
                        "attacks_received",
                        "hits_taken",
                        "blocked_hits",
                        "shield_ticks",
                        "shield_guards",
                        "safe_window_ticks",
                        "creeper_explosions",
                        "explosion_hits",
                        "explosions_with_shield",
                        "last_kill_ms",
                        "ranged_shots",
                        "arrows_used",
                        "damage_dealt",
                        "axe_hits",
                        "shield_breaks",
                        "style_switches"),
                json.keySet());
        assertTrue(json.getAsJsonObject("kills_by_type").isEmpty());
        assertEquals(0, json.get("attacks").getAsInt());
        assertEquals(0, json.get("attacks_received").getAsInt());
        assertEquals(0, json.get("hits_taken").getAsInt());
        assertEquals(0, json.get("blocked_hits").getAsInt());
        assertEquals(0, json.get("shield_ticks").getAsInt());
        assertEquals(0, json.get("shield_guards").getAsInt());
        assertEquals(0, json.get("safe_window_ticks").getAsInt());
        assertEquals(0, json.get("creeper_explosions").getAsInt());
        assertEquals(0, json.get("explosion_hits").getAsInt());
        assertEquals(0, json.get("explosions_with_shield").getAsInt());
        assertTrue(json.get("last_kill_ms").isJsonNull());
        assertEquals(0, json.get("ranged_shots").getAsInt());
        assertEquals(0, json.get("arrows_used").getAsInt());
        assertEquals(0.0, json.get("damage_dealt").getAsDouble(), 1.0E-9);
        assertEquals(0, json.get("axe_hits").getAsInt());
        assertEquals(0, json.get("shield_breaks").getAsInt());
        assertEquals(0, json.get("style_switches").getAsInt());
    }

    @Test
    void orderedKillMapAndLastKillAreSerialized() {
        Map<String, Integer> kills = new LinkedHashMap<>();
        kills.put("minecraft:zombie", 2);
        kills.put("minecraft:cow", 1);
        CombatStats stats = new CombatStats(kills, 4, 5, 3, 2, 42, 7, 38, 1, 1, 1, 5234L);
        JsonObject json = stats.toJson();
        JsonObject types = json.getAsJsonObject("kills_by_type");
        assertEquals(2, types.get("minecraft:zombie").getAsInt());
        assertEquals(1, types.get("minecraft:cow").getAsInt());
        assertEquals(java.util.List.of("minecraft:zombie", "minecraft:cow"),
                new java.util.ArrayList<>(types.keySet()));
        assertEquals(4, json.get("attacks").getAsInt());
        assertEquals(5, json.get("attacks_received").getAsInt());
        assertEquals(3, json.get("hits_taken").getAsInt());
        assertEquals(2, json.get("blocked_hits").getAsInt());
        assertEquals(42, json.get("shield_ticks").getAsInt());
        assertEquals(7, json.get("shield_guards").getAsInt());
        assertEquals(38, json.get("safe_window_ticks").getAsInt());
        assertEquals(1, json.get("creeper_explosions").getAsInt());
        assertEquals(1, json.get("explosion_hits").getAsInt());
        assertEquals(1, json.get("explosions_with_shield").getAsInt());
        assertEquals(5234L, json.get("last_kill_ms").getAsLong());
        assertEquals(0, json.get("ranged_shots").getAsInt());
        assertEquals(0, json.get("arrows_used").getAsInt());
        assertEquals(0.0, json.get("damage_dealt").getAsDouble(), 1.0E-9);
        assertEquals(0, json.get("axe_hits").getAsInt());
        assertEquals(0, json.get("shield_breaks").getAsInt());
        assertEquals(0, json.get("style_switches").getAsInt());
    }

    @Test
    void rangedAndAxeTelemetrySerializes() {
        CombatStats stats = new CombatStats(
                Map.of(),
                1,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                0,
                null,
                3,
                3,
                12.5,
                2,
                1,
                4);
        JsonObject json = stats.toJson();
        assertEquals(3, json.get("ranged_shots").getAsInt());
        assertEquals(3, json.get("arrows_used").getAsInt());
        assertEquals(12.5, json.get("damage_dealt").getAsDouble(), 1.0E-9);
        assertEquals(2, json.get("axe_hits").getAsInt());
        assertEquals(1, json.get("shield_breaks").getAsInt());
        assertEquals(4, json.get("style_switches").getAsInt());
    }

    @Test
    void killTypeMapIsCappedAtSixteenKeys() {
        Map<String, Integer> kills = new LinkedHashMap<>();
        for (int index = 0; index < 20; index++) {
            kills.put("minecraft:type_" + index, 1);
        }
        CombatStats stats = new CombatStats(kills, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, null);
        assertEquals(CombatStats.MAX_KILL_TYPES, stats.killsByType().size());
        assertTrue(stats.killsByType().containsKey("minecraft:type_15"));
        assertFalse(stats.killsByType().containsKey("minecraft:type_16"));
    }

    @Test
    void defensiveCopyIgnoresNullAndNonPositiveEntries() {
        Map<String, Integer> kills = new LinkedHashMap<>();
        kills.put(null, 2);
        kills.put("", 2);
        kills.put("minecraft:zombie", 0);
        kills.put("minecraft:cow", 1);
        CombatStats stats = new CombatStats(kills, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, null);
        assertEquals(Map.of("minecraft:cow", 1), stats.killsByType());
        assertNull(stats.lastKillMs());
    }
}
