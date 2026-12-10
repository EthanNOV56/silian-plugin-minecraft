package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Locks the navigation state vocabulary shared with the Python L1 parser and state
 * classifier. Direct references catch renames/value changes; the reflection test also
 * catches an added constant that was not added to the contract.
 */
final class NavigationStatusContractTest {
    private static final Set<String> CANONICAL_STATES = Set.of(
            "idle",
            "planning",
            "navigating",
            "arrived",
            "landmark_not_found",
            "target_unreachable",
            "no_path",
            "dangerous_terrain",
            "stuck",
            "off_path",
            "timeout",
            "target_lost",
            "cancelled",
            "disconnected",
            "unsupported_state");

    @Test
    void canonicalStateSetMatchesPythonContract() {
        Set<String> declaredStates = Set.of(
                NavigationStatus.IDLE,
                NavigationStatus.PLANNING,
                NavigationStatus.NAVIGATING,
                NavigationStatus.ARRIVED,
                NavigationStatus.LANDMARK_NOT_FOUND,
                NavigationStatus.TARGET_UNREACHABLE,
                NavigationStatus.NO_PATH,
                NavigationStatus.DANGEROUS_TERRAIN,
                NavigationStatus.STUCK,
                NavigationStatus.OFF_PATH,
                NavigationStatus.TIMEOUT,
                NavigationStatus.TARGET_LOST,
                NavigationStatus.CANCELLED,
                NavigationStatus.DISCONNECTED,
                NavigationStatus.UNSUPPORTED_STATE);

        assertEquals(15, declaredStates.size(), "NavigationStatus must declare 15 distinct states");
        assertEquals(CANONICAL_STATES, declaredStates);
    }

    @Test
    void noUnlistedStateConstantsAreAdded() throws Exception {
        Set<String> declared = new HashSet<>();
        for (Field field : NavigationStatus.class.getDeclaredFields()) {
            int modifiers = field.getModifiers();
            if (Modifier.isPublic(modifiers)
                    && Modifier.isStatic(modifiers)
                    && Modifier.isFinal(modifiers)
                    && field.getType() == String.class
                    && !field.isSynthetic()) {
                declared.add((String) field.get(null));
            }
        }
        assertEquals(
                CANONICAL_STATES,
                declared,
                "every public static String navigation state must be in the contract");
    }

    @Test
    void stepTooHighIsConsumableAsStuckError() {
        NavigationStatus status =
                new NavigationStatus(NavigationStatus.STUCK, null, 0.0, null, 0L, "step_too_high");
        JsonObject json = status.toJson();
        assertEquals("stuck", json.get("state").getAsString());
        assertEquals("step_too_high", json.get("error").getAsString());
    }

    @Test
    void v1TelemetryFieldsKeepTheirDocumentedDefaults() {
        NavigationStatus status = new NavigationStatus(
                NavigationStatus.NAVIGATING, null, 0.0, null, 0L, null);
        JsonObject json = status.toJson();

        assertEquals(NavigationStatus.ENGINE_V1, json.get("engine").getAsString());
        assertEquals(0, json.get("path_nodes").getAsInt());
        assertEquals(0.0, json.get("path_cost").getAsDouble(), 0.0);
        assertEquals(0, json.get("replans").getAsInt());
        assertEquals(0L, json.get("plan_ms").getAsLong());
        assertTrue(json.get("blocked_reason").isJsonNull());
        assertTrue(json.get("block_op").isJsonNull());
    }

    @Test
    void v2TelemetryFieldsAreEmittedAdditively() {
        NavigationStatus status = new NavigationStatus(
                NavigationStatus.NAVIGATING,
                null,
                1.5,
                new NavigationStatus.NavWaypoint(3, 0, 64, 3),
                22L,
                null,
                NavigationStatus.ENGINE_V2,
                7,
                12.5,
                2,
                33L,
                "stuck_replan");
        JsonObject json = status.toJson();

        assertEquals("navigating", json.get("state").getAsString());
        assertEquals(NavigationStatus.ENGINE_V2, json.get("engine").getAsString());
        assertEquals(7, json.get("path_nodes").getAsInt());
        assertEquals(12.5, json.get("path_cost").getAsDouble(), 0.0);
        assertEquals(2, json.get("replans").getAsInt());
        assertEquals(33L, json.get("plan_ms").getAsLong());
        assertEquals("stuck_replan", json.get("blocked_reason").getAsString());
        assertTrue(json.get("block_op").isJsonNull());
    }

    @Test
    void blockOperationTelemetryIsAdditiveAndAlwaysEmitted() {
        NavigationStatus status = new NavigationStatus(
                NavigationStatus.NAVIGATING,
                null,
                1.5,
                new NavigationStatus.NavWaypoint(4, 2, 64, 0),
                22L,
                null,
                NavigationStatus.ENGINE_V2,
                7,
                12.5,
                1,
                33L,
                "block_op_rejected",
                new NavigationStatus.BlockOp("mine", "needs_replan", "block_op_rejected", 4, 2, 64, 0));
        JsonObject json = status.toJson();

        JsonObject blockOp = json.getAsJsonObject("block_op");
        assertEquals("mine", blockOp.get("kind").getAsString());
        assertEquals("needs_replan", blockOp.get("state").getAsString());
        assertEquals("block_op_rejected", blockOp.get("reason").getAsString());
        assertEquals(4, blockOp.get("index").getAsInt());
        assertEquals(2, blockOp.get("x").getAsInt());
        assertEquals(64, blockOp.get("y").getAsInt());
        assertEquals(0, blockOp.get("z").getAsInt());
        assertEquals("block_op_rejected", json.get("blocked_reason").getAsString());
    }

    @Test
    void idleNavigationStatusReportsTheV1EngineAndAllKeys() {
        JsonObject json = NavigationStatus.idle().toJson();

        assertEquals(NavigationStatus.IDLE, json.get("state").getAsString());
        assertEquals(NavigationStatus.ENGINE_V1, json.get("engine").getAsString());
        for (String key : new String[] {
            "engine", "path_nodes", "path_cost", "replans", "plan_ms", "blocked_reason", "block_op"
        }) {
            assertTrue(json.has(key), "status JSON must always contain " + key);
        }
    }

    @Test
    void toJsonEmitsCanonicalStateForRepresentativeStates() {
        assertStateJson(NavigationStatus.PLANNING);
        assertStateJson(NavigationStatus.NAVIGATING);
        assertStateJson(NavigationStatus.ARRIVED);
        assertStateJson(NavigationStatus.UNSUPPORTED_STATE);
    }

    private static void assertStateJson(String state) {
        NavigationStatus status = new NavigationStatus(state, null, 0.0, null, 0L, null);
        JsonObject json =
                assertDoesNotThrow(status::toJson, "toJson() must not throw for state " + state);
        assertEquals(state, json.get("state").getAsString());
    }
}
