package dev.silian.client.debug;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.serialization.JsonOps;
import dev.silian.client.JsonSupport;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;

/**
 * Converts a live block entity update tag into the bounded
 * {@link DebugBlockEntity} observation. Full NBT is never stored: the tag is
 * converted to canonical JSON, hashed with SHA-256 and then dropped; only a
 * small allowlist of scalar top-level fields is retained.
 *
 * <p>Container contents, sign text, books, banners and other payloads are
 * therefore absent from the recording. When the update tag is non-empty the
 * hash changes with its content, which is what the diff stream needs. When the
 * update tag is empty (some block entities expose no content to the client),
 * the observation has {@code data_hash=null} and {@code data_available=false}
 * instead of pretending that {@code sha256("{}")} is a content hash.
 */
public final class DebugBlockEntityNbt {
    /** Scalar top-level fields that are safe to keep verbatim. */
    public static final Set<String> FIELD_ALLOWLIST =
            Set.of("id", "x", "y", "z", "is_waxed", "rotation", "powered");

    private DebugBlockEntityNbt() {}

    public static DebugBlockEntity of(
            String type, int x, int y, int z, CompoundTag tag) {
        if (tag == null || tag.isEmpty()) {
            return new DebugBlockEntity(x, y, z, type, null, Map.of());
        }
        JsonObject canonical = canonicalObject(tag);
        if (canonical.isEmpty()) {
            return new DebugBlockEntity(x, y, z, type, null, Map.of());
        }
        String hash = sha256(JsonSupport.toJson(canonical));
        Map<String, String> fields = new TreeMap<>();
        for (String name : FIELD_ALLOWLIST) {
            JsonElement value = canonical.get(name);
            if (value == null || !value.isJsonPrimitive()) {
                continue;
            }
            JsonPrimitive primitive = value.getAsJsonPrimitive();
            String rendered = primitive.isBoolean()
                    ? Boolean.toString(primitive.getAsBoolean())
                    : primitive.getAsString();
            if (rendered.length() > 64) {
                rendered = rendered.substring(0, 64);
            }
            fields.put(name, rendered);
        }
        return new DebugBlockEntity(x, y, z, type, hash, fields);
    }

    /** Recursively sorts object keys so the hash is independent of NBT map order. */
    public static JsonObject canonicalObject(CompoundTag tag) {
        JsonElement converted = NbtOps.INSTANCE.convertTo(JsonOps.INSTANCE, tag);
        if (converted == null || !converted.isJsonObject()) {
            return new JsonObject();
        }
        return (JsonObject) canonicalize(converted);
    }

    private static JsonElement canonicalize(JsonElement element) {
        if (element.isJsonObject()) {
            JsonObject sorted = new JsonObject();
            List<Map.Entry<String, JsonElement>> entries =
                    new ArrayList<>(element.getAsJsonObject().entrySet());
            entries.sort(Map.Entry.comparingByKey());
            for (Map.Entry<String, JsonElement> entry : entries) {
                sorted.add(entry.getKey(), canonicalize(entry.getValue()));
            }
            return sorted;
        }
        if (element.isJsonArray()) {
            JsonArray array = new JsonArray();
            for (JsonElement child : element.getAsJsonArray()) {
                array.add(canonicalize(child));
            }
            return array;
        }
        return element;
    }

    public static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder(hashed.length * 2);
            for (byte current : hashed) {
                builder.append(Character.forDigit((current >>> 4) & 0xF, 16));
                builder.append(Character.forDigit(current & 0xF, 16));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException exception) {
            return "";
        }
    }
}
