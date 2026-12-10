package dev.silian.client.debug;

import com.google.gson.JsonObject;
import dev.silian.client.JsonSupport;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

/**
 * Bounded recorder configuration. Recording itself is always off by default;
 * this file only tunes limits and sampling. It lives at
 * {@code <gameDir>/silian-client/debug.json} and is optional:
 *
 * <pre>{@code
 * {
 *   "dir": "silian-debug",
 *   "max_mb": 200,
 *   "max_seconds": 1800,
 *   "frame_interval_ticks": 2,
 *   "sample_interval_ticks": 3,
 *   "section_radius_chunks": 3,
 *   "section_vertical_radius": 2,
 *   "max_sections": 512,
 *   "max_sections_per_sample": 64,
 *   "section_bytes_per_tick": 524288,
 *   "queue_capacity": 8192,
 *   "max_block_entities": 256
 * }
 * }</pre>
 *
 * <p>{@code dir} is resolved against the game directory unless absolute. Invalid
 * or missing configuration never enables recording; the caller falls back to
 * {@link #defaults()} and logs one warning.
 */
public record DebugRecorderConfig(
        long maxBytes,
        long maxSeconds,
        int frameIntervalTicks,
        int sampleIntervalTicks,
        int sectionRadiusChunks,
        int sectionVerticalRadius,
        int maxSections,
        int maxSectionsPerSample,
        long sectionBytesPerTick,
        int queueCapacity,
        int maxBlockEntities,
        String directory) {
    public static final long MEBIBYTE = 1024L * 1024L;
    public static final long DEFAULT_MAX_BYTES = 200L * MEBIBYTE;
    public static final long DEFAULT_MAX_SECONDS = 1800L;
    /**
     * Per-client-tick section read budget, measured in the equivalent
     * {@link DebugSectionCodec#SECTION_BYTES} bytes of section payload
     * (8,704 bytes per section). 512 KiB therefore allows up to 60 sections per
     * tick; the default {@code sample_interval_ticks} spread usually makes the
     * effective slice smaller.
     */
    public static final long DEFAULT_SECTION_BYTES_PER_TICK = 512L * 1024L;
    private static final Set<String> FIELDS = Set.of(
            "dir",
            "max_mb",
            "max_seconds",
            "frame_interval_ticks",
            "sample_interval_ticks",
            "section_radius_chunks",
            "section_vertical_radius",
            "max_sections",
            "max_sections_per_sample",
            "section_bytes_per_tick",
            "queue_capacity",
            "max_block_entities");

    public DebugRecorderConfig {
        if (maxBytes < 1L) {
            throw new IllegalArgumentException("maxBytes must be positive");
        }
        if (maxSeconds < 1L) {
            throw new IllegalArgumentException("maxSeconds must be positive");
        }
        requireRange(frameIntervalTicks, 1, 40, "frameIntervalTicks");
        requireRange(sampleIntervalTicks, 1, 40, "sampleIntervalTicks");
        requireRange(sectionRadiusChunks, 0, 8, "sectionRadiusChunks");
        requireRange(sectionVerticalRadius, 0, 8, "sectionVerticalRadius");
        requireRange(maxSections, 1, 4096, "maxSections");
        requireRange(maxSectionsPerSample, 1, 512, "maxSectionsPerSample");
        if (sectionBytesPerTick < 1L || sectionBytesPerTick > 64L * MEBIBYTE) {
            throw new IllegalArgumentException("sectionBytesPerTick must be between 1 and 64 MiB");
        }
        requireRange(queueCapacity, 1, 1_000_000, "queueCapacity");
        requireRange(maxBlockEntities, 0, 4096, "maxBlockEntities");
    }

    public static DebugRecorderConfig defaults() {
        return new DebugRecorderConfig(
                DEFAULT_MAX_BYTES,
                DEFAULT_MAX_SECONDS,
                2,
                3,
                3,
                2,
                512,
                64,
                DEFAULT_SECTION_BYTES_PER_TICK,
                8192,
                256,
                null);
    }

    /** Loads an optional config file; a missing file is the documented default. */
    public static DebugRecorderConfig load(Path file, Path gameDirectory) throws IOException {
        if (file == null || !Files.exists(file)) {
            return defaults();
        }
        String text = Files.readString(file);
        JsonObject json;
        try {
            json = JsonSupport.parseObject(text);
        } catch (RuntimeException exception) {
            throw new IOException("Invalid debug recorder configuration JSON", exception);
        }
        if (!FIELDS.containsAll(json.keySet())) {
            throw new IOException("Unknown debug recorder configuration field");
        }
        DebugRecorderConfig defaults = defaults();
        long maxBytes = defaults.maxBytes();
        if (json.has("max_mb")) {
            double maxMb = json.get("max_mb").getAsDouble();
            if (!Double.isFinite(maxMb) || maxMb <= 0.0 || maxMb > 10_240.0) {
                throw new IOException("max_mb must be a positive number up to 10240");
            }
            maxBytes = Math.max(1L, Math.round(maxMb * (double) MEBIBYTE));
        }
        long maxSeconds = json.has("max_seconds")
                ? json.get("max_seconds").getAsLong()
                : defaults.maxSeconds();
        int frameInterval = json.has("frame_interval_ticks")
                ? json.get("frame_interval_ticks").getAsInt()
                : defaults.frameIntervalTicks();
        int sampleInterval = json.has("sample_interval_ticks")
                ? json.get("sample_interval_ticks").getAsInt()
                : defaults.sampleIntervalTicks();
        int radius = json.has("section_radius_chunks")
                ? json.get("section_radius_chunks").getAsInt()
                : defaults.sectionRadiusChunks();
        int verticalRadius = json.has("section_vertical_radius")
                ? json.get("section_vertical_radius").getAsInt()
                : defaults.sectionVerticalRadius();
        int maxSections = json.has("max_sections")
                ? json.get("max_sections").getAsInt()
                : defaults.maxSections();
        int perSample = json.has("max_sections_per_sample")
                ? json.get("max_sections_per_sample").getAsInt()
                : defaults.maxSectionsPerSample();
        long sectionBytes = json.has("section_bytes_per_tick")
                ? json.get("section_bytes_per_tick").getAsLong()
                : defaults.sectionBytesPerTick();
        int queue = json.has("queue_capacity") ? json.get("queue_capacity").getAsInt() : defaults.queueCapacity();
        int maxBlockEntities = json.has("max_block_entities")
                ? json.get("max_block_entities").getAsInt()
                : defaults.maxBlockEntities();
        String directory = null;
        if (json.has("dir")) {
            directory = json.get("dir").getAsString();
            if (directory.isBlank() || directory.length() > 512) {
                throw new IOException("dir must be a bounded non-blank path");
            }
            Path resolved = Path.of(directory);
            if (!resolved.isAbsolute() && gameDirectory != null) {
                directory = gameDirectory.resolve(resolved).normalize().toString();
            } else {
                directory = resolved.normalize().toString();
            }
        }
        try {
            return new DebugRecorderConfig(
                    maxBytes,
                    maxSeconds,
                    frameInterval,
                    sampleInterval,
                    radius,
                    verticalRadius,
                    maxSections,
                    perSample,
                    sectionBytes,
                    queue,
                    maxBlockEntities,
                    directory);
        } catch (IllegalArgumentException exception) {
            throw new IOException("debug recorder configuration is out of range", exception);
        }
    }

    /** Effective directory for the given game directory. */
    public Path resolveBaseDirectory(Path gameDirectory) {
        if (directory != null) {
            return Path.of(directory);
        }
        return gameDirectory.resolve("silian-debug");
    }

    public double maxMb() {
        return (double) maxBytes / (double) MEBIBYTE;
    }

    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("sample_interval_ticks", sampleIntervalTicks);
        json.addProperty("frame_interval_ticks", frameIntervalTicks);
        json.addProperty("section_radius_chunks", sectionRadiusChunks);
        json.addProperty("section_vertical_radius", sectionVerticalRadius);
        json.addProperty("max_sections", maxSections);
        json.addProperty("max_sections_per_sample", maxSectionsPerSample);
        json.addProperty("section_bytes_per_tick", sectionBytesPerTick);
        json.addProperty("queue_capacity", queueCapacity);
        json.addProperty("max_block_entities", maxBlockEntities);
        json.addProperty("max_mb", maxMb());
        json.addProperty("max_seconds", maxSeconds);
        json.addProperty("dir", directory);
        return json;
    }

    private static void requireRange(int value, int minimum, int maximum, String name) {
        if (value < minimum || value > maximum) {
            throw new IllegalArgumentException(name + " must be between " + minimum + " and " + maximum);
        }
    }
}
