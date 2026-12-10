package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.UUID;
import org.junit.jupiter.api.Test;

final class TemporaryAggroTrackerTest {
    private static final UUID A =
            UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa");
    private static final UUID B =
            UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb");

    @Test
    void firstHitCountersThenRepeatAfterTheEdgeCooldown() {
        TemporaryAggroTracker tracker = new TemporaryAggroTracker();
        assertEquals(
                TemporaryAggroTracker.Decision.FIRST,
                tracker.observe(A, 100, 200).decision());
        assertEquals(
                TemporaryAggroTracker.Decision.DEDUP,
                tracker.observe(A, 101, 200).decision());
        assertEquals(
                TemporaryAggroTracker.Decision.DEDUP,
                tracker.observe(A, 119, 200).decision());
        assertEquals(
                TemporaryAggroTracker.Decision.REPEAT,
                tracker.observe(A, 120, 200).decision());
    }

    @Test
    void onlyARepeatStartsADuelAndTheFirstHitOnlyCounters() {
        TemporaryAggroTracker tracker = new TemporaryAggroTracker();
        TemporaryAggroTracker.Result first = tracker.observe(A, 10, 200);
        assertTrue(TemporaryAggroTracker.counters(first.decision()));
        assertFalse(TemporaryAggroTracker.startsDuel(first.decision()));
        TemporaryAggroTracker.Result second = tracker.observe(A, 30, 200);
        assertFalse(TemporaryAggroTracker.counters(second.decision()));
        assertTrue(TemporaryAggroTracker.startsDuel(second.decision()));
    }

    @Test
    void repeatedAimOnlyNeverStartsADuel() {
        TemporaryAggroTracker tracker = new TemporaryAggroTracker();
        TemporaryAggroTracker.Result first = tracker.observe(A, 10, 200, false);
        assertTrue(TemporaryAggroTracker.counters(first.decision()));
        TemporaryAggroTracker.Result second = tracker.observe(A, 31, 200, false);
        assertEquals(TemporaryAggroTracker.Decision.AIM_ONLY, second.decision());
        assertFalse(TemporaryAggroTracker.startsDuel(second.decision()));
    }

    @Test
    void theFirstRealHitAfterAimOnlyStartsADuel() {
        TemporaryAggroTracker tracker = new TemporaryAggroTracker();
        tracker.observe(A, 10, 200, false);
        TemporaryAggroTracker.Result hurt = tracker.observe(A, 12, 200, true);
        assertEquals(TemporaryAggroTracker.Decision.REPEAT, hurt.decision());
        assertTrue(TemporaryAggroTracker.startsDuel(hurt.decision()));
    }

    @Test
    void forgettingAKilledTargetDoesNotClearOtherPlayers() {
        TemporaryAggroTracker tracker = new TemporaryAggroTracker();
        tracker.observe(A, 10, 200, true);
        tracker.observe(B, 10, 200, true);
        tracker.forget(A);
        assertEquals(1, tracker.size());
        assertEquals(
                TemporaryAggroTracker.Decision.FIRST,
                tracker.observe(A, 40, 200, true).decision());
        assertEquals(
                TemporaryAggroTracker.Decision.REPEAT,
                tracker.observe(B, 40, 200, true).decision());
    }

    @Test
    void playersAreCountedIndependently() {
        TemporaryAggroTracker tracker = new TemporaryAggroTracker();
        assertEquals(TemporaryAggroTracker.Decision.FIRST, tracker.observe(A, 10, 200).decision());
        assertEquals(TemporaryAggroTracker.Decision.FIRST, tracker.observe(B, 11, 200).decision());
        assertEquals(TemporaryAggroTracker.Decision.DEDUP, tracker.observe(A, 12, 200).decision());
        assertEquals(TemporaryAggroTracker.Decision.REPEAT, tracker.observe(A, 30, 200).decision());
        assertEquals(TemporaryAggroTracker.Decision.REPEAT, tracker.observe(B, 31, 200).decision());
    }

    @Test
    void expiryResetsTheNextHitToExpiredThenFirstAgain() {
        TemporaryAggroTracker tracker = new TemporaryAggroTracker();
        assertEquals(TemporaryAggroTracker.Decision.FIRST, tracker.observe(A, 100, 200).decision());
        assertEquals(
                TemporaryAggroTracker.Decision.EXPIRED,
                tracker.observe(A, 300, 200).decision());
        assertEquals(
                TemporaryAggroTracker.Decision.DEDUP,
                tracker.observe(A, 301, 200).decision());
        assertEquals(
                TemporaryAggroTracker.Decision.REPEAT,
                tracker.observe(A, 320, 200).decision());
    }

    @Test
    void aPersistentRevengeTargetDoesNotStartADuelByItself() {
        UUID revenge = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc");
        TemporaryAggroTracker tracker = new TemporaryAggroTracker();
        TemporaryAggroTracker.Result first = tracker.observe(revenge, 10, 200);
        assertTrue(TemporaryAggroTracker.counters(first.decision()));
        assertFalse(TemporaryAggroTracker.startsDuel(first.decision()));
        // The idle revenge auto-start path was removed: only the killer record
        // and combat_killed_by_player event remain for L1/L0 to decide.
    }

    private static CombatTarget target(UUID uuid, double distance) {
        return target(uuid, distance, true);
    }

    private static CombatTarget target(UUID uuid, double distance, boolean alive) {
        return new CombatTarget(
                1,
                "minecraft:player",
                uuid,
                0.0,
                0.0,
                distance,
                distance,
                20.0F,
                alive,
                false,
                true,
                true,
                false,
                false,
                true,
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
                0.25,
                0.0,
                0.0,
                0.0);
    }

    @Test
    void clearForgetsAllEntries() {
        TemporaryAggroTracker tracker = new TemporaryAggroTracker();
        tracker.observe(A, 10, 200);
        tracker.observe(B, 10, 200);
        tracker.clear();
        assertEquals(0, tracker.size());
        assertEquals(TemporaryAggroTracker.Decision.FIRST, tracker.observe(A, 20, 200).decision());
    }
}
