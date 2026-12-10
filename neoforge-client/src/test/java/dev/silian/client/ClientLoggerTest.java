package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ClientLoggerTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void jsonlHasRequiredFieldsPermissionsAndTransientRedaction() throws Exception {
        String token = "logger-token-that-must-not-appear";
        String chat = "chat-text-that-must-not-appear";
        ClientLogger logger = new ClientLogger(temporaryDirectory, "run-id", "server-version");
        logger.addSecret(token);
        JsonObject details = new JsonObject();
        details.addProperty("message_length", chat.length());
        details.addProperty("slash_prefixed", false);
        logger.logWithRedactions(
                "WARN",
                "chat",
                "correlation-id",
                "chat",
                "error",
                8L,
                "Bearer " + token + " rejected " + chat + " 验证码: 123456 bind=ABCD-1234",
                details,
                Set.of(chat));

        Path logs = temporaryDirectory.resolve("silian-client").resolve("logs");
        Path file = Files.list(logs).findFirst().orElseThrow();
        String content = Files.readString(file);
        assertFalse(content.contains(token));
        assertFalse(content.contains(chat));
        assertFalse(content.contains("123456"));
        assertFalse(content.contains("ABCD-1234"));
        assertTrue(content.contains("[REDACTED]"));
        assertEquals(PosixFilePermissions.fromString("rwx------"), Files.getPosixFilePermissions(logs));
        assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(file));
        JsonObject json = JsonSupport.parseObject(content.strip());
        assertEquals(
                Set.of(
                        "ts",
                        "level",
                        "event",
                        "run_id",
                        "correlation_id",
                        "server_version",
                        "action",
                        "status",
                        "duration_ms",
                        "error",
                        "message_length",
                        "slash_prefixed"),
                json.keySet());
    }
}
