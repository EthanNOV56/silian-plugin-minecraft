package dev.silian.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

/**
 * Owner-authorized, test-only command switch read from
 * {@code <gameDir>/silian-client/test-commands.json}.
 *
 * <p>The channel is disabled by default: a missing, unreadable, invalid or
 * symlinked file, a non-regular file, a file larger than 16 KB, or anything
 * other than the strict single-key object {@code {"enabled":true}} all resolve
 * to {@link #disabled()}. There is no auto-creation and no allowlist key; the
 * command allowlist is hard-coded in {@link TestCommandPolicy}.
 *
 * <p>{@link #load(Path)} is deliberately uncached: the caller re-reads the file
 * on every {@code POST /v1/test/command}, so an owner edit applies to the next
 * request without restarting the client. File contents are never logged and
 * never included in an RPC error.
 */
public record TestCommandConfig(boolean enabled) {
    static final long MAX_CONFIG_BYTES = 16_384L;
    private static final String DIRECTORY = "silian-client";
    private static final String FILE_NAME = "test-commands.json";
    private static final Set<String> FIELDS = Set.of("enabled");

    public static TestCommandConfig disabled() {
        return new TestCommandConfig(false);
    }

    /** Resolve {@code <gameDir>/silian-client/test-commands.json}. */
    static Path pathInGameDirectory(Path gameDirectory) {
        return gameDirectory.resolve(DIRECTORY).resolve(FILE_NAME);
    }

    static TestCommandConfig loadFromGameDirectory(Path gameDirectory) {
        return load(pathInGameDirectory(gameDirectory));
    }

    /**
     * Fail closed on every filesystem/format problem. Missing means disabled,
     * not an error, and this method never throws.
     */
    static TestCommandConfig load(Path file) {
        try {
            if (Files.isSymbolicLink(file)) {
                return disabled();
            }
            if (!Files.exists(file) || !Files.isRegularFile(file)) {
                return disabled();
            }
            SecureFiles.requirePrivateFile(file);
            if (Files.size(file) > MAX_CONFIG_BYTES) {
                return disabled();
            }
            JsonObject json =
                    JsonSupport.parseObject(SecureFiles.readStringLimited(file, (int) MAX_CONFIG_BYTES));
            if (!json.keySet().equals(FIELDS)) {
                return disabled();
            }
            JsonElement enabledElement = json.get("enabled");
            if (enabledElement == null
                    || !enabledElement.isJsonPrimitive()
                    || !enabledElement.getAsJsonPrimitive().isBoolean()) {
                return disabled();
            }
            return new TestCommandConfig(enabledElement.getAsBoolean());
        } catch (IOException | RuntimeException exception) {
            return disabled();
        }
    }
}
