package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class WorldConfigTest {
    @TempDir
    Path temporaryDirectory;

    private Path configFile() {
        return temporaryDirectory.resolve("silian-client").resolve("world.json");
    }

    private void write(String json) throws IOException {
        Path file = configFile();
        Files.createDirectories(file.getParent());
        Files.writeString(file, json);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
    }

    @Test
    void missingConfigIsDisabledWithoutCreatingAFile() throws Exception {
        WorldConfig config = WorldConfig.load(configFile());
        assertFalse(config.enabled());
        assertEquals(List.of(), config.allowedWorldIds());
        assertEquals("", config.defaultWorldId());
        assertEquals(WorldConfig.DEFAULT_TIMEOUT_MS, config.openTimeoutMs());
        assertTrue(config.worldAliases().isEmpty());
        assertNull(config.resolve("main"));
        assertFalse(Files.exists(configFile()));
    }

    @Test
    void enabledConfigSupportsUnicodeWorldIdsAndPrivatePermissions() throws Exception {
        write("""
                {"enabled":true,"allowed_world_ids":["world-1","世界-🌍"],"default_world_id":"世界-🌍","open_timeout_ms":120000}
                """);
        WorldConfig config = WorldConfig.load(configFile());
        assertTrue(config.enabled());
        assertEquals("世界-🌍", config.defaultWorldId());
        assertTrue(config.allows("world-1"));
        assertTrue(config.allows("世界-🌍"));
        assertEquals(120_000L, config.openTimeoutMs());
        assertTrue(config.worldAliases().isEmpty());
        assertEquals("世界-🌍", config.resolve(null));
        assertEquals("world-1", config.resolve("world-1"));
        assertNull(config.resolve("World-1"));
        assertEquals(
                PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(configFile()));
    }

    @Test
    void disabledConfigWithEmptyFieldsIsValid() throws Exception {
        write("""
                {"enabled":false,"allowed_world_ids":[],"default_world_id":"","open_timeout_ms":120000}
                """);
        WorldConfig config = WorldConfig.load(configFile());
        assertFalse(config.enabled());
    }

    @Test
    void aliasesAreTrimmedCaseFoldedAndResolveOnlyAllowlistedIds() throws Exception {
        write("""
                {"enabled":true,"allowed_world_ids":["world-a","世界-🌍"],"default_world_id":"world-a","open_timeout_ms":120000,"world_aliases":{" MAIN ":"world-a","Overworld":"世界-🌍","second":"world-a"}}
                """);
        WorldConfig config = WorldConfig.load(configFile());
        assertEquals(3, config.worldAliases().size());
        assertEquals("world-a", config.resolve(" main "));
        assertEquals("world-a", config.resolve("MAIN"));
        assertEquals("世界-🌍", config.resolve("overWORLD"));
        assertEquals("world-a", config.resolve("second"));
        assertEquals("world-a", config.resolve("world-a"));
        assertEquals("world-a", config.resolve(null));
        assertNull(config.resolve("unknown-alias"));
        assertNull(config.resolve("world-b"));
        assertNull(config.resolve("../escape"));
        assertEquals("world-a", config.resolveRequest("MAIN").worldId());
        assertEquals("world_not_allowed", config.resolveRequest("unknown-alias").error());
        assertEquals("world_not_allowed", config.resolveRequest("world-b").error());
        assertEquals("invalid_world", config.resolveRequest("a/b").error());
    }

    @Test
    void defaultMayBeAnAliasAndIsCanonicalized() throws Exception {
        write("""
                {"enabled":true,"allowed_world_ids":["world-a"],"default_world_id":" MAIN ","open_timeout_ms":120000,"world_aliases":{"main":"world-a"}}
                """);
        WorldConfig config = WorldConfig.load(configFile());
        assertEquals("world-a", config.defaultWorldId());
        assertEquals("world-a", config.resolve(""));
        assertEquals("world-a", config.resolve("main"));
    }

    @Test
    void rejectsInvalidAliasConfigs() throws Exception {
        List<String> invalid = List.of(
                "{\"enabled\":true,\"allowed_world_ids\":[\"world-a\"],\"default_world_id\":\"world-a\",\"open_timeout_ms\":120000,\"world_aliases\":{\"main\":\"world-b\"}}",
                "{\"enabled\":true,\"allowed_world_ids\":[\"world-a\"],\"default_world_id\":\"world-a\",\"open_timeout_ms\":120000,\"world_aliases\":{\" main \":\"world-a\",\"MAIN\":\"world-a\"}}",
                "{\"enabled\":true,\"allowed_world_ids\":[\"world-a\"],\"default_world_id\":\"world-a\",\"open_timeout_ms\":120000,\"world_aliases\":{\"main\":1}}",
                "{\"enabled\":true,\"allowed_world_ids\":[\"world-a\"],\"default_world_id\":\"world-a\",\"open_timeout_ms\":120000,\"world_aliases\":[\"world-a\"]}",
                "{\"enabled\":true,\"allowed_world_ids\":[\"world-a\"],\"default_world_id\":\"world-a\",\"open_timeout_ms\":120000,\"world_aliases\":{\"bad alias!\":\"world-a\"}}",
                "{\"enabled\":true,\"allowed_world_ids\":[\"world-a\"],\"default_world_id\":\"world-a\",\"open_timeout_ms\":120000,\"world_aliases\":{\"main\":\"world-a\"},\"extra\":true}");
        for (String json : invalid) {
            write(json);
            assertThrows(IOException.class, () -> WorldConfig.load(configFile()), json);
        }
    }

    @Test
    void rejectsCorruptOrUnsafeConfigs() throws Exception {
        List<String> invalid = List.of(
                "{\"enabled\":true,\"allowed_world_ids\":[\"world-1\"],\"default_world_id\":\"world-1\"}",
                "{\"enabled\":true,\"allowed_world_ids\":[\"world-1\"],\"default_world_id\":\"world-1\",\"open_timeout_ms\":120000,\"extra\":1}",
                "{\"enabled\":true,\"allowed_world_ids\":[],\"default_world_id\":\"\",\"open_timeout_ms\":120000}",
                "{\"enabled\":true,\"allowed_world_ids\":[\"world-1\"],\"default_world_id\":\"world-2\",\"open_timeout_ms\":120000}",
                "{\"enabled\":true,\"allowed_world_ids\":[\"..\"],\"default_world_id\":\"..\",\"open_timeout_ms\":120000}",
                "{\"enabled\":true,\"allowed_world_ids\":[\"a/b\"],\"default_world_id\":\"a/b\",\"open_timeout_ms\":120000}",
                "{\"enabled\":true,\"allowed_world_ids\":[\"world-1\",\"world-1\"],\"default_world_id\":\"world-1\",\"open_timeout_ms\":120000}",
                "{\"enabled\":true,\"allowed_world_ids\":[\"world-1\"],\"default_world_id\":\"world-1\",\"open_timeout_ms\":999}",
                "{\"enabled\":true,\"allowed_world_ids\":[\"world-1\"],\"default_world_id\":\"world-1\",\"open_timeout_ms\":600001}",
                "{\"enabled\":true,\"allowed_world_ids\":[\"world-1\"],\"default_world_id\":\"world-1\",\"open_timeout_ms\":1.5}",
                "{\"enabled\":\"true\",\"allowed_world_ids\":[\"world-1\"],\"default_world_id\":\"world-1\",\"open_timeout_ms\":120000}",
                "{\"enabled\":true,\"allowed_world_ids\":\"world-1\",\"default_world_id\":\"world-1\",\"open_timeout_ms\":120000}");
        for (String json : invalid) {
            write(json);
            assertThrows(IOException.class, () -> WorldConfig.load(configFile()), json);
        }
    }

    @Test
    void rejectsSymlinkedConfigFile() throws Exception {
        Path target = temporaryDirectory.resolve("outside.json");
        Files.writeString(
                target,
                "{\"enabled\":false,\"allowed_world_ids\":[],\"default_world_id\":\"\",\"open_timeout_ms\":120000}");
        Files.createDirectories(configFile().getParent());
        try {
            Files.createSymbolicLink(configFile(), target);
        } catch (UnsupportedOperationException exception) {
            return;
        }
        assertThrows(IOException.class, () -> WorldConfig.load(configFile()));
    }
}
