package dev.silian.client;

/**
 * Validated control request for {@code POST /v1/vehicle/control}. It only
 * carries which riding controls to hold and for how long; it never carries a
 * destination, waypoint, yaw or route. Duration is bounded so an interrupted L1
 * cannot leave a boat throttling forward forever: the controller releases the
 * latch on the client tick deadline and {@code /v1/vehicle/stop} clears it
 * immediately.
 *
 * <p>The direction vocabulary matches mineflayer's {@code setControlState}
 * subset usable while riding (forward/back/left/right/jump). At least one
 * control must be true; the {@code stop} primitive is separate.
 */
public record VehicleControlSpec(
        boolean forward,
        boolean back,
        boolean left,
        boolean right,
        boolean jump,
        int durationMs) {
    static final int MIN_DURATION_MS = 100;
    static final int MAX_DURATION_MS = 5_000;

    boolean any() {
        return forward || back || left || right || jump;
    }

    /**
     * Defensive validation shared by the RPC layer (through the action) and
     * direct controller callers. Codes are stable: {@code invalid_control}
     * when no control is requested, {@code invalid_duration_ms} when the
     * bounded hold window is violated.
     */
    void validate() throws ClientException {
        if (!any()) {
            throw new ClientException(
                    400,
                    "invalid_control",
                    "At least one of forward, back, left, right or jump must be true");
        }
        if (durationMs < MIN_DURATION_MS || durationMs > MAX_DURATION_MS) {
            throw new ClientException(
                    400,
                    "invalid_duration_ms",
                    "duration_ms must be between " + MIN_DURATION_MS + " and " + MAX_DURATION_MS);
        }
    }
}
