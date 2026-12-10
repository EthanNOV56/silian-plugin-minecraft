package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;

/**
 * Player-local danger facts for E7. They are all cheap client reads: fluid
 * state, vanilla horizontal collision flag, world-border distance and a bounded
 * feet/headroom scan. {@code hazards} is a stable, ordered list of the
 * actionable codes ({@code water}, {@code lava}, {@code wall}, {@code border},
 * {@code ceiling}, {@code levitation}); {@code clear} is true only when the
 * list is empty.
 *
 * <p>{@code touching_wall} reports the vanilla {@code horizontalCollision}
 * flag from the last move. It is reported as a fact but does not by itself
 * block takeoff: standing next to a wall is common, and the primitive never
 * invents a path away from it. Water/lava/border/ceiling/levitation are the
 * hard takeoff gates.
 */
public record ElytraHazards(
        boolean inWater,
        boolean inLava,
        boolean onFire,
        boolean touchingWall,
        boolean nearBorder,
        boolean outsideBorder,
        double borderDistance,
        int headroom,
        boolean ceilingBlocked,
        boolean passenger,
        boolean creativeFlying,
        boolean levitation,
        List<String> hazards) {

    public static final String WATER = "water";
    public static final String LAVA = "lava";
    public static final String WALL = "wall";
    public static final String BORDER = "border";
    public static final String CEILING = "ceiling";
    public static final String LEVITATION = "levitation";

    public ElytraHazards {
        hazards = hazards == null ? List.of() : List.copyOf(hazards);
        if (!Double.isFinite(borderDistance)) {
            // JSON has no Infinity literal; an unbounded border is reported as
            // the largest finite distance rather than an unparseable number.
            borderDistance = Double.MAX_VALUE;
        }
    }

    static ElytraHazards empty() {
        return new ElytraHazards(
                false, false, false, false, false, false, Double.POSITIVE_INFINITY,
                ElytraMotion.HEADROOM_SCAN_HEIGHT, false, false, false, false, List.of());
    }

    boolean clear() {
        return hazards.isEmpty();
    }

    boolean has(String hazard) {
        return hazards.contains(hazard);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("in_water", inWater);
        json.addProperty("in_lava", inLava);
        json.addProperty("on_fire", onFire);
        json.addProperty("touching_wall", touchingWall);
        json.addProperty("near_border", nearBorder);
        json.addProperty("outside_border", outsideBorder);
        json.addProperty("border_distance", borderDistance);
        json.addProperty("headroom", headroom);
        json.addProperty("ceiling_blocked", ceilingBlocked);
        json.addProperty("passenger", passenger);
        json.addProperty("creative_flying", creativeFlying);
        json.addProperty("levitation", levitation);
        JsonArray list = new JsonArray();
        for (String hazard : hazards) {
            list.add(hazard);
        }
        json.add("hazards", list);
        json.addProperty("clear", clear());
        return json;
    }
}
