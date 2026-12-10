package dev.silian.client;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

/**
 * Read-only status of the L2 container window primitive exposed by
 * {@code /v1/container/status}. {@code state} describes the menu lifecycle and
 * {@code action} the most recent primitive; a transfer reports
 * {@code requested}/{@code moved} plus the range tokens.
 */
public record ContainerStatus(
        String state,
        String action,
        boolean menuOpen,
        Integer containerId,
        String containerType,
        String title,
        String item,
        int requested,
        int moved,
        String from,
        String to,
        int slot,
        int button,
        boolean quick,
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
    public static final String ACTION_TRANSFER = "transfer";
    public static final String ACTION_CLICK = "click";
    public static final String ACTION_CLOSE = "close";

    static ContainerStatus idle() {
        return new ContainerStatus(
                IDLE, ACTION_NONE, false, null, null, null,
                null, 0, 0, null, null, -1, 0, false, null, null);
    }

    static ContainerStatus closed() {
        return new ContainerStatus(
                CLOSED, ACTION_CLOSE, false, null, null, null,
                null, 0, 0, null, null, -1, 0, false, null, null);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("state", state);
        json.addProperty("action", action);
        json.addProperty("menu_open", menuOpen);
        json.addProperty("container_id", containerId);
        json.addProperty("container_type", containerType);
        json.addProperty("title", title);
        json.addProperty("item", item);
        json.addProperty("requested", requested);
        json.addProperty("moved", moved);
        json.addProperty("from", from);
        json.addProperty("to", to);
        json.addProperty("slot", slot);
        json.addProperty("button", button);
        json.addProperty("quick", quick);
        json.addProperty("error", error);
        json.addProperty("stop_reason", stopReason);
        return json;
    }

    @Override
    public String toString() {
        return "ContainerStatus[state=" + state
                + ", action=" + action
                + ", menuOpen=" + menuOpen
                + ", containerType=" + containerType
                + ", item=" + item
                + ", requested=" + requested
                + ", moved=" + moved
                + ", from=" + from
                + ", to=" + to
                + ", slot=" + slot
                + ", button=" + button
                + ", quick=" + quick
                + ", error=" + error
                + ", stopReason=" + stopReason + "]";
    }
}
