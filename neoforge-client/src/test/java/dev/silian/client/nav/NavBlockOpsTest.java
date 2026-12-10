package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

/** M4b1b1 {@link NavBlockOps} default-method contract. */
class NavBlockOpsTest {

    /** Synchronous implementation overriding only the two required methods. */
    private static final class SynchronousOps implements NavBlockOps {
        int breaks;
        int places;

        @Override
        public OpResult breakBlock(int x, int y, int z) {
            breaks++;
            return OpResult.done("broke");
        }

        @Override
        public OpResult placeBlock(int x, int y, int z) {
            places++;
            return OpResult.done("placed");
        }
    }

    @Test
    void defaultPollKeepsAnUnfinishedOperationPending() {
        NavBlockOps ops = new SynchronousOps();
        OpResult result = ops.poll();
        assertEquals(OpState.ACCEPTED, result.state());
        assertFalse(result.isTerminal());
        assertEquals("pending", result.reason());
    }

    @Test
    void defaultIsBusyIsFalse() {
        assertFalse(new SynchronousOps().isBusy());
    }

    @Test
    void defaultCancelIsANoOp() {
        new SynchronousOps().cancel();
    }

    @Test
    void synchronousImplementationStillReportsDone() {
        SynchronousOps ops = new SynchronousOps();
        assertEquals(OpState.DONE, ops.breakBlock(1, 2, 3).state());
        assertEquals(OpState.DONE, ops.placeBlock(4, 5, 6).state());
        assertEquals(1, ops.breaks);
        assertEquals(1, ops.places);
    }

    @Test
    void interfaceIsAFunctionalPairNotABusyPollLoop() {
        NavBlockOps synchronous = new SynchronousOps();
        // The executor may use a DONE start result without ever polling.
        assertEquals(OpState.DONE, synchronous.breakBlock(0, 0, 0).state());
        assertFalse(synchronous.isBusy());
    }
}
