package dev.silian.client;

/**
 * Validated request for {@code POST /v1/elytra/glide}. It carries only a
 * bounded look-control pulse: an optional absolute target pitch (-90..90,
 * negative looks up) and an optional relative yaw change (-180..180), plus a
 * short duration (100-5000 ms). It never carries a destination, speed or
 * velocity override; vanilla fall-flying derives the movement from the look
 * vector, and E7 only writes that look vector like a mouse/turn would.
 *
 * <p>At least one of pitch/yaw_delta must be present; {@code stop} is the
 * separate release primitive.
 */
public record ElytraGlideSpec(Float pitch, Float yawDelta, int durationMs) {
    static final int MIN_DURATION_MS = 100;
    static final int MAX_DURATION_MS = 5_000;

    void validate() throws ClientException {
        if (pitch == null && yawDelta == null) {
            throw new ClientException(
                    400, "invalid_control", "glide requires pitch or yaw_delta");
        }
        if (pitch != null && (!Float.isFinite(pitch) || pitch < -90.0F || pitch > 90.0F)) {
            throw new ClientException(400, "invalid_pitch", "pitch must be between -90 and 90");
        }
        if (yawDelta != null
                && (!Float.isFinite(yawDelta) || yawDelta < -180.0F || yawDelta > 180.0F)) {
            throw new ClientException(
                    400, "invalid_yaw_delta", "yaw_delta must be between -180 and 180");
        }
        if (durationMs < MIN_DURATION_MS || durationMs > MAX_DURATION_MS) {
            throw new ClientException(
                    400,
                    "invalid_duration_ms",
                    "duration_ms must be between " + MIN_DURATION_MS + " and " + MAX_DURATION_MS);
        }
    }
}
