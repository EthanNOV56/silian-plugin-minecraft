package dev.silian.client;

/**
 * Single-owner lock for the player's right-click item use.
 *
 * <p>Bow/crossbow drawing, shield raising and food eating all share the same
 * vanilla use channel. Before this lock existed, a shield release could call
 * {@link CombatBody#releaseUsingItem()} while a bow draw owned the use, and a
 * shield hold could overwrite the bow's use key. The lock makes the owner
 * explicit and forces every controller to release only the use it owns.
 *
 * <p>The lock is a pure client-thread object: it never reads the world. The
 * controller reconciles it with the actual {@link CombatBody.PlayerState} at
 * the start of every combat tick, so a use that ends outside the lock (death,
 * screen, world change) can never leave a stale owner behind.
 */
final class CombatUseLock {
    enum Owner {
        NONE,
        SHIELD,
        RANGED,
        EAT,
        OTHER
    }

    private Owner owner = Owner.NONE;
    private int tick;
    private String reason = "idle";
    private int acquisitions;
    private int releases;
    private int conflicts;

    /** Acquires {@code next}; false when another owner already holds it. */
    boolean acquire(Owner next) {
        return acquire(next, tick, "acquire");
    }

    boolean acquire(Owner next, int tick, String reason) {
        if (next == null || next == Owner.NONE) {
            return false;
        }
        if (owner == next) {
            note(tick, "reentrant:" + safe(reason));
            return true;
        }
        if (owner != Owner.NONE) {
            conflicts++;
            note(tick, "conflict:" + safe(reason));
            return false;
        }
        owner = next;
        acquisitions++;
        note(tick, safe(reason));
        return true;
    }

    /** Releases only when {@code expected} is the current owner. */
    boolean release(Owner expected) {
        return release(expected, tick, "release");
    }

    boolean release(Owner expected, int tick, String reason) {
        if (expected == null || expected == Owner.NONE || owner != expected) {
            return false;
        }
        owner = Owner.NONE;
        releases++;
        note(tick, "release:" + safe(reason));
        return true;
    }

    /**
     * Reconciles the lock with the sampled body use. This intentionally
     * overwrites the previous owner: the body is the source of truth, and a
     * use that no longer exists must not leave a stale lock.
     */
    void reconcile(Owner observed, int tick, String reason) {
        owner = observed == null ? Owner.NONE : observed;
        note(tick, "reconcile:" + safe(reason));
    }

    Owner owner() {
        return owner;
    }

    boolean holds(Owner expected) {
        return owner == expected;
    }

    int tick() {
        return tick;
    }

    String reason() {
        return reason;
    }

    int acquisitions() {
        return acquisitions;
    }

    int releases() {
        return releases;
    }

    int conflicts() {
        return conflicts;
    }

    /**
     * Classifies an already-sampled use. {@code shieldActive} comes from
     * {@link CombatBody#usingShield()} because a shield's use state may be
     * visible before the generic using-item flag settles; {@code food} is
     * resolved from the selected inventory slot when the use item is neither a
     * shield nor a bow/crossbow.
     */
    static Owner classify(
            CombatBody.PlayerState player, boolean shieldActive, boolean food) {
        if (shieldActive) {
            return Owner.SHIELD;
        }
        if (player == null || !player.usingItem()) {
            return Owner.NONE;
        }
        if ("minecraft:shield".equals(player.useItemId())) {
            return Owner.SHIELD;
        }
        if (isRangedUseItem(player.useItemId())) {
            return Owner.RANGED;
        }
        return food ? Owner.EAT : Owner.OTHER;
    }

    static boolean isRangedUseItem(String itemId) {
        return "minecraft:bow".equals(itemId) || "minecraft:crossbow".equals(itemId);
    }

    private void note(int tick, String reason) {
        this.tick = Math.max(0, tick);
        this.reason = reason == null ? "" : reason;
    }

    private static String safe(String reason) {
        return reason == null ? "" : reason;
    }
}
