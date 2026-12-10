package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * M3c cadence rules: the local 0.9-charge window derived from the
 * mineflayer-pvp attack-speed table, range-entry reset, charge gate and the
 * deactivate/attack/reactivate shield timing.
 */
final class AttackSchedulerTest {

    @Test
    void cooldownTableUsesTheLocalChargedWindow() {
        assertEquals(12, AttackScheduler.cooldownTicks("minecraft:iron_sword"));
        assertEquals(12, AttackScheduler.cooldownTicks("minecraft:netherite_sword"));
        assertEquals(23, AttackScheduler.cooldownTicks("minecraft:wooden_axe"));
        assertEquals(23, AttackScheduler.cooldownTicks("minecraft:stone_axe"));
        assertEquals(20, AttackScheduler.cooldownTicks("minecraft:iron_axe"));
        assertEquals(18, AttackScheduler.cooldownTicks("minecraft:golden_axe"));
        assertEquals(18, AttackScheduler.cooldownTicks("minecraft:diamond_axe"));
        assertEquals(18, AttackScheduler.cooldownTicks("minecraft:netherite_axe"));
        assertEquals(15, AttackScheduler.cooldownTicks("minecraft:iron_pickaxe"));
        assertEquals(18, AttackScheduler.cooldownTicks("minecraft:wooden_hoe"));
        assertEquals(18, AttackScheduler.cooldownTicks("minecraft:golden_hoe"));
        assertEquals(9, AttackScheduler.cooldownTicks("minecraft:stone_hoe"));
        assertEquals(6, AttackScheduler.cooldownTicks("minecraft:iron_hoe"));
        assertEquals(5, AttackScheduler.cooldownTicks("minecraft:diamond_hoe"));
        assertEquals(5, AttackScheduler.cooldownTicks("minecraft:netherite_hoe"));
        assertEquals(18, AttackScheduler.cooldownTicks("minecraft:iron_shovel"));
        assertEquals(17, AttackScheduler.cooldownTicks("minecraft:trident"));
        assertEquals(5, AttackScheduler.cooldownTicks("minecraft:air"));
        assertEquals(5, AttackScheduler.cooldownTicks(null));
        assertEquals(5, AttackScheduler.cooldownTicks(""));
    }

    @Test
    void attackSpeedIsNamespacedAndSuffixMatched() {
        assertEquals(1.6, AttackScheduler.attackSpeed("modpack:obsidian_sword"), 1.0E-9);
        assertEquals(1.2, AttackScheduler.attackSpeed("iron_pickaxe"), 1.0E-9);
        assertEquals(0.8, AttackScheduler.attackSpeed("copper_axe"), 1.0E-9);
        assertEquals(1.0, AttackScheduler.attackSpeed("minecraft:iron_shovel"), 1.0E-9);
        assertEquals(1.1, AttackScheduler.attackSpeed("minecraft:trident"), 1.0E-9);
        assertEquals(2.0, AttackScheduler.attackSpeed("minecraft:stone_hoe"), 1.0E-9);
        assertEquals(4.0, AttackScheduler.attackSpeed("minecraft:bow"), 1.0E-9);
    }

    @Test
    void enteringRangeResetsTheCooldown() {
        AttackScheduler scheduler = new AttackScheduler();
        assertTrue(scheduler.window(0, "minecraft:iron_sword", 1.0F, true).canAttack());
        scheduler.onAttack(0, "minecraft:iron_sword");
        assertEquals(AttackScheduler.STATE_COOLDOWN,
                scheduler.window(5, "minecraft:iron_sword", 1.0F, true).state());
        assertFalse(scheduler.window(5, "minecraft:iron_sword", 1.0F, true).canAttack());

        scheduler.window(6, "minecraft:iron_sword", 1.0F, false);
        AttackScheduler.Window reentered =
                scheduler.window(7, "minecraft:iron_sword", 1.0F, true);
        assertTrue(reentered.canAttack(),
                "a false -> true range edge must open the window immediately");
    }

    @Test
    void nextWindowIsBasedOnTheWeaponActuallyUsed() {
        AttackScheduler scheduler = new AttackScheduler();
        scheduler.window(0, "minecraft:iron_sword", 1.0F, true);
        scheduler.onAttack(10, "minecraft:iron_axe");
        assertEquals(30, scheduler.nextAttackTick());
        assertEquals(20, scheduler.cooldownRemaining(10));
        assertEquals(AttackScheduler.STATE_COOLDOWN,
                scheduler.window(29, "minecraft:iron_axe", 1.0F, true).state());
        assertTrue(scheduler.window(30, "minecraft:iron_axe", 1.0F, true).canAttack());
    }

    @Test
    void chargeGateStillAppliesToTheScheduledWindow() {
        AttackScheduler scheduler = new AttackScheduler();
        assertFalse(scheduler.window(0, "minecraft:iron_sword", 0.5F, true).canAttack());
        assertEquals(AttackScheduler.STATE_NOT_CHARGED,
                scheduler.window(0, "minecraft:iron_sword", 0.5F, true).state());
        assertTrue(scheduler.window(0, "minecraft:iron_sword", 0.9F, true).canAttack());
    }

    @Test
    void outOfRangeNeverAllowsAnAttack() {
        AttackScheduler scheduler = new AttackScheduler();
        AttackScheduler.Window window =
                scheduler.window(0, "minecraft:iron_sword", 1.0F, false);
        assertFalse(window.canAttack());
        assertEquals(AttackScheduler.STATE_OUT_OF_RANGE, window.state());
        assertFalse(scheduler.inRange());
    }

    @Test
    void shieldDeactivationWaitsAboutOneHundredMilliseconds() {
        AttackScheduler scheduler = new AttackScheduler();
        scheduler.window(10, "minecraft:iron_sword", 1.0F, true);
        scheduler.onShieldReleased(10);
        assertEquals(AttackScheduler.STATE_SHIELD_DEACTIVATING,
                scheduler.window(11, "minecraft:iron_sword", 1.0F, true).state());
        assertTrue(scheduler.window(12, "minecraft:iron_sword", 1.0F, true).canAttack());
    }

    @Test
    void shieldReactivationWaitsAboutOneHundredFiftyMilliseconds() {
        AttackScheduler scheduler = new AttackScheduler();
        scheduler.window(10, "minecraft:iron_sword", 1.0F, true);
        scheduler.onAttack(10, "minecraft:iron_sword");
        assertFalse(scheduler.shieldRaiseAllowed(12));
        assertTrue(scheduler.shieldRaiseAllowed(13));
        assertEquals(2, scheduler.ticksSinceAttack(12));
    }

    @Test
    void resetClearsCooldownRangeAndShieldTiming() {
        AttackScheduler scheduler = new AttackScheduler();
        scheduler.window(0, "minecraft:iron_sword", 1.0F, true);
        scheduler.onAttack(0, "minecraft:iron_sword");
        scheduler.onShieldReleased(0);
        scheduler.reset();
        assertFalse(scheduler.inRange());
        assertTrue(scheduler.shieldRaiseAllowed(0));
        assertTrue(scheduler.window(0, "minecraft:iron_sword", 1.0F, true).canAttack());
    }
}
