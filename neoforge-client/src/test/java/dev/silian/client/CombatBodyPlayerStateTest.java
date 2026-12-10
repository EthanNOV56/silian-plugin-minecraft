package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

final class CombatBodyPlayerStateTest {
    @Test
    void historicalPlayerStateHasNoAttackerHistory() {
        UUID uuid = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        CombatBody.PlayerState state = new CombatBody.PlayerState(
                uuid,
                20.0F,
                0.0,
                64.0,
                0.0,
                0.0F,
                0.0F,
                true,
                false,
                false,
                false,
                false,
                0.0,
                false,
                false,
                false,
                false,
                false,
                false,
                1.0F,
                "minecraft:iron_sword",
                1);
        assertNull(state.lastHurtByPlayerUuid());
        assertEquals(0, state.lastHurtByTimestamp());
        assertNull(state.playerName());
        assertEquals(-1, state.selectedSlot());
        assertFalse(state.usingItem());
        assertNull(state.useItemId());
        assertEquals(0, state.useTicks());
        assertNull(state.offhandItem());
        assertEquals(20, state.food());
        assertEquals(5.0F, state.saturation(), 1.0E-6F);
        assertFalse(state.lastDamageFromPlayer());
        assertFalse(state.lastDamageWasProjectile());
    }

    @Test
    void currentPlayerStateCarriesAttackerHistory() {
        UUID uuid = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
        UUID attacker = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");
        CombatBody.PlayerState state = new CombatBody.PlayerState(
                uuid,
                20.0F,
                0.0,
                64.0,
                0.0,
                0.0F,
                0.0F,
                true,
                false,
                false,
                false,
                false,
                0.0,
                false,
                false,
                false,
                false,
                false,
                false,
                1.0F,
                "minecraft:iron_sword",
                1,
                10,
                attacker.toString(),
                42,
                "Steve",
                3,
                true,
                "minecraft:bow",
                17,
                "minecraft:shield",
                12,
                2.5F,
                true,
                true);
        assertEquals(attacker.toString(), state.lastHurtByPlayerUuid());
        assertEquals(42, state.lastHurtByTimestamp());
        assertEquals("Steve", state.playerName());
        assertEquals(3, state.selectedSlot());
        assertTrue(state.usingItem());
        assertEquals("minecraft:bow", state.useItemId());
        assertEquals(17, state.useTicks());
        assertEquals("minecraft:shield", state.offhandItem());
        assertEquals(12, state.food());
        assertEquals(2.5F, state.saturation(), 1.0E-6F);
        assertTrue(state.lastDamageFromPlayer());
        assertTrue(state.lastDamageWasProjectile());
    }
}
