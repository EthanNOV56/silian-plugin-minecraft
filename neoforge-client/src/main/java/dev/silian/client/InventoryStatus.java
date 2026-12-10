package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Read-only aggregated inventory exposed as {@code views.inventory}.
 *
 * <p>The original keys ({@code items}, {@code selected_slot}, {@code free_slots},
 * {@code hotbar}, {@code slots}) keep their exact old shape. E1 appends additive
 * facts only:
 *
 * <ul>
 *   <li>{@code details}: every player slot 0..40 (hotbar, main, armor, offhand)
 *       including empty slots, each with {@code id/count/max_stack_size} and
 *       nullable {@code durability}/{@code food};</li>
 *   <li>{@code offhand} and {@code armor}: non-empty slot details for those
 *       sections;</li>
 *   <li>{@code held}: the selected hotbar slot detail (including empty);</li>
 *   <li>{@code capacity}: slot/free-slot counts per section.</li>
 * </ul>
 *
 * <p>Slot indices are vanilla player-inventory indices: 0..8 hotbar, 9..35
 * main, 36..39 armor (feet to head), 40 offhand. No item UUID/NBT is exposed.
 */
public record InventoryStatus(
        List<Item> items,
        int selectedSlot,
        int freeSlots,
        List<HotbarSlot> hotbar,
        List<SlotItem> slots,
        List<SlotDetail> offhand,
        List<SlotDetail> armor,
        List<SlotDetail> details,
        SlotDetail held,
        Capacity capacity) {
    static final int MAIN_SLOTS = 36;
    static final int HOTBAR_SLOTS = 9;
    static final int ARMOR_SLOTS = 4;
    static final int OFFHAND_SLOTS = 1;
    static final int ARMOR_SLOT_START = 36;
    static final int OFFHAND_SLOT = 40;

    public InventoryStatus {
        items = List.copyOf(items);
        hotbar = List.copyOf(hotbar);
        slots = List.copyOf(slots);
        offhand = offhand == null ? List.of() : List.copyOf(offhand);
        armor = armor == null ? List.of() : List.copyOf(armor);
        details = details == null ? List.of() : List.copyOf(details);
        if (capacity == null) {
            capacity = Capacity.empty();
        }
    }

    /** Legacy five-field shape keeps every pre-E1 caller/test source compatible. */
    public InventoryStatus(
            List<Item> items,
            int selectedSlot,
            int freeSlots,
            List<HotbarSlot> hotbar,
            List<SlotItem> slots) {
        this(items, selectedSlot, freeSlots, hotbar, slots, List.of(), List.of(), List.of(), null, null);
    }

    static InventoryStatus from(InventorySnapshot snapshot) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (InventorySlot slot : snapshot.inventory()) {
            if (!slot.isEmpty()) {
                counts.merge(slot.id(), slot.count(), Integer::sum);
            }
        }
        for (InventorySlot slot : snapshot.offhand()) {
            if (!slot.isEmpty()) {
                counts.merge(slot.id(), slot.count(), Integer::sum);
            }
        }
        List<Item> items = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            items.add(new Item(entry.getKey(), entry.getValue()));
        }
        items.sort(Comparator.comparing(Item::id));

        List<HotbarSlot> hotbar = new ArrayList<>(9);
        for (int index = 0; index < 9; index++) {
            InventorySlot slot = snapshot.hotbarSlot(index);
            if (!slot.isEmpty()) {
                hotbar.add(new HotbarSlot(index, slot.id(), slot.count()));
            }
        }
        List<SlotItem> slots = new ArrayList<>();
        for (InventorySlot slot : snapshot.inventory()) {
            if (!slot.isEmpty()) {
                slots.add(new SlotItem(slot.slot(), slot.id(), slot.count()));
            }
        }
        slots.sort(Comparator.comparingInt(SlotItem::slot));

        List<SlotDetail> details = new ArrayList<>(MAIN_SLOTS + ARMOR_SLOTS + OFFHAND_SLOTS);
        for (int index = 0; index < MAIN_SLOTS + ARMOR_SLOTS + OFFHAND_SLOTS; index++) {
            InventorySlot slot = snapshot.slot(index);
            details.add(new SlotDetail(
                    index,
                    sectionOf(index),
                    slot.isEmpty(),
                    ItemDetail.of(slot)));
        }
        List<SlotDetail> offhand = new ArrayList<>(1);
        List<SlotDetail> armor = new ArrayList<>(ARMOR_SLOTS);
        for (SlotDetail detail : details) {
            if ("offhand".equals(detail.section())) {
                if (!detail.empty()) {
                    offhand.add(detail);
                }
            } else if ("armor".equals(detail.section()) && !detail.empty()) {
                armor.add(detail);
            }
        }
        int safeSelected = Math.max(0, Math.min(MAIN_SLOTS - 1, snapshot.selectedSlot()));
        SlotDetail held = details.get(safeSelected);
        Capacity capacity = Capacity.from(details, freeSlots(snapshot));
        return new InventoryStatus(
                items, snapshot.selectedSlot(), freeSlots(snapshot), hotbar, slots,
                offhand, armor, details, held, capacity);
    }

    static String sectionOf(int slot) {
        if (slot < 0) {
            return "unknown";
        }
        if (slot < HOTBAR_SLOTS) {
            return "hotbar";
        }
        if (slot < MAIN_SLOTS) {
            return "inventory";
        }
        if (slot < ARMOR_SLOT_START + ARMOR_SLOTS) {
            return "armor";
        }
        if (slot == OFFHAND_SLOT) {
            return "offhand";
        }
        return "unknown";
    }

    private static int freeSlots(InventorySnapshot snapshot) {
        int free = 0;
        for (InventorySlot slot : snapshot.inventory()) {
            if (slot.isEmpty()) {
                free++;
            }
        }
        return free;
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        JsonArray itemArray = new JsonArray();
        for (Item item : items) {
            JsonObject entry = new JsonObject();
            entry.addProperty("id", item.id());
            entry.addProperty("count", item.count());
            itemArray.add(entry);
        }
        json.add("items", itemArray);
        json.addProperty("selected_slot", selectedSlot);
        json.addProperty("free_slots", freeSlots);
        JsonArray hotbarArray = new JsonArray();
        for (HotbarSlot slot : hotbar) {
            JsonObject entry = new JsonObject();
            entry.addProperty("slot", slot.slot());
            entry.addProperty("id", slot.id());
            entry.addProperty("count", slot.count());
            hotbarArray.add(entry);
        }
        json.add("hotbar", hotbarArray);
        JsonArray slotArray = new JsonArray();
        for (SlotItem slot : slots) {
            JsonObject entry = new JsonObject();
            entry.addProperty("slot", slot.slot());
            entry.addProperty("id", slot.id());
            entry.addProperty("count", slot.count());
            slotArray.add(entry);
        }
        json.add("slots", slotArray);
        json.add("offhand", detailsJson(offhand));
        json.add("armor", detailsJson(armor));
        JsonArray detailArray = new JsonArray();
        for (SlotDetail detail : details) {
            detailArray.add(detail.toJson());
        }
        json.add("details", detailArray);
        json.add("held", held == null ? JsonNull.INSTANCE : held.toJson());
        json.add("capacity", capacity.toJson());
        return json;
    }

    private static JsonArray detailsJson(List<SlotDetail> details) {
        JsonArray array = new JsonArray();
        for (SlotDetail detail : details) {
            array.add(detail.toJson());
        }
        return array;
    }

    public record Item(String id, int count) {}

    public record HotbarSlot(int slot, String id, int count) {}

    public record SlotItem(int slot, String id, int count) {}

    /**
     * One player slot detail. {@code empty} is true for an empty slot; in that
     * case {@code item} is {@link ItemDetail#empty()} and serializes with
     * {@code id=null}, {@code count=0}, {@code max_stack_size=0} and null
     * durability/food.
     */
    public record SlotDetail(int slot, String section, boolean empty, ItemDetail item) {
        public SlotDetail {
            if (item == null) {
                item = ItemDetail.empty();
            }
        }

        JsonObject toJson() {
            JsonObject json = item.toJson();
            // Flatten item facts and add the slot identity last so a future
            // ItemDetail key can never shadow slot/section/empty.
            json.addProperty("slot", slot);
            json.addProperty("section", section);
            json.addProperty("empty", empty);
            return json;
        }
    }

    /**
     * Slot/stack capacity facts. Counts are vanilla section sizes; free counts
     * are derived from the observed empty slots.
     */
    public record Capacity(
            int mainSlots,
            int freeMainSlots,
            int hotbarSlots,
            int freeHotbarSlots,
            int armorSlots,
            int freeArmorSlots,
            int offhandSlots,
            int freeOffhandSlots,
            int usedMainSlots) {
        static Capacity empty() {
            return new Capacity(0, 0, 0, 0, 0, 0, 0, 0, 0);
        }

        static Capacity from(List<SlotDetail> details, int freeMainSlots) {
            int freeHotbar = 0;
            int freeArmor = 0;
            int freeOffhand = 0;
            int used = 0;
            for (SlotDetail detail : details) {
                if (detail.slot() < HOTBAR_SLOTS) {
                    if (detail.empty()) {
                        freeHotbar++;
                    }
                }
                if ("armor".equals(detail.section()) && detail.empty()) {
                    freeArmor++;
                }
                if ("offhand".equals(detail.section()) && detail.empty()) {
                    freeOffhand++;
                }
                if (detail.slot() < MAIN_SLOTS && !detail.empty()) {
                    used++;
                }
            }
            return new Capacity(
                    MAIN_SLOTS,
                    freeMainSlots,
                    HOTBAR_SLOTS,
                    freeHotbar,
                    ARMOR_SLOTS,
                    freeArmor,
                    OFFHAND_SLOTS,
                    freeOffhand,
                    used);
        }

        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("main_slots", mainSlots);
            json.addProperty("free_main_slots", freeMainSlots);
            json.addProperty("hotbar_slots", hotbarSlots);
            json.addProperty("free_hotbar_slots", freeHotbarSlots);
            json.addProperty("armor_slots", armorSlots);
            json.addProperty("free_armor_slots", freeArmorSlots);
            json.addProperty("offhand_slots", offhandSlots);
            json.addProperty("free_offhand_slots", freeOffhandSlots);
            json.addProperty("used_main_slots", usedMainSlots);
            return json;
        }
    }

    @Override
    public String toString() {
        return "InventoryStatus[items=" + items
                + ", selectedSlot=" + selectedSlot
                + ", freeSlots=" + freeSlots
                + ", hotbar=" + hotbar
                + ", slots=" + slots
                + ", offhand=" + offhand
                + ", armor=" + armor
                + ", details=" + details
                + ", held=" + held
                + ", capacity=" + capacity + "]";
    }
}
