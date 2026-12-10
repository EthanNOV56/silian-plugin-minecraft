package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class WorldIdsTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void acceptsUnicodeNamesButRejectsPathsAndDotSegments() {
        assertTrue(WorldIds.isValid("world-1"));
        assertTrue(WorldIds.isValid("世界-🌍"));
        assertTrue(WorldIds.isValid("world with spaces"));
        assertFalse(WorldIds.isValid(""));
        assertFalse(WorldIds.isValid("."));
        assertFalse(WorldIds.isValid(".."));
        assertFalse(WorldIds.isValid("a/b"));
        assertFalse(WorldIds.isValid("a\\b"));
        assertFalse(WorldIds.isValid("/absolute"));
        assertFalse(WorldIds.isValid("line\nbreak"));
        assertFalse(WorldIds.isValid("x".repeat(WorldIds.MAX_LENGTH + 1)));
    }

    @Test
    void resolvesExistingUnicodeWorld() throws Exception {
        Path base = temporaryDirectory.resolve("saves");
        Path world = base.resolve("世界-🌍");
        Files.createDirectories(world);
        Files.writeString(world.resolve("level.dat"), "not-parsed-here");
        assertEquals(world.toAbsolutePath().normalize(), WorldIds.resolveExisting(base, "世界-🌍"));
    }

    @Test
    void rejectsDotSegmentsAndMissingWorlds() {
        Path base = temporaryDirectory.resolve("saves");
        ClientException dot = assertThrows(ClientException.class, () -> WorldIds.resolveExisting(base, ".."));
        assertEquals(400, dot.httpStatus());
        assertEquals("invalid_world_id", dot.code());

        ClientException missing = assertThrows(ClientException.class, () -> WorldIds.resolveExisting(base, "missing"));
        assertEquals(404, missing.httpStatus());
        assertEquals("world_not_found", missing.code());
    }

    @Test
    void rejectsMissingLevelDataAndRegularFileInsteadOfDirectory() throws Exception {
        Path base = temporaryDirectory.resolve("saves");
        Files.createDirectories(base.resolve("empty"));
        ClientException missing = assertThrows(ClientException.class, () -> WorldIds.resolveExisting(base, "empty"));
        assertEquals(404, missing.httpStatus());

        Files.writeString(base.resolve("file-world"), "not a directory");
        ClientException notDirectory =
                assertThrows(ClientException.class, () -> WorldIds.resolveExisting(base, "file-world"));
        assertEquals(404, notDirectory.httpStatus());
    }

    @Test
    void rejectsWorldDirectorySymlinkAndLevelDataSymlink() throws Exception {
        Path base = temporaryDirectory.resolve("saves");
        Path realWorld = base.resolve("real-world");
        Files.createDirectories(realWorld);
        Files.writeString(realWorld.resolve("level.dat"), "data");
        Path link = base.resolve("link-world");
        Path levelDataTarget = temporaryDirectory.resolve("outside-level.dat");
        Files.writeString(levelDataTarget, "data");
        try {
            Files.createSymbolicLink(link, realWorld);
            Files.delete(realWorld.resolve("level.dat"));
            Files.createSymbolicLink(realWorld.resolve("level.dat"), levelDataTarget);
        } catch (UnsupportedOperationException | IOException exception) {
            Assumptions.assumeTrue(false, "symbolic links are not available");
        }

        ClientException worldLink =
                assertThrows(ClientException.class, () -> WorldIds.resolveExisting(base, "link-world"));
        assertEquals(403, worldLink.httpStatus());
        assertEquals("world_symlink_forbidden", worldLink.code());

        ClientException dataLink =
                assertThrows(ClientException.class, () -> WorldIds.resolveExisting(base, "real-world"));
        assertEquals(403, dataLink.httpStatus());
        assertEquals("world_symlink_forbidden", dataLink.code());
    }
}
