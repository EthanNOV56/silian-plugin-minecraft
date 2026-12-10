package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

final class CombatStyleFlapDiagnosisTest {
    private static CombatSpec spec() {
        return new CombatSpec(
                CombatSpec.MODE_PVE,
                300_000,
                64,
                6.0,
                CombatSpec.WEAPON_AUTO,
                true,
                null,
                CombatTargetProfile.TEST_ALL,
                null,
                null,
                false,
                CombatSpec.STYLE_AUTO,
                CombatSpec.LOADOUT_AUTO);
    }

    private static InventorySnapshot mix() {
        Map<Integer, String> items = new HashMap<>();
        items.put(0, "minecraft:wooden_sword");
        items.put(1, "minecraft:wooden_axe");
        items.put(2, "minecraft:bow");
        items.put(3, "minecraft:crossbow");
        items.put(4, "minecraft:arrow");
        for (int slot = 5; slot < 9; slot++) {
            items.put(slot, "minecraft:dirt");
        }
        return CombatFixtures.inventory(0, items, "minecraft:shield");
    }

    @Test
    void creeperZombieStyleStability() {
        CombatArena.Run run = CombatArena.run(
                "style-flap",
                spec(),
                List.of(
                        CombatArena.MobSpec.creeper(0.0, 8.0),
                        // Damage 2 keeps the style-stability run long enough to
                        // reach the kill without lowering the low-health retreat
                        // threshold (the 0.1 band/gate alignment changed the
                        // deterministic hit count by one).
                        CombatArena.MobSpec.zombie(0.0, 5.0, 2.0F)),
                400,
                20.0F,
                mix());
        System.out.println(CombatArena.summary(run));
        System.out.println(String.format(
                Locale.ROOT,
                "state=%s stop=%s kills=%d attacks=%d ranged=%d switches=%d health=%.1f target=%s style=%s",
                run.status().state(),
                run.status().stopReason(),
                run.status().kills(),
                run.attacks(),
                run.status().stats().rangedShots(),
                run.status().stats().styleSwitches(),
                run.status().health(),
                run.status().targetType(),
                run.status().style()));
        for (CombatController.TickFacts f : run.facts()) {
            if (f.tick() < 80 && f.tick() % 2 == 0) {
                System.out.println(String.format(
                        Locale.ROOT,
                        "t=%d target=%s d=%.2f style=%s wpn=%d using=%s win=%s",
                        f.tick(), f.targetType(), f.distance(), f.style(), f.weaponSlot(),
                        f.usingItem(), f.attackWindow()));
            }
        }
        assertNotEquals(
                "player_dead", run.status().stopReason(), "style flap died: " + run.log());
        assertTrue(run.attacks() > 0, "style flap must land attacks: " + run.log());
        assertTrue(run.kills() >= 1, "style flap must kill: " + run.log());
        assertTrue(
                run.status().stats().styleSwitches() < 10,
                "style must not flap: switches=" + run.status().stats().styleSwitches()
                        + " log=" + run.log());
    }
}
