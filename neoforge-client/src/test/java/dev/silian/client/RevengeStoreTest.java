package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class RevengeStoreTest {
    private static final UUID TARGET =
            UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");

    @TempDir
    Path temporaryDirectory;

    private Path file() {
        return temporaryDirectory.resolve("silian-client").resolve(RevengeStore.FILE_NAME);
    }

    @Test
    void roundTripsOnlyTheUuidWithPrivatePermissions() throws Exception {
        RevengeStore.save(file(), TARGET);
        assertEquals(TARGET, RevengeStore.load(file()));
        assertEquals(
                PosixFilePermissions.fromString("rw-------"),
                Files.getPosixFilePermissions(file()));
        assertEquals(
                PosixFilePermissions.fromString("rwx------"),
                Files.getPosixFilePermissions(file().getParent()));
        JsonObject json = JsonSupport.parseObject(Files.readString(file()));
        assertEquals(java.util.Set.of("target_uuid"), json.keySet());
        try (var files = Files.list(file().getParent())) {
            assertFalse(files.anyMatch(path -> path.getFileName().toString().endsWith(".tmp")));
        }
    }

    @Test
    void aRestartLoadsThePersistedTarget() throws Exception {
        RevengeStore.save(file(), TARGET);
        assertEquals(TARGET, RevengeStore.load(file()));
    }

    @Test
    void explicitClearDeletesTheFile() throws Exception {
        RevengeStore.save(file(), TARGET);
        RevengeStore.clear(file());
        assertFalse(Files.exists(file()));
        assertNull(RevengeStore.load(file()));
    }

    @Test
    void corruptOrExtraFieldsClearAndFailClosed() throws Exception {
        Files.createDirectories(file().getParent());
        Files.writeString(file(), "{not-json");
        assertNull(RevengeStore.load(file()));
        assertFalse(Files.exists(file()));

        Files.writeString(file(), "{\"target_uuid\":\"" + TARGET + "\",\"name\":\"Steve\"}");
        assertNull(RevengeStore.load(file()));
        assertFalse(Files.exists(file()));

        Files.writeString(file(), "{\"target_uuid\":\"not-a-uuid\"}");
        assertNull(RevengeStore.load(file()));
        assertFalse(Files.exists(file()));
    }

    @Test
    void missingFileIsNoTarget() {
        assertNull(RevengeStore.load(file()));
        assertFalse(Files.exists(file()));
    }

    @Test
    void nullTargetClears() throws Exception {
        RevengeStore.save(file(), TARGET);
        RevengeStore.save(file(), null);
        assertFalse(Files.exists(file()));
        assertNull(RevengeStore.load(file()));
    }
}
