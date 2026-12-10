package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Pure tests for the single-owner right-click use lock. */
final class CombatUseLockTest {
    private static CombatBody.PlayerState using(String itemId) {
        return new CombatBody.PlayerState(
                CombatFixtures.PLAYER_UUID,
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
                itemId,
                1,
                0,
                null,
                0,
                "Player",
                0,
                true,
                itemId,
                5,
                "minecraft:shield",
                20,
                5.0F,
                false,
                false);
    }

    private static CombatBody.PlayerState notUsing() {
        return new CombatBody.PlayerState(
                CombatFixtures.PLAYER_UUID,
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
                0,
                null,
                0,
                "Player",
                0,
                false,
                null,
                0,
                "minecraft:shield",
                20,
                5.0F,
                false,
                false);
    }

    @Test
    void oneOwnerAtATimeWithReentrantAcquire() {
        CombatUseLock lock = new CombatUseLock();
        assertEquals(CombatUseLock.Owner.NONE, lock.owner());
        assertTrue(lock.acquire(CombatUseLock.Owner.SHIELD));
        assertSame(CombatUseLock.Owner.SHIELD, lock.owner());
        assertTrue(lock.acquire(CombatUseLock.Owner.SHIELD), "same owner is reentrant");
        assertFalse(lock.acquire(CombatUseLock.Owner.RANGED), "a different owner is rejected");
        assertEquals(1, lock.conflicts());
        assertTrue(lock.release(CombatUseLock.Owner.SHIELD));
        assertEquals(CombatUseLock.Owner.NONE, lock.owner());
        assertFalse(lock.release(CombatUseLock.Owner.SHIELD), "double release is a no-op");
        assertTrue(lock.acquire(CombatUseLock.Owner.RANGED));
        assertSame(CombatUseLock.Owner.RANGED, lock.owner());
    }

    @Test
    void releaseOfAnotherOwnerNeverClearsTheCurrentUse() {
        CombatUseLock lock = new CombatUseLock();
        assertTrue(lock.acquire(CombatUseLock.Owner.RANGED, 7, "start_draw"));
        assertFalse(
                lock.release(CombatUseLock.Owner.SHIELD, 8, "shield_release"),
                "a shield release cannot release a bow draw");
        assertSame(CombatUseLock.Owner.RANGED, lock.owner());
        assertEquals(7, lock.tick());
        assertEquals("start_draw", lock.reason());
        assertTrue(lock.release(CombatUseLock.Owner.RANGED, 9, "shot"));
        assertSame(CombatUseLock.Owner.NONE, lock.owner());
        assertEquals(1, lock.releases());
    }

    @Test
    void reconcileUsesTheBodyAsTruthAndClearsStaleOwners() {
        CombatUseLock lock = new CombatUseLock();
        lock.acquire(CombatUseLock.Owner.SHIELD);
        lock.reconcile(CombatUseLock.Owner.RANGED, 10, "body_using_bow");
        assertSame(CombatUseLock.Owner.RANGED, lock.owner());
        lock.reconcile(CombatUseLock.Owner.NONE, 11, "body_not_using");
        assertSame(CombatUseLock.Owner.NONE, lock.owner(), "no stale owner survives reconcile");
        assertFalse(lock.holds(CombatUseLock.Owner.RANGED));
        assertEquals(11, lock.tick());
    }

    @Test
    void classifyCoversShieldRangedFoodAndUnknownUses() {
        assertSame(
                CombatUseLock.Owner.NONE,
                CombatUseLock.classify(notUsing(), false, false));
        assertSame(
                CombatUseLock.Owner.SHIELD,
                CombatUseLock.classify(using("minecraft:shield"), false, false));
        assertSame(
                CombatUseLock.Owner.SHIELD,
                CombatUseLock.classify(notUsing(), true, false),
                "the dedicated shield fact wins before the generic using flag");
        assertSame(
                CombatUseLock.Owner.RANGED,
                CombatUseLock.classify(using("minecraft:bow"), false, false));
        assertSame(
                CombatUseLock.Owner.RANGED,
                CombatUseLock.classify(using("minecraft:crossbow"), false, false));
        assertSame(
                CombatUseLock.Owner.EAT,
                CombatUseLock.classify(using("minecraft:bread"), false, true));
        assertSame(
                CombatUseLock.Owner.OTHER,
                CombatUseLock.classify(using("minecraft:potion"), false, false));
    }

    @Test
    void noOpAcquireAndReleaseFailuresAreStable() {
        CombatUseLock lock = new CombatUseLock();
        assertFalse(lock.acquire(null));
        assertFalse(lock.acquire(CombatUseLock.Owner.NONE));
        assertFalse(lock.release(null));
        assertFalse(lock.release(CombatUseLock.Owner.NONE));
        assertSame(CombatUseLock.Owner.NONE, lock.owner());
    }
}
