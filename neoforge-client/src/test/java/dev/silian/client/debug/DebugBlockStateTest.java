package dev.silian.client.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class DebugBlockStateTest {

    @Test
    void propertiesAreSortedAndCanonicalized() {
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put("waterlogged", "true");
        properties.put("facing", "north");
        properties.put("half", "top");
        DebugBlockState state = new DebugBlockState("minecraft:oak_stairs", properties);

        assertEquals(
                "minecraft:oak_stairs[facing=north,half=top,waterlogged=true]",
                state.canonical());
        assertEquals(
                java.util.List.of("facing", "half", "waterlogged"),
                java.util.List.copyOf(state.properties().keySet()));
    }

    @Test
    void jsonContainsNamespacedIdAndEveryProperty() {
        DebugBlockState state = new DebugBlockState(
                "minecraft:snow",
                Map.of("layers", "3", "waterlogged", "false"));
        JsonObject json = state.toJson();
        assertEquals("minecraft:snow", json.get("id").getAsString());
        JsonObject properties = json.getAsJsonObject("properties");
        assertEquals(2, properties.size());
        assertEquals("3", properties.get("layers").getAsString());
        assertEquals(state, DebugBlockState.fromJson(json));
    }

    @Test
    void airIsExplicitAndHasNoProperties() {
        assertTrue(DebugBlockState.AIR.isAir());
        assertEquals("minecraft:air", DebugBlockState.AIR.canonical());
        assertFalse(DebugBlockState.of("minecraft:stone").isAir());
    }

    @Test
    void absentPropertiesDoNotChangeEqualityButDifferentPropertiesDo() {
        assertEquals(DebugBlockState.of("minecraft:stone"), DebugBlockState.of("minecraft:stone"));
        assertNotEquals(
                DebugBlockState.of("minecraft:oak_door"),
                new DebugBlockState("minecraft:oak_door", Map.of("half", "lower")));
    }

    @Test
    void invalidIdsAndValuesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> DebugBlockState.of("stone"));
        assertThrows(IllegalArgumentException.class, () -> DebugBlockState.of("minecraft:stone "));
        assertThrows(
                IllegalArgumentException.class,
                () -> new DebugBlockState("minecraft:stone", Map.of("bad key", "value")));
        assertThrows(
                IllegalArgumentException.class,
                () -> new DebugBlockState("minecraft:stone", Map.of("key", "")));
    }
}
