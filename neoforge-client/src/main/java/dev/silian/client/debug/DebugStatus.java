package dev.silian.client.debug;

import com.google.gson.JsonObject;

/**
 * Response body of {@code GET /v1/debug/status} and the recorder's internal
 * snapshot. {@code recording} is false before the first session and after a
 * stop/timeout; the last session's counters and directory remain visible so an
 * L1 caller can still collect its artifacts.
 *
 * <p>{@code bytes} is the current on-disk size of the session artifacts and is
 * what {@code max_mb} bounds. {@code bytesWritten} is the cumulative write
 * volume, kept only as a diagnostic. {@code stopReason} is null while recording
 * and becomes {@code manual|max_seconds|max_bytes|world_unload|shutdown|io_error}
 * after the session ends, so an owner can see an automatic stop without opening
 * the manifest. {@code screen} is the last GUI id sampled on the client tick, or
 * null when no screen was open or before the first tick; it explains a
 * {@code screen_open} RPC rejection.
 *
 * <p>Sampling metrics are additive: {@code sample_ms}/{@code max_sample_ms}
 * are the last/worst section-sampling slice on the client tick,
 * {@code max_gap_ms} is the worst observed gap between two recording ticks, and
 * {@code sections_captured}/{@code sections_changed} count section reads and
 * content changes. They contain no coordinates and are meant to distinguish
 * recorder load from other tick stalls.
 */
public record DebugStatus(
        boolean recording,
        String traceId,
        String session,
        String dir,
        long frames,
        long sections,
        long deltas,
        long bytes,
        long dropped,
        long elapsedMs,
        double maxMb,
        long maxSeconds,
        long bytesWritten,
        String stopReason,
        String screen,
        long sampleMs,
        long maxSampleMs,
        long maxGapMs,
        long sectionsCaptured,
        long sectionsChanged) {

    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("ok", true);
        json.addProperty("recording", recording);
        json.addProperty("trace_id", traceId);
        json.addProperty("session", session);
        json.addProperty("dir", dir);
        json.addProperty("frames", frames);
        json.addProperty("sections", sections);
        json.addProperty("deltas", deltas);
        json.addProperty("bytes", bytes);
        json.addProperty("bytes_written", bytesWritten);
        json.addProperty("dropped", dropped);
        json.addProperty("elapsed_ms", elapsedMs);
        json.addProperty("max_mb", maxMb);
        json.addProperty("max_seconds", maxSeconds);
        json.addProperty("stop_reason", stopReason);
        json.addProperty("screen", screen);
        json.addProperty("sample_ms", sampleMs);
        json.addProperty("max_sample_ms", maxSampleMs);
        json.addProperty("max_gap_ms", maxGapMs);
        json.addProperty("sections_captured", sectionsCaptured);
        json.addProperty("sections_changed", sectionsChanged);
        return json;
    }
}
