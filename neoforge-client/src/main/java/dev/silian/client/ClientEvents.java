package dev.silian.client;

import java.util.Optional;

/** Control-event payloads for the client lifecycle journal. */
final class ClientEvents {
    static final String STOPPING = "client_stopping";
    static final String REASON_DISCONNECT = "disconnect";
    static final String REASON_SHUTDOWN = "shutdown";

    private ClientEvents() {}

    /**
     * Publish one {@code client_stopping} event with the frozen reason. The
     * event carries no coordinates; the journal cursor/timestamp are added by
     * {@link EventJournal}. Callers publish before closing the RPC server.
     */
    static Optional<ChatEvent> stopping(EventJournal journal, String reason) {
        if (journal == null) {
            return Optional.empty();
        }
        // /v1/stop only stops actions and never closes the RPC server, so
        // rpc_stop is not a lifecycle reason. Unknown reasons are ignored
        // rather than silently reusing one of the documented values.
        if (!REASON_DISCONNECT.equals(reason) && !REASON_SHUTDOWN.equals(reason)) {
            return Optional.empty();
        }
        String safeReason = reason;
        return journal.offer(
                new Object(),
                STOPPING,
                null,
                null,
                "client stopping: " + safeReason,
                null,
                null,
                false,
                safeReason);
    }
}
