package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class AutoEatBackoffTest {
    @Test
    void failuresBackOffTwentyFortyEightyThenStayAtEighty() {
        AutoEatBackoff backoff = new AutoEatBackoff();

        assertEquals(20, backoff.onFailure());
        assertEquals(1, backoff.failures());
        assertEquals(40, backoff.onFailure());
        assertEquals(80, backoff.onFailure());
        assertEquals(80, backoff.onFailure());
        assertEquals(80, backoff.onFailure());
        assertEquals(5, backoff.failures());
        assertTrue(backoff.suspended());
        assertFalse(backoff.failures() > AutoEatBackoff.MAX_FAILURES);
    }

    @Test
    void eighteenFailureAttemptsBecomeAtMostFiveRealAttempts() {
        AutoEatBackoff backoff = new AutoEatBackoff();
        int attempts = 0;
        for (int ignored = 0; ignored < 18; ignored++) {
            if (backoff.suspended()) {
                break;
            }
            attempts++;
            backoff.onFailure();
        }
        assertEquals(AutoEatBackoff.MAX_FAILURES, attempts);
        assertTrue(backoff.suspended());
    }

    @Test
    void resetClearsSuspensionForANewEligibilityEpisode() {
        AutoEatBackoff backoff = new AutoEatBackoff();
        for (int i = 0; i < AutoEatBackoff.MAX_FAILURES; i++) {
            backoff.onFailure();
        }
        assertTrue(backoff.suspended());

        backoff.reset();
        assertEquals(0, backoff.failures());
        assertFalse(backoff.suspended());
        assertEquals(20, backoff.onFailure());
    }

    @Test
    void threeCombatBusyDeferralsDoNotCountAsFailures() {
        AutoEatBackoff backoff = new AutoEatBackoff();
        assertEquals(AutoEatBackoff.COMBAT_BUSY_DEFER_TICKS, backoff.onCombatBusy());
        assertEquals(AutoEatBackoff.COMBAT_BUSY_DEFER_TICKS, backoff.onCombatBusy());
        assertEquals(AutoEatBackoff.COMBAT_BUSY_DEFER_TICKS, backoff.onCombatBusy());

        assertEquals(0, backoff.failures(),
                "the live 12:02:48/54/56 item_use_busy sequence must not suspend eating");
        assertFalse(backoff.suspended());
        assertEquals(20, backoff.onFailure(), "a real failure still backs off normally");
    }

    @Test
    void errorCodeKeepsClientExceptionCodeAndClassName() {
        assertEquals(
                "item_use_busy",
                AutoEatBackoff.errorCode(
                        new ClientException(409, "item_use_busy", "Another item use is active")));
        assertEquals(
                "IllegalStateException",
                AutoEatBackoff.errorCode(new IllegalStateException("no food")));
        assertEquals("unknown", AutoEatBackoff.errorCode(null));
    }
}
