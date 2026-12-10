package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Locks the two-axis modality contract: stance x shield is a cross product,
 * the six concrete modes are exactly that cross product plus the AUTO
 * sentinel, and the legacy style/shield request still derives a concrete mode.
 * The inventory {@code loadout} filter is asserted to be strategy-neutral here
 * and in {@link CombatSpecTest}.
 */
final class CombatOutputModeTest {
    @Test
    void sixConcreteModesAreTheStanceShieldCrossProduct() {
        Set<String> ids = new LinkedHashSet<>();
        for (CombatStance stance : CombatStance.values()) {
            for (ShieldPolicy policy : ShieldPolicy.values()) {
                CombatOutputMode mode = CombatOutputMode.of(stance, policy);
                assertFalse(mode.isAuto(), stance + "/" + policy + " must be concrete");
                assertSame(stance, mode.stance(), "stance axis");
                assertSame(policy, mode.shieldPolicy(), "shield axis");
                ids.add(mode.id());
            }
        }
        assertEquals(
                Set.of(
                        "pure_melee",
                        "melee_shield",
                        "pure_ranged",
                        "ranged_shield",
                        "mixed",
                        "mixed_shield"),
                ids,
                "the concrete mode set is exactly the six stance/shield combinations");
        assertEquals("auto", CombatOutputMode.AUTO.id());
        assertTrue(CombatOutputMode.AUTO.isAuto());
        assertNull(CombatOutputMode.AUTO.stance());
        assertNull(CombatOutputMode.AUTO.shieldPolicy());
    }

    @Test
    void explicitModeIdsMapToTheCompulsoryAxes() {
        assertMode("pure_melee", CombatStance.MELEE, ShieldPolicy.NEVER);
        assertMode("melee_shield", CombatStance.MELEE, ShieldPolicy.ALLOWED);
        assertMode("pure_ranged", CombatStance.RANGED, ShieldPolicy.NEVER);
        assertMode("ranged_shield", CombatStance.RANGED, ShieldPolicy.ALLOWED);
        assertMode("mixed", CombatStance.MIXED, ShieldPolicy.NEVER);
        assertMode("mixed_shield", CombatStance.MIXED, ShieldPolicy.ALLOWED);
    }

    private static void assertMode(
            String id, CombatStance stance, ShieldPolicy shieldPolicy) {
        CombatOutputMode mode = CombatOutputMode.parse(id);
        assertEquals(id, mode.id());
        assertSame(stance, mode.stance());
        assertSame(shieldPolicy, mode.shieldPolicy());
        assertEquals(shieldPolicy == ShieldPolicy.ALLOWED, mode.allowsShield());
    }

    @Test
    void capabilitiesSeparateProactiveMeleeFromRangedOnly() {
        assertCapabilities(CombatOutputMode.PURE_MELEE, true, false, true);
        assertCapabilities(CombatOutputMode.MELEE_SHIELD, true, false, true);
        assertCapabilities(CombatOutputMode.PURE_RANGED, false, true, false);
        assertCapabilities(CombatOutputMode.RANGED_SHIELD, false, true, false);
        assertCapabilities(CombatOutputMode.MIXED, true, true, true);
        assertCapabilities(CombatOutputMode.MIXED_SHIELD, true, true, true);
    }

    private static void assertCapabilities(
            CombatOutputMode mode, boolean melee, boolean ranged, boolean proactiveMelee) {
        assertEquals(melee, mode.allowsMelee(), mode.id() + ".allowsMelee");
        assertEquals(ranged, mode.allowsRanged(), mode.id() + ".allowsRanged");
        assertEquals(proactiveMelee, mode.proactiveMelee(), mode.id() + ".proactiveMelee");
        assertTrue(mode.allowsShield() == (mode.shieldPolicy() == ShieldPolicy.ALLOWED));
    }

    @Test
    void legacyStyleAndShieldDeriveTheModeWithoutUsingLoadout() {
        assertSame(
                CombatOutputMode.MIXED_SHIELD,
                CombatOutputMode.derive(CombatSpec.STYLE_AUTO, true),
                "the old auto style was a mixed strategy");
        assertSame(
                CombatOutputMode.MIXED,
                CombatOutputMode.derive(CombatSpec.STYLE_AUTO, false));
        assertSame(
                CombatOutputMode.PURE_MELEE,
                CombatOutputMode.derive(CombatSpec.STYLE_MELEE, false));
        assertSame(
                CombatOutputMode.MELEE_SHIELD,
                CombatOutputMode.derive(CombatSpec.STYLE_MELEE, true));
        assertSame(
                CombatOutputMode.PURE_RANGED,
                CombatOutputMode.derive(CombatSpec.STYLE_RANGED, false));
        assertSame(
                CombatOutputMode.RANGED_SHIELD,
                CombatOutputMode.derive(CombatSpec.STYLE_RANGED, true));

        // loadout is an inventory filter, not an input to the strategy.
        CombatSpec bowFiltered = new CombatSpec(
                CombatSpec.MODE_PVE,
                30_000,
                16,
                6.0,
                CombatSpec.WEAPON_AUTO,
                false,
                null,
                CombatTargetProfile.HOSTILE,
                null,
                null,
                false,
                CombatSpec.STYLE_AUTO,
                CombatSpec.LOADOUT_BOW);
        assertSame(
                CombatOutputMode.MIXED,
                bowFiltered.resolvedOutputMode(),
                "loadout=bow must not turn auto into a ranged-only strategy");
        assertSame(
                CombatOutputMode.MIXED_SHIELD,
                new CombatSpec(
                                CombatSpec.MODE_PVE,
                                30_000,
                                16,
                                6.0,
                                CombatSpec.WEAPON_AUTO,
                                true,
                                null,
                                CombatTargetProfile.HOSTILE,
                                null,
                                null,
                                false,
                                CombatSpec.STYLE_AUTO,
                                CombatSpec.LOADOUT_SWORD)
                        .resolvedOutputMode());
    }

    @Test
    void explicitModeWinsOverTheLegacyStyle() {
        assertSame(
                CombatOutputMode.PURE_RANGED,
                CombatOutputMode.resolve("pure_ranged", CombatSpec.STYLE_MELEE, false));
        assertSame(
                CombatOutputMode.MELEE_SHIELD,
                CombatOutputMode.resolve("auto", CombatSpec.STYLE_MELEE, true));
        assertSame(
                CombatOutputMode.MIXED,
                CombatOutputMode.resolve("mixed", CombatSpec.STYLE_MELEE, false),
                "an explicit concrete mode ignores the legacy style");
    }

    @Test
    void parsingIsStrictAndNullableOnlyForAnAbsentValue() {
        assertSame(CombatOutputMode.AUTO, CombatOutputMode.parseNullable(null));
        assertSame(CombatOutputMode.AUTO, CombatOutputMode.parseNullable(" "));
        for (String invalid : new String[] {
            null, "", "PURE_MELEE", "pure-melee", "auto ", "mixed_shields"
        }) {
            assertEquals(
                    "invalid_output_mode",
                    assertThrows(
                                    IllegalArgumentException.class,
                                    () -> CombatOutputMode.parse(invalid))
                            .getMessage(),
                    "invalid id: " + invalid);
        }
        assertTrue(CombatOutputMode.isConcrete("pure_melee"));
        assertFalse(CombatOutputMode.isConcrete("auto"));
    }
}
