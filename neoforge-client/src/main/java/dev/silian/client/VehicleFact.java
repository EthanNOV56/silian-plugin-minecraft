package dev.silian.client;

import com.google.gson.JsonObject;

/**
 * Immutable, bounded vehicle fact for one entity, captured on the client
 * thread. This is the L2 entity fact source for E6: it never contains a live
 * {@link net.minecraft.world.entity.Entity} reference, item NBT, UUID, path or
 * destination. L1 chooses what to do with the entity id; E6 never decides a
 * route.
 *
 * <p>{@code type} is the entity registry id (1.21.1 boats are
 * {@code minecraft:boat}/{@code minecraft:chest_boat} plus a {@code variant});
 * {@code kind} is the coarse catalog family (boat/minecart/horse/pig/strider/
 * other). {@code seats} comes from the catalog, never from geometry.
 * {@code occupied} is true when any passenger is present; the mount primitive
 * additionally requires a free seat.
 *
 * <p>Not-applicable facts are {@code null} rather than fabricated: health for
 * non-living vehicles, {@code on_rail} outside minecarts, {@code has_fuel}
 * outside furnace minecarts, and tamed/saddled outside the animal families.
 * {@code has_fuel} is the client-synced furnace-minecart lit flag; the exact
 * remaining fuel ticks are not client-visible. {@code control_reason} is
 * non-null only while this player is mounted (for example {@code not_saddled},
 * {@code no_steering_item}, {@code rails} or {@code not_controlling_seat}).
 */
public record VehicleFact(
        int entityId,
        String type,
        String variant,
        String kind,
        boolean supported,
        boolean rideable,
        Integer seats,
        boolean occupied,
        int passengers,
        Integer seat,
        Float health,
        Float maxHealth,
        Float damage,
        double speed,
        double x,
        double y,
        double z,
        double distance,
        boolean inReach,
        Boolean onRail,
        boolean inWater,
        Boolean hasFuel,
        Boolean tamed,
        Boolean saddled,
        boolean controllable,
        String controlReason) {

    static final String CONTROL_REASON_RAILS = "rails";
    static final String CONTROL_REASON_NOT_SADDLED = "not_saddled";
    static final String CONTROL_REASON_NO_STEERING_ITEM = "no_steering_item";
    static final String CONTROL_REASON_NOT_CONTROLLING_SEAT = "not_controlling_seat";
    static final String CONTROL_REASON_NOT_CONTROLLABLE = "not_controllable";

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("entity_id", entityId);
        json.addProperty("type", type);
        json.addProperty("variant", variant);
        json.addProperty("kind", kind);
        json.addProperty("supported", supported);
        json.addProperty("rideable", rideable);
        json.addProperty("seats", seats);
        json.addProperty("occupied", occupied);
        json.addProperty("passengers", passengers);
        json.addProperty("seat", seat);
        json.addProperty("health", health);
        json.addProperty("max_health", maxHealth);
        json.addProperty("damage", damage);
        json.addProperty("speed", speed);
        json.addProperty("x", x);
        json.addProperty("y", y);
        json.addProperty("z", z);
        json.addProperty("distance", distance);
        json.addProperty("in_reach", inReach);
        json.addProperty("on_rail", onRail);
        json.addProperty("in_water", inWater);
        json.addProperty("has_fuel", hasFuel);
        json.addProperty("tamed", tamed);
        json.addProperty("saddled", saddled);
        json.addProperty("controllable", controllable);
        json.addProperty("control_reason", controlReason);
        return json;
    }
}
