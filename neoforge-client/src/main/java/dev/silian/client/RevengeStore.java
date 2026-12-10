package dev.silian.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;

/**
 * Private, atomically written persistence for the single retained revenge
 * target. The file contains only {@code target_uuid}: no name, coordinates,
 * token or other telemetry. Any corruption or malformed shape clears the file
 * and fails closed.
 */
final class RevengeStore {
    static final String FILE_NAME = "revenge.json";
    private static final int MAX_BYTES = 512;
    private static final Set<String> FIELDS = Set.of("target_uuid");

    private RevengeStore() {}

    static UUID load(Path file) {
        if (file == null || !Files.exists(file)) {
            return null;
        }
        try {
            if (Files.isSymbolicLink(file) || !Files.isRegularFile(file)) {
                clear(file);
                return null;
            }
            SecureFiles.createPrivateDirectory(file.getParent());
            SecureFiles.requirePrivateFile(file);
            if (Files.size(file) > MAX_BYTES) {
                clear(file);
                return null;
            }
            JsonObject json = JsonSupport.parseObject(
                    SecureFiles.readStringLimited(file, MAX_BYTES));
            if (!json.keySet().equals(FIELDS)) {
                clear(file);
                return null;
            }
            JsonElement element = json.get("target_uuid");
            if (element == null
                    || !element.isJsonPrimitive()
                    || !element.getAsJsonPrimitive().isString()) {
                clear(file);
                return null;
            }
            return UUID.fromString(element.getAsString());
        } catch (IOException | RuntimeException exception) {
            clear(file);
            return null;
        }
    }

    static void save(Path file, UUID targetUuid) throws IOException {
        if (file == null || targetUuid == null) {
            clear(file);
            return;
        }
        JsonObject json = new JsonObject();
        json.addProperty("target_uuid", targetUuid.toString());
        SecureFiles.writeAtomically(file, json.toString());
    }

    static void clear(Path file) {
        if (file == null) {
            return;
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // Persistence is best-effort; a later kill/write retries.
        }
    }
}
