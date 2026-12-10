package dev.silian.client;

import java.util.function.LongSupplier;

/**
 * Explicit hotbar item-use primitive: one bounded right-click through vanilla
 * {@code MultiPlayerGameMode} semantics.
 *
 * <p>Unlike {@link EatController}, this controller has no per-item policy. It
 * selects the requested non-empty hotbar slot (or the first matching hotbar
 * item), calls {@code useItemOn} first when the current crosshair has a block
 * hit and falls back to {@code useItem} when that returns PASS (FAIL is
 * terminal), otherwise calls {@code useItem} directly; it then holds/releases
 * a continuous use for at most {@link #MAX_USE_TICKS} client ticks. Food,
 * potions, buckets, throwables, block items and tools all take the same path;
 * the client does not move, look, read containers or invent a block target.
 */
final class UseItemController {
    static final int MAX_USE_TICKS = 40;

    private final CombatBody body;
    private final LongSupplier clock;
    private final CombatUseLock useLock;
    private ItemUseStatus status = ItemUseStatus.idle();
    private boolean active;
    private int tickCounter;
    private int startTick;
    private long startedAtMs;
    private int lastHurtTime;
    private int slot = -1;
    private int previousSlot = -1;
    private String item;
    private boolean continuousUse;
    private boolean useKeyHeld;

    UseItemController(CombatBody body) {
        this(body, () -> 0L, new CombatUseLock());
    }

    UseItemController(CombatBody body, LongSupplier clock) {
        this(body, clock, new CombatUseLock());
    }

    UseItemController(CombatBody body, LongSupplier clock, CombatUseLock useLock) {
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
            throw new ClientException(409, "player_not_ready", "The player cannot use an item right now");
        }
        String cancellation = body.cancellationReason();
        if (cancellation != null) {
            throw new ClientException(409, cancellation, "The player cannot use an item right now");
        }
        InventorySnapshot inventory = body.inventory();
        Choice choice = choose(inventory, requestedSlot, requestedItem);
        if (choice == null) {
            return status = new ItemUseStatus(ItemUseStatus.NO_ITEM, null, null, null);
        }
        boolean shieldActive = false;
        try {
            shieldActive = body.usingShield();
        } catch (Throwable ignored) {
            // The generic using-item fact still classifies the observed use.
        }
        CombatUseLock.Owner lockOwner = useLock.owner();
        if (lockOwner != CombatUseLock.Owner.NONE) {
            // Another controller owns the use channel. Do not re-classify a
            // live eat/shield/bow use into OTHER: the owner must release its
            // own use. A lock whose body use already ended is stale and may be
            // cleared below.
            if (player.usingItem() || shieldActive) {
                throw new ClientException(409, "item_use_busy", "Another item use is active");
            }
            useLock.reconcile(CombatUseLock.Owner.NONE, tickCounter, "item_use_stale_lock");
        }
        CombatUseLock.Owner observed = CombatUseLock.classify(player, shieldActive, false);
        if (observed != CombatUseLock.Owner.NONE) {
            // Adopt an unowned body use so a later release still has an owner,
            // then refuse to start a second right-click owner.
            useLock.reconcile(observed, tickCounter, "item_use_start_busy");
            throw new ClientException(409, "item_use_busy", "Another item use is active");
        }
        useLock.reconcile(CombatUseLock.Owner.NONE, tickCounter, "item_use_start_reconcile");
        if (!useLock.acquire(CombatUseLock.Owner.OTHER, tickCounter, "item_use_start")) {
            throw new ClientException(409, "item_use_busy", "Another item use is active");
        }
        previousSlot = player.selectedSlot();
        boolean useDispatched = false;
        try {
            if (choice.slot() >= 0) {
                body.selectHotbar(choice.slot());
            }
            useDispatched = true;
            String result = body.useItemOnTarget(CombatBody.Hand.MAIN_HAND);
            // Vanilla startUseItem falls through when the block interaction
            // does not consume the click. Only a FAIL result is terminal; a
            // PASS on a block target still gets the normal useItem attempt
            // (food/potion on a block must not become not_usable).
            if (result == null || isPass(result)) {
                result = body.useItemOnce(CombatBody.Hand.MAIN_HAND);
            }
            // Conservatively assume a continuous use until the sample below;
            // this also makes a throw during the sample clean up the use.
            continuousUse = true;
            CombatBody.PlayerState after = body.playerState();
            boolean using = after != null && after.usingItem();
            if (using) {
                holdUseKey(true);
            } else {
                continuousUse = false;
            }
            slot = choice.slot();
            item = choice.id();
            if (isFailure(result)) {
                finishNotUsable();
                return status;
            }
            if (!using) {
                finishDone(null);
                return status;
            }
            lastHurtTime = after.hurtTime();
            startedAtMs = clock.getAsLong();
            startTick = tickCounter;
            active = true;
            status = new ItemUseStatus(ItemUseStatus.STARTED, slot, item, null);
            return status;
        } catch (ClientException | RuntimeException exception) {
            if (!useDispatched) {
                continuousUse = false;
            }
            active = false;
            release();
            restoreSelectedSlot();
            throw exception;
        }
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
        if (player.dead() || player.spectator()) {
            interrupt("player_not_ready");
            return;
        }
        String cancellation = body.cancellationReason();
        if (cancellation != null) {
            interrupt(cancellation);
            return;
        }
        if (player.hurtTime() > lastHurtTime) {
            interrupt("hurt");
            return;
        }
        lastHurtTime = player.hurtTime();
        if (!player.usingItem()) {
            finishDone(null);
            return;
        }
        if (tickCounter - startTick >= MAX_USE_TICKS) {
            finishDone("max_use");
            return;
        }
        status = new ItemUseStatus(ItemUseStatus.USING, slot, item, null);
    }

    void cancel(String reason) {
        if (active) {
            interrupt(reason);
        }
    }

    private void finishDone(String error) {
        active = false;
        release();
        restoreSelectedSlot();
        status = new ItemUseStatus(ItemUseStatus.DONE, slot, item, error);
    }

    private void finishNotUsable() {
        active = false;
        release();
        restoreSelectedSlot();
        status = new ItemUseStatus(ItemUseStatus.NOT_USABLE, slot, item, null);
    }

    private void interrupt(String reason) {
        active = false;
        release();
        restoreSelectedSlot();
        status = new ItemUseStatus(ItemUseStatus.INTERRUPTED, slot, item, stableReason(reason));
    }

    /** Only the owner that acquired OTHER may release the shared use. */
    private void release() {
        if (!useLock.release(CombatUseLock.Owner.OTHER, tickCounter, "item_use_release")) {
            continuousUse = false;
            return;
        }
        if (continuousUse) {
            try {
                body.releaseUsingItem();
            } catch (Throwable ignored) {
                // Best-effort cleanup.
            }
        }
        if (useKeyHeld) {
            try {
                body.holdUseKey(false);
            } catch (Throwable ignored) {
                // Best-effort cleanup.
            }
            useKeyHeld = false;
        }
        continuousUse = false;
    }

    private void holdUseKey(boolean hold) {
        useKeyHeld = hold;
        body.holdUseKey(hold);
    }

    /**
     * Explicit use is a hotbar borrow. Restore the slot held before the call so
     * a finished potion/block/bow use never leaves the client on that slot.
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

    /** Only the stable, contract-level reasons leave this controller. */
    static String stableReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return "player_not_ready";
        }
        return switch (reason) {
            case "screen_open",
                    "combat_started",
                    "world_changed",
                    "disconnected",
                    "stop_requested",
                    "player_not_ready",
                    "max_use",
                    "hurt" -> reason;
            case "attack_started" -> "combat_started";
            case "paused" -> "screen_open";
            default -> "player_not_ready";
        };
    }

    private static boolean isPass(String result) {
        return CombatBody.USE_RESULT_PASS.equalsIgnoreCase(result);
    }

    private static boolean isFailure(String result) {
        return isPass(result) || CombatBody.USE_RESULT_FAIL.equalsIgnoreCase(result);
    }

    private static Choice choose(
            InventorySnapshot inventory, Integer requestedSlot, String requestedItem) {
        if (inventory == null) {
            return null;
        }
        if (requestedSlot != null) {
            if (requestedSlot < 0 || requestedSlot > 8) {
                return null;
            }
            InventorySlot candidate = inventory.slot(requestedSlot);
            if (candidate == null || candidate.isEmpty()) {
                return null;
            }
            if (requestedItem != null && !requestedItem.equals(candidate.id())) {
                return null;
            }
            return new Choice(candidate.slot(), candidate.id());
        }
        if (requestedItem != null) {
            for (InventorySlot candidate : inventory.inventory()) {
                if (candidate != null
                        && candidate.slot() >= 0
                        && candidate.slot() <= 8
                        && !candidate.isEmpty()
                        && requestedItem.equals(candidate.id())) {
                    return new Choice(candidate.slot(), candidate.id());
                }
            }
        }
        return null;
    }

    private record Choice(int slot, String id) {}

    /** Package-private diagnostic clock snapshot, intentionally not exposed in JSON. */
    long startedAtMs() {
        return startedAtMs;
    }
}
