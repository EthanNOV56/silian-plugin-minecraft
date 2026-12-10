package dev.silian.client;

import java.util.ArrayList;
import java.util.List;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * Small equip state machine: plan from an inventory snapshot, then execute the
 * planned normal container clicks one client tick at a time and finally select
 * the destination hotbar slot. The RPC handler polls {@link #status()} for up
 * to two seconds instead of blocking the client thread.
 */
final class EquipController implements AutoCloseable {
    static final long MAX_DURATION_MS = 2_000L;
    static final int MAX_ITEM_ID_LENGTH = 128;
    static final Pattern ITEM_ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    private final InventoryBody body;
    private final LongSupplier clock;
    private final Object lock = new Object();
    private volatile EquipStatus status = EquipStatus.idle();

    private long generation;
    private boolean active;
    private String item;
    private int targetSlot = -1;
    private List<Step> steps = List.of();
    private int stepIndex;
    private long startedAt;
    private String state = EquipStatus.IDLE;
    private String error;

    EquipController(InventoryBody body, LongSupplier clock) {
        this.body = body;
        this.clock = clock;
    }

    EquipStatus status() {
        return status;
    }

    boolean isActive() {
        synchronized (lock) {
            return active;
        }
    }

    EquipStatus equip(String requestedItem) throws ClientException {
        if (requestedItem == null
                || requestedItem.length() > MAX_ITEM_ID_LENGTH
                || !ITEM_ID.matcher(requestedItem).matches()) {
            throw new ClientException(400, "invalid_item", "item must be a namespace:path resource id");
        }
        synchronized (lock) {
            if (active) {
                throw new ClientException(409, "equip_busy", "An equip operation is already active");
            }
        }
        EquipPlanner.Plan plan = EquipPlanner.plan(body.snapshot(), requestedItem);
        if (!plan.success()) {
            throw new ClientException(409, plan.error(), "Cannot equip " + requestedItem + ": " + plan.error());
        }
        List<Step> planned = new ArrayList<>();
        for (int click : plan.clicks()) {
            planned.add(new Step(click, false));
        }
        planned.add(new Step(plan.hotbarSlot(), true));
        synchronized (lock) {
            if (active) {
                throw new ClientException(409, "equip_busy", "An equip operation is already active");
            }
            active = true;
            generation++;
            item = requestedItem;
            targetSlot = plan.hotbarSlot();
            steps = List.copyOf(planned);
            stepIndex = 0;
            startedAt = clock.getAsLong();
            state = EquipStatus.APPLYING;
            error = null;
            status = EquipStatus.applying(item, targetSlot);
        }
        return status;
    }

    void onClientTick() {
        long now = clock.getAsLong();
        synchronized (lock) {
            if (!active) {
                return;
            }
            if (now - startedAt > MAX_DURATION_MS) {
                finishLocked(EquipStatus.FAILED, "equip_timeout");
                return;
            }
            if (stepIndex >= steps.size()) {
                finishLocked(EquipStatus.FAILED, "equip_failed");
                return;
            }
            Step step = steps.get(stepIndex);
            try {
                if (step.select()) {
                    body.selectHotbar(step.slot());
                } else {
                    body.clickSlot(step.slot());
                }
            } catch (ClientException exception) {
                finishLocked(EquipStatus.FAILED, exception.code());
                return;
            } catch (Throwable throwable) {
                finishLocked(EquipStatus.FAILED, "equip_failed");
                return;
            }
            stepIndex++;
            if (step.select()) {
                finishLocked(EquipStatus.DONE, null);
            }
        }
    }

    /** Cancels any pending steps without changing the selected slot. */
    void reset() {
        synchronized (lock) {
            if (active) {
                generation++;
            }
            active = false;
            state = EquipStatus.IDLE;
            item = null;
            targetSlot = -1;
            steps = List.of();
            stepIndex = 0;
            error = null;
            status = EquipStatus.idle();
        }
    }

    @Override
    public void close() {
        reset();
    }

    private void finishLocked(String finishState, String finishError) {
        state = finishState;
        error = finishError;
        active = false;
        generation++;
        status = new EquipStatus(finishState, item, targetSlot, finishError);
    }

    private record Step(int slot, boolean select) {}
}
