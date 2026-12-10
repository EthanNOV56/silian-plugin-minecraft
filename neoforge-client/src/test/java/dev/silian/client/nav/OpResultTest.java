package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** M4b1b1 pure {@link OpResult}/{@link OpState} contract. */
class OpResultTest {

    @Test
    void acceptedIsTheOnlyNonTerminalState() {
        OpResult accepted = OpResult.accepted("in_flight");
        assertFalse(accepted.isTerminal());
        assertFalse(accepted.isSuccess());
        assertFalse(accepted.isFailure());
        assertEquals(OpState.ACCEPTED, accepted.state());
        assertEquals("in_flight", accepted.reason());
    }

    @Test
    void doneIsTerminalSuccess() {
        OpResult done = OpResult.done("server_confirmed");
        assertTrue(done.isTerminal());
        assertTrue(done.isSuccess());
        assertFalse(done.isFailure());
        assertEquals(OpState.DONE, done.state());
        assertEquals("server_confirmed", done.reason());
    }

    @Test
    void failedIsTerminalFailure() {
        OpResult failed = OpResult.failed("tool_broke");
        assertTrue(failed.isTerminal());
        assertFalse(failed.isSuccess());
        assertTrue(failed.isFailure());
        assertEquals(OpState.FAILED, failed.state());
    }

    @Test
    void rejectedIsTerminalFailure() {
        OpResult rejected = OpResult.rejected("protected_block");
        assertTrue(rejected.isTerminal());
        assertFalse(rejected.isSuccess());
        assertTrue(rejected.isFailure());
        assertEquals(OpState.REJECTED, rejected.state());
    }

    @Test
    void timeoutIsTerminalFailure() {
        OpResult timeout = OpResult.timeout("server_timeout");
        assertTrue(timeout.isTerminal());
        assertFalse(timeout.isSuccess());
        assertTrue(timeout.isFailure());
        assertEquals(OpState.TIMEOUT, timeout.state());
    }

    @Test
    void nullReasonNormalisesToEmpty() {
        assertEquals("", new OpResult(OpState.DONE, null).reason());
        assertEquals("", OpResult.done().reason());
        assertEquals("", OpResult.accepted().reason());
        assertEquals("", OpResult.failed().reason());
        assertEquals("", OpResult.rejected().reason());
        assertEquals("", OpResult.timeout().reason());
    }

    @Test
    void nullStateIsRejected() {
        assertThrows(NullPointerException.class, () -> new OpResult(null, "x"));
    }

    @Test
    void stateTerminalAndSuccessPredicatesAreExhaustive() {
        for (OpState state : OpState.values()) {
            switch (state) {
                case ACCEPTED -> {
                    assertFalse(state.isTerminal());
                    assertFalse(state.isSuccess());
                    assertFalse(state.isFailure());
                }
                case DONE -> {
                    assertTrue(state.isTerminal());
                    assertTrue(state.isSuccess());
                    assertFalse(state.isFailure());
                }
                case FAILED, REJECTED, TIMEOUT -> {
                    assertTrue(state.isTerminal());
                    assertFalse(state.isSuccess());
                    assertTrue(state.isFailure());
                }
            }
        }
    }

    @Test
    void recordEqualityIsValueBased() {
        assertEquals(OpResult.done("x"), new OpResult(OpState.DONE, "x"));
        assertEquals(OpResult.accepted("a").hashCode(), new OpResult(OpState.ACCEPTED, "a").hashCode());
    }

    @Test
    void factoriesCarryEmptyReasons() {
        assertEquals(OpState.ACCEPTED, OpResult.accepted().state());
        assertEquals(OpState.DONE, OpResult.done().state());
        assertEquals(OpState.FAILED, OpResult.failed().state());
        assertEquals(OpState.REJECTED, OpResult.rejected().state());
        assertEquals(OpState.TIMEOUT, OpResult.timeout().state());
    }
}
