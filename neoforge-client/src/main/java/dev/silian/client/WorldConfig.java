package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Dedicated singleplayer world config, stored separately from the strict
 * three-field RPC config. A missing world.json means disabled, not an error.
 *
 * <p>{@code world_aliases} is optional so existing four-key files keep
 * working. Aliases are config-only names for an already allowlisted world id:
 * they never create, list, delete or switch worlds. Keys are trimmed and
 * lower-cased; values must be one of {@code allowed_world_ids}. A request may
 * also use the world id directly.
 */
record WorldConfig(
        boolean enabled,
        List<String> allowedWorldIds,
        String defaultWorldId,
        long openTimeoutMs,
        Map<String, String> worldAliases) {
    static final long DEFAULT_TIMEOUT_MS = 120_000L;
    static final long MIN_TIMEOUT_MS = 1_000L;
    static final long MAX_TIMEOUT_MS = 600_000L;
    static final int MAX_ALIAS_LENGTH = 64;
    private static final long MAX_CONFIG_BYTES = 16_384L;
    private static final Set<String> REQUIRED_FIELDS =
            Set.of("enabled", "allowed_world_ids", "default_world_id", "open_timeout_ms");
    private static final Set<String> OPTIONAL_FIELDS = Set.of("world_aliases");
    private static final Pattern ALIAS = Pattern.compile("[a-z0-9][a-z0-9_-]{0," + (MAX_ALIAS_LENGTH - 1) + "}");

    WorldConfig {
        allowedWorldIds = List.copyOf(allowedWorldIds);
        worldAliases = Map.copyOf(worldAliases);
    }

    /** Backward-compatible constructor for configs and tests without aliases. */
    WorldConfig(boolean enabled, List<String> allowedWorldIds, String defaultWorldId, long openTimeoutMs) {
        this(enabled, allowedWorldIds, defaultWorldId, openTimeoutMs, Map.of());
    }

    static WorldConfig disabled() {
        return new WorldConfig(false, List.of(), "", DEFAULT_TIMEOUT_MS, Map.of());
    }

    static WorldConfig load(Path file) throws IOException {
        if (Files.isSymbolicLink(file)) {
            throw invalid();
        }
        if (!Files.exists(file)) {
            return disabled();
        }
        SecureFiles.requirePrivateFile(file);
        if (Files.size(file) > MAX_CONFIG_BYTES) {
            throw invalid();
        }
        JsonObject json;
        try {
            json = JsonSupport.parseObject(SecureFiles.readStringLimited(file, (int) MAX_CONFIG_BYTES));
        } catch (RuntimeException exception) {
            throw invalid();
        }
        Set<String> fields = new HashSet<>(REQUIRED_FIELDS);
        fields.addAll(OPTIONAL_FIELDS);
        if (!json.keySet().containsAll(REQUIRED_FIELDS) || !fields.containsAll(json.keySet())) {
            throw invalid();
        }

        boolean enabled;
        String defaultWorldId;
        List<String> allowedWorldIds = new ArrayList<>();
        Map<String, String> rawAliases = new HashMap<>();
        long openTimeoutMs;
        try {
            JsonElement enabledElement = json.get("enabled");
            if (!enabledElement.isJsonPrimitive() || !enabledElement.getAsJsonPrimitive().isBoolean()) {
                throw invalid();
            }
            enabled = enabledElement.getAsBoolean();

            JsonElement defaultElement = json.get("default_world_id");
            if (!defaultElement.isJsonPrimitive() || !defaultElement.getAsJsonPrimitive().isString()) {
                throw invalid();
            }
            defaultWorldId = defaultElement.getAsString();

            JsonElement allowedElement = json.get("allowed_world_ids");
            if (!allowedElement.isJsonArray()) {
                throw invalid();
            }
            JsonArray allowed = allowedElement.getAsJsonArray();
            for (JsonElement element : allowed) {
                if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
                    throw invalid();
                }
                String id = element.getAsString();
                if (!WorldIds.isValid(id)) {
                    throw invalid();
                }
                allowedWorldIds.add(id);
            }

            if (json.has("world_aliases")) {
                JsonElement aliasesElement = json.get("world_aliases");
                if (!aliasesElement.isJsonObject()) {
                    throw invalid();
                }
                for (Map.Entry<String, JsonElement> entry
                        : aliasesElement.getAsJsonObject().entrySet()) {
                    String alias = normalizeAlias(entry.getKey());
                    if (alias == null || !ALIAS.matcher(alias).matches()) {
                        throw invalid();
                    }
                    JsonElement valueElement = entry.getValue();
                    if (!valueElement.isJsonPrimitive()
                            || !valueElement.getAsJsonPrimitive().isString()) {
                        throw invalid();
                    }
                    String value = valueElement.getAsString();
                    if (!WorldIds.isValid(value)) {
                        throw invalid();
                    }
                    if (rawAliases.putIfAbsent(alias, value) != null) {
                        throw invalid();
                    }
                }
            }

            JsonElement timeoutElement = json.get("open_timeout_ms");
            if (!timeoutElement.isJsonPrimitive() || !timeoutElement.getAsJsonPrimitive().isNumber()) {
                throw invalid();
            }
            openTimeoutMs = timeoutElement.getAsBigDecimal().longValueExact();
        } catch (RuntimeException exception) {
            throw invalid();
        }

        if (new HashSet<>(allowedWorldIds).size() != allowedWorldIds.size()) {
            throw invalid();
        }
        if (!defaultWorldId.isEmpty() && !WorldIds.isValid(defaultWorldId)) {
            throw invalid();
        }
        if (openTimeoutMs < MIN_TIMEOUT_MS || openTimeoutMs > MAX_TIMEOUT_MS) {
            throw invalid();
        }
        for (Map.Entry<String, String> alias : rawAliases.entrySet()) {
            if (!allowedWorldIds.contains(alias.getValue())) {
                throw invalid();
            }
        }
        Map<String, String> aliases = Map.copyOf(rawAliases);
        String resolvedDefault = defaultWorldId.isEmpty() ? "" : resolveDefault(defaultWorldId, aliases, allowedWorldIds);
        if (resolvedDefault == null) {
            throw invalid();
        }
        if (enabled && (allowedWorldIds.isEmpty() || resolvedDefault.isEmpty())) {
            throw invalid();
        }
        return new WorldConfig(enabled, allowedWorldIds, resolvedDefault, openTimeoutMs, aliases);
    }

    boolean allows(String worldId) {
        return allowedWorldIds.contains(worldId);
    }

    boolean hasAlias(String alias) {
        return lookupAlias(alias) != null;
    }

    /**
     * Resolves a nullable request value to an allowlisted world id. Null/blank
     * means the configured default. Returns null when the value is neither an
     * allowlisted id nor a configured alias.
     */
    String resolve(String requested) {
        if (requested == null || requested.isBlank()) {
            return defaultWorldId.isEmpty() ? null : defaultWorldId;
        }
        String trimmed = requested.trim();
        String aliased = lookupAlias(trimmed);
        if (aliased != null) {
            return aliased;
        }
        return allows(trimmed) ? trimmed : null;
    }

    /**
     * Distinguishes an unknown alias/name (404), a valid-looking world id that
     * is not allowlisted (403) and malformed input (400). Unknown is returned
     * as a separate error so callers can log the real terminal code.
     */
    ResolveResult resolveRequest(String requested) {
        if (requested == null || requested.isBlank()) {
            if (defaultWorldId.isEmpty()) {
                return new ResolveResult(null, "invalid_world");
            }
            return new ResolveResult(defaultWorldId, null);
        }
        String trimmed = requested.trim();
        String aliased = lookupAlias(trimmed);
        if (aliased != null) {
            return new ResolveResult(aliased, null);
        }
        if (allows(trimmed)) {
            return new ResolveResult(trimmed, null);
        }
        // An unknown alias and a valid-looking but non-allowlisted world id
        // are both refused by the allowlist; malformed path-like input is a
        // 400. A missing allowlisted world is reported by the driver as
        // world_not_found after path validation.
        return new ResolveResult(null, WorldIds.isValid(trimmed) ? "world_not_allowed" : "invalid_world");
    }

    private String lookupAlias(String alias) {
        String normalized = normalizeAlias(alias);
        return normalized == null ? null : worldAliases.get(normalized);
    }

    private static String normalizeAlias(String alias) {
        if (alias == null) {
            return null;
        }
        String trimmed = alias.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_ALIAS_LENGTH) {
            return null;
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }

    private static String resolveDefault(
            String rawDefault, Map<String, String> aliases, List<String> allowedWorldIds) {
        String trimmed = rawDefault.trim();
        if (!WorldIds.isValid(trimmed)) {
            return null;
        }
        String normalized = normalizeAlias(trimmed);
        if (normalized != null && aliases.containsKey(normalized)) {
            return aliases.get(normalized);
        }
        return allowedWorldIds.contains(trimmed) ? trimmed : null;
    }

    private static IOException invalid() {
        return new IOException("Invalid Silian world configuration");
    }

    record ResolveResult(String worldId, String error) {
        boolean success() {
            return error == null;
        }
    }
}
