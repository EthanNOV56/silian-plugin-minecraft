package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class DisconnectClassificationTest {
    private static final String QUIT_ZH = "正在退出";

    @Test
    void normalVanillaQuitIsInfoQuitNotKicked() {
        DisconnectClassification.Outcome outcome =
                DisconnectClassification.classify(false, false, QUIT_ZH, QUIT_ZH);

        assertFalse(outcome.kicked());
        assertEquals("quit", outcome.event());
        assertEquals("INFO", outcome.level());
        assertEquals("disconnected", outcome.status());
        assertNull(outcome.error());
    }

    @Test
    void localizedAndLiteralQuitReasonsAreRecognized() {
        assertTrue(DisconnectClassification.isQuitReason("Disconnecting", "Disconnecting"));
        assertTrue(DisconnectClassification.isQuitReason("Disconnecting", "Disconnecting"));
        assertTrue(DisconnectClassification.isQuitReason(
                DisconnectClassification.QUIT_REASON_KEY, "正在退出"));
        assertTrue(DisconnectClassification.isQuitReason("  " + QUIT_ZH + "  ", QUIT_ZH));
        assertFalse(DisconnectClassification.isQuitReason(null, QUIT_ZH));
        assertFalse(DisconnectClassification.isQuitReason("You are banned", QUIT_ZH));
    }

    @Test
    void explicitDisconnectIsInfoDisconnect() {
        DisconnectClassification.Outcome outcome =
                DisconnectClassification.classify(true, false, QUIT_ZH, QUIT_ZH);

        assertFalse(outcome.kicked());
        assertEquals("disconnect", outcome.event());
        assertEquals("INFO", outcome.level());
        assertEquals("disconnected", outcome.status());
        assertNull(outcome.error());
    }

    @Test
    void failedConnectAttemptIsNotAServerKick() {
        DisconnectClassification.Outcome outcome =
                DisconnectClassification.classify(false, true, "Connection refused", "正在退出");

        assertFalse(outcome.kicked());
        assertEquals("disconnect", outcome.event());
        assertEquals("INFO", outcome.level());
        assertNull(outcome.error());
    }

    @Test
    void nullReasonIsAPlainDisconnect() {
        DisconnectClassification.Outcome outcome =
                DisconnectClassification.classify(false, false, null, QUIT_ZH);

        assertFalse(outcome.kicked());
        assertEquals("disconnect", outcome.event());
        assertEquals("INFO", outcome.level());
        assertNull(outcome.error());
    }

    @Test
    void unexpectedServerReasonIsKickedAtWarnWithError() {
        DisconnectClassification.Outcome outcome =
                DisconnectClassification.classify(false, false, "You are banned", QUIT_ZH);

        assertTrue(outcome.kicked());
        assertEquals("kicked", outcome.event());
        assertEquals("WARN", outcome.level());
        assertEquals("error", outcome.status());
        assertEquals("You are banned", outcome.error());
    }
}
