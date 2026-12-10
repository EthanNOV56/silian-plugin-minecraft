package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;

/**
 * Bounded result of one landing scan. {@code scanned} is the number of
 * candidate columns evaluated (always bounded by the requested radius),
 * {@code truncated} is true when more safe columns existed than the requested
 * maximum, and {@code reason} is {@code no_safe_ground} when the scan found no
 * candidate and null otherwise. Only safe candidates cross this record; the
 * rejected columns are counted by the scan but not exposed.
 */
public record ElytraLandingScan(
        List<ElytraLanding> candidates,
        int scanned,
        boolean truncated,
        String reason) {

    public static final String NO_SAFE_GROUND = "no_safe_ground";

    public ElytraLandingScan {
        candidates = candidates == null ? List.of() : List.copyOf(candidates);
        if (scanned < 0) {
            throw new IllegalArgumentException("scanned must be >= 0");
        }
    }

    static ElytraLandingScan empty(String reason) {
        return new ElytraLandingScan(List.of(), 0, false, reason);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        JsonArray array = new JsonArray();
        for (ElytraLanding candidate : candidates) {
            array.add(candidate.toJson());
        }
        json.add("candidates", array);
        json.addProperty("scanned", scanned);
        json.addProperty("truncated", truncated);
        json.addProperty("reason", reason);
        return json;
    }
}
