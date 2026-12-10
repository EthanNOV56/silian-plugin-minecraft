package dev.silian.client;

import com.google.gson.JsonObject;

/**
 * Lifecycle status of the L2 merchant primitive exposed by
 * {@code /v1/trade/status}. {@code state}/{@code action} follow the E1 container
 * vocabulary so L1 can treat container and merchant windows the same way;
 * {@code selected}/{@code offers}/{@code uses}/{@code max_uses} are additive
 * merchant facts. A failed primitive reports a stable {@code error} code and
 * closes its own menu.
 */
public record TradeStatus(
        String state,
        String action,
        boolean menuOpen,
        Integer containerId,
        String type,
        String title,
        Integer selected,
        int offers,
        Integer entityId,
        String entityType,
        String profession,
        int level,
        int xp,
        int slot,
        String item,
        int count,
        int uses,
        int maxUses,
        String error,
        String stopReason) {
    public static final String IDLE = "idle";
    public static final String OPENING = "opening";
    public static final String OPENED = "opened";
    public static final String APPLYING = "applying";
    public static final String CLOSED = "closed";
    public static final String FAILED = "failed";
    public static final String CANCELLED = "cancelled";
    public static final String DISCONNECTED = "disconnected";

    public static final String ACTION_NONE = "none";
    public static final String ACTION_OPEN = "open";
    public static final String ACTION_SELECT = "select";
    public static final String ACTION_TRADE = "trade";
    public static final String ACTION_CLOSE = "close";

    static TradeStatus idle() {
        return new TradeStatus(
                IDLE, ACTION_NONE, false, null, null, null, null, 0, null, null, null,
                0, 0, -1, null, 0, 0, 0, null, null);
    }

    static TradeStatus closed() {
        return new TradeStatus(
                CLOSED, ACTION_CLOSE, false, null, null, null, null, 0, null, null, null,
                0, 0, -1, null, 0, 0, 0, null, null);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("state", state);
        json.addProperty("action", action);
        json.addProperty("menu_open", menuOpen);
        json.addProperty("container_id", containerId);
        json.addProperty("type", type);
        json.addProperty("title", title);
        json.addProperty("selected", selected);
        json.addProperty("offers", offers);
        json.addProperty("entity_id", entityId);
        json.addProperty("entity_type", entityType);
        json.addProperty("profession", profession);
        json.addProperty("level", level);
        json.addProperty("xp", xp);
        json.addProperty("slot", slot);
        json.addProperty("item", item);
        json.addProperty("count", count);
        json.addProperty("uses", uses);
        json.addProperty("max_uses", maxUses);
        json.addProperty("error", error);
        json.addProperty("stop_reason", stopReason);
        return json;
    }
}
