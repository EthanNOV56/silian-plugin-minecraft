package dev.silian.client;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import net.minecraft.world.inventory.ClickType;

/**
 * Pure click planner for container transfers, mirroring mineflayer's
 * {@code bot.transfer}/{@code window.deposit}/{@code window.withdraw} click
 * semantics: normal left/right PICKUP clicks only (never shift-click), a
 * cursor left empty at the end, and an explicit expected slot state used for
 * server-rejection detection.
 *
 * <p>Range tokens follow the window sections:
 * {@code container} (block container/result slots), {@code inventory} (main
 * inventory + hotbar) and {@code hotbar} (hotbar only). Destination slots must
 * accept the item via {@link ContainerBody#placeableSlots}; the planner never
 * swaps different items.
 */
final class ContainerPlanner {
    static final int MAX_ITEM_ID_LENGTH = 128;
    static final Pattern ITEM_ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    static final int MAX_COUNT = 64 * 36;
    static final int MAX_CLICKS = 512;

    static final String INVALID_ITEM = "invalid_item";
    static final String INVALID_COUNT = "invalid_count";
    static final String INVALID_RANGE = "invalid_range";
    static final String SAME_RANGE = "same_range";
    static final String ITEM_NOT_FOUND = "item_not_found";
    static final String DESTINATION_FULL = "destination_full";
    static final String CURSOR_OCCUPIED = "cursor_occupied";
    static final String TOO_MANY_CLICKS = "too_many_clicks";

    private ContainerPlanner() {}

    enum Range {
        CONTAINER("container"),
        INVENTORY("inventory"),
        HOTBAR("hotbar");

        private final String wire;

        Range(String wire) {
            this.wire = wire;
        }

        String wire() {
            return wire;
        }

        static Range parse(String value) {
            if (value == null) {
                return null;
            }
            return switch (value) {
                case "container" -> CONTAINER;
                case "inventory" -> INVENTORY;
                case "hotbar" -> HOTBAR;
                default -> null;
            };
        }
    }

    record Click(int slot, int button, ClickType type) {
        static Click pickup(int slot) {
            return new Click(slot, 0, ClickType.PICKUP);
        }

        static Click rightClick(int slot) {
            return new Click(slot, 1, ClickType.PICKUP);
        }
    }

    record Expected(int slot, String id, int count) {
        static Expected empty(int slot) {
            return new Expected(slot, null, 0);
        }

        boolean isEmpty() {
            return id == null || count <= 0;
        }
    }

    record Plan(
            List<Click> clicks,
            String item,
            int requested,
            int moved,
            String src,
            String dst,
            Map<Integer, Expected> expected,
            String error) {
        Plan {
            clicks = List.copyOf(clicks);
            expected = Map.copyOf(expected);
        }

        static Plan failure(
                String error, String item, int requested, String src, String dst) {
            return new Plan(List.of(), item, requested, 0, src, dst, Map.of(), error);
        }

        boolean success() {
            return error == null;
        }
    }

    static boolean isValidItem(String item) {
        return item != null
                && item.length() <= MAX_ITEM_ID_LENGTH
                && ITEM_ID.matcher(item).matches();
    }

    /**
     * Plans a transfer of up to {@code count} items ({@code count=0} means all
     * matching items limited by {@link #MAX_COUNT}) from {@code src} to
     * {@code dst}. A destination with less room still yields a partial plan;
     * callers compare {@code requested} and {@code moved}.
     */
    static Plan planTransfer(
            ContainerSnapshot snapshot,
            String item,
            int count,
            Range src,
            Range dst,
            Set<Integer> placeableSlots) {
        String srcWire = src == null ? null : src.wire();
        String dstWire = dst == null ? null : dst.wire();
        if (!isValidItem(item)) {
            return Plan.failure(INVALID_ITEM, item, count, srcWire, dstWire);
        }
        if (count < 0 || count > MAX_COUNT) {
            return Plan.failure(INVALID_COUNT, item, count, srcWire, dstWire);
        }
        if (src == null || dst == null) {
            return Plan.failure(INVALID_RANGE, item, count, srcWire, dstWire);
        }
        if (src == dst) {
            return Plan.failure(SAME_RANGE, item, count, srcWire, dstWire);
        }
        if (!snapshot.cursorEmpty()) {
            return Plan.failure(CURSOR_OCCUPIED, item, count, srcWire, dstWire);
        }
        List<ContainerSlot> sources = sources(snapshot, src, item);
        int available = sources.stream().mapToInt(ContainerSlot::count).sum();
        if (available <= 0) {
            return Plan.failure(ITEM_NOT_FOUND, item, count, srcWire, dstWire);
        }
        int requested = count == 0 ? Math.min(available, MAX_COUNT) : count;
        if (requested == 0) {
            return Plan.failure(INVALID_COUNT, item, count, srcWire, dstWire);
        }
        List<ContainerSlot> destinations = destinations(snapshot, dst, item, placeableSlots);
        int capacity = destinations.stream().mapToInt(ContainerSlot::freeCapacity).sum();
        if (capacity <= 0) {
            return Plan.failure(DESTINATION_FULL, item, count, srcWire, dstWire);
        }
        int target = Math.min(requested, Math.min(available, capacity));
        if (target <= 0) {
            return Plan.failure(DESTINATION_FULL, item, count, srcWire, dstWire);
        }

        List<Click> clicks = new ArrayList<>();
        Map<Integer, Expected> expected = new LinkedHashMap<>();
        Map<Integer, Integer> destCounts = new LinkedHashMap<>();
        Map<Integer, String> destIds = new LinkedHashMap<>();
        for (ContainerSlot destination : destinations) {
            destCounts.put(destination.menuSlot(), destination.count());
            destIds.put(destination.menuSlot(), destination.id());
        }
        int remaining = target;
        int moved = 0;
        for (ContainerSlot source : sources) {
            if (remaining <= 0) {
                break;
            }
            int sourceCount = source.count();
            int take = Math.min(remaining, sourceCount);
            boolean whole = take == sourceCount;
            clicks.add(Click.pickup(source.menuSlot()));
            int cursor = sourceCount;
            if (whole) {
                expected.put(source.menuSlot(), Expected.empty(source.menuSlot()));
                for (ContainerSlot destination : destinations) {
                    if (cursor <= 0) {
                        break;
                    }
                    int slot = destination.menuSlot();
                    int cap = capacityOf(destination, destCounts.get(slot), destIds.get(slot), item);
                    if (cap <= 0) {
                        continue;
                    }
                    int move = Math.min(cursor, cap);
                    clicks.add(Click.pickup(slot));
                    destCounts.put(slot, destCounts.get(slot) + move);
                    destIds.put(slot, item);
                    cursor -= move;
                    remaining -= move;
                    moved += move;
                }
            } else {
                int left = take;
                for (ContainerSlot destination : destinations) {
                    if (left <= 0) {
                        break;
                    }
                    int slot = destination.menuSlot();
                    int cap = capacityOf(destination, destCounts.get(slot), destIds.get(slot), item);
                    if (cap <= 0) {
                        continue;
                    }
                    int move = Math.min(left, cap);
                    for (int index = 0; index < move; index++) {
                        clicks.add(Click.rightClick(slot));
                    }
                    destCounts.put(slot, destCounts.get(slot) + move);
                    destIds.put(slot, item);
                    left -= move;
                    remaining -= move;
                    moved += move;
                }
                // Return the unused part of the picked-up stack to its source.
                clicks.add(Click.pickup(source.menuSlot()));
                expected.put(
                        source.menuSlot(),
                        new Expected(source.menuSlot(), item, sourceCount - take));
            }
            if (cursor != 0 && whole) {
                return Plan.failure(DESTINATION_FULL, item, count, srcWire, dstWire);
            }
        }
        for (Map.Entry<Integer, String> entry : destIds.entrySet()) {
            expected.put(
                    entry.getKey(),
                    new Expected(entry.getKey(), entry.getValue(), destCounts.get(entry.getKey())));
        }
        if (remaining > 0) {
            return Plan.failure(DESTINATION_FULL, item, count, srcWire, dstWire);
        }
        if (clicks.size() > MAX_CLICKS) {
            return Plan.failure(TOO_MANY_CLICKS, item, count, srcWire, dstWire);
        }
        return new Plan(
                clicks, item, requested, moved, srcWire, dstWire, expected, null);
    }

    private static List<ContainerSlot> sources(
            ContainerSnapshot snapshot, Range range, String item) {
        List<ContainerSlot> slots = new ArrayList<>();
        for (ContainerSlot slot : snapshot.slots()) {
            if (!inRange(slot, range) || slot.isEmpty() || !item.equals(slot.id())) {
                continue;
            }
            slots.add(slot);
        }
        return slots;
    }

    private static List<ContainerSlot> destinations(
            ContainerSnapshot snapshot,
            Range range,
            String item,
            Set<Integer> placeableSlots) {
        List<ContainerSlot> slots = new ArrayList<>();
        for (ContainerSlot slot : snapshot.slots()) {
            if (!inRange(slot, range)) {
                continue;
            }
            if (range == Range.CONTAINER) {
                if (slot.craftingResult()
                        || !("container".equals(slot.kind()) || "result".equals(slot.kind()))) {
                    continue;
                }
                if (placeableSlots == null || !placeableSlots.contains(slot.menuSlot())) {
                    continue;
                }
            }
            if (!slot.isEmpty() && !item.equals(slot.id())) {
                continue;
            }
            if (slot.freeCapacity() <= 0) {
                continue;
            }
            slots.add(slot);
        }
        return slots;
    }

    private static boolean inRange(ContainerSlot slot, Range range) {
        return switch (range) {
            case CONTAINER -> slot.containerSlot();
            case INVENTORY -> slot.playerSlot();
            case HOTBAR -> "hotbar".equals(slot.kind());
        };
    }

    private static int capacityOf(
            ContainerSlot slot, int currentCount, String currentId, String item) {
        int max = slot.maxStackSize() > 0 ? slot.maxStackSize() : 64;
        if (currentId == null || currentCount <= 0) {
            return max;
        }
        if (!item.equals(currentId)) {
            return 0;
        }
        return Math.max(0, max - currentCount);
    }
}
