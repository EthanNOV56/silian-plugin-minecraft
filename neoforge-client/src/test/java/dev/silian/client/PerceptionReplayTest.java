package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class PerceptionReplayTest {
    private static final int GROUND_Y = 63;
    private static final int TREE_X = 4;
    private static final int TREE_Z = 4;

    @TempDir
    Path temporaryDirectory;

    @Test
    void replaysSyntheticFixtureThroughSceneAndLegacyTreeMineRules() throws Exception {
        PerceptionFixture fixture = fixture();
        PerceptionReplay.Report report = PerceptionReplay.replay(
                fixture, 8, new PerceptionReplay.TreeExpectation(TREE_X, GROUND_Y + 1, TREE_Z));

        assertTrue(report.complete(), "synthetic fixture should exercise every requested rule");
        assertTrue(report.invariantsOk());
        assertEquals(SyntheticFixture.DEFAULT_SIZE, report.scene().summary().perception().size());
        assertEquals("exposed_connected", report.scene().summary().perception().mode());
        assertTrue(report.scene().summary().perception().connectedOpenCells() > 0);
        assertTrue(report.scene().summary().blocks().stream()
                .anyMatch(group -> "log".equals(group.category()) && group.count() >= 4));
        assertTrue(report.scene().summary().blocks().stream()
                .anyMatch(group -> "leaves".equals(group.category()) && group.count() >= 4));

        assertEquals(1, report.trees().result().trees().size());
        assertEquals("minecraft:acacia_log", report.trees().nearest().blockId());
        assertEquals(TREE_X, report.trees().nearest().trunkX());
        assertEquals(GROUND_Y + 1, report.trees().nearest().trunkY());
        assertEquals(TREE_Z, report.trees().nearest().trunkZ());
        assertTrue(report.trees().nearest().totalLogs() >= 4);
        assertTrue(report.trees().acaciaTrees() >= 1);
        assertNotNull(report.trees().nearestAcacia());
        assertTrue(report.trees().expectedFound());
        assertNotNull(report.trees().expectedMatch());

        assertPath(report.treePath(), "tree");
        assertEquals(3, report.mines().size());
        Set<String> kinds = new java.util.HashSet<>();
        for (PerceptionReplay.MineReport mine : report.mines()) {
            kinds.add(mine.kind());
            assertNotNull(mine.nearest(), "expected a synthetic " + mine.kind() + " target");
            assertTrue(mine.exposed(), "nearest target must be exposed");
            assertPath(mine.path(), "mine_" + mine.kind());
        }
        assertEquals(Set.of("coal", "iron", "stone"), kinds);

        assertNotNull(report.pickup());
        assertTrue(report.pickup().note().contains("not an observed"));
        String json = report.toJson("/tmp/synthetic.json.gz").toString();
        assertFalse(json.contains("\"name\""));
        assertFalse(json.contains("\"uuid\""));
        assertFalse(json.contains("token"));
        assertFalse(json.contains("chat"));
        JsonObject parsed = JsonParser.parseString(json).getAsJsonObject();
        assertTrue(parsed.get("ok").getAsBoolean());
    }

    @Test
    void runWritesValidJsonAndBoundedText() throws Exception {
        Path path = writeFixture("replay.json.gz");
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exit = PerceptionReplay.run(
                new String[] {
                    "--fixture", path.toString(),
                    "--radius", "8",
                    "--json",
                    "--expect-tree-base", TREE_X + "," + (GROUND_Y + 1) + "," + TREE_Z
                },
                new PrintStream(stdout, true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8));
        assertEquals(0, exit, stderr.toString(StandardCharsets.UTF_8));
        String json = stdout.toString(StandardCharsets.UTF_8).trim();
        JsonObject parsed = JsonParser.parseString(json).getAsJsonObject();
        assertTrue(parsed.get("ok").getAsBoolean());
        assertEquals(33, parsed.getAsJsonObject("scene").getAsJsonObject("perception").get("size").getAsInt());
        assertTrue(parsed.getAsJsonObject("trees").get("expected_found").getAsBoolean());
        assertEquals(3, parsed.getAsJsonArray("mines").size());
        for (int index = 0; index < 3; index++) {
            JsonObject mine = parsed.getAsJsonArray("mines").get(index).getAsJsonObject();
            assertTrue(mine.getAsJsonObject("path").get("success").getAsBoolean(), mine.toString());
            JsonObject validation = mine.getAsJsonObject("path").getAsJsonObject("validation");
            assertEquals(0, validation.get("gap_jumps").getAsInt());
            assertTrue(validation.get("max_drop").getAsInt() <= 3);
            assertTrue(validation.get("max_walk_steps").getAsInt()
                    <= NavigationPathfinder.SMOOTH_MAX_STEPS);
        }

        stdout.reset();
        stderr.reset();
        exit = PerceptionReplay.run(
                new String[] {"--fixture", path.toString(), "--radius", "8"},
                new PrintStream(stdout, true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8));
        assertEquals(0, exit, stderr.toString(StandardCharsets.UTF_8));
        String text = stdout.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("PERCEPTION_REPLAY_OK"), text);
        assertTrue(text.contains("scene radius=8"), text);
        assertTrue(text.contains("path tree success=true"), text);
        assertTrue(text.contains("path mine_coal success=true"), text);
        assertTrue(text.contains("path mine_iron success=true"), text);
        assertTrue(text.contains("path mine_stone success=true"), text);
        assertTrue(text.contains("gap_jumps=0"), text);
        assertFalse(text.contains("uuid"));
        assertFalse(text.contains("token"));
    }

    @Test
    void runFailsClosedOnMalformedFixtureAndBadArguments() throws Exception {
        Path malformed = temporaryDirectory.resolve("bad.json.gz");
        SyntheticFixture.writeGzip(temporaryDirectory, "bad.json.gz", "{\"version\":1}");
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exit = PerceptionReplay.run(
                new String[] {"--fixture", malformed.toString()},
                new PrintStream(stdout, true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8));
        assertEquals(2, exit);
        assertTrue(stdout.toString(StandardCharsets.UTF_8).contains("PERCEPTION_REPLAY_FIXTURE_FORMAT"));

        stdout.reset();
        stderr.reset();
        exit = PerceptionReplay.run(
                new String[] {"--radius", "7"},
                new PrintStream(stdout, true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8));
        assertEquals(2, exit);
        assertTrue(stderr.toString(StandardCharsets.UTF_8).contains("--radius"));

        exit = PerceptionReplay.run(
                new String[] {"--fixture", writeFixture("args.json.gz").toString(), "--radius", "7"},
                new PrintStream(stdout, true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8));
        assertEquals(2, exit);

        exit = PerceptionReplay.run(
                new String[] {"--bogus"},
                new PrintStream(stdout, true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8));
        assertEquals(2, exit);
    }

    @Test
    void runReportsMissingExpectedTreeAsIncomplete() throws Exception {
        Path path = writeFixture("missing-expectation.json.gz");
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exit = PerceptionReplay.run(
                new String[] {
                    "--fixture", path.toString(),
                    "--radius", "8",
                    "--expect-tree-base", "100,100,100"
                },
                new PrintStream(stdout, true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8));
        assertEquals(1, exit, stderr.toString(StandardCharsets.UTF_8));
        String text = stdout.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("PERCEPTION_REPLAY_INCOMPLETE"), text);
        assertTrue(text.contains("found=false"), text);
    }

    @Test
    void fixtureLoaderRejectsPlainText() throws Exception {
        Path plain = temporaryDirectory.resolve("plain.json.gz");
        Files.writeString(plain, "plain", StandardCharsets.UTF_8);
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int exit = PerceptionReplay.run(
                new String[] {"--fixture", plain.toString()},
                new PrintStream(stdout, true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8));
        assertEquals(2, exit);
    }

    private static void assertPath(PerceptionReplay.PathReport path, String expectedLabel) {
        assertNotNull(path);
        assertEquals(expectedLabel, path.label());
        assertTrue(path.success(), path.result().state() + ":" + path.result().error());
        assertTrue(path.result().path().size() >= 1);
        ReplayPathValidator.Report validation = path.validation();
        assertNotNull(validation);
        assertEquals(0, validation.gapJumps());
        assertTrue(validation.maxDrop() <= 3);
        assertTrue(validation.dropSizes().stream().allMatch(drop -> drop >= 1 && drop <= 3));
        assertTrue(validation.maxWalkSteps() <= NavigationPathfinder.SMOOTH_MAX_STEPS);
    }

    private Path writeFixture(String name) throws IOException {
        return SyntheticFixture.writeGzip(
                temporaryDirectory,
                name,
                SyntheticFixture.json(replayWorld(), replayPlayer(), SyntheticFixture.DEFAULT_SIZE));
    }

    private static PerceptionFixture fixture() throws Exception {
        return PerceptionFixture.parse(
                SyntheticFixture.json(replayWorld(), replayPlayer(), SyntheticFixture.DEFAULT_SIZE),
                "synthetic-replay");
    }

    private static NavPlayerState replayPlayer() {
        return new NavPlayerState(0.5, GROUND_Y + 1, 0.5, 90.0F, 0.0F, true, 0, GROUND_Y + 1, 0);
    }

    private static NavWorldSnapshot replayWorld() {
        NavWorldSnapshot.Builder builder = NavWorldSnapshot.builder(-8, 60, -8, 17, 17, 17);
        for (int y = 60; y <= 76; y++) {
            for (int z = -8; z <= 8; z++) {
                for (int x = -8; x <= 8; x++) {
                    builder.set(
                            x,
                            y,
                            z,
                            y <= GROUND_Y ? NavBlockKind.SOLID : NavBlockKind.AIR,
                            y <= GROUND_Y ? "minecraft:dirt" : "minecraft:air");
                }
            }
        }
        for (int y = GROUND_Y + 1; y <= GROUND_Y + 4; y++) {
            builder.set(TREE_X, y, TREE_Z, NavBlockKind.LOG, "minecraft:acacia_log");
        }
        int canopyY = GROUND_Y + 5;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                builder.set(TREE_X + dx, canopyY, TREE_Z + dz, NavBlockKind.LEAVES, "minecraft:acacia_leaves");
            }
        }
        builder.set(2, GROUND_Y + 1, 2, NavBlockKind.SOLID, "minecraft:coal_ore");
        builder.set(-3, GROUND_Y + 1, 3, NavBlockKind.SOLID, "minecraft:iron_ore");
        builder.set(3, GROUND_Y + 1, -4, NavBlockKind.SOLID, "minecraft:stone");
        return builder.build();
    }
}
