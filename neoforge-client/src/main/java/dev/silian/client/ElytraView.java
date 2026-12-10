package dev.silian.client;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

/**
 * Read-only payload for the additive {@code views.elytra} status view.
 *
 * <p>This is the L2 fact source for "can I fly right now and where could I
 * land": chest elytra + durability, firework availability, live motion,
 * water/lava/wall/border/ceiling hazards and a bounded safe-landing scan. It
 * never equips, takes off, boosts, lands or writes rotation/input. The
 * {@code can_takeoff}/{@code takeoff_reason} pair is computed with the same
 * {@link ElytraPolicy} gate the primitive uses, so the view and the operation
 * never disagree.
 *
 * <p>{@code available=false} only when the client cannot run the primitive at
 * all (no world/connection, blocking screen, paused/dead/spectator); then all
 * fact objects are null and {@code reason} carries that stable code. The
 * landing scan is bounded by {@code radius}/{@code depth}/{@code
 * max_candidates}; {@code landing.scanned} reports the evaluated column count
 * and {@code landing.truncated} whether more safe candidates existed.
 */
public record ElytraView(
        boolean available,
        String reason,
        ElytraEquipment equipment,
        ElytraMotion motion,
        ElytraHazards hazards,
        ElytraLandingScan landing,
        boolean canTakeoff,
        String takeoffReason,
        ElytraStatus status,
        double radius,
        int depth,
        int maxCandidates) {

    public ElytraView {
        if (status == null) {
            status = ElytraStatus.idle();
        }
    }

    static ElytraView capture(ElytraBody body, ElytraScanOptions options, ElytraStatus status) {
        if (body == null) {
            throw new NullPointerException("body is required");
        }
        ElytraScanOptions spec = options == null ? ElytraScanOptions.defaults() : options;
        String cancellation = body.cancellationReason();
        if (cancellation != null) {
            return unavailable(cancellation, spec, status);
        }
        try {
            ElytraEquipment equipment = body.equipment();
            ElytraMotion motion = body.motion();
            ElytraHazards hazards = body.hazards();
            ElytraLandingScan landing = body.landingScan(spec);
            String takeoffReason = ElytraPolicy.takeoffReason(equipment, motion, hazards, false);
            return new ElytraView(
                    true,
                    null,
                    equipment,
                    motion,
                    hazards,
                    landing,
                    takeoffReason == null,
                    takeoffReason,
                    status,
                    spec.radius(),
                    spec.depth(),
                    spec.maxCandidates());
        } catch (ClientException exception) {
            return unavailable(exception.code(), spec, status);
        }
    }

    static ElytraView unavailable(String reason, ElytraScanOptions options, ElytraStatus status) {
        ElytraScanOptions spec = options == null ? ElytraScanOptions.defaults() : options;
        ElytraStatus snapshot = status == null ? ElytraStatus.idle() : status;
        return new ElytraView(
                false,
                reason,
                null,
                null,
                null,
                null,
                false,
                reason,
                snapshot,
                spec.radius(),
                spec.depth(),
                spec.maxCandidates());
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("available", available);
        json.addProperty("reason", reason);
        json.addProperty("equipped", equipment != null && equipment.chest().elytra());
        json.add("chest", equipment == null ? JsonNull.INSTANCE : equipment.chest().toJson());
        json.addProperty("elytra_count", equipment == null ? 0 : equipment.elytraCount());
        json.add("fireworks", equipment == null ? JsonNull.INSTANCE : equipment.fireworks().toJson());
        json.add("player", motion == null ? JsonNull.INSTANCE : motion.toJson());
        json.add("hazards", hazards == null ? JsonNull.INSTANCE : hazards.toJson());
        json.add("landing", landing == null ? JsonNull.INSTANCE : landing.toJson());
        json.addProperty("can_takeoff", canTakeoff);
        json.addProperty("takeoff_reason", takeoffReason);
        json.addProperty("state", status.state());
        json.addProperty("last_reason", status.reason());
        json.add("controls", status.controls().toJson());
        json.addProperty("radius", radius);
        json.addProperty("depth", depth);
        json.addProperty("max_candidates", maxCandidates);
        return json;
    }
}
