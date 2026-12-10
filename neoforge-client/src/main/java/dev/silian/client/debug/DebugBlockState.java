package dev.silian.client.debug;

import com.google.gson.JsonObject;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * One immutable full Minecraft block state: namespaced block id plus every
 * block-state property value.
 *
 * <p>This is deliberately <em>not</em> the navigation {@code NavBlockKind}. A
 * debug recording must be able to distinguish a closed oak door from a
 * waterlogged oak slab, a snow layer level-3 from a snow layer level-1, or two
 * stair facings that the coarse navigation classification intentionally
 * merges. The property map is sorted by property name so two equal states
 * always serialize identically and palette indices stay stable.
 *
 * <p>The record is pure Java: no Minecraft class is referenced. The live
 * adapter converts {@code BlockState.getValues()} into this shape on the
 * client thread; tests build it directly.
 */
public record DebugBlockState(String id, Map<String, String> properties)
        implements Comparable<DebugBlockState> {
    public static final String AIR_ID = "minecraft:air";
    public static final DebugBlockState AIR = new DebugBlockState(AIR_ID, Map.of());
    private static final int MAX_ID_LENGTH = 256;
    private static final int MAX_PROPERTIES = 64;
    private static final int MAX_KEY_LENGTH = 64;
    private static final int MAX_VALUE_LENGTH = 256;

    public DebugBlockState {
        id = requireId(id);
        properties = normalize(properties);
    }

    /** Convenience for a state without properties. */
    public static DebugBlockState of(String id) {
        return new DebugBlockState(id, Map.of());
    }

    public boolean isAir() {
        return AIR_ID.equals(id);
    }

    /**
     * Canonical single-line form, e.g.
     * {@code minecraft:oak_stairs[facing=north,half=top,waterlogged=false]}.
     * Unknown (unobserved) cells are represented by {@code null}, never by
     * this form.
     */
    public String canonical() {
        if (properties.isEmpty()) {
            return id;
        }
        StringBuilder builder = new StringBuilder(id).append('[');
        boolean first = true;
        for (Map.Entry<String, String> entry : properties.entrySet()) {
            if (!first) {
                builder.append(',');
            }
            first = false;
            builder.append(entry.getKey()).append('=').append(entry.getValue());
        }
        return builder.append(']').toString();
    }

    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("id", id);
        JsonObject values = new JsonObject();
        for (Map.Entry<String, String> entry : properties.entrySet()) {
            values.addProperty(entry.getKey(), entry.getValue());
        }
        json.add("properties", values);
        return json;
    }

    public static DebugBlockState fromJson(JsonObject json) {
        Objects.requireNonNull(json, "json");
        Map<String, String> values = new TreeMap<>();
        if (json.has("properties") && json.get("properties").isJsonObject()) {
            for (Map.Entry<String, com.google.gson.JsonElement> entry
                    : json.getAsJsonObject("properties").entrySet()) {
                values.put(entry.getKey(), entry.getValue().getAsString());
            }
        }
        return new DebugBlockState(json.get("id").getAsString(), values);
    }

    @Override
    public int compareTo(DebugBlockState other) {
        return canonical().compareTo(other.canonical());
    }

    @Override
    public String toString() {
        return canonical();
    }

    private static Map<String, String> normalize(Map<String, String> properties) {
        if (properties == null || properties.isEmpty()) {
            return Map.of();
        }
        if (properties.size() > MAX_PROPERTIES) {
            throw new IllegalArgumentException("block state has too many properties");
        }
        TreeMap<String, String> sorted = new TreeMap<>();
        for (Map.Entry<String, String> entry : properties.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (key == null || key.isBlank() || key.length() > MAX_KEY_LENGTH || !isPropertyName(key)) {
                throw new IllegalArgumentException("invalid block state property name");
            }
            if (value == null
                    || value.isEmpty()
                    || value.length() > MAX_VALUE_LENGTH
                    || value.codePoints().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("invalid block state property value");
            }
            sorted.put(key, value);
        }
        return Collections.unmodifiableMap(sorted);
    }

    private static boolean isPropertyName(String key) {
        for (int index = 0; index < key.length(); index++) {
            char character = key.charAt(index);
            boolean allowed = (character >= 'a' && character <= 'z')
                    || (character >= '0' && character <= '9')
                    || character == '_';
            if (!allowed) {
                return false;
            }
        }
        return true;
    }

    private static String requireId(String id) {
        if (id == null || id.isBlank() || id.length() > MAX_ID_LENGTH) {
            throw new IllegalArgumentException("block state id is required and bounded");
        }
        if (!id.equals(id.trim())) {
            throw new IllegalArgumentException("block state id must not have surrounding whitespace");
        }
        String trimmed = id;
        int separator = trimmed.indexOf(':');
        if (separator <= 0 || separator == trimmed.length() - 1) {
            throw new IllegalArgumentException("block state id must be a namespaced id");
        }
        for (int index = 0; index < trimmed.length(); index++) {
            char character = trimmed.charAt(index);
            boolean allowed = (character >= 'a' && character <= 'z')
                    || (character >= '0' && character <= '9')
                    || character == '_'
                    || character == '.'
                    || character == '-'
                    || character == '/'
                    || character == ':';
            if (!allowed) {
                throw new IllegalArgumentException("block state id contains an unsupported character");
            }
        }
        return trimmed;
    }
}
