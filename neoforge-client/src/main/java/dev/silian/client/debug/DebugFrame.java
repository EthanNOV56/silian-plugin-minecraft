package dev.silian.client.debug;

import com.google.gson.JsonObject;

/**
 * One read-only client-tick observation: current GUI screen, player pose, raw
 * movement input and the existing navigation/combat/block-operation status
 * views.
 *
 * <p>Every nested record is nullable. A frame may be sampled before a player
 * exists (title screen) or while combat/navigation is idle; a null block is
 * omitted from the JSON instead of being invented. {@code screen} is the fully
 * qualified {@code Screen} class currently open, or null when no GUI is open.
 * The recorder only samples frames while a debug session is active, so the
 * default-off path allocates nothing.
 */
public record DebugFrame(
        Player player, Input input, Nav nav, Combat combat, BlockOp blockOp, String screen) {

    public JsonObject toJson(long tick, String dimension, String time) {
        JsonObject json = new JsonObject();
        json.addProperty("tick", tick);
        json.addProperty("t", time);
        json.addProperty("dimension", dimension);
        json.addProperty("screen", screen);
        if (player != null) {
            json.add("player", player.toJson());
        }
        if (input != null) {
            json.add("input", input.toJson());
        }
        if (nav != null) {
            json.add("nav", nav.toJson());
        }
        if (combat != null) {
            json.add("combat", combat.toJson());
        }
        if (blockOp != null) {
            json.add("block_op", blockOp.toJson());
        }
        return json;
    }

    /**
     * Player pose plus the two status scalars that make frame data usable
     * without joining against another stream. {@code blockX/Y/Z} is the foot
     * block position used for section selection.
     */
    public record Player(
            double x,
            double y,
            double z,
            float yaw,
            float pitch,
            boolean onGround,
            double health,
            int food,
            int blockX,
            int blockY,
            int blockZ) {
        public JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            json.addProperty("yaw", yaw);
            json.addProperty("pitch", pitch);
            json.addProperty("on_ground", onGround);
            json.addProperty("health", health);
            json.addProperty("food", food);
            json.addProperty("block_x", blockX);
            json.addProperty("block_y", blockY);
            json.addProperty("block_z", blockZ);
            return json;
        }
    }

    /** Raw client movement input, sampled before it is consumed by physics. */
    public record Input(
            boolean up,
            boolean down,
            boolean left,
            boolean right,
            boolean jumping,
            boolean sprinting,
            boolean shifting,
            float forwardImpulse,
            float leftImpulse) {
        public JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("up", up);
            json.addProperty("down", down);
            json.addProperty("left", left);
            json.addProperty("right", right);
            json.addProperty("jumping", jumping);
            json.addProperty("sprinting", sprinting);
            json.addProperty("shifting", shifting);
            json.addProperty("forward_impulse", forwardImpulse);
            json.addProperty("left_impulse", leftImpulse);
            return json;
        }
    }

    /**
     * Projection of {@code NavigationStatus}. Only fields present on the
     * existing status contract are copied; no extra world facts are added.
     */
    public record Nav(
            String state,
            String engine,
            int pathNodes,
            double pathCost,
            int replans,
            long planMs,
            String blockedReason,
            String error,
            BlockOp blockOp) {
        public JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("state", state);
            json.addProperty("engine", engine);
            json.addProperty("path_nodes", pathNodes);
            json.addProperty("path_cost", pathCost);
            json.addProperty("replans", replans);
            json.addProperty("plan_ms", planMs);
            json.addProperty("blocked_reason", blockedReason);
            json.addProperty("error", error);
            json.add("block_op", blockOp == null ? null : blockOp.toJson());
            return json;
        }
    }

    /** Projection of {@code CombatStatus}; no entity ids, UUIDs or coordinates. */
    public record Combat(
            String state,
            String mode,
            String targetType,
            int targets,
            int kills,
            double health,
            boolean shieldReady,
            String weapon,
            String stopReason,
            String error,
            String style,
            String outputMode) {
        public JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("state", state);
            json.addProperty("mode", mode);
            json.addProperty("target_type", targetType);
            json.addProperty("targets", targets);
            json.addProperty("kills", kills);
            json.addProperty("health", health);
            json.addProperty("shield_ready", shieldReady);
            json.addProperty("weapon", weapon);
            json.addProperty("stop_reason", stopReason);
            json.addProperty("error", error);
            json.addProperty("style", style);
            json.addProperty("output_mode", outputMode);
            return json;
        }
    }

    /** Projection of {@code NavigationStatus.BlockOp}. */
    public record BlockOp(String kind, String state, String reason, int index, int x, int y, int z) {
        public JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("kind", kind);
            json.addProperty("state", state);
            json.addProperty("reason", reason);
            json.addProperty("index", index);
            json.addProperty("x", x);
            json.addProperty("y", y);
            json.addProperty("z", z);
            return json;
        }
    }
}
