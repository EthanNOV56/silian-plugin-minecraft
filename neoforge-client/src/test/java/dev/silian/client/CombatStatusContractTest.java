package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Locks the frozen combat state vocabulary and status JSON keys shared with the
 * L1 fight driver. Reflection also rejects an accidentally added state.
 */
final class CombatStatusContractTest {
    private static final Set<String> CANONICAL_STATES = Set.of(
            "idle",
            "starting",
            "fighting",
            "retreating",
            "done",
            "failed",
            "cancelled");
    private static final Set<String> JSON_FIELDS = Set.of(
            "state",
            "mode",
            "target_type",
            "targets",
            "kills",
            "damage_taken",
            "health",
            "shield_ready",
            "weapon",
            "stop_reason",
            "error",
            "target_profile",
            "stats",
            "style",
            "output_mode",
            "attached",
            "duel_source");
    private static final Set<String> STATS_FIELDS = Set.of(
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
            "style_switches");

    @Test
    void canonicalStateSetMatchesTheFightContract() {
        Set<String> declared = Set.of(
                CombatStatus.IDLE,
                CombatStatus.STARTING,
                CombatStatus.FIGHTING,
                CombatStatus.RETREATING,
                CombatStatus.DONE,
                CombatStatus.FAILED,
                CombatStatus.CANCELLED);
        assertEquals(7, declared.size(), "CombatStatus must declare exactly seven states");
        assertEquals(CANONICAL_STATES, declared);
    }

    @Test
    void noUnlistedStateConstantsAreAdded() throws Exception {
        Set<String> declared = new HashSet<>();
        for (Field field : CombatStatus.class.getDeclaredFields()) {
            int modifiers = field.getModifiers();
            if (Modifier.isPublic(modifiers)
                    && Modifier.isStatic(modifiers)
                    && Modifier.isFinal(modifiers)
                    && field.getType() == String.class
                    && !field.isSynthetic()) {
                declared.add((String) field.get(null));
            }
        }
        assertEquals(CANONICAL_STATES, declared);
    }

    @Test
    void statusJsonHasExactlyTheContractFields() {
        CombatStatus status = new CombatStatus(
                CombatStatus.FIGHTING,
                "pve",
                "minecraft:zombie",
                2,
                3,
                4.5,
                12.0,
                true,
                "minecraft:iron_sword",
                null,
                null,
                "hostile",
                CombatStats.empty());
        JsonObject json = status.toJson();
        assertEquals(JSON_FIELDS, json.keySet());
        assertEquals("fighting", json.get("state").getAsString());
        assertEquals("pve", json.get("mode").getAsString());
        assertEquals("minecraft:zombie", json.get("target_type").getAsString());
        assertEquals(2, json.get("targets").getAsInt());
        assertEquals(3, json.get("kills").getAsInt());
        assertEquals(4.5, json.get("damage_taken").getAsDouble(), 1.0E-9);
        assertEquals(12.0, json.get("health").getAsDouble(), 1.0E-9);
        assertTrue(json.get("shield_ready").getAsBoolean());
        assertEquals("minecraft:iron_sword", json.get("weapon").getAsString());
        assertTrue(json.get("stop_reason").isJsonNull());
        assertTrue(json.get("error").isJsonNull());
        assertEquals("hostile", json.get("target_profile").getAsString());
        assertTrue(json.get("style").isJsonNull());
        assertEquals("auto", json.get("output_mode").getAsString());
        assertEquals(STATS_FIELDS, json.getAsJsonObject("stats").keySet());
    }

    @Test
    void statusNeverExposesCoordinatesUuidsOrEntityIds() {
        CombatStatus status = new CombatStatus(
                CombatStatus.DONE,
                "duel",
                "minecraft:player",
                1,
                1,
                0.0,
                20.0,
                false,
                "minecraft:diamond_sword",
                "low_health",
                null,
                "hostile",
                CombatStats.empty());
        JsonObject json = status.toJson();
        for (String forbidden : Set.of(
                "x", "y", "z", "uuid", "entity_id", "entityId", "player", "opponent", "position")) {
            assertFalse(json.has(forbidden), "status must not expose " + forbidden);
        }
        String text = status.toString();
        assertFalse(text.contains(String.valueOf(CombatFixtures.PLAYER_UUID)));
        assertFalse(text.contains("entityId"));
    }

    @Test
    void idleStatusIsSafeAndNeutral() {
        CombatStatus idle = CombatStatus.idle();
        assertEquals(CombatStatus.IDLE, idle.state());
        assertNull(idle.mode());
        assertNull(idle.targetType());
        assertEquals(0, idle.targets());
        assertEquals(0, idle.kills());
        assertEquals(0.0, idle.damageTaken(), 1.0E-9);
        assertEquals(20.0, idle.health(), 1.0E-9);
        assertFalse(idle.shieldReady());
        assertNull(idle.stopReason());
        assertNull(idle.error());
        assertNull(idle.targetProfile());
        assertEquals(CombatStats.empty(), idle.stats());
        assertEquals(CombatOutputMode.AUTO_ID, idle.outputMode());
    }

    @Test
    void activeStatusExposesTheConcreteOutputMode() {
        CombatStatus status = new CombatStatus(
                CombatStatus.FIGHTING,
                "pve",
                "minecraft:zombie",
                1,
                0,
                0.0,
                20.0,
                false,
                "minecraft:iron_sword",
                null,
                null,
                "hostile",
                CombatStats.empty(),
                CombatSpec.STYLE_MELEE,
                CombatOutputMode.MELEE_SHIELD.id());
        JsonObject json = status.toJson();
        assertEquals("melee_shield", json.get("output_mode").getAsString());
        assertEquals("melee", json.get("style").getAsString());
    }

    @Test
    void everyCanonicalStateSerializes() {
        for (String state : CANONICAL_STATES) {
            CombatStatus status = new CombatStatus(
                    state,
                    "pve",
                    null,
                    0,
                    0,
                    0.0,
                    20.0,
                    false,
                    null,
                    null,
                    null,
                    "hostile",
                    CombatStats.empty());
            assertEquals(state, status.toJson().get("state").getAsString());
        }
    }
}
