package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;

/**
 * Read-only generic container window exposed as {@code views.container}. It is
 * the L2 analogue of mineflayer's {@code bot.currentWindow}:
 * id/type/title/slots plus the player-inventory boundaries and the carried
 * cursor item. Reading it never opens, clicks, closes or mutates a window.
 *
 * <p>All slots are reported (including empty slots) so L1 sees the real window
 * shape; item facts are flattened ({@code id/count/max_stack_size/durability/
 * food}). No item UUID/NBT is exposed.
 */
public record ContainerView(
        boolean open,
        Integer containerId,
        String type,
        String title,
        int size,
        int containerSlots,
        int inventoryStart,
        int inventoryEnd,
        int hotbarStart,
        Slot cursor,
        List<Slot> slots) {
    public ContainerView {
        slots = slots == null ? List.of() : List.copyOf(slots);
    }

    static ContainerView closed() {
        return new ContainerView(false, null, null, null, 0, 0, 0, 0, 0, null, List.of());
    }

    static ContainerView from(ContainerSnapshot snapshot) {
        int containerSlots = 0;
        int inventoryStart = Integer.MAX_VALUE;
        int inventoryEnd = 0;
        int hotbarStart = Integer.MAX_VALUE;
        List<Slot> slots = new ArrayList<>(snapshot.slots().size());
        for (ContainerSlot slot : snapshot.slots()) {
            slots.add(Slot.of(slot));
            if (slot.containerSlot()) {
                containerSlots++;
            }
            if (slot.playerSlot()) {
                inventoryStart = Math.min(inventoryStart, slot.menuSlot());
                inventoryEnd = Math.max(inventoryEnd, slot.menuSlot() + 1);
            }
            if ("hotbar".equals(slot.kind())) {
                hotbarStart = Math.min(hotbarStart, slot.menuSlot());
            }
        }
        if (inventoryStart == Integer.MAX_VALUE) {
            inventoryStart = 0;
        }
        if (hotbarStart == Integer.MAX_VALUE) {
            hotbarStart = 0;
        }
        return new ContainerView(
                true,
                snapshot.containerId(),
                snapshot.type(),
                snapshot.title(),
                slots.size(),
                containerSlots,
                inventoryStart,
                inventoryEnd,
                hotbarStart,
                snapshot.cursorEmpty() ? null : Slot.of(snapshot.cursor()),
                slots);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("open", open);
        json.addProperty("container_id", containerId);
        json.addProperty("type", type);
        json.addProperty("title", title);
        json.addProperty("size", size);
        json.addProperty("container_slots", containerSlots);
        json.addProperty("inventory_start", inventoryStart);
        json.addProperty("inventory_end", inventoryEnd);
        json.addProperty("hotbar_start", hotbarStart);
        json.add("cursor", cursor == null ? JsonNull.INSTANCE : cursor.toJson());
        JsonArray slotArray = new JsonArray();
        for (Slot slot : slots) {
            slotArray.add(slot.toJson());
        }
        json.add("slots", slotArray);
        return json;
    }

    /** One window slot with flattened item facts; empty slots keep null item fields. */
    public record Slot(
            int slot,
            String kind,
            int containerIndex,
            boolean empty,
            ItemDetail item,
            boolean mayPickup,
            boolean craftingResult) {
        public Slot {
            if (item == null) {
                item = ItemDetail.empty();
            }
        }

        static Slot of(ContainerSlot slot) {
            return new Slot(
                    slot.menuSlot(),
                    slot.kind(),
                    slot.containerIndex(),
                    slot.isEmpty(),
                    slot.detail(),
                    slot.mayPickup(),
                    slot.craftingResult());
        }

        JsonObject toJson() {
            JsonObject json = item.toJson();
            json.addProperty("slot", slot);
            json.addProperty("kind", kind);
            json.addProperty("container_index", containerIndex);
            json.addProperty("empty", empty);
            json.addProperty("may_pickup", mayPickup);
            json.addProperty("crafting_result", craftingResult);
            return json;
        }
    }
}
