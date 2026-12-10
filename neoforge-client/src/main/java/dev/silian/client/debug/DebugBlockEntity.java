package dev.silian.client.debug;

import com.google.gson.JsonObject;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * Bounded block-entity observation. The recorder deliberately never dumps full
 * NBT: it stores the block-entity type id, a SHA-256 of the canonical update
 * tag, and a small allowlist of scalar top-level fields. Container contents,
 * item stacks, sign text and other payloads are therefore absent from the
 * recording while a change in a non-empty update tag still changes the hash.
 *
 * <p>{@code dataHash} is nullable. When the client-visible update tag is empty
 * (several vanilla/modded block entities send no tag content), no content hash
 * is claimed: {@code dataHash=null}, {@link #dataAvailable()} is false and only
 * the type/position are recorded. An empty tag is not the same fact as
 * {@code sha256("{}")}, which is why the former "every update tag has a hash"
 * contract was wrong.
 */
public record DebugBlockEntity(
        int x, int y, int z, String type, String dataHash, Map<String, String> fields) {
    private static final int MAX_TYPE_LENGTH = 256;
    private static final int MAX_HASH_LENGTH = 64;
    private static final int MAX_INPUT_LENGTH = 64;

    public DebugBlockEntity {
        type = requireText(type, "block entity type", MAX_TYPE_LENGTH);
        dataHash = normalizeHash(dataHash);
        fields = normalize(fields);
    }

    /** True only when a non-empty update tag was actually hashed. */
    public boolean dataAvailable() {
        return dataHash != null;
    }

    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("x", x);
        json.addProperty("y", y);
        json.addProperty("z", z);
        json.addProperty("type", type);
        json.addProperty("data_hash", dataHash);
        json.addProperty("data_available", dataAvailable());
        JsonObject values = new JsonObject();
        for (Map.Entry<String, String> entry : fields.entrySet()) {
            values.addProperty(entry.getKey(), entry.getValue());
        }
        json.add("fields", values);
        return json;
    }

    private static String normalizeHash(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_HASH_LENGTH) {
            throw new IllegalArgumentException("block entity hash is too long");
        }
        return trimmed;
    }

    private static Map<String, String> normalize(Map<String, String> fields) {
        if (fields == null || fields.isEmpty()) {
            return Map.of();
        }
        TreeMap<String, String> sorted = new TreeMap<>();
        for (Map.Entry<String, String> entry : fields.entrySet()) {
            String key = entry.getKey();
            String value = entry.getValue();
            if (key == null || key.isBlank() || value == null || value.length() > MAX_INPUT_LENGTH) {
                continue;
            }
            sorted.put(key, value);
        }
        return Collections.unmodifiableMap(sorted);
    }

    private static String requireText(String value, String name, int maximum) {
        if (value == null || value.isBlank() || value.length() > maximum) {
            throw new IllegalArgumentException(name + " is required and bounded");
        }
        return value;
    }
}
