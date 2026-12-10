package dev.silian.client;

/**
 * One in-memory PNG capture. {@code data_base64} is deliberately not part of
 * this type: the RPC layer adds it only to the HTTP response, so captures can
 * never leak into structured logs through a record's string form.
 */
public record ScreenshotResult(
        byte[] png,
        int width,
        int height,
        String sha256,
        String capturedAt,
        String dimension,
        long timeOfDay,
        float yaw,
        float pitch,
        boolean hudHidden) {
    public int bytes() {
        return png.length;
    }

    @Override
    public String toString() {
        return "ScreenshotResult[width=" + width
                + ", height=" + height
                + ", bytes=" + png.length
                + ", sha256=" + sha256
                + ", capturedAt=" + capturedAt
                + ", dimension=" + dimension
                + ", timeOfDay=" + timeOfDay
                + ", yaw=" + yaw
                + ", pitch=" + pitch
                + ", hudHidden=" + hudHidden
                + "]";
    }
}
