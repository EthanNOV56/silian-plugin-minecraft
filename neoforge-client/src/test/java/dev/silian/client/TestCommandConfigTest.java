package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class TestCommandConfigTest {
    @TempDir
    Path temporaryDirectory;

    private Path configFile() {
        return TestCommandConfig.pathInGameDirectory(temporaryDirectory);
    }

    private void write(String json) throws Exception {
        Files.createDirectories(configFile().getParent());
        Files.writeString(configFile(), json);
    }

    @Test
    void missingFileIsDisabled() {
        assertFalse(TestCommandConfig.load(configFile()).enabled());
    }

    @Test
    void enabledTrueIsAcceptedAndFileIsTightenedTo0600() throws Exception {
        write("{\"enabled\":true}");
        Files.setPosixFilePermissions(configFile(), PosixFilePermissions.fromString("rw-r--r--"));

        TestCommandConfig config = TestCommandConfig.load(configFile());

        assertTrue(config.enabled());
        assertEquals(
                PosixFilePermissions.fromString("rw-------"),
                Files.getPosixFilePermissions(configFile()));
    }

    @Test
    void enabledFalseIsValidButDisabled() throws Exception {
        write("{\"enabled\":false}");
        assertFalse(TestCommandConfig.load(configFile()).enabled());
    }

    @Test
    void strictSingleKeyShapeRejectsEverythingElse() throws Exception {
        String[] invalid = {
            "{}",
            "{\"enabled\":true,\"allowlist\":[\"summon\"]}",
            "{\"enabled\":false,\"extra\":true}",
            "{\"enabled\":\"true\"}",
            "{\"enabled\":1}",
            "{\"enabled\":null}",
            "{\"enabled\":true} trailing",
            "[]",
            "null",
            ""
        };
        for (String json : invalid) {
            write(json);
            assertFalse(TestCommandConfig.load(configFile()).enabled(), json);
        }
    }

    @Test
    void oversizedFileIsDisabled() throws Exception {
        write(" ".repeat((int) TestCommandConfig.MAX_CONFIG_BYTES + 1));
        assertFalse(TestCommandConfig.load(configFile()).enabled());
    }

    @Test
    void symlinkIsDisabled() throws Exception {
        Path target = temporaryDirectory.resolve("real-test-commands.json");
        Files.writeString(target, "{\"enabled\":true}");
        Files.createDirectories(configFile().getParent());
        Files.createSymbolicLink(configFile(), target);

        assertFalse(TestCommandConfig.load(configFile()).enabled());
    }

    @Test
    void directoryIsDisabled() throws Exception {
        Files.createDirectories(configFile());
        assertFalse(TestCommandConfig.load(configFile()).enabled());
    }

    @Test
    void loadFromGameDirectoryUsesSilianClientPath() throws Exception {
        Path expected = temporaryDirectory.resolve("silian-client").resolve("test-commands.json");
        Files.createDirectories(expected.getParent());
        Files.writeString(expected, "{\"enabled\":true}");

        assertTrue(TestCommandConfig.loadFromGameDirectory(temporaryDirectory).enabled());
    }

    @Test
    void everyLoadObservesAFileEditWithoutCaching() throws Exception {
        write("{\"enabled\":true}");
        assertTrue(TestCommandConfig.load(configFile()).enabled());

        write("{\"enabled\":false}");
        assertFalse(TestCommandConfig.load(configFile()).enabled());

        Files.delete(configFile());
        assertFalse(TestCommandConfig.load(configFile()).enabled());
    }
}
