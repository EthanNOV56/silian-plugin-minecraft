package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.List;

/**
 * Read-only payload for the additive {@code views.vehicle} status view. It is
 * the L2 fact source for "what can I ride right now and what am I riding":
 * the current vehicle, a bounded nearby catalog scan, the live control latch
 * and the controller state. Reading it never mounts, dismounts, writes input
 * or starts navigation.
 *
 * <p>{@code available} is false only when the client cannot run the primitive
 * at all (no world/connection, a blocking screen, paused/dead/spectator);
 * {@code reason} then carries that stable code and the fact lists stay empty.
 * {@code reason} is null when available, even if no vehicle is nearby. The
 * root {@code type}/{@code seat} mirror {@code current} for callers that only
 * need the mounted identity. {@code last_reason} is the controller's last
 * failure/limit reason (null after a successful transition).
 */
public record VehicleView(
        boolean available,
        String reason,
        boolean mounted,
        String type,
        Integer seat,
        VehicleFact current,
        List<VehicleFact> nearby,
        double radius,
        int maxCandidates,
        boolean truncated,
        VehicleControls controls,
        String state,
        String lastReason) {
    public VehicleView {
        nearby = nearby == null ? List.of() : List.copyOf(nearby);
        if (controls == null) {
            controls = VehicleControls.NONE;
        }
    }

    static VehicleView unavailable(
            String reason,
            double radius,
            int maxCandidates,
            VehicleControls controls,
            String state,
            String lastReason) {
        return new VehicleView(
                false,
                reason,
                false,
                null,
                null,
                null,
                List.of(),
                radius,
                maxCandidates,
                false,
                controls,
                state,
                lastReason);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("available", available);
        json.addProperty("reason", reason);
        json.addProperty("mounted", mounted);
        json.addProperty("type", type);
        json.addProperty("seat", seat);
        json.add("current", current == null ? JsonNull.INSTANCE : current.toJson());
        JsonArray nearbyArray = new JsonArray();
        for (VehicleFact fact : nearby) {
            nearbyArray.add(fact.toJson());
        }
        json.add("nearby", nearbyArray);
        json.addProperty("radius", radius);
        json.addProperty("max_candidates", maxCandidates);
        json.addProperty("truncated", truncated);
        json.add("controls", controls.toJson());
        json.addProperty("state", state);
        json.addProperty("last_reason", lastReason);
        return json;
    }
}
