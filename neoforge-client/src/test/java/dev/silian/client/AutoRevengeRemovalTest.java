package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * Regression guard for the M0 decision that L0, not L2, decides whether to
 * retaliate after a player kill. The old idle auto-start path was removed
 * entirely; the killer is only recorded and published as
 * combat_killed_by_player for L1/L0.
 */
final class AutoRevengeRemovalTest {
    @Test
    void noAutomaticRevengeStarterRemains() {
        assertThrows(
                ClassNotFoundException.class,
                () -> Class.forName("dev.silian.client.AutoRevengePolicy"));
        assertThrows(
                NoSuchMethodException.class,
                () -> LocalPlayerController.class.getDeclaredMethod(
                        "startRevengeIfReady", boolean.class));
        assertThrows(
                NoSuchMethodException.class,
                () -> LocalPlayerController.class.getDeclaredMethod(
                        "findRevengeTarget", java.util.UUID.class));
    }
}
