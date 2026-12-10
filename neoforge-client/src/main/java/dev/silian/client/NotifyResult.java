package dev.silian.client;

/**
 * Result of a dev/owner progress notification. The delivery channel is decided on the
 * client thread before the message is handed to vanilla.
 */
public record NotifyResult(Delivery delivery) {
    public enum Delivery {
        /** Singleplayer normal public chat. */
        CHAT("chat"),
        /** Multiplayer private message through the fixed {@code msg <target> <message>} command. */
        PRIVATE("private"),
        /** Multiplayer local action bar; never broadcast to the server. */
        ACTION_BAR("action_bar");

        private final String wireName;

        Delivery(String wireName) {
            this.wireName = wireName;
        }

        public String wireName() {
            return wireName;
        }
    }
}
