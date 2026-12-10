package dev.silian.client;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ClientLogger {
    private static final Logger FALLBACK_LOGGER = LoggerFactory.getLogger(ClientLogger.class);
    private static final Set<java.nio.file.attribute.PosixFilePermission> FILE_PERMISSIONS = PosixFilePermissions.fromString("rw-------");

    private final Path logDirectory;
    private final String runId;
    private final String serverVersion;
    private final Set<String> secrets = new HashSet<>();

    public ClientLogger(Path gameDirectory, String runId, String serverVersion) throws IOException {
        Path root = gameDirectory.resolve("silian-client");
        this.logDirectory = root.resolve("logs");
        this.runId = runId;
        this.serverVersion = serverVersion;
        SecureFiles.createPrivateDirectory(root);
        SecureFiles.createPrivateDirectory(logDirectory);
    }

    public synchronized void addSecret(String secret) {
        if (secret != null && !secret.isEmpty()) {
            secrets.add(secret);
        }
    }

    public synchronized void log(
            String level,
            String event,
            String correlationId,
            String action,
            String status,
            Long durationMs,
            String error,
            JsonObject details) {
        logWithRedactions(level, event, correlationId, action, status, durationMs, error, details, Set.of());
    }

    public synchronized void logWithRedactions(
            String level,
            String event,
            String correlationId,
            String action,
            String status,
            Long durationMs,
            String error,
            JsonObject details,
            Set<String> transientSecrets) {
        JsonObject record = new JsonObject();
        record.addProperty("ts", Instant.now().toString());
        record.addProperty("level", level);
        record.addProperty("event", event);
        record.addProperty("run_id", runId);
        record.addProperty("correlation_id", correlationId);
        record.addProperty("server_version", serverVersion);
        record.addProperty("action", action);
        record.addProperty("status", status);
        record.addProperty("duration_ms", durationMs);
        record.addProperty("error", redact(error, transientSecrets));
        if (details != null) {
            for (Map.Entry<String, com.google.gson.JsonElement> entry : details.entrySet()) {
                if (!record.has(entry.getKey())) {
                    record.add(entry.getKey(), entry.getValue());
                }
            }
        }

        Path file = logDirectory.resolve("client-" + LocalDate.now(ZoneOffset.UTC) + ".jsonl");
        try {
            if (!Files.exists(file)) {
                Files.createFile(file, PosixFilePermissions.asFileAttribute(FILE_PERMISSIONS));
            }
            SecureFiles.requirePrivateFile(file);
            try (Writer writer = Files.newBufferedWriter(
                    file,
                    StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE,
                    StandardOpenOption.WRITE,
                    StandardOpenOption.APPEND)) {
                writer.write(JsonSupport.toJson(record));
                writer.write(System.lineSeparator());
            }
        } catch (IOException exception) {
            FALLBACK_LOGGER.error("Failed to write Silian client JSONL log for event {}: {}", event, exception.toString());
        }
    }

    private String redact(String value, Set<String> transientSecrets) {
        if (value == null) {
            return null;
        }
        String result = value;
        for (String secret : secrets) {
            result = result.replace(secret, "[REDACTED]");
        }
        for (String secret : transientSecrets) {
            if (secret != null && !secret.isEmpty()) {
                result = result.replace(secret, "[REDACTED]");
            }
        }
        result = result.replaceAll(
                "(?i)(bind|verify|verification|otp|code|验证码|绑定码|校验码)([\\s:：=#-]*)(\\d{6,8})\\b",
                "$1$2[REDACTED]");
        result = result.replaceAll(
                "(?i)(bind|verify|verification|otp|code|验证码|绑定码|校验码)([\\s:：=#-]*)([A-Z0-9]{4,8}(?:-[A-Z0-9]{4,8}){1,2})\\b",
                "$1$2[REDACTED]");
        return result.length() > 4096 ? result.substring(0, 4096) : result;
    }

    public static String errorText(Throwable throwable) {
        if (throwable == null) {
            return null;
        }
        String message = throwable.getMessage();
        return message == null
                ? throwable.getClass().getName()
                : throwable.getClass().getName() + ": " + message;
    }
}
