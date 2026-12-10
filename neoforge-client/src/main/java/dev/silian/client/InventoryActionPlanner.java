package dev.silian.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.inventory.ClickType;

/**
 * Pure click planner for inventory move/drop. Every plan uses normal
 * InventoryMenu clicks and ends with an empty cursor. The controller executes
 * at most one click per client tick.
 */
final class InventoryActionPlanner {
    static final int MIN_SLOT = 0;
    static final int MAX_SLOT = 35;
    static final int MAX_COUNT = 64;
    static final String INVALID_SLOT = "invalid_slot";
    static final String SAME_SLOT = "same_slot";
    static final String SOURCE_EMPTY = "source_empty";
    static final String TARGET_OCCUPIED = "target_occupied";
    static final String INVALID_COUNT = "invalid_count";

    private InventoryActionPlanner() {}

    record Click(int slot, int button, ClickType type) {
        static Click pickup(int slot) {
            return new Click(slot, 0, ClickType.PICKUP);
        }

        static Click rightClick(int slot) {
            return new Click(slot, 1, ClickType.PICKUP);
        }

        static Click throwOne(int slot) {
            return new Click(slot, 0, ClickType.THROW);
        }

        static Click throwAll(int slot) {
            return new Click(slot, 1, ClickType.THROW);
        }
    }

    record MovePlan(List<Click> clicks, int requested, int moved, String error) {
        MovePlan {
            clicks = List.copyOf(clicks);
        }

        static MovePlan failure(String error) {
            return new MovePlan(List.of(), 0, 0, error);
        }
    }

    record DropPlan(List<Click> clicks, int requested, int dropped, String error) {
        DropPlan {
            clicks = List.copyOf(clicks);
        }

        static DropPlan failure(String error) {
            return new DropPlan(List.of(), 0, 0, error);
        }
    }

    static MovePlan planMove(
            InventorySnapshot snapshot, int fromSlot, int toSlot, Integer count, int targetMaxStack) {
        if (!isMovableSlot(fromSlot) || !isMovableSlot(toSlot)) {
            return MovePlan.failure(INVALID_SLOT);
        }
        if (fromSlot == toSlot) {
            return MovePlan.failure(SAME_SLOT);
        }
        InventorySlot source = snapshot.slot(fromSlot);
        InventorySlot target = snapshot.slot(toSlot);
        if (source.isEmpty()) {
            return MovePlan.failure(SOURCE_EMPTY);
        }
        int requested = count == null ? source.count() : count;
        if (requested < 1 || requested > source.count() || requested > MAX_COUNT) {
            return MovePlan.failure(INVALID_COUNT);
        }
        List<Click> clicks = new ArrayList<>();
        int moved;
        if (target.isEmpty()) {
            moved = requested;
            clicks.add(Click.pickup(fromSlot));
            if (requested == source.count()) {
                clicks.add(Click.pickup(toSlot));
            } else {
                for (int index = 0; index < requested; index++) {
                    clicks.add(Click.rightClick(toSlot));
                }
                clicks.add(Click.pickup(fromSlot));
            }
            return new MovePlan(clicks, requested, moved, null);
        }
        if (target.id().equals(source.id())) {
            int capacity = Math.max(0, targetMaxStack - target.count());
            moved = Math.min(requested, capacity);
            if (moved <= 0) {
                return MovePlan.failure(TARGET_OCCUPIED);
            }
            clicks.add(Click.pickup(fromSlot));
            if (moved == source.count()) {
                clicks.add(Click.pickup(toSlot));
            } else {
                for (int index = 0; index < moved; index++) {
                    clicks.add(Click.rightClick(toSlot));
                }
                clicks.add(Click.pickup(fromSlot));
            }
            return new MovePlan(clicks, requested, moved, null);
        }
        if (requested != source.count()) {
            return MovePlan.failure(TARGET_OCCUPIED);
        }
        clicks.add(Click.pickup(fromSlot));
        clicks.add(Click.pickup(toSlot));
        clicks.add(Click.pickup(fromSlot));
        return new MovePlan(clicks, requested, source.count(), null);
    }

    static DropPlan planDrop(InventorySnapshot snapshot, int slot, Integer count) {
        if (!isMovableSlot(slot)) {
            return DropPlan.failure(INVALID_SLOT);
        }
        InventorySlot source = snapshot.slot(slot);
        if (source.isEmpty()) {
            return DropPlan.failure(SOURCE_EMPTY);
        }
        int requested = count == null ? 1 : count;
        if (requested == 0) {
            requested = source.count();
        }
        if (requested < 1 || requested > source.count() || requested > MAX_COUNT) {
            return DropPlan.failure(INVALID_COUNT);
        }
        List<Click> clicks = new ArrayList<>();
        if (requested == source.count()) {
            clicks.add(Click.throwAll(slot));
        } else {
            for (int index = 0; index < requested; index++) {
                clicks.add(Click.throwOne(slot));
            }
        }
        return new DropPlan(clicks, requested, requested, null);
    }

    static boolean isMovableSlot(int slot) {
        return slot >= MIN_SLOT && slot <= MAX_SLOT;
    }
}
