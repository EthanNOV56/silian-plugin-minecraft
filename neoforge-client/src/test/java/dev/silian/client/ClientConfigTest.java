package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ClientConfigTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void generatedTokenIsPrivateAndPersistent() throws Exception {
        Path root = temporaryDirectory.resolve("silian-client");
        Path file = root.resolve("config.json");
        ClientConfig first = ClientConfig.load(file);
        ClientConfig second = ClientConfig.load(file);
        assertTrue(first.enabled());
        assertEquals("127.0.0.1", first.bindHost());
        assertNotNull(first.token());
        assertEquals(43, first.token().length());
        assertEquals(first.token(), second.token());
        assertEquals(18080, first.port());
        assertEquals(PosixFilePermissions.fromString("rwx------"), Files.getPosixFilePermissions(root));
        assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(file));
    }

    @Test
    void loadsLegacyConfigWithoutBindHostUsingLoopbackDefault() throws Exception {
        Path root = temporaryDirectory.resolve("legacy");
        Path file = root.resolve("config.json");
        SecureFiles.createPrivateDirectory(root);
        SecureFiles.writeAtomically(
                file,
                """
                {
                  "enabled": true,
                  "port": 18767,
                  "token": "SENTINEL_MC_TOKEN_99887766"
                }
                """);

        ClientConfig config = ClientConfig.load(file);
        assertTrue(config.enabled());
        assertEquals("127.0.0.1", config.bindHost());
        assertEquals(18767, config.port());
        assertEquals("SENTINEL_MC_TOKEN_99887766", config.token());
    }

    @Test
    void acceptsLoopbackAndRfc1918BindHosts() throws Exception {
        InetAddress loopback4 = ClientConfig.validateBindHost("127.0.0.1");
        assertTrue(loopback4.isLoopbackAddress());
        InetAddress loopback6 = ClientConfig.validateBindHost("::1");
        assertTrue(loopback6.isLoopbackAddress());
        InetAddress dockerBridge = ClientConfig.validateBindHost("172.17.0.1");
        assertTrue(dockerBridge.isSiteLocalAddress());
        InetAddress lan192 = ClientConfig.validateBindHost("192.168.1.10");
        assertTrue(lan192.isSiteLocalAddress());
        InetAddress lan10 = ClientConfig.validateBindHost("10.0.0.5");
        assertTrue(lan10.isSiteLocalAddress());

        Path root = temporaryDirectory.resolve("rfc1918");
        Path file = root.resolve("config.json");
        SecureFiles.createPrivateDirectory(root);
        SecureFiles.writeAtomically(
                file,
                """
                {
                  "enabled": true,
                  "bind_host": "172.17.0.1",
                  "port": 18080,
                  "token": "SENTINEL_MC_TOKEN_99887766"
                }
                """);
        ClientConfig loaded = ClientConfig.load(file);
        assertEquals("172.17.0.1", loaded.bindHost());
    }

    @Test
    void rejectsWildcardPublicMulticastLinkLocalAndBlankBindHosts() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> ClientConfig.validateBindHost("0.0.0.0"));
        assertThrows(IllegalArgumentException.class, () -> ClientConfig.validateBindHost("::"));
        assertThrows(IllegalArgumentException.class, () -> ClientConfig.validateBindHost("8.8.8.8"));
        assertThrows(IllegalArgumentException.class, () -> ClientConfig.validateBindHost("1.1.1.1"));
        assertThrows(IllegalArgumentException.class, () -> ClientConfig.validateBindHost("169.254.1.1"));
        assertThrows(IllegalArgumentException.class, () -> ClientConfig.validateBindHost("224.0.0.1"));
        assertThrows(IllegalArgumentException.class, () -> ClientConfig.validateBindHost(""));
        assertThrows(IllegalArgumentException.class, () -> ClientConfig.validateBindHost("   "));
        assertThrows(IllegalArgumentException.class, () -> ClientConfig.validateBindHost(" 127.0.0.1 "));
        assertThrows(IllegalArgumentException.class, () -> ClientConfig.validateBindHost(null));

        Path root = temporaryDirectory.resolve("bad-host");
        Path file = root.resolve("config.json");
        SecureFiles.createPrivateDirectory(root);
        SecureFiles.writeAtomically(
                file,
                """
                {
                  "enabled": true,
                  "bind_host": "0.0.0.0",
                  "port": 18080,
                  "token": "SENTINEL_MC_TOKEN_99887766"
                }
                """);
        assertThrows(IOException.class, () -> ClientConfig.load(file));
    }
}
