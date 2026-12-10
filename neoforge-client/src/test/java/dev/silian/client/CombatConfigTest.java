package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class CombatConfigTest {
    private static final UUID A = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID B = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");

    @TempDir
    Path temporaryDirectory;

    private Path configFile() {
        return temporaryDirectory.resolve("silian-client").resolve("combat.json");
    }

    private void write(String json) throws IOException {
        Path file = configFile();
        Files.createDirectories(file.getParent());
        Files.writeString(file, json);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
    }

    @Test
    void missingConfigIsDisabledAndDoesNotCreateAFile() throws Exception {
        CombatConfig config = CombatConfig.load(configFile());
        assertFalse(config.enabled());
        assertTrue(config.duelAllowlist().isEmpty());
        assertFalse(Files.exists(configFile()));
    }

    @Test
    void enabledConfigLoadsAllowlistAndTightensPermissions() throws Exception {
        write("""
                {"enabled":true,"duel_allowlist":["aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"]}
                """);
        CombatConfig config = CombatConfig.load(configFile());
        assertTrue(config.enabled());
        assertEquals(List.of(A), config.duelAllowlist());
        assertTrue(config.autoRetaliate());
        assertFalse(config.autoRetaliateAllowlistOnly());
        assertTrue(config.autoRespawn());
        assertTrue(config.autoEat());
        assertEquals(1200, config.tempAggroTicks());
        assertTrue(config.allowsDuel(A));
        assertFalse(config.allowsDuel(B));
        assertEquals(
                PosixFilePermissions.fromString("rw-------"),
                Files.getPosixFilePermissions(configFile()));
    }

    @Test
    void disabledConfigWithEmptyAllowlistIsValid() throws Exception {
        write("""
                {"enabled":false,"duel_allowlist":[]}
                """);
        CombatConfig config = CombatConfig.load(configFile());
        assertFalse(config.enabled());
        assertTrue(config.duelAllowlist().isEmpty());
    }

    @Test
    void autoPveDefaultsCanBeDisabledAndConfigured() throws Exception {
        write("""
                {"enabled":true,"duel_allowlist":[]}
                """);
        CombatConfig defaults = CombatConfig.load(configFile());
        assertTrue(defaults.autoPve());
        assertEquals(16, defaults.autoPveRadius());
        assertEquals(20, defaults.autoPveIntervalTicks());

        write("""
                {"enabled":true,"duel_allowlist":[],"auto_pve":false,
                 "auto_pve_radius":64,"auto_pve_interval_ticks":7}
                """);
        CombatConfig configured = CombatConfig.load(configFile());
        assertFalse(configured.autoPve());
        assertEquals(64, configured.autoPveRadius());
        assertEquals(7, configured.autoPveIntervalTicks());
    }

    @Test
    void autoRetaliateFieldsCanBeDisabledIndependently() throws Exception {
        write("""
                {"enabled":true,"duel_allowlist":[],"auto_retaliate":false,
                "auto_retaliate_allowlist_only":false,"auto_respawn":false,"auto_eat":false}
                """);
        CombatConfig config = CombatConfig.load(configFile());
        assertFalse(config.autoRetaliate());
        assertFalse(config.autoRetaliateAllowlistOnly());
        assertFalse(config.autoRespawn());
        assertFalse(config.autoEat());
        assertEquals(1200, config.tempAggroTicks());
    }

    @Test
    void projectileDefenseDefaultsOnWithOneTickLatency() throws Exception {
        write("""
                {"enabled":true,"duel_allowlist":[]}
                """);
        CombatConfig defaults = CombatConfig.load(configFile());
        assertTrue(defaults.projectileDefense());
        assertEquals(1, defaults.projectileLatencyTicks());
    }

    @Test
    void projectileDefenseCanBeDisabledAndLatencyConfigured() throws Exception {
        write("""
                {"enabled":true,"duel_allowlist":[],
                 "projectile_defense":false,"projectile_latency_ticks":0}
                """);
        CombatConfig configured = CombatConfig.load(configFile());
        assertFalse(configured.projectileDefense());
        assertEquals(0, configured.projectileLatencyTicks());

        write("""
                {"enabled":true,"duel_allowlist":[],
                 "projectile_defense":true,"projectile_latency_ticks":5}
                """);
        assertEquals(5, CombatConfig.load(configFile()).projectileLatencyTicks());
    }

    @Test
    void projectileLatencyOutsideTheBoundedRangeIsRejected() throws Exception {
        for (String invalid : new String[] {"-1", "6", "1.5", "\"1\""}) {
            write("""
                    {"enabled":true,"duel_allowlist":[],
                     "projectile_latency_ticks":%s}
                    """.formatted(invalid));
            assertThrows(IOException.class, () -> CombatConfig.load(configFile()));
        }
    }

    @Test
    void projectileDefenseMustBeABoolean() throws Exception {
        write("""
                {"enabled":true,"duel_allowlist":[],"projectile_defense":1}
                """);
        assertThrows(IOException.class, () -> CombatConfig.load(configFile()));
    }

    @Test
    void combatExecutionDefaultsOffSoPreC1bBehaviourIsUnchanged() throws Exception {
        write("""
                {"enabled":true,"duel_allowlist":[]}
                """);
        assertFalse(CombatConfig.load(configFile()).combatExecution());
        assertFalse(new CombatConfig(true, List.of()).combatExecution());
        assertFalse(CombatConfig.disabled().combatExecution());
    }

    @Test
    void combatExecutionCanBeEnabledExplicitly() throws Exception {
        write("""
                {"enabled":true,"duel_allowlist":[],"combat_execution":true}
                """);
        assertTrue(CombatConfig.load(configFile()).combatExecution());

        write("""
                {"enabled":true,"duel_allowlist":[],"combat_execution":false}
                """);
        assertFalse(CombatConfig.load(configFile()).combatExecution());
    }

    @Test
    void combatExecutionMustBeABoolean() throws Exception {
        write("""
                {"enabled":true,"duel_allowlist":[],"combat_execution":1}
                """);
        assertThrows(IOException.class, () -> CombatConfig.load(configFile()));
    }

    @Test
    void temporaryAggroDefaultIsSixtySeconds() throws Exception {
        write("""
                {"enabled":true,"duel_allowlist":[]}
                """);
        assertEquals(1200, CombatConfig.load(configFile()).tempAggroTicks());
        assertEquals(1200, new CombatConfig(true, List.of()).tempAggroTicks());
    }

    @Test
    void temporaryAggroWindowIsConfigurable() throws Exception {
        write("""
                {"enabled":true,"duel_allowlist":[],"temp_aggro_ticks":150}
                """);
        assertEquals(150, CombatConfig.load(configFile()).tempAggroTicks());
    }

    @Test
    void allowlistIsDeduplicatedInConfiguredOrder() throws Exception {
        write("""
                {"enabled":true,"duel_allowlist":["bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
                "aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa",
                "BBBBBBBB-BBBB-BBBB-BBBB-BBBBBBBBBBBB"]}
                """);
        CombatConfig config = CombatConfig.load(configFile());
        assertEquals(List.of(B, A), config.duelAllowlist());
    }

    @Test
    void allowlistRejectsMoreThan32Entries() throws Exception {
        List<String> entries = new ArrayList<>();
        for (int index = 0; index < 33; index++) {
            entries.add("\"" + UUID.randomUUID() + "\"");
        }
        write("{\"enabled\":true,\"duel_allowlist\":[" + String.join(",", entries) + "]}");
        assertThrows(IOException.class, () -> CombatConfig.load(configFile()));
    }

    @Test
    void allowlistAccepts32Entries() throws Exception {
        List<String> entries = new ArrayList<>();
        for (int index = 0; index < 32; index++) {
            entries.add("\"" + UUID.randomUUID() + "\"");
        }
        write("{\"enabled\":true,\"duel_allowlist\":[" + String.join(",", entries) + "]}");
        CombatConfig config = CombatConfig.load(configFile());
        assertEquals(32, config.duelAllowlist().size());
    }

    @Test
    void reloadPicksUpEditedAllowlist() throws Exception {
        write("""
                {"enabled":true,"duel_allowlist":["aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"]}
                """);
        CombatConfig first = CombatConfig.load(configFile());
        assertTrue(first.allowsDuel(A));
        write("""
                {"enabled":true,"duel_allowlist":["bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"]}
                """);
        CombatConfig second = CombatConfig.load(configFile());
        assertFalse(second.allowsDuel(A));
        assertTrue(second.allowsDuel(B));
    }

    @Test
    void reloadPicksUpEnabledEditsWithoutCaching() throws Exception {
        write("""
                {"enabled":true,"duel_allowlist":["aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"]}
                """);
        CombatConfig first = CombatConfig.load(configFile());
        assertTrue(first.enabled());
        assertEquals(List.of(A), first.duelAllowlist());

        write("""
                {"enabled":false,"duel_allowlist":["bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb"]}
                """);
        CombatConfig second = CombatConfig.load(configFile());
        assertFalse(second.enabled());
        assertEquals(List.of(B), second.duelAllowlist());
        assertFalse(second.allowsDuel(A));
        assertTrue(second.allowsDuel(B));

        write("""
                {"enabled":true,"duel_allowlist":[]}
                """);
        CombatConfig third = CombatConfig.load(configFile());
        assertTrue(third.enabled());
        assertTrue(third.duelAllowlist().isEmpty());
        assertFalse(third.allowsDuel(A));
        assertFalse(third.allowsDuel(B));
    }

    @Test
    void rejectsInvalidJsonAndFieldShapes() throws Exception {
        List<String> invalid = List.of(
                "{}",
                "{\"enabled\":true}",
                "{\"enabled\":true,\"duel_allowlist\":[],\"extra\":1}",
                "{\"enabled\":\"true\",\"duel_allowlist\":[]}",
                "{\"enabled\":1,\"duel_allowlist\":[]}",
                "{\"enabled\":true,\"duel_allowlist\":\"uuid\"}",
                "{\"enabled\":true,\"duel_allowlist\":[1]}",
                "{\"enabled\":true,\"duel_allowlist\":[\"not-a-uuid\"]}",
                "{\"enabled\":true,\"duel_allowlist\":[\"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaa\"]}",
                "{\"enabled\":true,\"duel_allowlist\":[null]}",
                "{\"duel_allowlist\":[]}",
                "{\"enabled\":true,\"duel_allowlist\":[],\"auto_retaliate\":1}",
                "{\"enabled\":true,\"duel_allowlist\":[],\"auto_retaliate\":\"true\"}",
                "{\"enabled\":true,\"duel_allowlist\":[],\"auto_retaliate_allowlist_only\":0}",
                "{\"enabled\":true,\"duel_allowlist\":[],\"auto_respawn\":1}",
                "{\"enabled\":true,\"duel_allowlist\":[],\"auto_eat\":1}",
                "{\"enabled\":true,\"duel_allowlist\":[],\"temp_aggro_ticks\":0}",
                "{\"enabled\":true,\"duel_allowlist\":[],\"temp_aggro_ticks\":\"200\"}",
                "{\"enabled\":true,\"duel_allowlist\":[],\"temp_aggro_ticks\":1.5}",
                "{\"enabled\":true,\"duel_allowlist\":[],\"auto_pve\":1}",
                "{\"enabled\":true,\"duel_allowlist\":[],\"auto_pve_radius\":7}",
                "{\"enabled\":true,\"duel_allowlist\":[],\"auto_pve_radius\":65}",
                "{\"enabled\":true,\"duel_allowlist\":[],\"auto_pve_radius\":\"16\"}",
                "{\"enabled\":true,\"duel_allowlist\":[],\"auto_pve_interval_ticks\":0}");
        for (String json : invalid) {
            write(json);
            assertThrows(IOException.class, () -> CombatConfig.load(configFile()), json);
        }
    }

    @Test
    void rejectsOversizedConfig() throws Exception {
        StringBuilder builder = new StringBuilder("{\"enabled\":true,\"duel_allowlist\":[");
        builder.append("\"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa\"");
        builder.append("]}");
        while (builder.length() <= 16_384) {
            builder.append(' ');
        }
        write(builder.toString());
        assertThrows(IOException.class, () -> CombatConfig.load(configFile()));
    }

    @Test
    void rejectsSymlinkedConfig() throws Exception {
        Path target = temporaryDirectory.resolve("outside.json");
        Files.writeString(target, "{\"enabled\":false,\"duel_allowlist\":[]}");
        Files.createDirectories(configFile().getParent());
        try {
            Files.createSymbolicLink(configFile(), target);
        } catch (UnsupportedOperationException exception) {
            return;
        }
        assertThrows(IOException.class, () -> CombatConfig.load(configFile()));
    }

    @Test
    void controllerLoaderTreatsMissingCombatConfigAsDisabled() throws Exception {
        CombatConfig config = LocalPlayerController.loadCombatConfig(temporaryDirectory);
        assertFalse(config.enabled());
        assertTrue(config.duelAllowlist().isEmpty());
    }

    @Test
    void controllerLoaderMapsInvalidCombatConfigTo403WithoutDetails() throws Exception {
        write("{not json");
        ClientException exception = assertThrows(
                ClientException.class, () -> LocalPlayerController.loadCombatConfig(temporaryDirectory));
        assertEquals(403, exception.httpStatus());
        assertEquals("combat_disabled", exception.code());
        assertFalse(exception.getMessage().contains("combat.json"));
        assertFalse(exception.getMessage().contains(temporaryDirectory.toString()));
    }

    @Test
    void controllerLoaderReReadsTheAllowlistOnEveryStart() throws Exception {
        write("{\"enabled\":true,\"duel_allowlist\":[\"aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa\"]}");
        CombatConfig first = LocalPlayerController.loadCombatConfig(temporaryDirectory);
        assertTrue(first.allowsDuel(A));
        assertFalse(first.allowsDuel(B));

        write("{\"enabled\":true,\"duel_allowlist\":[\"bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb\"]}");
        CombatConfig second = LocalPlayerController.loadCombatConfig(temporaryDirectory);
        assertFalse(second.allowsDuel(A));
        assertTrue(second.allowsDuel(B));
    }

    @Test
    void allowTestTargetsDefaultsToFalseWhenTheThirdKeyIsMissing() throws Exception {
        write("""
                {"enabled":true,"duel_allowlist":[]}
                """);
        assertFalse(CombatConfig.load(configFile()).allowTestTargets());
    }

    @Test
    void allowTestTargetsIsParsedAndMustBeBoolean() throws Exception {
        write("""
                {"enabled":true,"duel_allowlist":[],"allow_test_targets":true}
                """);
        assertTrue(CombatConfig.load(configFile()).allowTestTargets());
        write("""
                {"enabled":true,"duel_allowlist":[],"allow_test_targets":false}
                """);
        assertFalse(CombatConfig.load(configFile()).allowTestTargets());
        for (String invalid : List.of(
                "{\"enabled\":true,\"duel_allowlist\":[],\"allow_test_targets\":\"true\"}",
                "{\"enabled\":true,\"duel_allowlist\":[],\"allow_test_targets\":1}",
                "{\"enabled\":true,\"duel_allowlist\":[],\"allow_test_targets\":null}")) {
            write(invalid);
            assertThrows(IOException.class, () -> CombatConfig.load(configFile()), invalid);
        }
    }

    @Test
    void unknownKeysAreStillRejectedWithTheThirdKeyPresent() throws Exception {
        write("""
                {"enabled":true,"duel_allowlist":[],"allow_test_targets":true,"extra":1}
                """);
        assertThrows(IOException.class, () -> CombatConfig.load(configFile()));
    }

    @Test
    void twoArgumentShapeKeepsTestTargetsDisabled() {
        CombatConfig config = new CombatConfig(true, List.of());
        assertFalse(config.allowTestTargets());
        assertTrue(new CombatConfig(true, List.of(), true).allowTestTargets());
    }
}
