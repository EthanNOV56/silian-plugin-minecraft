package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class CombatDamageSourceTest {
    @Test
    void playerMeleeProjectileOwnedTntAndOwnedCloudArePlayerDamage() {
        assertTrue(CombatDamageSource.isPlayer(true, false, false, false, false, false, false));
        assertTrue(CombatDamageSource.isPlayer(false, true, true, false, false, false, false));
        assertTrue(CombatDamageSource.isPlayer(false, false, false, true, true, false, false));
        assertTrue(CombatDamageSource.isPlayer(false, false, false, false, false, true, true));
    }

    @Test
    void environmentMobsOwnerlessTntCloudAndProjectilesAreNot() {
        assertFalse(CombatDamageSource.isPlayer(false, false, false, false, false, false, false));
        assertFalse(CombatDamageSource.isPlayer(false, true, false, false, false, false, false));
        assertFalse(CombatDamageSource.isPlayer(false, false, false, true, false, false, false));
        assertFalse(CombatDamageSource.isPlayer(false, false, false, false, false, true, false));
        // TNT minecarts and end crystals have no positive owner fact here.
        assertFalse(CombatDamageSource.isPlayer(false, false, false, false, false, false, false));
    }

    @Test
    void aPlayerSourceWinsEvenWhenOtherFactsAreMissing() {
        assertTrue(CombatDamageSource.isPlayer(true, false, false, false, false, false, false));
    }
}
