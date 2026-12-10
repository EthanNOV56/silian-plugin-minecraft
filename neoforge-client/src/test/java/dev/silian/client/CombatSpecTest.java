package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

final class CombatSpecTest {
    private static final UUID OPPONENT =
            UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");

    @Test
    void nonFiniteRetreatHealthIsRejected() {
        assertCode(
                "invalid_retreat_health",
                () -> new CombatSpec("pve", 30_000, 16, Double.NaN, "auto", true, null));
    }

    @Test
    void omittedRetreatHealthDefaultsToSix() {
        CombatSpec spec = new CombatSpec("pve", 30_000, 16, null, null, false, null);
        assertEquals(6.0, spec.retreatHealth(), 1.0E-9);
        assertEquals("auto", spec.weapon());
        assertNull(spec.opponent());
    }

    @Test
    void pveAcceptsTheFullRanges() {
        assertEquals(8, CombatSpec.MIN_RADIUS);
        assertEquals(128, CombatSpec.MAX_RADIUS);
        assertEquals(64, CombatSpec.DEFAULT_RADIUS);
        CombatSpec spec = new CombatSpec("pve", 1_000, 8, 0.0, "sword", true, null);
        assertEquals(0.0, spec.retreatHealth(), 1.0E-9);
        assertEquals(8, spec.radius());
        new CombatSpec("pve", 300_000, 128, 20.0, "axe", false, null);
    }

    @Test
    void shieldFlagIsCarriedThroughTheRecord() {
        // The RPC parser owns the default (true); the record must not flip it.
        assertTrue(new CombatSpec("pve", 30_000, 16, null, "auto", true, null).shield());
        assertFalse(new CombatSpec("pve", 30_000, 16, null, "auto", false, null).shield());
        assertTrue(CombatSpec.duel(OPPONENT, 30_000, 16, "auto", true).shield());
    }

    @Test
    void invalidFieldsUseStableContractCodes() {
        assertEquals(
                "invalid_mode",
                assertThrows(
                                IllegalArgumentException.class,
                                () -> new CombatSpec("PvE", 30_000, 16, null, "auto", true, null))
                        .getMessage());
        assertCode("invalid_duration", () -> new CombatSpec("pve", 999, 16, null, "auto", true, null));
        assertCode("invalid_duration", () -> new CombatSpec("pve", 300_001, 16, null, "auto", true, null));
        assertCode("invalid_radius", () -> new CombatSpec("pve", 30_000, 7, null, "auto", true, null));
        assertCode("invalid_radius", () -> new CombatSpec("pve", 30_000, 129, null, "auto", true, null));
        assertCode("invalid_weapon", () -> new CombatSpec("pve", 30_000, 16, null, "bow", true, null));
        assertCode(
                "invalid_retreat_health",
                () -> new CombatSpec("pve", 30_000, 16, -0.1, "auto", true, null));
        assertCode(
                "invalid_retreat_health",
                () -> new CombatSpec("pve", 30_000, 16, 20.1, "auto", true, null));
        assertCode(
                "invalid_opponent",
                () -> new CombatSpec("pve", 30_000, 16, null, "auto", true, OPPONENT));
    }

    @Test
    void duelRequiresOpponentAndForbidsRetreatHealth() {
        CombatSpec duel = CombatSpec.duel(OPPONENT, 120_000, 16, "sword", true);
        assertEquals(OPPONENT, duel.opponent());
        assertNull(duel.retreatHealth());
        assertTrue(duel.isDuel());
        assertCode(
                "invalid_opponent",
                () -> new CombatSpec("duel", 30_000, 16, null, "auto", true, null));
        assertCode(
                "invalid_retreat_health",
                () -> new CombatSpec("duel", 30_000, 16, 6.0, "auto", true, OPPONENT));
    }

    @Test
    void styleDefaultsToAutoAndPveAcceptsRanged() {
        CombatSpec spec = new CombatSpec("pve", 30_000, 16, null, "auto", true, null);
        assertEquals(CombatSpec.STYLE_AUTO, spec.style());
        assertEquals(
                CombatSpec.STYLE_MELEE,
                new CombatSpec(
                                "pve",
                                30_000,
                                16,
                                null,
                                "auto",
                                true,
                                null,
                                CombatTargetProfile.HOSTILE,
                                null,
                                null,
                                false,
                                CombatSpec.STYLE_MELEE)
                        .style());
        assertEquals(
                CombatSpec.STYLE_RANGED,
                new CombatSpec(
                                "pve",
                                30_000,
                                16,
                                null,
                                "auto",
                                true,
                                null,
                                CombatTargetProfile.HOSTILE,
                                null,
                                null,
                                false,
                                CombatSpec.STYLE_RANGED)
                        .style(),
                "PvE accepts an explicit ranged request and soft-falls back at runtime");
        assertCode(
                "invalid_style",
                () -> new CombatSpec(
                        "pve",
                        30_000,
                        16,
                        null,
                        "auto",
                        true,
                        null,
                        CombatTargetProfile.HOSTILE,
                        null,
                        null,
                        false,
                        "bow"));
    }

    @Test
    void loadoutDefaultsToAutoAndAcceptsAllExplicitModes() {
        assertEquals(
                CombatSpec.LOADOUT_AUTO,
                new CombatSpec("pve", 30_000, 16, null, "auto", true, null).loadout());
        for (String loadout : new String[] {
            CombatSpec.LOADOUT_AUTO,
            CombatSpec.LOADOUT_SWORD,
            CombatSpec.LOADOUT_AXE,
            CombatSpec.LOADOUT_BOW,
            CombatSpec.LOADOUT_CROSSBOW,
            CombatSpec.LOADOUT_MELEE,
            CombatSpec.LOADOUT_RANGED,
            CombatSpec.LOADOUT_EMPTY
        }) {
            CombatSpec spec = new CombatSpec(
                    "pve",
                    30_000,
                    16,
                    6.0,
                    "auto",
                    true,
                    null,
                    CombatTargetProfile.HOSTILE,
                    null,
                    null,
                    false,
                    CombatSpec.STYLE_AUTO,
                    loadout);
            assertEquals(loadout, spec.loadout());
        }
        assertCode(
                "invalid_loadout",
                () -> new CombatSpec(
                        "pve",
                        30_000,
                        16,
                        6.0,
                        "auto",
                        true,
                        null,
                        CombatTargetProfile.HOSTILE,
                        null,
                        null,
                        false,
                        CombatSpec.STYLE_AUTO,
                        "shield"));
    }

    @Test
    void duelAcceptsRangedStyle() {
        CombatSpec spec = new CombatSpec(
                "duel",
                30_000,
                16,
                null,
                "auto",
                true,
                OPPONENT,
                CombatTargetProfile.HOSTILE,
                null,
                null,
                false,
                CombatSpec.STYLE_RANGED);
        assertEquals(CombatSpec.STYLE_RANGED, spec.style());
    }

    @Test
    void duelByNameCarriesNameAndOwnerAuthorization() {
        CombatSpec spec = CombatSpec.duelByName(
                "Steve", 30_000, 16, "auto", true, true);
        assertNull(spec.opponent());
        assertEquals("Steve", spec.opponentName());
        assertTrue(spec.ownerAuthorized());
        assertTrue(spec.isDuel());

        CombatSpec uuid = CombatSpec.duel(OPPONENT, 30_000, 16, "auto", true);
        assertNull(uuid.opponentName());
        assertFalse(uuid.ownerAuthorized());
    }

    @Test
    void opponentFieldsMustBeExclusiveAndNamesValid() {
        assertCode(
                "invalid_opponent",
                () -> new CombatSpec(
                        "duel",
                        30_000,
                        16,
                        null,
                        "auto",
                        true,
                        OPPONENT,
                        CombatTargetProfile.HOSTILE,
                        null,
                        "Steve",
                        false));
        assertCode(
                "invalid_opponent",
                () -> new CombatSpec(
                        "duel",
                        30_000,
                        16,
                        null,
                        "auto",
                        true,
                        null,
                        CombatTargetProfile.HOSTILE,
                        null,
                        "",
                        false));
        assertCode(
                "invalid_opponent",
                () -> new CombatSpec(
                        "duel",
                        30_000,
                        16,
                        null,
                        "auto",
                        true,
                        null,
                        CombatTargetProfile.HOSTILE,
                        null,
                        "bad name",
                        false));
        assertCode(
                "invalid_opponent",
                () -> new CombatSpec(
                        "duel",
                        30_000,
                        16,
                        null,
                        "auto",
                        true,
                        null,
                        CombatTargetProfile.HOSTILE,
                        null,
                        "ABCDEFGHIJKLMNOPQ",
                        false));
        assertCode(
                "invalid_opponent",
                () -> new CombatSpec(
                        "pve",
                        30_000,
                        16,
                        null,
                        "auto",
                        true,
                        null,
                        CombatTargetProfile.HOSTILE,
                        null,
                        null,
                        true));
    }

    @Test
    void duelsMustNotBeEmpty() {
        assertCode(
                "invalid_opponent",
                () -> CombatSpec.duel(null, 1_000, 8, "auto", false));
    }

    @Test
    void outputModeIsAdditiveAndDefaultsToAuto() {
        CombatSpec spec = new CombatSpec("pve", 30_000, 16, null, "auto", true, null);
        assertEquals(CombatSpec.OUTPUT_MODE_AUTO, spec.outputMode());
        assertEquals(
                CombatOutputMode.MIXED_SHIELD,
                spec.resolvedOutputMode(),
                "old auto+shield still means both styles and a shield");
        assertEquals(
                CombatOutputMode.MIXED,
                new CombatSpec("pve", 30_000, 16, null, "auto", false, null)
                        .resolvedOutputMode());
    }

    @Test
    void everyConcreteOutputModeParsesAndAgreesWithItsShieldAxis() {
        for (CombatOutputMode mode : CombatOutputMode.values()) {
            if (mode.isAuto()) {
                continue;
            }
            boolean shield = mode.shieldPolicy() == ShieldPolicy.ALLOWED;
            CombatSpec spec = new CombatSpec(
                    "pve",
                    30_000,
                    16,
                    6.0,
                    "auto",
                    shield,
                    null,
                    CombatTargetProfile.HOSTILE,
                    null,
                    null,
                    false,
                    CombatSpec.STYLE_AUTO,
                    CombatSpec.LOADOUT_AUTO,
                    mode.id());
            assertEquals(mode.id(), spec.outputMode());
            assertEquals(mode, spec.resolvedOutputMode());
            assertEquals(shield, spec.shield());
        }
    }

    @Test
    void explicitOutputModeConflictsWithAMismatchedShieldFlag() {
        assertCode(
                "invalid_output_mode",
                () -> new CombatSpec(
                        "pve",
                        30_000,
                        16,
                        6.0,
                        "auto",
                        true,
                        null,
                        CombatTargetProfile.HOSTILE,
                        null,
                        null,
                        false,
                        CombatSpec.STYLE_AUTO,
                        CombatSpec.LOADOUT_AUTO,
                        "pure_melee"));
        assertCode(
                "invalid_output_mode",
                () -> new CombatSpec(
                        "pve",
                        30_000,
                        16,
                        6.0,
                        "auto",
                        false,
                        null,
                        CombatTargetProfile.HOSTILE,
                        null,
                        null,
                        false,
                        CombatSpec.STYLE_AUTO,
                        CombatSpec.LOADOUT_AUTO,
                        "mixed_shield"));
        // The loadout filter is not a strategy and never conflicts.
        CombatSpec mixedWithBow = new CombatSpec(
                "pve",
                30_000,
                16,
                6.0,
                "auto",
                false,
                null,
                CombatTargetProfile.HOSTILE,
                null,
                null,
                false,
                CombatSpec.STYLE_MELEE,
                CombatSpec.LOADOUT_BOW,
                "pure_melee");
        assertEquals("pure_melee", mixedWithBow.outputMode());
        assertEquals(CombatOutputMode.PURE_MELEE, mixedWithBow.resolvedOutputMode());
    }

    @Test
    void unknownOrBlankOutputModeUsesTheStableContractCode() {
        assertCode(
                "invalid_output_mode",
                () -> new CombatSpec(
                        "pve",
                        30_000,
                        16,
                        6.0,
                        "auto",
                        false,
                        null,
                        CombatTargetProfile.HOSTILE,
                        null,
                        null,
                        false,
                        CombatSpec.STYLE_AUTO,
                        CombatSpec.LOADOUT_AUTO,
                        "bow_only"));
        assertCode(
                "invalid_output_mode",
                () -> new CombatSpec(
                        "pve",
                        30_000,
                        16,
                        6.0,
                        "auto",
                        false,
                        null,
                        CombatTargetProfile.HOSTILE,
                        null,
                        null,
                        false,
                        CombatSpec.STYLE_AUTO,
                        CombatSpec.LOADOUT_AUTO,
                        ""));
    }

    @Test
    void outputModeIsAcceptedForDuelsWithoutChangingTheLegacyFields() {
        CombatSpec duel = new CombatSpec(
                "duel",
                30_000,
                16,
                null,
                "auto",
                true,
                OPPONENT,
                CombatTargetProfile.HOSTILE,
                null,
                null,
                false,
                CombatSpec.STYLE_AUTO,
                CombatSpec.LOADOUT_AUTO,
                "mixed_shield");
        assertEquals("mixed_shield", duel.outputMode());
        assertEquals(CombatOutputMode.MIXED_SHIELD, duel.resolvedOutputMode());
        assertEquals(CombatSpec.STYLE_AUTO, duel.style());
        assertTrue(duel.isDuel());
    }

    private static void assertCode(String code, Runnable runnable) {
        assertEquals(
                code,
                assertThrows(IllegalArgumentException.class, runnable::run).getMessage());
    }

    @Test
    void targetProfileDefaultsToHostileAndWeaponItemDefaultsToNull() {
        CombatSpec spec = new CombatSpec("pve", 30_000, 16, null, "auto", true, null);
        assertEquals(CombatTargetProfile.HOSTILE, spec.targetProfile());
        assertNull(spec.weaponItem());
        assertEquals("hostile", spec.targetProfile().id());
    }

    @Test
    void pveAcceptsBenchmarkProfilesAndAnExplicitWeaponItem() {
        CombatSpec passive = CombatSpec.pve(
                30_000,
                16,
                6.0,
                "auto",
                true,
                CombatTargetProfile.PASSIVE,
                "minecraft:stone_sword");
        assertEquals(CombatTargetProfile.PASSIVE, passive.targetProfile());
        assertEquals("minecraft:stone_sword", passive.weaponItem());

        CombatSpec all = new CombatSpec(
                "pve",
                30_000,
                16,
                6.0,
                "auto",
                true,
                null,
                CombatTargetProfile.TEST_ALL,
                "minecraft:torch");
        assertEquals(CombatTargetProfile.TEST_ALL, all.targetProfile());
        assertEquals("minecraft:torch", all.weaponItem());
    }

    @Test
    void duelRejectsEveryNonHostileProfile() {
        for (CombatTargetProfile profile : CombatTargetProfile.values()) {
            if (profile == CombatTargetProfile.HOSTILE) {
                continue;
            }
            assertCode(
                    "invalid_target_profile",
                    () -> new CombatSpec(
                            "duel",
                            30_000,
                            16,
                            null,
                            "auto",
                            true,
                            OPPONENT,
                            profile,
                            null));
        }
        // The seven-field historical shape stays hostile.
        assertEquals(
                CombatTargetProfile.HOSTILE,
                new CombatSpec("duel", 30_000, 16, null, "auto", true, OPPONENT)
                        .targetProfile());
    }

    @Test
    void weaponItemMustBeANamespacedItemId() {
        assertCode(
                "invalid_weapon",
                () -> new CombatSpec(
                        "pve",
                        30_000,
                        16,
                        null,
                        "auto",
                        true,
                        null,
                        CombatTargetProfile.HOSTILE,
                        "stone_sword"));
        assertCode(
                "invalid_weapon",
                () -> new CombatSpec(
                        "pve",
                        30_000,
                        16,
                        null,
                        "auto",
                        true,
                        null,
                        CombatTargetProfile.HOSTILE,
                        "minecraft:"));
        assertCode(
                "invalid_weapon",
                () -> new CombatSpec(
                        "pve",
                        30_000,
                        16,
                        null,
                        "auto",
                        true,
                        null,
                        CombatTargetProfile.HOSTILE,
                        "mine craft:stone_sword"));
    }

    @Test
    void targetProfileParserIsStrict() {
        assertEquals(CombatTargetProfile.HOSTILE, CombatTargetProfile.parse("hostile"));
        assertEquals(CombatTargetProfile.PASSIVE, CombatTargetProfile.parse("passive"));
        assertEquals(CombatTargetProfile.CREEPER, CombatTargetProfile.parse("creeper"));
        assertEquals(CombatTargetProfile.TEST_ALL, CombatTargetProfile.parse("test_all"));
        for (String invalid : new String[] {null, "", "Hostile", "passive ", "all"}) {
            assertCode("invalid_target_profile", () -> CombatTargetProfile.parse(invalid));
        }
    }
}
