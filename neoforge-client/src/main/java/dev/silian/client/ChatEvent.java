package dev.silian.client;

import com.google.gson.JsonObject;
import java.util.UUID;

public record ChatEvent(
        long cursor,
        String eventId,
        String type,
        String senderName,
        UUID senderUuid,
        String message,
        String server,
        String dimension,
        String timestamp,
        boolean self,
        String reason) {
    /** Legacy shape for chat/combat events that carry no extra reason. */
    public ChatEvent(
            long cursor,
            String eventId,
            String type,
            String senderName,
            UUID senderUuid,
            String message,
            String server,
            String dimension,
            String timestamp,
            boolean self) {
        this(cursor, eventId, type, senderName, senderUuid, message, server, dimension, timestamp, self, null);
    }

    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("cursor", cursor);
        json.addProperty("event_id", eventId);
        json.addProperty("type", type);
        json.addProperty("sender_name", senderName);
        json.addProperty("sender_uuid", senderUuid == null ? null : senderUuid.toString());
        json.addProperty("message", message);
        json.addProperty("server", server);
        json.addProperty("dimension", dimension);
        json.addProperty("timestamp", timestamp);
        json.addProperty("self", self);
        if (reason != null) {
            json.addProperty("reason", reason);
        }
        return json;
    }
}
