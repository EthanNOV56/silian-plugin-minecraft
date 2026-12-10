package dev.silian.client;

/**
 * Pure delivery decision for {@code /v1/notify}. The caller (client thread) performs the
 * actual send; this helper only selects the channel and, for private delivery, builds the
 * one fixed command shape.
 */
final class NotifyDelivery {
    private static final String PRIVATE_COMMAND_PREFIX = "msg ";

    private NotifyDelivery() {}

    record Plan(NotifyResult.Delivery delivery, String command) {}

    /**
     * Decide how a validated notification is delivered. {@code target} is the already
     * validated owner name or {@code null} when the caller omitted it.
     */
    static Plan plan(boolean singleplayer, String message, String target) {
        if (singleplayer) {
            return new Plan(NotifyResult.Delivery.CHAT, null);
        }
        if (target != null && !target.isBlank()) {
            return new Plan(NotifyResult.Delivery.PRIVATE, PRIVATE_COMMAND_PREFIX + target + " " + message);
        }
        return new Plan(NotifyResult.Delivery.ACTION_BAR, null);
    }
}
