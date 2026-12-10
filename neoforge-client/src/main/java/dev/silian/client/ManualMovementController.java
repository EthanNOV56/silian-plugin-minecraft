package dev.silian.client;

import java.util.Set;
import java.util.function.LongSupplier;

/**
 * Single-flight, request-driven manual movement. It only carries state and
 * wall-clock duration; Minecraft Input is written by LocalPlayerController on
 * the client thread. The onStart callback is used to cancel follow and clear
 * stale input before movement begins.
 */
final class ManualMovementController {
    static final int MIN_DURATION_MS = 200;
    static final int MAX_DURATION_MS = 3_000;
    static final Set<String> DIRECTIONS = Set.of("forward", "back", "left", "right");

    private final LongSupplier clock;
    private final Runnable onStart;
    private String state = MovementStatus.IDLE;
    private String direction;
    private long endAtMillis;

    ManualMovementController(LongSupplier clock) {
        this(clock, () -> {});
    }

    ManualMovementController(LongSupplier clock, Runnable onStart) {
        if (clock == null || onStart == null) {
            throw new NullPointerException("clock and onStart are required");
        }
        this.clock = clock;
        this.onStart = onStart;
    }

    static boolean isValidDirection(String direction) {
        return direction != null && DIRECTIONS.contains(direction);
    }

    static void validateDirection(String direction) throws ClientException {
        if (!isValidDirection(direction)) {
            throw new ClientException(
                    400, "invalid_move_direction", "direction must be forward, back, left or right");
        }
    }

    static void validateDuration(int durationMs) throws ClientException {
        if (durationMs < MIN_DURATION_MS || durationMs > MAX_DURATION_MS) {
            throw new ClientException(
                    400, "invalid_move_duration", "duration_ms must be between 200 and 3000");
        }
    }

    synchronized MovementStatus start(String requestedDirection, int durationMs) throws ClientException {
        if (MovementStatus.MOVING.equals(state)) {
            throw new ClientException(409, "movement_busy", "A manual movement is already active");
        }
        validateDirection(requestedDirection);
        validateDuration(durationMs);
        onStart.run();
        state = MovementStatus.MOVING;
        direction = requestedDirection;
        endAtMillis = clock.getAsLong() + durationMs;
        return statusLocked(clock.getAsLong());
    }

    synchronized MovementStatus status() {
        long now = clock.getAsLong();
        expireByTimeLocked(now);
        return statusLocked(now);
    }

    /**
     * Called from the client thread before applying input and from the tick
     * watchdog. Returns true only while an eligible, unexpired movement is
     * active. A false result also marks the movement idle so the caller can
     * clear the Input fields.
     */
    synchronized boolean expireIfNeeded(boolean eligible) {
        if (!MovementStatus.MOVING.equals(state)) {
            return false;
        }
        if (!eligible || clock.getAsLong() >= endAtMillis) {
            clearLocked();
            return false;
        }
        return true;
    }

    synchronized boolean isMoving() {
        return MovementStatus.MOVING.equals(state);
    }

    synchronized boolean blocksFollow() {
        return MovementStatus.MOVING.equals(state);
    }

    synchronized MovementPlan plan() {
        return MovementStatus.MOVING.equals(state) ? MovementPlan.forDirection(direction) : null;
    }

    synchronized void stop() {
        clearLocked();
    }

    private void expireByTimeLocked(long now) {
        if (MovementStatus.MOVING.equals(state) && now >= endAtMillis) {
            clearLocked();
        }
    }

    private MovementStatus statusLocked(long now) {
        if (!MovementStatus.MOVING.equals(state)) {
            return MovementStatus.idle();
        }
        return new MovementStatus(
                MovementStatus.MOVING, direction, Math.max(0L, endAtMillis - now));
    }

    private void clearLocked() {
        state = MovementStatus.IDLE;
        direction = null;
        endAtMillis = 0L;
    }
}
