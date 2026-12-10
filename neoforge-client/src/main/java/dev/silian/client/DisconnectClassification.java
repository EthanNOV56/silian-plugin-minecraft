package dev.silian.client;

/**
 * Pure lifecycle classification for {@code ClientPlayerNetworkEvent.LoggingOut}.
 * The old code labelled every logout with a non-null disconnect reason as
 * {@code kicked/error}; a normal "Save and Quit" therefore produced
 * {@code kicked/status=error/error=正在退出} and left {@code last_error} set to
 * the localized quitting message.
 *
 * <p>Only an unexpected server disconnect is a kick. A vanilla quit carries the
 * {@code multiplayer.status.quitting} reason (localized, e.g. "正在退出") and is
 * logged at INFO as {@code quit}; an explicit RPC disconnect or a failed
 * connection attempt is logged at INFO as {@code disconnect}. Both clear the
 * error field. The class is Minecraft-free so the classification is testable
 * without a game client.
 */
final class DisconnectClassification {
    static final String KICKED = "kicked";
    static final String QUIT = "quit";
    static final String DISCONNECT = "disconnect";
    /** Vanilla translation key used by ClientLevel#disconnect on normal quit. */
    static final String QUIT_REASON_KEY = "multiplayer.status.quitting";

    private DisconnectClassification() {}

    /**
     * @param disconnectRequested an explicit {@code /v1/disconnect} requested
     *     this logout
     * @param connecting an RPC connect attempt is still in flight
     * @param reason the connection's disconnection reason, possibly null
     * @param localizedQuitReason {@code Component.translatable(
     *     "multiplayer.status.quitting").getString()} in the current language
     */
    static Outcome classify(
            boolean disconnectRequested,
            boolean connecting,
            String reason,
            String localizedQuitReason) {
        boolean normal = disconnectRequested || connecting || reason == null;
        boolean quit = !normal && isQuitReason(reason, localizedQuitReason);
        if (!normal && !quit) {
            return new Outcome(KICKED, "WARN", "error", reason, true);
        }
        return new Outcome(quit ? QUIT : DISCONNECT, "INFO", "disconnected", null, false);
    }

    static boolean isQuitReason(String reason, String localizedQuitReason) {
        if (reason == null) {
            return false;
        }
        String value = reason.trim();
        if (value.equals(QUIT_REASON_KEY)) {
            return true;
        }
        return localizedQuitReason != null && !localizedQuitReason.isBlank()
                && value.equals(localizedQuitReason.trim());
    }

    /**
     * Lifecycle log decision. {@code event} doubles as the log action; normal
     * quit/disconnect uses INFO + {@code disconnected}, only a server kick uses
     * WARN + {@code error} and carries the reason.
     */
    record Outcome(String event, String level, String status, String error, boolean kicked) {}
}
