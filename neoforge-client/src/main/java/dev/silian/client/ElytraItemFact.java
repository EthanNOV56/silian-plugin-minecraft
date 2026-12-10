package dev.silian.client;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

/**
 * Immutable chest-slot fact for the E7 elytra primitive.
 *
 * <p>The chest armour slot is player inventory index {@code 38} (armour is
 * {@code 36..39}, feet to head). Only the vanilla chest stack is inspected:
 * the item id, count and durability pair come from the normal inventory
 * snapshot, never from NBT or a hardcoded item table. {@code flyEnabled}
 * mirrors vanilla {@code ElytraItem.isFlyEnabled}: the remaining durability
 * must be at least 2 ({@code damage < maxDamage - 1}); a damaged elytra with a
 * single point left cannot start or continue flight. {@code lowDurability} is
 * the additional E7 safety floor ({@link ElytraPolicy#MIN_FLIGHT_DURABILITY})
 * used by takeoff, not a vanilla rule.
 */
public record ElytraItemFact(
        int slot,
        String item,
        int count,
        boolean empty,
        boolean elytra,
        ItemDetail.Durability durability,
        boolean flyEnabled,
        boolean lowDurability) {

    static ElytraItemFact empty(int slot) {
        return new ElytraItemFact(slot, null, 0, true, false, null, false, false);
    }

    /**
     * Builds the fact from one inventory slot. {@code maxDamage == 0} means the
     * item does not expose durability, which vanilla cannot treat as a usable
     * elytra; it therefore reports {@code fly_enabled=false} rather than
     * inventing unbreakable flight.
     */
    static ElytraItemFact of(InventorySlot slot) {
        if (slot == null || slot.isEmpty()) {
            return empty(slot == null ? ElytraEquipment.CHEST_SLOT : slot.slot());
        }
        boolean elytra = ElytraEquipment.ELYTRA_ID.equals(slot.id());
        int remaining = Math.max(0, slot.maxDamage() - slot.damage());
        ItemDetail.Durability durability = slot.maxDamage() > 0
                ? new ItemDetail.Durability(
                        slot.maxDamage(),
                        slot.damage(),
                        remaining,
                        slot.durabilityRatio())
                : null;
        boolean flyEnabled = elytra && slot.maxDamage() > 0 && remaining >= 2;
        boolean lowDurability = elytra && remaining < ElytraPolicy.MIN_FLIGHT_DURABILITY;
        return new ElytraItemFact(
                slot.slot(),
                slot.id(),
                slot.count(),
                false,
                elytra,
                durability,
                flyEnabled,
                lowDurability);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("slot", slot);
        json.addProperty("item", item);
        json.addProperty("count", count);
        json.addProperty("empty", empty);
        json.addProperty("elytra", elytra);
        json.add("durability", durability == null ? JsonNull.INSTANCE : durability.toJson());
        json.addProperty("fly_enabled", flyEnabled);
        json.addProperty("low_durability", lowDurability);
        return json;
    }
}
