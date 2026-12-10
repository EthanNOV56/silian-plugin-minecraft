package dev.silian.client;

/**
 * Validated request for {@code POST /v1/elytra/land}. It only bounds how long
 * the controller may steer toward the safe landing candidate captured at
 * start; the candidate itself comes from the bounded L2 scan, never from the
 * caller. A pulse that expires before touchdown releases the rotation latch
 * and leaves the truthful {@code gliding} state to L1.
 */
public record ElytraLandSpec(int durationMs) {
    static final int MIN_DURATION_MS = 100;
    static final int MAX_DURATION_MS = 15_000;
    static final int DEFAULT_DURATION_MS = 5_000;

    public ElytraLandSpec() {
        this(DEFAULT_DURATION_MS);
    }

    void validate() throws ClientException {
        if (durationMs < MIN_DURATION_MS || durationMs > MAX_DURATION_MS) {
            throw new ClientException(
                    400,
                    "invalid_duration_ms",
                    "duration_ms must be between " + MIN_DURATION_MS + " and " + MAX_DURATION_MS);
        }
    }
}
