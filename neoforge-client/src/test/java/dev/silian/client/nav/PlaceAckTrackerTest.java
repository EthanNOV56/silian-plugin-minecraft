package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** B4b best-effort placement observation window. */
final class PlaceAckTrackerTest {

    private static final String DIRT = "minecraft:dirt";

    @Test
    void requiresTheWholeStabilityWindowAndNeverClaimsAServerAck() {
        PlaceAckTracker tracker = PlaceAckTracker.beforeObservation(DIRT);

        for (int tick = 1; tick <= PlaceAckTracker.DEFAULT_STABILITY_TICKS; tick++) {
            PlaceAckTracker.Snapshot snapshot = tracker.observe(DIRT);
            if (tick < PlaceAckTracker.DEFAULT_STABILITY_TICKS) {
                assertEquals(PlaceAckTracker.State.PENDING, snapshot.state());
                assertEquals(PlaceAckTracker.REASON_CONFIRMING, snapshot.reason());
                assertEquals(tick, snapshot.stableTicks());
                assertFalse(snapshot.terminal());
            } else {
                assertEquals(PlaceAckTracker.State.CONFIRMED, snapshot.state());
                assertEquals(PlaceAckTracker.REASON_CONFIRMED, snapshot.reason());
                assertEquals(PlaceAckTracker.DEFAULT_STABILITY_TICKS, snapshot.stableTicks());
                assertTrue(snapshot.terminal());
                assertTrue(snapshot.confirmed());
            }
        }
        assertEquals(PlaceAckTracker.REASON_CONFIRMED, tracker.snapshot().reason());
    }

    @Test
    void rollbackAfterAPredictionIsExplicit() {
        PlaceAckTracker tracker = PlaceAckTracker.afterPrediction(DIRT);

        assertEquals(PlaceAckTracker.State.PENDING, tracker.observe(DIRT).state());
        PlaceAckTracker.Snapshot rolled = tracker.observe("minecraft:air");

        assertEquals(PlaceAckTracker.State.ROLLED_BACK, rolled.state());
        assertEquals(PlaceAckTracker.REASON_ROLLED_BACK, rolled.reason());
        assertTrue(rolled.terminal());
    }

    @Test
    void unloadedCellAfterAPredictionCountsAsRollback() {
        PlaceAckTracker tracker = PlaceAckTracker.afterPrediction(DIRT);

        PlaceAckTracker.Snapshot rolled = tracker.observe(null);

        assertEquals(PlaceAckTracker.State.ROLLED_BACK, rolled.state());
        assertEquals(PlaceAckTracker.REASON_ROLLED_BACK, rolled.reason());
    }

    @Test
    void aDifferentBlockAfterAPredictionIsReplaced() {
        PlaceAckTracker tracker = PlaceAckTracker.afterPrediction(DIRT);
        tracker.observe(DIRT);

        PlaceAckTracker.Snapshot replaced = tracker.observe("minecraft:stone");

        assertEquals(PlaceAckTracker.State.REPLACED, replaced.state());
        assertEquals(PlaceAckTracker.REASON_REPLACED, replaced.reason());
    }

    @Test
    void noPredictionBeforeTheBudgetIsNotObserved() {
        PlaceAckTracker tracker = PlaceAckTracker.beforeObservation(DIRT);

        PlaceAckTracker.Snapshot last = null;
        for (int tick = 0; tick < PlaceAckTracker.DEFAULT_OBSERVATION_TICKS; tick++) {
            last = tracker.observe("minecraft:air");
        }

        assertEquals(PlaceAckTracker.State.TIMEOUT, last.state());
        assertEquals(PlaceAckTracker.REASON_NOT_OBSERVED, last.reason());
        assertTrue(last.terminal());
    }

    @Test
    void customStabilityWindowIsHonoured() {
        PlaceAckTracker tracker = PlaceAckTracker.afterPrediction(DIRT, 3);

        assertEquals(PlaceAckTracker.State.PENDING, tracker.observe(DIRT).state());
        assertEquals(PlaceAckTracker.State.PENDING, tracker.observe(DIRT).state());
        assertEquals(PlaceAckTracker.State.CONFIRMED, tracker.observe(DIRT).state());
    }

    @Test
    void terminalStateIsStickyAndSnapshotsStayStable() {
        PlaceAckTracker tracker = PlaceAckTracker.afterPrediction(DIRT, 1);
        PlaceAckTracker.Snapshot confirmed = tracker.observe(DIRT);
        PlaceAckTracker.Snapshot again = tracker.observe("minecraft:stone");

        assertEquals(confirmed.state(), again.state());
        assertEquals(confirmed.reason(), again.reason());
        assertEquals(confirmed.stableTicks(), again.stableTicks());
    }
}
