package dev.silian.client.debug;

import com.google.gson.JsonObject;

/**
 * Version/JAR identity captured once per client startup and copied into every
 * session manifest. Values are best-effort strings; a client that cannot read a
 * version or hash reports {@code "unknown"} rather than failing the recording.
 */
public record DebugRuntimeInfo(
        String modVersion,
        String minecraftVersion,
        String neoForgeVersion,
        String serverVersion,
        String runId,
        String jarName,
        String jarSha256) {

    public static final String UNKNOWN = "unknown";

    public DebugRuntimeInfo {
        modVersion = normalize(modVersion);
        minecraftVersion = normalize(minecraftVersion);
        neoForgeVersion = normalize(neoForgeVersion);
        serverVersion = normalize(serverVersion);
        runId = normalize(runId);
        jarName = normalize(jarName);
        jarSha256 = normalize(jarSha256);
    }

    public static DebugRuntimeInfo unknown() {
        return new DebugRuntimeInfo(UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN, UNKNOWN);
    }

    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("mod_version", modVersion);
        json.addProperty("minecraft_version", minecraftVersion);
        json.addProperty("neo_forge_version", neoForgeVersion);
        json.addProperty("server_version", serverVersion);
        json.addProperty("run_id", runId);
        JsonObject jar = new JsonObject();
        jar.addProperty("name", jarName);
        jar.addProperty("sha256", jarSha256);
        json.add("jar", jar);
        return json;
    }

    private static String normalize(String value) {
        if (value == null || value.isBlank()) {
            return UNKNOWN;
        }
        String trimmed = value.trim();
        return trimmed.length() > 256 ? trimmed.substring(0, 256) : trimmed;
    }
}
