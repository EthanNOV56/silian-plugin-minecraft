package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class CombatConfigC2Test {
    @TempDir
    Path temporaryDirectory;

    private Path write(String json) throws IOException {
        Path file = temporaryDirectory.resolve("silian-client").resolve("combat.json");
        Files.createDirectories(file.getParent());
        Files.writeString(file, json);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        return file;
    }

    @Test
    void c2DefaultsAreConservative() throws Exception {
        CombatConfig config = CombatConfig.load(
                write("""
                        {"enabled":true,"duel_allowlist":[]}
                        """));
        assertTrue(config.autoTotem());
        assertFalse(config.autoArmor());
        assertFalse(config.autoGapple());
        assertFalse(config.autoPotion());
        assertEquals(10, config.autoTotemHealth());
        assertEquals(12, config.autoGappleHealth());
        assertEquals(8, config.autoPotionHealth());
        assertEquals(15, config.autoArmorMinDurability());
        assertTrue(config.shieldSmart());
        assertFalse(config.duelSprintReset());
        assertFalse(config.duelWTap());
        assertFalse(config.duelBlockHit());
        assertFalse(config.duelRotation());
        assertFalse(config.latencyCompensation());
    }

    @Test
    void oldConstructorShapeKeepsTheDocumentedDefaults() {
        CombatConfig config = new CombatConfig(
                true, List.of(), false, true, false, true, true, 1200, true, 16, 20, true, 1, false);
        assertTrue(config.autoTotem());
        assertTrue(config.shieldSmart());
        assertFalse(config.autoArmor());
        assertFalse(config.duelSprintReset());
        assertFalse(config.duelRotation());
        assertFalse(config.latencyCompensation());
    }

    @Test
    void everyC2KeyCanBeConfigured() throws Exception {
        CombatConfig config = CombatConfig.load(write("""
                {"enabled":true,"duel_allowlist":[],
                 "auto_totem":false,"auto_armor":true,"auto_gapple":true,
                 "auto_potion":true,"auto_totem_health":7,
                 "auto_gapple_health":9,"auto_potion_health":5,
                 "auto_armor_min_durability":30,"shield_smart":false,
                 "duel_sprint_reset":true,"duel_w_tap":true,
                 "duel_block_hit":true,"duel_rotation":true,
                 "latency_compensation":true}
                """));
        assertFalse(config.autoTotem());
        assertTrue(config.autoArmor());
        assertTrue(config.autoGapple());
        assertTrue(config.autoPotion());
        assertEquals(7, config.autoTotemHealth());
        assertEquals(9, config.autoGappleHealth());
        assertEquals(5, config.autoPotionHealth());
        assertEquals(30, config.autoArmorMinDurability());
        assertFalse(config.shieldSmart());
        assertTrue(config.duelSprintReset());
        assertTrue(config.duelWTap());
        assertTrue(config.duelBlockHit());
        assertTrue(config.duelRotation());
        assertTrue(config.latencyCompensation());
    }

    @Test
    void outOfRangeHealthAndDurabilityValuesAreRejected() throws Exception {
        assertThrows(IOException.class, () -> CombatConfig.load(write("""
                {"enabled":true,"duel_allowlist":[],"auto_totem_health":0}
                """)));
        assertThrows(IOException.class, () -> CombatConfig.load(write("""
                {"enabled":true,"duel_allowlist":[],"auto_totem_health":21}
                """)));
        assertThrows(IOException.class, () -> CombatConfig.load(write("""
                {"enabled":true,"duel_allowlist":[],"auto_armor_min_durability":101}
                """)));
        assertThrows(IOException.class, () -> CombatConfig.load(write("""
                {"enabled":true,"duel_allowlist":[],"auto_potion_health":1.5}
                """)));
    }

    @Test
    void nonBooleanC2SwitchIsRejected() throws Exception {
        assertThrows(IOException.class, () -> CombatConfig.load(write("""
                {"enabled":true,"duel_allowlist":[],"duel_rotation":1}
                """)));
    }

    @Test
    void disabledConfigStillCarriesConservativeC2Defaults() {
        CombatConfig disabled = CombatConfig.disabled();
        assertTrue(disabled.autoTotem());
        assertTrue(disabled.shieldSmart());
        assertFalse(disabled.autoArmor());
        assertFalse(disabled.duelSprintReset());
    }
}
