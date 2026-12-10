package dev.silian.client;

import com.google.gson.JsonObject;

/**
 * Equipment side of the E7 elytra facts: the chest-slot stack, the total elytra
 * count and firework-rocket usability. It is captured from one E1 inventory
 * snapshot on the client thread; no live item stack crosses this record.
 *
 * <p>{@code elytraCount} includes the chest stack itself, so callers can
 * distinguish "no elytra anywhere" ({@code no_elytra}) from "an elytra is in the
 * inventory but the chest slot is not one" ({@code not_equipped}) without
 * rescanning.
 */
public record ElytraEquipment(
        ElytraItemFact chest,
        int elytraCount,
        ElytraFireworks fireworks) {

    /** Player inventory index of the chest armour slot (armour 36..39 feet..head). */
    static final int CHEST_SLOT = 38;

    static final String ELYTRA_ID = "minecraft:elytra";
    static final String FIREWORK_ID = "minecraft:firework_rocket";

    public ElytraEquipment {
        if (chest == null) {
            chest = ElytraItemFact.empty(CHEST_SLOT);
        }
        if (fireworks == null) {
            fireworks = ElytraFireworks.empty(0);
        }
        if (elytraCount < 0) {
            throw new IllegalArgumentException("elytraCount must be >= 0");
        }
    }

    static ElytraEquipment empty() {
        return new ElytraEquipment(
                ElytraItemFact.empty(CHEST_SLOT), 0, ElytraFireworks.empty(0));
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("equipped", chest.elytra());
        json.add("chest", chest.toJson());
        json.addProperty("elytra_count", elytraCount);
        json.add("fireworks", fireworks.toJson());
        return json;
    }
}
