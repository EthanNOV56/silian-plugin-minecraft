package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

final class AutoPvePolicyTest {
    private static final UUID ID = UUID.fromString("11111111-1111-1111-1111-111111111111");

    @Test
    void startNeedsAllIdleFactsAndTheExplicitSwitch() {
        assertTrue(AutoPvePolicy.canStart(
                true, true, true, false, false, false, false, false, false, 0, false, true));
        assertFalse(AutoPvePolicy.canStart(
                true, false, true, false, false, false, false, false, false, 0, false, true));
        assertFalse(AutoPvePolicy.canStart(
                true, true, false, false, false, false, false, false, false, 0, false, true));
        assertFalse(AutoPvePolicy.canStart(
                true, true, true, true, false, false, false, false, false, 0, false, true));
        assertFalse(AutoPvePolicy.canStart(
                true, true, true, false, true, false, false, false, false, 0, false, true));
        assertFalse(AutoPvePolicy.canStart(
                true, true, true, false, false, true, false, false, false, 0, false, true));
        assertFalse(AutoPvePolicy.canStart(
                true, true, true, false, false, false, true, false, false, 0, false, true));
        assertFalse(AutoPvePolicy.canStart(
                true, true, true, false, false, false, false, true, false, 0, false, true));
        assertFalse(AutoPvePolicy.canStart(
                true, true, true, false, false, false, false, false, true, 0, false, true));
        assertFalse(AutoPvePolicy.canStart(
                true, true, true, false, false, false, false, false, false, 1, false, true));
        assertFalse(AutoPvePolicy.canStart(
                true, true, true, false, false, false, false, false, false, 0, true, true));
        assertFalse(AutoPvePolicy.canStart(
                true, true, true, false, false, false, false, false, false, 0, false, false));
    }

    @Test
    void onlyLivingHostileTargetsInsideRadiusAreSelectedAndLosIsCosmetic() {
        CombatTarget zombie = target(1, "minecraft:zombie", 12.0, true, true, false, true);
        CombatTarget creeper = target(2, "minecraft:creeper", 8.0, true, true, false, true);
        CombatTarget player = target(3, "minecraft:player", 1.0, true, true, true, false);
        CombatTarget cow = target(4, "minecraft:cow", 2.0, true, true, false, false);
        CombatTarget noLos = target(5, "minecraft:zombie", 3.0, true, false, false, true);
        // A no-LOS zombie is still a legal ambient-PvE target (client-known
        // world); it is the nearest, so it must be selected.
        assertSame(noLos, AutoPvePolicy.selectHostile(
                List.of(zombie, creeper, player, cow, noLos), 16));
        assertNull(AutoPvePolicy.selectHostile(
                List.of(target(6, "minecraft:zombie", 16.1, true, true, false, true)), 16));
    }

    private static CombatTarget target(
            int id,
            String type,
            double distance,
            boolean alive,
            boolean los,
            boolean player,
            boolean monster) {
        return new CombatTarget(
                id,
                type,
                ID,
                0.0,
                0.0,
                distance,
                distance,
                20.0F,
                alive,
                false,
                los,
                player,
                monster,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                0,
                false,
                0.0F,
                -1,
                false,
                0.25);
    }
}
