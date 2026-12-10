package dev.silian.client;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

/**
 * L2 item facts shared by the inventory and container views.
 *
 * <p>Mirrors the prismarine-item facts used by mineflayer: {@code type}
 * (namespace:path id), {@code count}, {@code stackSize}, {@code maxDurability}
 * and {@code durabilityUsed}. Food facts mirror minecraft-data's
 * {@code foodsByName} entries (nutrition / saturation) and are read from the
 * vanilla {@code DataComponents.FOOD} component, never from a hardcoded table.
 *
 * <p>An empty slot always serializes with {@code id=null}, {@code count=0},
 * {@code max_stack_size=0}, and null {@code durability}/{@code food}; callers
 * that only want non-empty stacks filter on {@link #isEmpty()}.
 */
public record ItemDetail(
        String id,
        int count,
        int maxStackSize,
        Durability durability,
        Food food) {

    public ItemDetail {
        if (count < 0) {
            throw new IllegalArgumentException("count must be >= 0: " + count);
        }
    }

    static ItemDetail empty() {
        return new ItemDetail(null, 0, 0, null, null);
    }

    static ItemDetail of(InventorySlot slot) {
        if (slot == null || slot.isEmpty()) {
            return empty();
        }
        Durability durability = slot.maxDamage() > 0
                ? new Durability(
                        slot.maxDamage(),
                        slot.damage(),
                        Math.max(0, slot.maxDamage() - slot.damage()),
                        slot.durabilityRatio())
                : null;
        Food food = slot.edible()
                ? new Food(slot.nutrition(), slot.saturation())
                : null;
        return new ItemDetail(
                slot.id(),
                slot.count(),
                slot.maxStackSize() > 0 ? slot.maxStackSize() : 64,
                durability,
                food);
    }

    boolean isEmpty() {
        return id == null || count <= 0;
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("id", id);
        json.addProperty("count", count);
        json.addProperty("max_stack_size", maxStackSize);
        json.add("durability", durability == null ? JsonNull.INSTANCE : durability.toJson());
        json.add("food", food == null ? JsonNull.INSTANCE : food.toJson());
        return json;
    }

    /**
     * Damage facts in the prismarine-item sense: {@code used} is the damage
     * value, {@code remaining} is {@code max - used}, and {@code ratio} is the
     * remaining fraction in {@code [0, 1]} (0.0 for non-damageable items).
     */
    public record Durability(int max, int used, int remaining, double ratio) {
        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("max", max);
            json.addProperty("used", used);
            json.addProperty("remaining", remaining);
            json.addProperty("ratio", ratio);
            return json;
        }
    }

    /** Vanilla food component: hunger points and saturation modifier. */
    public record Food(int nutrition, float saturation) {
        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("nutrition", nutrition);
            json.addProperty("saturation", saturation);
            return json;
        }
    }
}
