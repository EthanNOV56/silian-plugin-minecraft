package dev.silian.client;

import java.util.function.LongSupplier;

/** Client-thread food-use primitive; it never moves or attacks. */
final class EatController {
    private static final int MAX_USE_TICKS = 40;

    private final CombatBody body;
    private final LongSupplier clock;
    private final CombatUseLock useLock;
    private ItemUseStatus status = ItemUseStatus.idle();
    private boolean active;
    private int startTick;
    private long startedAtMs;
    private int startFood;
    private float startSaturation;
    private int lastHurtTime;
    private int tickCounter;
    private int slot = -1;
    private int previousSlot = -1;
    private String item;

    EatController(CombatBody body, LongSupplier clock) {
        this(body, clock, new CombatUseLock());
    }

    EatController(CombatBody body, LongSupplier clock, CombatUseLock useLock) {
        this.body = body;
        this.clock = clock;
        this.useLock = useLock == null ? new CombatUseLock() : useLock;
    }

    /** Package-private diagnostic seam for the shared right-click owner. */
    CombatUseLock useLock() {
        return useLock;
    }

    ItemUseStatus status() {
        return status;
    }

    boolean isActive() {
        return active;
    }

    ItemUseStatus start(Integer requestedSlot, String requestedItem) throws ClientException {
        if (active) {
            throw new ClientException(409, "item_use_busy", "An item use is already active");
        }
        CombatBody.PlayerState player = body.playerState();
        if (player.dead() || player.spectator()) {
            throw new ClientException(409, "player_not_ready", "The player cannot eat right now");
        }
        String cancellation = body.cancellationReason();
        if (cancellation != null) {
            throw new ClientException(409, cancellation, "The player cannot eat right now");
        }
        boolean explicit = requestedSlot != null || requestedItem != null;
        if (!explicit && player.food() >= 20) {
            return status = new ItemUseStatus(ItemUseStatus.NOT_HUNGRY, null, null, null);
        }
        InventorySnapshot inventory = body.inventory();
        EatPlanner.Choice choice =
                EatPlanner.choose(inventory, player.food(), player.health(), requestedSlot, requestedItem);
        if (choice == null) {
            if (explicit) {
                throw new ClientException(400, "invalid_item", "The selected item is not edible");
            }
            status = new ItemUseStatus(ItemUseStatus.NO_FOOD, null, null, null);
            return status;
        }
        if (player.food() >= 20) {
            return status = new ItemUseStatus(ItemUseStatus.NOT_HUNGRY, slot, item, null);
        }
        boolean shieldActive = false;
        try {
            shieldActive = body.usingShield();
        } catch (Throwable ignored) {
            // The generic using-item fact still classifies the use.
        }
        CombatUseLock.Owner observed =
                CombatUseLock.classify(player, shieldActive, false);
        if (observed != CombatUseLock.Owner.NONE) {
            // Adopt/refresh the body truth first; a stale free lock is cleared,
            // while a live shield/bow/other use still refuses the eat.
            useLock.reconcile(observed, tickCounter, "eat_start_busy");
            throw new ClientException(409, "item_use_busy", "Another item use is active");
        }
        useLock.reconcile(CombatUseLock.Owner.NONE, tickCounter, "eat_start_reconcile");
        if (!useLock.acquire(CombatUseLock.Owner.EAT, tickCounter, "eat_start")) {
            throw new ClientException(409, "item_use_busy", "Another item use is active");
        }
        try {
            previousSlot = player.selectedSlot();
            select(choice.slot());
            body.useItem(CombatBody.Hand.MAIN_HAND);
            body.holdUseKey(true);
        } catch (ClientException exception) {
            useLock.release(CombatUseLock.Owner.EAT, tickCounter, "eat_start_failed");
            throw exception;
        } catch (RuntimeException exception) {
            useLock.release(CombatUseLock.Owner.EAT, tickCounter, "eat_start_failed");
            throw exception;
        }
        slot = choice.slot();
        item = choice.id();
        startFood = player.food();
        startSaturation = player.saturation();
        lastHurtTime = player.hurtTime();
        startedAtMs = clock.getAsLong();
        startTick = tickCounter;
        active = true;
        status = new ItemUseStatus(ItemUseStatus.STARTED, slot, item, null);
        return status;
    }

    void onClientTick() {
        if (!active) {
            return;
        }
        tickCounter++;
        CombatBody.PlayerState player;
        try {
            player = body.playerState();
        } catch (Throwable throwable) {
            interrupt("player_not_ready");
            return;
        }
        if (player.dead()
                || player.spectator()
                || body.cancellationReason() != null
                || player.hurtTime() > lastHurtTime
                || tickCounter - startTick > MAX_USE_TICKS) {
            interrupt("interrupted");
            return;
        }
        lastHurtTime = player.hurtTime();
        if (player.food() > startFood
                || player.saturation() > startSaturation + 1.0E-6F) {
            finish();
            return;
        }
        if (!player.usingItem() && tickCounter - startTick > 1) {
            if (player.food() > startFood) {
                finish();
            } else {
                interrupt("interrupted");
            }
            return;
        }
        status = new ItemUseStatus(ItemUseStatus.EATING, slot, item, null);
    }

    void cancel(String reason) {
        if (active) {
            interrupt(reason == null || reason.isBlank() ? "interrupted" : reason);
        }
    }

    private void finish() {
        active = false;
        release();
        restoreSelectedSlot();
        status = new ItemUseStatus(ItemUseStatus.DONE, slot, item, null);
    }

    private void interrupt(String reason) {
        active = false;
        release();
        restoreSelectedSlot();
        status = new ItemUseStatus(ItemUseStatus.INTERRUPTED, slot, item, reason);
    }

    /**
     * Eating is a hotbar borrow, not a permanent selection change. Restore the
     * slot that was held when the use started so combat (or mining/building)
     * never continues with food in the main hand.
     */
    private void restoreSelectedSlot() {
        if (previousSlot >= 0) {
            try {
                body.selectHotbar(previousSlot);
            } catch (Throwable ignored) {
                // Best-effort; the caller may have switched worlds/screens.
            }
        }
        previousSlot = -1;
    }

    private void release() {
        if (!useLock.release(CombatUseLock.Owner.EAT, tickCounter, "eat_release")) {
            // Another owner's use must never be released by the eat cleanup.
            return;
        }
        try {
            body.releaseUsingItem();
            body.holdUseKey(false);
        } catch (Throwable ignored) {
            // Best-effort cleanup.
        }
    }

    private void select(int nextSlot) throws ClientException {
        if (nextSlot >= 0) {
            body.selectHotbar(nextSlot);
        }
    }
}
