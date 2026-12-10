package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;

/**
 * Firework-rocket facts for E7, read from the same E1 inventory snapshot as
 * the chest fact. {@code totalCount} counts every firework in the player
 * inventory, main inventory and offhand; {@code hotbarCount}/{@code
 * hotbarSlots} are the only slots a vanilla right-click can select directly.
 * {@code usableSlot} is the first non-empty hotbar slot (or -1).
 *
 * <p>{@code rocketActive} is the bounded entity fact: a firework rocket owned
 * by this player is already flying. Vanilla permits more than one rocket; E7
 * refuses a second boost while one is active instead of spending ammunition
 * on a rocket that already carries the player.
 */
public record ElytraFireworks(
        int totalCount,
        int hotbarCount,
        List<Slot> hotbarSlots,
        int offhandCount,
        int selectedSlot,
        int usableSlot,
        boolean offhand,
        boolean rocketActive) {

    public static final int NO_SLOT = -1;

    public record Slot(int slot, int count) {
        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("slot", slot);
            json.addProperty("count", count);
            return json;
        }
    }

    public ElytraFireworks {
        hotbarSlots = hotbarSlots == null ? List.of() : List.copyOf(hotbarSlots);
    }

    static ElytraFireworks empty(int selectedSlot) {
        return new ElytraFireworks(0, 0, List.of(), 0, selectedSlot, NO_SLOT, false, false);
    }

    /** True when at least one hotbar slot or the offhand can provide a rocket. */
    boolean usable() {
        return usableSlot >= 0 || offhand;
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("total_count", totalCount);
        json.addProperty("hotbar_count", hotbarCount);
        JsonArray slots = new JsonArray();
        for (Slot slot : hotbarSlots) {
            slots.add(slot.toJson());
        }
        json.add("hotbar_slots", slots);
        json.addProperty("offhand_count", offhandCount);
        json.addProperty("selected_slot", selectedSlot);
        json.addProperty("usable_slot", usableSlot);
        json.addProperty("offhand", offhand);
        json.addProperty("usable", usable());
        json.addProperty("rocket_active", rocketActive);
        return json;
    }
}
