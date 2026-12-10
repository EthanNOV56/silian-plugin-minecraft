package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.silian.client.nav.NavSettings;
import java.io.IOException;
import java.net.URI;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NavigationConfigTest {

    @TempDir
    Path gameDirectory;

    @Test
    void missingFileMeansSafeWithoutWarningAndWithoutWriting() {
        Result result = load();

        assertEquals(NavigationConfig.safe(), result.config());
        assertEquals(NavigationConfig.Preset.SAFE, result.config().preset());
        assertEquals(NavigationConfig.Engine.V2, result.config().engine(),
                "missing configuration defaults to the v2 engine");
        assertTrue(result.config().isV2());
        assertTrue(result.warnings().isEmpty(), "missing file must be silent");
        assertFalse(Files.exists(navigationFile()));
        assertFalse(Files.exists(gameDirectory.resolve(NavigationConfig.DIRECTORY)),
                "loading must not create the silian-client directory");
    }

    @Test
    void safePresetExpandsToTheDocumentedValues() {
        write("{\"preset\":\"safe\"}");

        NavigationConfig config = load().config();

        assertEquals(NavigationConfig.safe(), config);
        assertEquals(NavigationConfig.Engine.V2, config.engine(),
                "safe is the v2 conservative preset");
        assertTrue(config.isV2());
        assertFalse(config.allowBreak());
        assertFalse(config.allowPlace());
        assertFalse(config.allowParkour());
        assertFalse(config.allowWater());
        assertTrue(config.sprint());
        assertEquals(3, config.maxFallBlocks());
        assertEquals(20_000, config.maxNodes());
        assertEquals(500, config.planTimeoutMs());
        assertEquals(2, config.replanAttempts());
        assertFalse(config.combatNavigator());
        assertEquals(NavigationConfig.DEFAULT_SECONDARY_THREAT_RADIUS,
                config.secondaryThreatRadius());
    }

    @Test
    void acceptancePresetExpandsToTheDocumentedValues() {
        write("{\"preset\":\"acceptance\"}");

        NavigationConfig config = load().config();

        assertEquals(NavigationConfig.acceptance(), config);
        assertEquals(NavigationConfig.Preset.ACCEPTANCE, config.preset());
        assertEquals(NavigationConfig.Engine.V2, config.engine());
        assertTrue(config.allowBreak());
        assertFalse(config.allowPlace(), "acceptance keeps placement off pending a real denied-place test");
        assertTrue(config.allowParkour());
        assertTrue(config.allowWater());
        assertTrue(config.sprint());
        assertEquals(3, config.maxFallBlocks());
        assertEquals(50_000, config.maxNodes());
        assertEquals(500, config.planTimeoutMs());
        assertEquals(3, config.replanAttempts());
        assertTrue(config.combatNavigator());
    }

    @Test
    void presetDefaultsToSafeWhenTheFieldIsMissing() {
        write("{}");

        Result result = load();

        assertEquals(NavigationConfig.safe(), result.config());
        assertTrue(result.warnings().isEmpty());
    }

    @Test
    void customPresetUsesExplicitValues() {
        write("""
                {
                  "preset": "custom",
                  "engine": "v2",
                  "allow_break": true,
                  "allow_place": true,
                  "allow_parkour": true,
                  "allow_water": true,
                  "sprint": false,
                  "max_fall_blocks": 2,
                  "max_nodes": 1234,
                  "plan_timeout_ms": 777,
                  "replan_attempts": 4,
                  "combat_navigator": true,
                  "secondary_threat_radius": 7
                }
                """);

        NavigationConfig config = load().config();

        assertEquals(NavigationConfig.Preset.CUSTOM, config.preset());
        assertEquals(NavigationConfig.Engine.V2, config.engine());
        assertTrue(config.allowBreak());
        assertTrue(config.allowPlace());
        assertTrue(config.allowParkour());
        assertTrue(config.allowWater());
        assertFalse(config.sprint());
        assertEquals(2, config.maxFallBlocks());
        assertEquals(1234, config.maxNodes());
        assertEquals(777, config.planTimeoutMs());
        assertEquals(4, config.replanAttempts());
        assertTrue(config.combatNavigator());
        assertEquals(7, config.secondaryThreatRadius());
    }

    @Test
    void customMissingFieldsFallBackToSafeValues() {
        write("{\"preset\":\"custom\",\"allow_water\":true,\"max_fall_blocks\":1}");

        NavigationConfig config = load().config();

        assertEquals(NavigationConfig.Preset.CUSTOM, config.preset());
        assertTrue(config.allowWater());
        assertEquals(1, config.maxFallBlocks());
        assertEquals(NavigationConfig.Engine.V2, config.engine(),
                "a custom file with no engine key defaults to v2");
        assertTrue(config.isV2());
        assertFalse(config.allowBreak());
        assertFalse(config.allowPlace());
        assertFalse(config.allowParkour());
        assertTrue(config.sprint());
        assertEquals(20_000, config.maxNodes());
        assertEquals(500, config.planTimeoutMs());
        assertEquals(2, config.replanAttempts());
        assertFalse(config.combatNavigator());
        assertEquals(NavigationConfig.DEFAULT_SECONDARY_THREAT_RADIUS,
                config.secondaryThreatRadius());
    }

    @Test
    void safePresetIsAuthoritativeAndCannotBeWeakenedByStaleOverrides() {
        write("{\"preset\":\"safe\",\"engine\":\"v1\",\"allow_break\":true,"
                + "\"allow_water\":true,\"max_nodes\":50000}");

        NavigationConfig config = load().config();

        assertEquals(NavigationConfig.safe(), config);
        assertEquals(NavigationConfig.Engine.V2, config.engine(),
                "the safe preset owns the v2 engine; pin v1 with preset=custom");
        assertFalse(config.allowBreak());
        assertFalse(config.allowWater());
    }

    @Test
    void explicitCustomV1SelectsTheV1Engine() {
        write("{\"preset\":\"custom\",\"engine\":\"v1\"}");

        NavigationConfig config = load().config();

        assertEquals(NavigationConfig.Preset.CUSTOM, config.preset());
        assertEquals(NavigationConfig.Engine.V1, config.engine(),
                "v1 is reachable only through an explicit engine key");
        assertFalse(config.isV2());
        assertFalse(config.allowBreak());
        assertFalse(config.allowPlace());
        assertFalse(config.allowParkour());
        assertFalse(config.allowWater());
        assertFalse(config.combatNavigator());
    }

    @Test
    void acceptancePresetIsAuthoritativeAndIgnoresFalseOverrides() {
        write("{\"preset\":\"acceptance\",\"engine\":\"v1\",\"allow_water\":false,"
                + "\"max_nodes\":20000,\"combat_navigator\":false}");

        NavigationConfig config = load().config();

        assertEquals(NavigationConfig.acceptance(), config);
        assertEquals(NavigationConfig.Engine.V2, config.engine());
        assertTrue(config.allowWater());
        assertTrue(config.combatNavigator());
    }

    @Test
    void malformedJsonFallsBackToSafeWithExactlyOneWarning() {
        write("{not json");

        Result result = load();

        assertEquals(NavigationConfig.safe(), result.config());
        assertEquals(1, result.warnings().size(), "one failure must produce one warning");
    }

    @Test
    void duplicateOrUnknownFieldsFallBackToSafeWithExactlyOneWarning() {
        for (String json : List.of(
                "{\"preset\":\"safe\",\"preset\":\"safe\"}",
                "{\"preset\":\"safe\",\"unknown\":true}",
                "{\"preset\":\"safe\",\"allow_break\":true,\"unknown\":1}")) {
            write(json);
            Result result = load();
            assertEquals(NavigationConfig.safe(), result.config(), json);
            assertEquals(1, result.warnings().size(), json);
        }
    }

    @Test
    void outOfRangeIntegersFallBackToSafeWithOneWarningEach() {
        for (String field : List.of(
                "\"max_fall_blocks\":0",
                "\"max_fall_blocks\":5",
                "\"max_nodes\":999",
                "\"max_nodes\":200001",
                "\"plan_timeout_ms\":49",
                "\"plan_timeout_ms\":5001",
                "\"replan_attempts\":-1",
                "\"replan_attempts\":6")) {
            write("{\"preset\":\"custom\"," + field + "}");
            Result result = load();
            assertEquals(NavigationConfig.safe(), result.config(), field);
            assertEquals(1, result.warnings().size(), field);
        }
    }

    @Test
    void wrongTypesAndUnknownEnumValuesFallBackToSafeWithOneWarningEach() {
        for (String json : List.of(
                "{\"preset\":\"Safe\"}",
                "{\"preset\":1}",
                "{\"preset\":\"safe\",\"engine\":\"v3\"}",
                "{\"preset\":\"safe\",\"engine\":2}",
                "{\"preset\":\"custom\",\"allow_water\":\"true\"}",
                "{\"preset\":\"custom\",\"sprint\":1}",
                "{\"preset\":\"custom\",\"max_nodes\":\"20000\"}",
                "{\"preset\":\"custom\",\"max_nodes\":1.5}",
                "{\"preset\":\"custom\",\"max_fall_blocks\":null}")) {
            write(json);
            Result result = load();
            assertEquals(NavigationConfig.safe(), result.config(), json);
            assertEquals(1, result.warnings().size(), json);
        }
    }

    @Test
    void nonPrivatePermissionsFallBackToSafeWithOneWarning() throws IOException {
        Assumptions.assumeTrue(
                Files.getFileStore(gameDirectory)
                        .supportsFileAttributeView(PosixFileAttributeView.class),
                "POSIX permissions are required for this test");
        write("{\"preset\":\"acceptance\"}");
        setPermissions("rw-r--r--");

        Result result = load();

        assertEquals(NavigationConfig.safe(), result.config());
        assertEquals(1, result.warnings().size());
    }

    @Test
    void oversizedFileFallsBackToSafeWithOneWarning() throws IOException {
        Files.createDirectories(navigationFile().getParent());
        Files.writeString(navigationFile(), "{\"pad\":\"" + "x".repeat(16_400) + "\"}");
        SecureFiles.requirePrivateFile(navigationFile());

        Result result = load();

        assertEquals(NavigationConfig.safe(), result.config());
        assertEquals(1, result.warnings().size());
    }

    @Test
    void symlinkFallsBackToSafeWithOneWarning() throws IOException {
        Path target = gameDirectory.resolve("navigation-target.json");
        Files.writeString(target, "{\"preset\":\"acceptance\"}");
        SecureFiles.requirePrivateFile(target);
        Files.createDirectories(navigationFile().getParent());
        Files.createSymbolicLink(navigationFile(), target);

        Result result = load();

        assertEquals(NavigationConfig.safe(), result.config());
        assertEquals(1, result.warnings().size());
    }

    @Test
    void aDirectoryAtTheConfigPathFallsBackToSafeWithOneWarning() throws IOException {
        Files.createDirectories(navigationFile());

        Result result = load();

        assertEquals(NavigationConfig.safe(), result.config());
        assertEquals(1, result.warnings().size());
    }

    @Test
    void aSingleStructuralFailureStillProducesOnlyOneWarning() {
        write("{\"unknown\":1,\"allow_water\":\"yes\",\"max_nodes\":0}");

        Result result = load();

        assertEquals(NavigationConfig.safe(), result.config());
        assertEquals(1, result.warnings().size());
    }

    @Test
    void loadingAValidFileDoesNotRewriteOrRepairIt() throws IOException {
        String content = "{\"preset\":\"custom\",\"allow_water\":true}\n";
        write(content);
        byte[] before = Files.readAllBytes(navigationFile());
        long modifiedBefore = Files.getLastModifiedTime(navigationFile()).toMillis();

        NavigationConfig config = load().config();

        assertTrue(config.allowWater());
        assertEquals(content, Files.readString(navigationFile()));
        assertTrue(java.util.Arrays.equals(before, Files.readAllBytes(navigationFile())));
        assertEquals(modifiedBefore, Files.getLastModifiedTime(navigationFile()).toMillis());
        try (var entries = Files.list(navigationFile().getParent())) {
            assertEquals(List.of(navigationFile().getFileName()),
                    entries.map(path -> path.getFileName()).toList(),
                    "loading must not create temporary or repaired files");
        }
    }

    @Test
    void loadingAnInvalidFileDoesNotRepairOrRewriteIt() throws IOException {
        String content = "{\"preset\":\"custom\",\"max_nodes\":-5}";
        write(content);

        load();

        assertEquals(content, Files.readString(navigationFile()));
    }

    @Test
    void toNavSettingsMapsTheCoreFields() {
        NavigationConfig config = new NavigationConfig(
                NavigationConfig.Preset.CUSTOM,
                NavigationConfig.Engine.V2,
                true,
                true,
                true,
                true,
                false,
                2,
                1234,
                777,
                4,
                true,
                2.5,
                30.0,
                true,
                16,
                NavigationConfig.DEFAULT_SECONDARY_THREAT_RADIUS);

        NavSettings settings = config.toNavSettings();

        assertEquals(1234, settings.maxNodes());
        assertEquals(2, settings.maxFallBlocks());
        assertTrue(settings.allowWater());
        assertTrue(settings.allowParkour());
        assertFalse(settings.allowSprint());
        assertEquals(777L, settings.timeoutMs());
        assertEquals(
                NavigationConfig.V2_MAX_PATH,
                settings.maxPath(),
                "M2b2 raises the dense-path budget for the v2 executor");
        assertTrue(settings.allowDiagonal());
        assertTrue(settings.avoidDangerAdjacent());
        assertTrue(settings.allowBreak(), "M4b1b2 live capability passes the custom opt-in");
        assertTrue(settings.allowPlace(), "M4b1b2 live capability passes the custom opt-in");
        assertEquals(2.5, settings.breakCostScale(), 1.0e-9);
        assertEquals(30.0, settings.placeCost(), 1.0e-9);

        NavSettings capabilityOff = config.toNavSettings(false);
        assertFalse(capabilityOff.allowBreak(), "capability off keeps MINE off");
        assertFalse(capabilityOff.allowPlace(), "capability off keeps PLACE off");
        assertEquals(2.5, capabilityOff.breakCostScale(), 1.0e-9);
        assertEquals(30.0, capabilityOff.placeCost(), 1.0e-9);
    }

    @Test
    void safeToNavSettingsKeepsTheM1CoreDefaultsOff() {
        NavSettings settings = NavigationConfig.safe().toNavSettings();

        assertFalse(settings.allowWater());
        assertFalse(settings.allowParkour());
        assertEquals(20_000, settings.maxNodes());
        assertEquals(3, settings.maxFallBlocks());
        assertEquals(500L, settings.timeoutMs());
        assertTrue(settings.allowSprint());
        assertEquals(NavigationConfig.V2_MAX_PATH, settings.maxPath());
    }

    @Test
    void acceptanceToNavSettingsEnablesWaterAndParkour() {
        NavSettings settings = NavigationConfig.acceptance().toNavSettings();

        assertTrue(settings.allowWater());
        assertTrue(settings.allowParkour());
        assertEquals(50_000, settings.maxNodes());
        assertEquals(3, settings.maxFallBlocks());
        assertEquals(500L, settings.timeoutMs());
        assertEquals(NavigationConfig.V2_MAX_PATH, settings.maxPath());
        assertTrue(settings.allowBreak(), "M4b1b2 enables break for acceptance");
        assertFalse(settings.allowPlace(), "acceptance keeps placement off pending a real denied-place test");
    }

    @Test
    void everyLoadRereadsTheFile() {
        write("{\"preset\":\"safe\"}");
        assertEquals(NavigationConfig.safe(), load().config());

        write("{\"preset\":\"acceptance\"}");
        assertEquals(NavigationConfig.acceptance(), load().config());

        write("{\"preset\":\"custom\",\"allow_water\":true}");
        NavigationConfig custom = load().config();
        assertEquals(NavigationConfig.Preset.CUSTOM, custom.preset());
        assertTrue(custom.allowWater());
    }

    @Test
    void exactSixteenKilobyteFileIsAcceptedButOneByteMoreFallsBack() throws IOException {
        String base = "{\"preset\":\"custom\",\"allow_water\":true}";
        String padded = base + " ".repeat((int) NavigationConfig.MAX_CONFIG_BYTES - base.length());
        write(padded);
        assertEquals(NavigationConfig.MAX_CONFIG_BYTES, Files.size(navigationFile()));

        Result exact = load();
        assertTrue(exact.warnings().isEmpty());
        assertEquals(NavigationConfig.Preset.CUSTOM, exact.config().preset());
        assertTrue(exact.config().allowWater());

        write(padded + " ");
        assertEquals(NavigationConfig.MAX_CONFIG_BYTES + 1, Files.size(navigationFile()));
        Result over = load();
        assertEquals(NavigationConfig.safe(), over.config());
        assertEquals(1, over.warnings().size());
    }

    @Test
    void loadDoesNotChangeFilePermissions() throws IOException {
        Assumptions.assumeTrue(
                Files.getFileStore(gameDirectory)
                        .supportsFileAttributeView(PosixFileAttributeView.class),
                "POSIX permissions are required for this test");
        write("{\"preset\":\"custom\",\"allow_water\":true}");
        Set<PosixFilePermission> before = Files.getPosixFilePermissions(navigationFile());

        load();

        assertEquals(before, Files.getPosixFilePermissions(navigationFile()));
        assertEquals(
                PosixFilePermissions.fromString("rw-------"),
                Files.getPosixFilePermissions(navigationFile()));
    }

    @Test
    void nullGameDirectoryFallsBackToSafeWithoutThrowing() {
        List<String> warnings = new ArrayList<>();

        NavigationConfig config = NavigationConfig.load(null, warnings::add);

        assertEquals(NavigationConfig.safe(), config);
        assertEquals(1, warnings.size());
    }

    @Test
    void invalidOverridesForSafeAndAcceptanceAreWarnings() {
        for (String preset : List.of("safe", "acceptance")) {
            write("{\"preset\":\"" + preset + "\",\"max_nodes\":0}");
            Result result = load();
            assertEquals(NavigationConfig.safe(), result.config(), preset);
            assertEquals(1, result.warnings().size(), preset);
        }
    }

    @Test
    void nonIntegerLiteralNumbersAreRejected() {
        for (String value : List.of("1.0", "1e3", "1.5")) {
            write("{\"preset\":\"custom\",\"max_nodes\":" + value + "}");
            Result result = load();
            assertEquals(NavigationConfig.safe(), result.config(), value);
            assertEquals(1, result.warnings().size(), value);
        }
    }

    @Test
    void nonPosixFileSystemSkipsThePermissionCheck() throws IOException {
        Path zip = gameDirectory.resolve("navigation.zip");
        URI uri = URI.create("jar:" + zip.toUri());
        try (FileSystem fileSystem = FileSystems.newFileSystem(uri, Map.of("create", "true"))) {
            Path file = fileSystem.getPath("/silian-client/navigation.json");
            Files.createDirectories(file.getParent());
            Files.writeString(file, "{\"preset\":\"custom\",\"allow_water\":true}");

            List<String> warnings = new ArrayList<>();
            NavigationConfig config =
                    NavigationConfig.load(fileSystem.getPath("/"), warnings::add);

            assertTrue(config.allowWater());
            assertTrue(warnings.isEmpty(), "non-POSIX filesystems cannot express 0600");
        }
    }

    @Test
    void throttledLoaderEmitsEachDistinctWarningOnlyOnce() {
        write("{\"preset\":\"custom\",\"max_nodes\":0}");
        Set<String> seen = new HashSet<>();
        List<String> warnings = new ArrayList<>();

        NavigationConfig.loadThrottled(gameDirectory, warnings::add, seen);
        NavigationConfig.loadThrottled(gameDirectory, warnings::add, seen);
        assertEquals(1, warnings.size(), "the same failure must be logged only once");

        write("{\"preset\":\"custom\",\"unknown\":1}");
        NavigationConfig.loadThrottled(gameDirectory, warnings::add, seen);
        assertEquals(2, warnings.size(), "a different failure is a new warning");
    }

    @Test
    void maxPathIsNotAFileFieldAndUsesTheM2b2DensePathBudget() {
        write("{\"preset\":\"acceptance\"}");

        NavSettings settings = load().config().toNavSettings();

        assertEquals(512, settings.maxPath());
        assertEquals(NavigationConfig.V2_MAX_PATH, settings.maxPath());
    }


    @Test
    void safePresetExpandsTheBlockOperationAndHomeValues() {
        write("{\"preset\":\"safe\"}");

        NavigationConfig config = load().config();

        assertFalse(config.allowBreak());
        assertFalse(config.allowPlace());
        assertEquals(1.0, config.breakCostScale(), 1.0e-9);
        assertEquals(20.0, config.placeCost(), 1.0e-9);
        assertTrue(config.protectHome());
        assertEquals(16, config.homeRadius());
    }

    @Test
    void acceptancePresetExpandsTheBlockOperationAndHomeValues() {
        write("{\"preset\":\"acceptance\"}");

        NavigationConfig config = load().config();

        assertTrue(config.allowBreak());
        assertFalse(config.allowPlace());
        assertEquals(1.0, config.breakCostScale(), 1.0e-9);
        assertEquals(20.0, config.placeCost(), 1.0e-9);
        assertTrue(config.protectHome());
        assertEquals(16, config.homeRadius());
    }

    @Test
    void customPresetAppliesTheBlockOperationAndHomeFields() {
        write("""
                {
                  "preset": "custom",
                  "allow_break": true,
                  "allow_place": true,
                  "break_cost_scale": 2.5,
                  "place_cost": 30,
                  "protect_home": false,
                  "home_radius": 24
                }
                """);

        NavigationConfig config = load().config();

        assertTrue(config.allowBreak());
        assertTrue(config.allowPlace());
        assertEquals(2.5, config.breakCostScale(), 1.0e-9);
        assertEquals(30.0, config.placeCost(), 1.0e-9);
        assertFalse(config.protectHome());
        assertEquals(24, config.homeRadius());
    }

    @Test
    void customMissingBlockOperationAndHomeFieldsFallBackToSafeValues() {
        write("{\"preset\":\"custom\",\"allow_break\":true}");

        NavigationConfig config = load().config();

        assertTrue(config.allowBreak());
        assertFalse(config.allowPlace());
        assertEquals(1.0, config.breakCostScale(), 1.0e-9);
        assertEquals(20.0, config.placeCost(), 1.0e-9);
        assertTrue(config.protectHome());
        assertEquals(16, config.homeRadius());
    }

    @Test
    void blockCostFieldsAcceptIntegerAndDecimalJsonNumbers() {
        write("{\"preset\":\"custom\",\"break_cost_scale\":2,\"place_cost\":20}");
        NavigationConfig integer = load().config();
        assertEquals(2.0, integer.breakCostScale(), 1.0e-9);
        assertEquals(20.0, integer.placeCost(), 1.0e-9);

        write("{\"preset\":\"custom\",\"break_cost_scale\":0.25,\"place_cost\":3.5}");
        NavigationConfig decimal = load().config();
        assertEquals(0.25, decimal.breakCostScale(), 1.0e-9);
        assertEquals(3.5, decimal.placeCost(), 1.0e-9);
    }

    @Test
    void invalidBlockCostFieldsFallBackToSafeWithOneWarningEach() {
        for (String field : List.of(
                "\"break_cost_scale\":-0.1",
                "\"break_cost_scale\":100.1",
                "\"break_cost_scale\":\"1.0\"",
                "\"break_cost_scale\":null",
                "\"place_cost\":-1",
                "\"place_cost\":10001",
                "\"place_cost\":true")) {
            write("{\"preset\":\"custom\"," + field + "}");
            Result result = load();
            assertEquals(NavigationConfig.safe(), result.config(), field);
            assertEquals(1, result.warnings().size(), field);
        }
    }

    @Test
    void invalidHomeFieldsFallBackToSafeWithOneWarningEach() {
        for (String field : List.of(
                "\"protect_home\":\"true\"",
                "\"protect_home\":1",
                "\"home_radius\":0",
                "\"home_radius\":65",
                "\"home_radius\":16.0",
                "\"home_radius\":\"16\"",
                "\"secondary_threat_radius\":3",
                "\"secondary_threat_radius\":17",
                "\"secondary_threat_radius\":10.0",
                "\"secondary_threat_radius\":\"10\"")) {
            write("{\"preset\":\"custom\"," + field + "}");
            Result result = load();
            assertEquals(NavigationConfig.safe(), result.config(), field);
            assertEquals(1, result.warnings().size(), field);
        }
    }

    @Test
    void safeAndAcceptancePresetsStillRejectMalformedNewFields() {
        for (String preset : List.of("safe", "acceptance")) {
            write("{\"preset\":\"" + preset + "\",\"break_cost_scale\":\"x\"}");
            Result result = load();
            assertEquals(NavigationConfig.safe(), result.config(), preset);
            assertEquals(1, result.warnings().size(), preset);
        }
    }

    @Test
    void safeAndAcceptanceValidateButIgnoreBlockOperationOverrides() {
        write("{\"preset\":\"safe\",\"break_cost_scale\":9.0,\"place_cost\":1.0,"
                + "\"protect_home\":false,\"home_radius\":2,\"allow_break\":true,"
                + "\"secondary_threat_radius\":5}");
        assertEquals(NavigationConfig.safe(), load().config());

        write("{\"preset\":\"acceptance\",\"break_cost_scale\":0.5,\"place_cost\":99.0,"
                + "\"protect_home\":false,\"home_radius\":64,"
                + "\"secondary_threat_radius\":5}");
        assertEquals(NavigationConfig.acceptance(), load().config());
    }

    @Test
    void safeToNavSettingsKeepsBlockOperationsOffWithDocumentedCosts() {
        NavSettings settings = NavigationConfig.safe().toNavSettings();

        assertFalse(settings.allowBreak());
        assertFalse(settings.allowPlace());
        assertEquals(1.0, settings.breakCostScale(), 1.0e-9);
        assertEquals(20.0, settings.placeCost(), 1.0e-9);
    }

    @Test
    void acceptanceAndExplicitCustomEnableBlockOperationsButSafeStaysOff() {
        assertFalse(NavigationConfig.safe().toNavSettings().allowBreak());
        assertFalse(NavigationConfig.safe().toNavSettings().allowPlace());
        assertTrue(NavigationConfig.acceptance().toNavSettings().allowBreak());
        assertFalse(NavigationConfig.acceptance().toNavSettings().allowPlace());

        NavigationConfig customBlocksOn = new NavigationConfig(
                NavigationConfig.Preset.CUSTOM,
                NavigationConfig.Engine.V2,
                true,
                true,
                false,
                false,
                true,
                3,
                20_000,
                500,
                2,
                false,
                1.0,
                20.0,
                true,
                16,
                NavigationConfig.DEFAULT_SECONDARY_THREAT_RADIUS);
        assertTrue(customBlocksOn.toNavSettings().allowBreak());
        assertTrue(customBlocksOn.toNavSettings().allowPlace());

        NavigationConfig customBlocksOff = new NavigationConfig(
                NavigationConfig.Preset.CUSTOM,
                NavigationConfig.Engine.V2,
                false,
                false,
                false,
                false,
                true,
                3,
                20_000,
                500,
                2,
                false,
                1.0,
                20.0,
                true,
                16,
                NavigationConfig.DEFAULT_SECONDARY_THREAT_RADIUS);
        assertFalse(customBlocksOff.toNavSettings().allowBreak());
        assertFalse(customBlocksOff.toNavSettings().allowPlace());
    }

    @Test
    void capabilityFlagOnlyEnablesBlockOperationsTheConfigAlreadyAllows() {
        NavigationConfig acceptance = NavigationConfig.acceptance();
        NavSettings enabled = acceptance.toNavSettings(true);
        assertTrue(enabled.allowBreak());
        assertFalse(enabled.allowPlace(), "acceptance still opts out of placement");
        assertEquals(1.0, enabled.breakCostScale(), 1.0e-9);
        assertEquals(20.0, enabled.placeCost(), 1.0e-9);

        NavSettings safeWithCapability = NavigationConfig.safe().toNavSettings(true);
        assertFalse(safeWithCapability.allowBreak(), "safe still opts out");
        assertFalse(safeWithCapability.allowPlace(), "safe still opts out");
    }

    @Test
    void m4b1b2ExecutorCapabilityIsOn() {
        assertTrue(NavigationConfig.BLOCK_OPS_EXECUTOR_AVAILABLE);
    }

    @Test
    void liveMovementFlagsDefaultOffAndAcceptanceOptsIn() {
        NavigationConfig safe = NavigationConfig.safe();
        assertFalse(safe.allowLadder());
        assertFalse(safe.allowDoor());
        assertFalse(safe.allowBackplace());
        NavSettings safeSettings = safe.toNavSettings();
        assertFalse(safeSettings.allowLadder());
        assertFalse(safeSettings.allowDoor());
        assertFalse(safeSettings.allowBackplace());

        NavigationConfig acceptance = NavigationConfig.acceptance();
        assertTrue(acceptance.allowLadder());
        assertTrue(acceptance.allowDoor());
        assertTrue(acceptance.allowBackplace());
        NavSettings acceptanceSettings = acceptance.toNavSettings();
        assertTrue(acceptanceSettings.allowLadder());
        assertTrue(acceptanceSettings.allowDoor());
        assertTrue(acceptanceSettings.allowBackplace());
        assertFalse(acceptanceSettings.allowPlace(),
                "acceptance keeps placement off, so a backplace still needs custom");

        NavSettings capabilityOff = acceptance.toNavSettings(false);
        assertTrue(capabilityOff.allowLadder(), "ladder facts are not a block operation");
        assertFalse(capabilityOff.allowDoor(), "door needs the live open adapter");
        assertFalse(capabilityOff.allowBackplace(), "backplace needs the live place adapter");
    }

    @Test
    void customLiveMovementFlagsAreParsedAndPassedThrough() {
        write("{\"preset\":\"custom\",\"allow_place\":true,\"allow_ladder\":true,"
                + "\"allow_door\":true,\"allow_backplace\":true}");

        NavigationConfig config = load().config();

        assertEquals(NavigationConfig.Preset.CUSTOM, config.preset());
        assertTrue(config.allowLadder());
        assertTrue(config.allowDoor());
        assertTrue(config.allowBackplace());
        NavSettings settings = config.toNavSettings();
        assertTrue(settings.allowLadder());
        assertTrue(settings.allowDoor());
        assertTrue(settings.allowBackplace());
        assertTrue(settings.allowPlace());
    }

    @Test
    void missingCustomLiveMovementFlagsKeepTheSafeFalseDefault() {
        write("{\"preset\":\"custom\"}");

        NavigationConfig config = load().config();

        assertFalse(config.allowLadder());
        assertFalse(config.allowDoor());
        assertFalse(config.allowBackplace());
        assertFalse(config.toNavSettings().allowLadder());
        assertFalse(config.toNavSettings().allowDoor());
        assertFalse(config.toNavSettings().allowBackplace());
    }

    @Test
    void safePresetIgnoresLiveMovementOverridesEvenWhenTheyAreValidBooleans() {
        write("{\"preset\":\"safe\",\"allow_ladder\":true,\"allow_door\":true,"
                + "\"allow_backplace\":true}");
        assertEquals(NavigationConfig.safe(), load().config());

        write("{\"preset\":\"acceptance\",\"allow_ladder\":false,"
                + "\"allow_door\":false,\"allow_backplace\":false}");
        assertEquals(NavigationConfig.acceptance(), load().config());
    }

    @Test
    void homeRadiusAndProtectHomeAreValidatedByTheRecordConstructor() {
        assertThrows(IllegalArgumentException.class,
                () -> configWithHome(true, 0));
        assertThrows(IllegalArgumentException.class,
                () -> configWithHome(true, 65));
        assertEquals(1, configWithHome(true, 1).homeRadius());
        assertEquals(64, configWithHome(true, 64).homeRadius());
    }

    private static NavigationConfig configWithHome(boolean protectHome, int homeRadius) {
        return new NavigationConfig(
                NavigationConfig.Preset.CUSTOM,
                NavigationConfig.Engine.V2,
                false,
                false,
                false,
                false,
                true,
                3,
                20_000,
                500,
                2,
                false,
                1.0,
                20.0,
                protectHome,
                homeRadius,
                NavigationConfig.DEFAULT_SECONDARY_THREAT_RADIUS);
    }

    private Result load() {
        List<String> warnings = new ArrayList<>();
        NavigationConfig config = NavigationConfig.load(gameDirectory, warnings::add);
        return new Result(config, List.copyOf(warnings));
    }

    private Path navigationFile() {
        return NavigationConfig.pathInGameDirectory(gameDirectory);
    }

    private void write(String content) {
        try {
            Files.createDirectories(navigationFile().getParent());
            Files.writeString(navigationFile(), content);
            SecureFiles.requirePrivateFile(navigationFile());
        } catch (IOException exception) {
            throw new AssertionError("failed to write test navigation config", exception);
        }
    }

    private void setPermissions(String permissions) {
        try {
            Files.setPosixFilePermissions(
                    navigationFile(), PosixFilePermissions.fromString(permissions));
        } catch (IOException exception) {
            throw new AssertionError("failed to change test navigation permissions", exception);
        }
    }

    private record Result(NavigationConfig config, List<String> warnings) {}
}
