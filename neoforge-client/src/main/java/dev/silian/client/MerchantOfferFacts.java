package dev.silian.client;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;

/**
 * Read-only facts for one merchant offer. This mirrors the mineflayer
 * {@code villager.trades[]} shape (input item 1/2, output, uses, max uses) plus
 * the vanilla 1.21.1 demand/special-price facts: {@code input} is the base
 * first cost stack, {@code price} is the effective first cost count after
 * demand/special-price adjustment, and {@code input2} is the optional second
 * cost stack.
 *
 * <p>{@code inputs_satisfied} is computed against the real menu payment slots
 * with vanilla {@code MerchantOffer#satisfiedBy} (components included), so it
 * is an observation for callers, not a trade decision. Nothing here is
 * serialized with item UUID/NBT/components.
 */
public record MerchantOfferFacts(
        int index,
        ItemDetail input,
        ItemDetail input2,
        ItemDetail output,
        int price,
        int uses,
        int maxUses,
        int stock,
        boolean outOfStock,
        int demand,
        int specialPrice,
        float priceMultiplier,
        int xp,
        boolean inputsSatisfied) {
    public MerchantOfferFacts {
        if (index < 0) {
            throw new IllegalArgumentException("index must be >= 0: " + index);
        }
        if (input == null) {
            throw new IllegalArgumentException("input must not be null");
        }
        if (output == null) {
            throw new IllegalArgumentException("output must not be null");
        }
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("index", index);
        json.add("input", input.toJson());
        json.add("input2", input2 == null ? JsonNull.INSTANCE : input2.toJson());
        json.add("output", output.toJson());
        json.addProperty("price", price);
        json.addProperty("uses", uses);
        json.addProperty("max_uses", maxUses);
        json.addProperty("stock", stock);
        json.addProperty("out_of_stock", outOfStock);
        json.addProperty("demand", demand);
        json.addProperty("special_price", specialPrice);
        json.addProperty("price_multiplier", priceMultiplier);
        json.addProperty("xp", xp);
        json.addProperty("inputs_satisfied", inputsSatisfied);
        return json;
    }
}
