package dev.silian.client;

import com.google.gson.JsonObject;

/**
 * Status of the E7 elytra primitive, exposed by {@code GET
 * /v1/elytra/status} and embedded additively in {@code GET/POST /v1/status}.
 *
 * <p>{@code state} is the flight lifecycle ({@code idle}, {@code equipping},
 * {@code taking_off}, {@code gliding}, {@code boosting}, {@code landing},
 * {@code landed}, {@code failed}); {@code action} is the most recent primitive
 * ({@code none}, {@code equip}, {@code takeoff}, {@code glide}, {@code boost},
 * {@code land}, {@code stop}); {@code equipped}/{@code fall_flying} are the
 * facts captured at the last transition (the {@code views.elytra} payload is
 * the live fact source). {@code reason} is a stable failure/limit code and
 * {@code error} the human-readable detail; both are null on success.
 * {@code boosts} counts confirmed E7 firework uses and {@code firework_slot} is
 * the hotbar slot selected for the last boost (null for offhand/none).
 */
public record ElytraStatus(
        String state,
        String action,
        boolean equipped,
        boolean fallFlying,
        ElytraControls controls,
        int boosts,
        Integer fireworkSlot,
        String reason,
        String error) {

    public static final String IDLE = "idle";
    public static final String EQUIPPING = "equipping";
    public static final String TAKING_OFF = "taking_off";
    public static final String GLIDING = "gliding";
    public static final String BOOSTING = "boosting";
    public static final String LANDING = "landing";
    public static final String LANDED = "landed";
    public static final String FAILED = "failed";

    public static final String ACTION_NONE = "none";
    public static final String ACTION_EQUIP = "equip";
    public static final String ACTION_TAKEOFF = "takeoff";
    public static final String ACTION_GLIDE = "glide";
    public static final String ACTION_BOOST = "boost";
    public static final String ACTION_LAND = "land";
    public static final String ACTION_STOP = "stop";

    public ElytraStatus {
        if (state == null || action == null) {
            throw new IllegalArgumentException("elytra status state/action are required");
        }
        if (controls == null) {
            controls = ElytraControls.NONE;
        }
        if (boosts < 0) {
            throw new IllegalArgumentException("boosts must be >= 0");
        }
    }

    static ElytraStatus idle() {
        return new ElytraStatus(
                IDLE, ACTION_NONE, false, false, ElytraControls.NONE, 0, null, null, null);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("state", state);
        json.addProperty("action", action);
        json.addProperty("equipped", equipped);
        json.addProperty("fall_flying", fallFlying);
        json.add("controls", controls.toJson());
        json.addProperty("boosts", boosts);
        json.addProperty("firework_slot", fireworkSlot);
        json.addProperty("reason", reason);
        json.addProperty("error", error);
        return json;
    }
}
