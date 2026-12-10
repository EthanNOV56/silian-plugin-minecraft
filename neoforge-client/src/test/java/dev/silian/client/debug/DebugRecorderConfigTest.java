package dev.silian.client.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import dev.silian.client.JsonSupport;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class DebugRecorderConfigTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void defaultsMatchTheDocumentedLimits() {
        DebugRecorderConfig config = DebugRecorderConfig.defaults();
        assertEquals(200L * 1024L * 1024L, config.maxBytes());
        assertEquals(200.0, config.maxMb());
        assertEquals(1800L, config.maxSeconds());
        assertEquals(2, config.frameIntervalTicks());
        assertEquals(3, config.sampleIntervalTicks());
        assertEquals(3, config.sectionRadiusChunks());
        assertEquals(2, config.sectionVerticalRadius());
        assertEquals(DebugRecorderConfig.DEFAULT_SECTION_BYTES_PER_TICK, config.sectionBytesPerTick());
        assertNull(config.directory());
        assertEquals(
                temporaryDirectory.resolve("silian-debug"),
                config.resolveBaseDirectory(temporaryDirectory));
    }

    @Test
    void missingFileUsesDefaults() throws Exception {
        assertEquals(
                DebugRecorderConfig.defaults(),
                DebugRecorderConfig.load(temporaryDirectory.resolve("missing.json"), temporaryDirectory));
    }

    @Test
    void documentedOverridesAreApplied() throws Exception {
        JsonObject json = new JsonObject();
        json.addProperty("dir", "custom-debug");
        json.addProperty("max_mb", 1.5);
        json.addProperty("max_seconds", 42);
        json.addProperty("frame_interval_ticks", 4);
        json.addProperty("sample_interval_ticks", 2);
        json.addProperty("section_radius_chunks", 1);
        json.addProperty("section_vertical_radius", 0);
        json.addProperty("max_sections", 9);
        json.addProperty("max_sections_per_sample", 3);
        json.addProperty("section_bytes_per_tick", 17408);
        json.addProperty("queue_capacity", 7);
        json.addProperty("max_block_entities", 0);
        Path file = temporaryDirectory.resolve("debug.json");
        Files.writeString(file, JsonSupport.toJson(json));

        DebugRecorderConfig config = DebugRecorderConfig.load(file, temporaryDirectory);
        assertEquals(1.5, config.maxMb());
        assertEquals(42L, config.maxSeconds());
        assertEquals(4, config.frameIntervalTicks());
        assertEquals(2, config.sampleIntervalTicks());
        assertEquals(1, config.sectionRadiusChunks());
        assertEquals(0, config.sectionVerticalRadius());
        assertEquals(9, config.maxSections());
        assertEquals(3, config.maxSectionsPerSample());
        assertEquals(17408L, config.sectionBytesPerTick());
        assertEquals(7, config.queueCapacity());
        assertEquals(0, config.maxBlockEntities());
        assertEquals(temporaryDirectory.resolve("custom-debug").toString(), config.directory());
        assertEquals(Path.of(config.directory()), config.resolveBaseDirectory(temporaryDirectory));
    }

    @Test
    void outOfRangeAndUnknownFieldsFailClosed() throws Exception {
        Path file = temporaryDirectory.resolve("debug.json");
        Files.writeString(file, "{\"max_seconds\":0}");
        assertThrows(IOException.class, () -> DebugRecorderConfig.load(file, temporaryDirectory));

        Files.writeString(file, "{\"unknown_field\":1}");
        assertThrows(IOException.class, () -> DebugRecorderConfig.load(file, temporaryDirectory));

        Files.writeString(file, "{\"sample_interval_ticks\":99}");
        assertThrows(IOException.class, () -> DebugRecorderConfig.load(file, temporaryDirectory));

        Files.writeString(file, "{\"max_mb\":-1}");
        assertThrows(IOException.class, () -> DebugRecorderConfig.load(file, temporaryDirectory));
    }

    @Test
    void configJsonExposesEveryBound() {
        DebugRecorderConfig config = DebugRecorderConfig.defaults();
        JsonObject json = config.toJson();
        assertEquals(200.0, json.get("max_mb").getAsDouble());
        assertEquals(1800L, json.get("max_seconds").getAsLong());
        assertEquals(3, json.get("sample_interval_ticks").getAsInt());
        assertEquals(2, json.get("frame_interval_ticks").getAsInt());
        assertTrue(json.has("queue_capacity"));
        assertTrue(json.has("max_sections"));
        assertEquals(
                DebugRecorderConfig.DEFAULT_SECTION_BYTES_PER_TICK,
                json.get("section_bytes_per_tick").getAsLong());
    }

    @Test
    void recordRejectsInvalidBounds() {
        assertThrows(
                IllegalArgumentException.class,
                () -> new DebugRecorderConfig(
                        0, 600, 2, 3, 3, 2, 512, 64, 524288, 8192, 256, null));
        assertThrows(
                IllegalArgumentException.class,
                () -> new DebugRecorderConfig(
                        1024, 600, 0, 3, 3, 2, 512, 64, 524288, 8192, 256, null));
        assertThrows(
                IllegalArgumentException.class,
                () -> new DebugRecorderConfig(
                        1024, 600, 2, 3, 9, 2, 512, 64, 524288, 8192, 256, null));
        assertThrows(
                IllegalArgumentException.class,
                () -> new DebugRecorderConfig(
                        1024, 600, 2, 3, 3, 2, 512, 64, 0, 8192, 256, null));
    }
}
