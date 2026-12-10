package dev.silian.client.nav;

/**
 * B4b best-effort placement acknowledgement tracker.
 *
 * <p>Vanilla {@code useItemOn} writes the placed block into the client level as
 * a prediction before any server acknowledgement, and there is no generic
 * server "block placed" packet to correlate with one click. The tracker
 * therefore does <strong>not</strong> prove a server ack; it only observes the
 * client block state and requires the expected block id to remain unchanged for
 * {@link #DEFAULT_STABILITY_TICKS} consecutive ticks. This is the same
 * best-effort window the live adapter used in M4b1b2, now with explicit
 * observation phases and reasons:
 *
 * <ul>
 *   <li>{@link #REASON_AWAITING} - the prediction has not been observed yet;</li>
 *   <li>{@link #REASON_CONFIRMING} - observed, counting the stable window;</li>
 *   <li>{@link #REASON_CONFIRMED} - stable for the whole window (local only);</li>
 *   <li>{@link #REASON_ROLLED_BACK} - the predicted block reverted to air or
 *       unloaded after it was seen;</li>
 *   <li>{@link #REASON_REPLACED} - a different non-air block appeared;</li>
 *   <li>{@link #REASON_NOT_OBSERVED} - no prediction appeared before the
 *       observation budget;</li>
 *   <li>{@link #REASON_TIMEOUT} - the observation budget expired.</li>
 * </ul>
 *
 * <p>Pure and thread-confined: the live adapter observes once per client tick
 * on the client thread. A real-machine server denial can only be inferred from
 * the same client rollback; no reason in this class may be reported as a server
 * ack.
 */
public final class PlaceAckTracker {

    /** Consecutive client ticks required before a placement is accepted locally. */
    public static final int DEFAULT_STABILITY_TICKS = 12;

    /** Default observation budget in client ticks. */
    public static final int DEFAULT_OBSERVATION_TICKS = 20;

    /** The expected block has not been observed yet. */
    public static final String REASON_AWAITING = "place_awaiting_observation";
    /** The expected block is present and the stability window is running. */
    public static final String REASON_CONFIRMING = "place_confirming";
    /** The expected block stayed stable for the whole window (local only). */
    public static final String REASON_CONFIRMED = "place_confirmed_local";
    /** The prediction/placed block reverted to air or the cell unloaded. */
    public static final String REASON_ROLLED_BACK = "place_rolled_back";
    /** A different non-air block occupies the target. */
    public static final String REASON_REPLACED = "place_replaced";
    /** No prediction appeared before the observation budget. */
    public static final String REASON_NOT_OBSERVED = "place_not_observed";
    /** The observation budget expired after the prediction was seen. */
    public static final String REASON_TIMEOUT = "place_timeout";

    /** One observation phase. */
    public enum State {
        PENDING,
        CONFIRMED,
        ROLLED_BACK,
        REPLACED,
        TIMEOUT;

        /** True for a state that will not change on later observations. */
        public boolean terminal() {
            return this == CONFIRMED
                    || this == ROLLED_BACK
                    || this == REPLACED
                    || this == TIMEOUT;
        }
    }

    /** Immutable result after one observation. */
    public record Snapshot(State state, String reason, int stableTicks, int observedTicks) {
        public boolean confirmed() {
            return state == State.CONFIRMED;
        }

        public boolean terminal() {
            return state.terminal();
        }
    }

    private final String expectedBlockId;
    private final int stabilityTicks;
    private final int observationTicks;
    private boolean sawExpected;
    private int stableTicks;
    private int observedTicks;
    private State state = State.PENDING;
    private String reason = REASON_AWAITING;

    private PlaceAckTracker(String expectedBlockId, int stabilityTicks, int observationTicks) {
        if (expectedBlockId == null || expectedBlockId.isBlank()) {
            throw new IllegalArgumentException("expected block id must not be blank");
        }
        if (stabilityTicks <= 0) {
            throw new IllegalArgumentException("stabilityTicks must be positive");
        }
        if (observationTicks <= 0) {
            throw new IllegalArgumentException("observationTicks must be positive");
        }
        this.expectedBlockId = expectedBlockId;
        this.stabilityTicks = stabilityTicks;
        this.observationTicks = observationTicks;
    }

    /**
     * Tracker for a placement whose prediction the place primitive already
     * observed once ({@code PlaceController.DONE}). A first observation of air
     * is then a rollback, not "still awaiting".
     */
    public static PlaceAckTracker afterPrediction(String expectedBlockId) {
        return afterPrediction(
                expectedBlockId, DEFAULT_STABILITY_TICKS, DEFAULT_OBSERVATION_TICKS);
    }

    /** Tracker for an already-observed prediction with a custom stability window. */
    public static PlaceAckTracker afterPrediction(String expectedBlockId, int stabilityTicks) {
        return afterPrediction(
                expectedBlockId, stabilityTicks, DEFAULT_OBSERVATION_TICKS);
    }

    /** Tracker for an already-observed prediction with explicit windows. */
    public static PlaceAckTracker afterPrediction(
            String expectedBlockId, int stabilityTicks, int observationTicks) {
        PlaceAckTracker tracker =
                new PlaceAckTracker(expectedBlockId, stabilityTicks, observationTicks);
        tracker.sawExpected = true;
        return tracker;
    }

    /** Tracker starting before any prediction has been observed. */
    public static PlaceAckTracker beforeObservation(String expectedBlockId) {
        return new PlaceAckTracker(
                expectedBlockId, DEFAULT_STABILITY_TICKS, DEFAULT_OBSERVATION_TICKS);
    }

    /** The exact block id this tracker expects. */
    public String expectedBlockId() {
        return expectedBlockId;
    }

    /** Current immutable observation result. */
    public Snapshot snapshot() {
        return new Snapshot(state, reason, stableTicks, observedTicks);
    }

    /**
     * Feeds one client-thread block observation.
     *
     * @param observedBlockId the registry id currently at the target, or
     *     {@code null} when the cell is not loaded/readable
     */
    public Snapshot observe(String observedBlockId) {
        if (state.terminal()) {
            return snapshot();
        }
        observedTicks++;
        if (expectedBlockId.equals(observedBlockId)) {
            sawExpected = true;
            stableTicks++;
            if (stableTicks >= stabilityTicks) {
                state = State.CONFIRMED;
                reason = REASON_CONFIRMED;
                return snapshot();
            }
            state = State.PENDING;
            reason = REASON_CONFIRMING;
            return snapshot();
        }
        if (observedBlockId == null || isAir(observedBlockId)) {
            if (sawExpected) {
                state = State.ROLLED_BACK;
                reason = REASON_ROLLED_BACK;
                return snapshot();
            }
            if (observedTicks >= observationTicks) {
                state = State.TIMEOUT;
                reason = REASON_NOT_OBSERVED;
                return snapshot();
            }
            state = State.PENDING;
            reason = REASON_AWAITING;
            return snapshot();
        }
        // A different non-air block: the prediction either never appeared or
        // was replaced by another block/entity update.
        stableTicks = 0;
        if (sawExpected) {
            state = State.REPLACED;
            reason = REASON_REPLACED;
            return snapshot();
        }
        if (observedTicks >= observationTicks) {
            state = State.TIMEOUT;
            reason = REASON_NOT_OBSERVED;
            return snapshot();
        }
        state = State.PENDING;
        reason = REASON_AWAITING;
        return snapshot();
    }

    private static boolean isAir(String blockId) {
        return "minecraft:air".equals(blockId)
                || "minecraft:cave_air".equals(blockId)
                || "minecraft:void_air".equals(blockId);
    }
}
