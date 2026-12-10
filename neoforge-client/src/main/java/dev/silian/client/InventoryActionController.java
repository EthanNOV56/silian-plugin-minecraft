package dev.silian.client;

import java.util.List;
import java.util.Objects;
import java.util.function.LongSupplier;
import net.minecraft.world.inventory.ClickType;

/**
 * Async inventory move/drop state machine. The planner produces normal
 * InventoryMenu clicks; this controller executes at most one click per client
 * tick, then verifies the final snapshot. A failure or stop tries to return the
 * cursor stack to the source slot so no cursor item is left dangling.
 */
final class InventoryActionController implements AutoCloseable {
    static final long MAX_DURATION_MS = 10_000L;

    private final InventoryActionBody body;
    private final LongSupplier clock;
    private final Object lock = new Object();
    private volatile InventoryActionStatus status = InventoryActionStatus.idle();

    private boolean active;
    private String action = InventoryActionStatus.ACTION_NONE;
    private String state = InventoryActionStatus.IDLE;
    private int fromSlot = -1;
    private int toSlot = -1;
    private int slot = -1;
    private int requested;
    private int moved;
    private int dropped;
    private int plannedMoved;
    private int plannedDropped;
    private String error;
    private String stopReason;
    private List<InventoryActionPlanner.Click> clicks = List.of();
    private int clickIndex;
    private long startedAt;
    private InventorySnapshot before;

    InventoryActionController(InventoryActionBody body, LongSupplier clock) {
        this.body = body;
        this.clock = clock;
    }

    InventoryActionStatus status() {
        return status;
    }

    boolean isActive() {
        synchronized (lock) {
            return active;
        }
    }

    InventoryActionStatus startMove(int fromSlot, int toSlot, Integer count) throws ClientException {
        synchronized (lock) {
            if (active) {
                throw new ClientException(409, "inventory_busy", "An inventory action is already active");
            }
        }
        InventorySnapshot snapshot = body.snapshot();
        int targetMaxStack = InventoryActionPlanner.isMovableSlot(toSlot)
                ? body.maxStackSize(toSlot)
                : 64;
        InventoryActionPlanner.MovePlan plan =
                InventoryActionPlanner.planMove(snapshot, fromSlot, toSlot, count, targetMaxStack);
        if (plan.error() != null) {
            throw plannerException(plan.error());
        }
        requireEmptyCursor();
        synchronized (lock) {
            if (active) {
                throw new ClientException(409, "inventory_busy", "An inventory action is already active");
            }
            active = true;
            action = InventoryActionStatus.ACTION_MOVE;
            state = InventoryActionStatus.APPLYING;
            this.fromSlot = fromSlot;
            this.toSlot = toSlot;
            slot = -1;
            requested = plan.requested();
            moved = 0;
            dropped = 0;
            plannedMoved = plan.moved();
            plannedDropped = 0;
            error = null;
            stopReason = null;
            clicks = plan.clicks();
            clickIndex = 0;
            startedAt = clock.getAsLong();
            before = snapshot;
            updateStatusLocked();
            return status;
        }
    }

    InventoryActionStatus startDrop(int slot, Integer count) throws ClientException {
        synchronized (lock) {
            if (active) {
                throw new ClientException(409, "inventory_busy", "An inventory action is already active");
            }
        }
        InventorySnapshot snapshot = body.snapshot();
        InventoryActionPlanner.DropPlan plan = InventoryActionPlanner.planDrop(snapshot, slot, count);
        if (plan.error() != null) {
            throw plannerException(plan.error());
        }
        requireEmptyCursor();
        synchronized (lock) {
            if (active) {
                throw new ClientException(409, "inventory_busy", "An inventory action is already active");
            }
            active = true;
            action = InventoryActionStatus.ACTION_DROP;
            state = InventoryActionStatus.APPLYING;
            fromSlot = -1;
            toSlot = -1;
            this.slot = slot;
            requested = plan.requested();
            moved = 0;
            dropped = 0;
            plannedMoved = 0;
            plannedDropped = plan.dropped();
            error = null;
            stopReason = null;
            clicks = plan.clicks();
            clickIndex = 0;
            startedAt = clock.getAsLong();
            before = snapshot;
            updateStatusLocked();
            return status;
        }
    }

    void onClientTick() {
        long now = clock.getAsLong();
        synchronized (lock) {
            if (!active) {
                return;
            }
            if (now - startedAt > MAX_DURATION_MS) {
                recoverCursorLocked();
                failLocked("timeout");
                return;
            }
            if (clickIndex < clicks.size()) {
                InventoryActionPlanner.Click click = clicks.get(clickIndex);
                try {
                    body.clickInventorySlot(click.slot(), click.button(), click.type());
                    clickIndex++;
                } catch (ClientException exception) {
                    recoverCursorLocked();
                    failLocked(exception.code());
                    return;
                } catch (Throwable throwable) {
                    recoverCursorLocked();
                    failLocked("inventory_failed");
                    return;
                }
                updateStatusLocked();
                return;
            }
            verifyLocked();
        }
    }

    void stop() {
        synchronized (lock) {
            if (!active) {
                return;
            }
            recoverCursorLocked();
            state = InventoryActionStatus.CANCELLED;
            stopReason = "stop_requested";
            error = null;
            active = false;
            updateStatusLocked();
        }
    }

    void disconnect() {
        synchronized (lock) {
            if (!active) {
                return;
            }
            state = InventoryActionStatus.DISCONNECTED;
            stopReason = "connection_lost";
            error = "connection_lost";
            active = false;
            updateStatusLocked();
        }
    }

    void reset() {
        synchronized (lock) {
            if (active) {
                recoverCursorLocked();
            }
            active = false;
            state = InventoryActionStatus.IDLE;
            action = InventoryActionStatus.ACTION_NONE;
            fromSlot = -1;
            toSlot = -1;
            slot = -1;
            requested = 0;
            moved = 0;
            dropped = 0;
            plannedMoved = 0;
            plannedDropped = 0;
            error = null;
            stopReason = null;
            clicks = List.of();
            clickIndex = 0;
            before = null;
            status = InventoryActionStatus.idle();
        }
    }

    @Override
    public void close() {
        reset();
    }

    private void verifyLocked() {
        try {
            InventorySnapshot after = body.snapshot();
            boolean success = InventoryActionStatus.ACTION_MOVE.equals(action)
                    ? verifyMove(after)
                    : verifyDrop(after);
            if (!success) {
                recoverCursorLocked();
                failLocked(InventoryActionStatus.ACTION_MOVE.equals(action)
                        ? "move_incomplete"
                        : "drop_incomplete");
                return;
            }
            state = InventoryActionStatus.DONE;
            error = null;
            stopReason = null;
            active = false;
            if (InventoryActionStatus.ACTION_MOVE.equals(action)) {
                moved = plannedMoved;
            } else {
                dropped = plannedDropped;
            }
            updateStatusLocked();
        } catch (ClientException exception) {
            recoverCursorLocked();
            failLocked(exception.code());
        } catch (Throwable throwable) {
            recoverCursorLocked();
            failLocked("inventory_failed");
        }
    }

    private boolean verifyMove(InventorySnapshot after) {
        InventorySlot sourceBefore = before.slot(fromSlot);
        InventorySlot targetBefore = before.slot(toSlot);
        InventorySlot sourceAfter = after.slot(fromSlot);
        InventorySlot targetAfter = after.slot(toSlot);
        if (targetBefore.isEmpty()) {
            return Objects.equals(targetAfter.id(), sourceBefore.id())
                    && targetAfter.count() == plannedMoved
                    && sameRemainder(sourceAfter, sourceBefore, plannedMoved);
        }
        if (Objects.equals(targetBefore.id(), sourceBefore.id())) {
            return Objects.equals(targetAfter.id(), sourceBefore.id())
                    && targetAfter.count() == targetBefore.count() + plannedMoved
                    && sameRemainder(sourceAfter, sourceBefore, plannedMoved);
        }
        return Objects.equals(sourceAfter.id(), targetBefore.id())
                && sourceAfter.count() == targetBefore.count()
                && Objects.equals(targetAfter.id(), sourceBefore.id())
                && targetAfter.count() == sourceBefore.count();
    }

    private boolean verifyDrop(InventorySnapshot after) {
        InventorySlot sourceBefore = before.slot(slot);
        InventorySlot sourceAfter = after.slot(slot);
        int remaining = sourceBefore.count() - plannedDropped;
        if (remaining <= 0) {
            return sourceAfter.isEmpty();
        }
        return Objects.equals(sourceAfter.id(), sourceBefore.id()) && sourceAfter.count() == remaining;
    }

    private static boolean sameRemainder(
            InventorySlot after, InventorySlot before, int movedCount) {
        int remaining = before.count() - movedCount;
        if (remaining <= 0) {
            return after.isEmpty();
        }
        return Objects.equals(after.id(), before.id()) && after.count() == remaining;
    }

    private void requireEmptyCursor() throws ClientException {
        if (!body.cursorEmpty()) {
            throw new ClientException(
                    409, "inventory_busy", "The inventory cursor already holds an item");
        }
    }

    private void recoverCursorLocked() {
        if (!InventoryActionStatus.ACTION_MOVE.equals(action) || before == null) {
            return;
        }
        try {
            if (!body.cursorEmpty()) {
                body.clickInventorySlot(fromSlot, 0, ClickType.PICKUP);
            }
        } catch (Throwable ignored) {
            // Best-effort cursor recovery; the failed status still reports the error.
        }
    }

    private void failLocked(String code) {
        state = InventoryActionStatus.FAILED;
        error = code;
        stopReason = code;
        active = false;
        updateStatusLocked();
    }

    private void updateStatusLocked() {
        status = new InventoryActionStatus(
                state,
                action,
                fromSlot,
                toSlot,
                slot,
                requested,
                moved,
                dropped,
                error,
                stopReason);
    }

    private static ClientException plannerException(String code) {
        int httpStatus = switch (code) {
            case InventoryActionPlanner.INVALID_SLOT,
                    InventoryActionPlanner.SAME_SLOT,
                    InventoryActionPlanner.INVALID_COUNT -> 400;
            default -> 409;
        };
        String message = switch (code) {
            case InventoryActionPlanner.INVALID_SLOT ->
                    "slot must be a hotbar/main inventory slot between 0 and 35";
            case InventoryActionPlanner.SAME_SLOT -> "from_slot and to_slot must differ";
            case InventoryActionPlanner.SOURCE_EMPTY -> "the source slot is empty";
            case InventoryActionPlanner.TARGET_OCCUPIED ->
                    "the target holds a different item or has no merge capacity";
            case InventoryActionPlanner.INVALID_COUNT -> "count is outside the source stack";
            default -> "the inventory action is invalid";
        };
        return new ClientException(httpStatus, code, message);
    }
}
