package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

final class MinecraftCombatBodyDamageSourceTest {
    @Test
    void aMissingMinecraftDamageSourceIsNotAPlayer() {
        assertFalse(MinecraftCombatBody.isPlayerDamageSource(null));
        assertFalse(MinecraftCombatBody.isPlayerProjectileDamageSource(null));
    }
}
