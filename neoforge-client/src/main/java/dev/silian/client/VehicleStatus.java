package dev.silian.client;

import com.google.gson.JsonObject;

/**
 * Status of the E6 vehicle primitive, exposed by {@code GET
 * /v1/vehicle/status} and embedded additively in {@code GET/POST /v1/status}.
 *
 * <p>{@code state} is the mount lifecycle ({@code idle}, {@code mounting},
 * {@code mounted}, {@code dismounting}, {@code failed}); {@code action} is the
 * most recent primitive ({@code none}, {@code mount}, {@code dismount},
 * {@code control}, {@code stop}). {@code mounted} is the live passenger fact
 * at the last transition/status read and {@code entity_id}/{@code type}/
 * {@code variant}/{@code seat} describe the vehicle involved. {@code reason}
 * is a stable failure/limit code (for example {@code no_vehicle},
 * {@code out_of_reach}, {@code occupied}, {@code not_rideable},
 * {@code server_rejected}, {@code screen_open}, {@code disconnected}) and
 * {@code error} is the human-readable detail; both are null on success.
 */
public record VehicleStatus(
        String state,
        String action,
        boolean mounted,
        Integer entityId,
        String type,
        String variant,
        Integer seat,
        VehicleControls controls,
        String reason,
        String error) {
    public static final String IDLE = "idle";
    public static final String MOUNTING = "mounting";
    public static final String MOUNTED = "mounted";
    public static final String DISMOUNTING = "dismounting";
    public static final String FAILED = "failed";

    public static final String ACTION_NONE = "none";
    public static final String ACTION_MOUNT = "mount";
    public static final String ACTION_DISMOUNT = "dismount";
    public static final String ACTION_CONTROL = "control";
    public static final String ACTION_STOP = "stop";

    public VehicleStatus {
        if (state == null || action == null) {
            throw new IllegalArgumentException("vehicle status state/action are required");
        }
        if (controls == null) {
            controls = VehicleControls.NONE;
        }
    }

    static VehicleStatus idle() {
        return new VehicleStatus(
                IDLE, ACTION_NONE, false, null, null, null, null, VehicleControls.NONE, null, null);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("state", state);
        json.addProperty("action", action);
        json.addProperty("mounted", mounted);
        json.addProperty("entity_id", entityId);
        json.addProperty("type", type);
        json.addProperty("variant", variant);
        json.addProperty("seat", seat);
        json.add("controls", controls.toJson());
        json.addProperty("reason", reason);
        json.addProperty("error", error);
        return json;
    }
}
