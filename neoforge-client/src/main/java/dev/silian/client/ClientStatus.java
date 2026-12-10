package dev.silian.client;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.UUID;

public record ClientStatus(
        String connectionState,
        boolean playerPresent,
        String playerName,
        UUID playerUuid,
        String server,
        String dimension,
        Double x,
        Double y,
        Double z,
        Float yaw,
        Float pitch,
        Float health,
        Integer food,
        String lastError,
        String followState,
        String followTarget,
        String followError,
        String mode,
        WorldStatus world,
        boolean paused,
        String screen,
        MovementStatus movement,
        /** Live player fact; null when unknown/not connected. */
        Boolean alive,
        /** Ticks since the last observed respawn; null before the first death. */
        Integer sinceRespawnTicks) {
    /** Shape before the additive respawn facts. */
    public ClientStatus(
            String connectionState,
            boolean playerPresent,
            String playerName,
            UUID playerUuid,
            String server,
            String dimension,
            Double x,
            Double y,
            Double z,
            Float yaw,
            Float pitch,
            Float health,
            Integer food,
            String lastError,
            String followState,
            String followTarget,
            String followError,
            String mode,
            WorldStatus world,
            boolean paused,
            String screen,
            MovementStatus movement) {
        this(connectionState, playerPresent, playerName, playerUuid, server, dimension,
                x, y, z, yaw, pitch, health, food, lastError, followState, followTarget,
                followError, mode, world, paused, screen, movement, null, null);
    }

    public static ClientStatus disconnected(String lastError) {
        return new ClientStatus(
                "disconnected", false, null, null, null, null, null, null, null, null, null, null, null, lastError,
                "disconnected", null, null, "title", WorldStatus.disabled("title"), false, null,
                MovementStatus.idle(), null, null);
    }

    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("connection_state", connectionState);
        json.addProperty("player_present", playerPresent);
        json.addProperty("player_name", playerName);
        json.addProperty("player_uuid", playerUuid == null ? null : playerUuid.toString());
        json.addProperty("server", server);
        json.addProperty("dimension", dimension);
        json.addProperty("x", x);
        json.addProperty("y", y);
        json.addProperty("z", z);
        json.addProperty("yaw", yaw);
        json.addProperty("pitch", pitch);
        json.addProperty("health", health);
        json.addProperty("food", food);
        json.addProperty("last_error", lastError);
        json.addProperty("follow_state", followState);
        json.addProperty("follow_target", followTarget);
        json.addProperty("follow_error", followError);
        json.addProperty("mode", mode);
        json.add("world", world == null ? JsonNull.INSTANCE : world.toSummaryJson());
        json.addProperty("paused", paused);
        json.addProperty("screen", screen);
        json.add("movement", movement == null ? JsonNull.INSTANCE : movement.toJson());
        json.addProperty("alive", alive);
        json.addProperty("since_respawn_ticks", sinceRespawnTicks);
        return json;
    }
}
