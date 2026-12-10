package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.List;

/**
 * Additive read-only result of {@code POST /v1/mine/tunnel/plan}.
 *
 * <p>A plan is deliberately a list of primitive steps, not an execution job:
 * L1/L0 decides whether to execute it and calls the existing break/navigate
 * operations one step at a time. Every step records the two break targets
 * (head first, then foot), the stand the player should mine from, the untouched
 * support block below the entry cell, the exposed face and reach/LOS facts.
 * Hidden or hazard-filled cells stop the plan with a stable reason instead of
 * producing an illegal edge.
 */
record MineTunnelPlan(
        boolean ok,
        String direction,
        int length,
        String profile,
        NavPoint origin,
        List<Step> steps,
        Integer blockedAt,
        String reason,
        String hazard,
        Boolean returnable,
        Integer returnSteps,
        List<NavPoint> returnPath,
        boolean inventoryFull) {

    MineTunnelPlan {
        steps = steps == null ? List.of() : List.copyOf(steps);
        returnPath = returnPath == null ? List.of() : List.copyOf(returnPath);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("ok", ok);
        json.addProperty("direction", direction);
        json.addProperty("length", length);
        json.addProperty("planned_length", steps.size());
        json.addProperty("profile", profile);
        json.add("origin", point(origin));
        JsonArray stepArray = new JsonArray();
        for (Step step : steps) {
            stepArray.add(step.toJson());
        }
        json.add("steps", stepArray);
        addNullable(json, "blocked_at", blockedAt);
        addNullable(json, "reason", reason);
        addNullable(json, "hazard", hazard);
        addNullable(json, "returnable", returnable);
        addNullable(json, "return_steps", returnSteps);
        JsonArray returnArray = new JsonArray();
        for (NavPoint point : returnPath) {
            returnArray.add(point(point));
        }
        json.add("return_path", returnArray);
        json.addProperty("inventory_full", inventoryFull);
        return json;
    }

    /**
     * One corridor cell. {@code breaks} is ordered head then foot; an already
     * open cell has an empty list. {@code support} is the block below
     * {@code enter}, which is never a break target.
     */
    record Step(
            int index,
            NavPoint enter,
            NavPoint stand,
            List<Break> breaks,
            Support support,
            String hazard) {
        Step {
            breaks = breaks == null ? List.of() : List.copyOf(breaks);
        }

        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("index", index);
            json.add("enter", point(enter));
            json.add("stand", point(stand));
            JsonArray breakArray = new JsonArray();
            for (Break value : breaks) {
                breakArray.add(value.toJson());
            }
            json.add("breaks", breakArray);
            json.add("support", support.toJson());
            addNullable(json, "hazard", hazard);
            return json;
        }
    }

    /**
     * One block the caller must break with the existing break primitive.
     * {@code part} is {@code head} or {@code foot}; {@code face} is the chosen
     * exposed face and {@code los} is an informational fact only.
     */
    record Break(
            String part,
            int x,
            int y,
            int z,
            String id,
            String face,
            boolean exposed,
            double reach,
            boolean los) {
        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("part", part);
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            json.addProperty("id", id);
            addNullable(json, "face", face);
            json.addProperty("exposed", exposed);
            json.addProperty("reach", reach);
            json.addProperty("los", los);
            return json;
        }
    }

    /** The support below an entry cell; it is a fact, never a break target. */
    record Support(int x, int y, int z, String id, boolean solid) {
        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            addNullable(json, "id", id);
            json.addProperty("solid", solid);
            return json;
        }
    }

    private static JsonObject point(NavPoint point) {
        JsonObject json = new JsonObject();
        json.addProperty("x", point.x());
        json.addProperty("y", point.y());
        json.addProperty("z", point.z());
        return json;
    }

    private static void addNullable(JsonObject json, String name, Object value) {
        if (value == null) {
            json.add(name, JsonNull.INSTANCE);
        } else if (value instanceof Number number) {
            json.addProperty(name, number);
        } else if (value instanceof Boolean bool) {
            json.addProperty(name, bool);
        } else {
            json.addProperty(name, value.toString());
        }
    }
}
