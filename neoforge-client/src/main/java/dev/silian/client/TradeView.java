package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.List;

/**
 * Read-only merchant window exposed as {@code views.trade}. It is the L2
 * analogue of mineflayer's {@code villager.trades} plus the current window:
 * open/type/title, offers, selected index, current result-slot stack, carried
 * cursor and the reason the last primitive ended.
 *
 * <p>The view only describes the single merchant the client is currently
 * trading with; it never scans or lists nearby entities. {@code entity_id} is
 * the one already-open target, not a query surface. Item facts are flattened
 * ({@code id/count/max_stack_size/durability/food}); no UUID/NBT is exposed.
 */
public record TradeView(
        boolean open,
        Integer containerId,
        String type,
        String title,
        Integer entityId,
        String entityType,
        String profession,
        int level,
        int xp,
        boolean canRestock,
        List<MerchantOfferFacts> offers,
        Integer selected,
        ItemDetail result,
        ItemDetail cursor,
        String reason) {
    public TradeView {
        offers = offers == null ? List.of() : List.copyOf(offers);
    }

    static TradeView closed(String reason) {
        return new TradeView(
                false, null, null, null, null, null, null, 0, 0, false,
                List.of(), null, null, null, reason);
    }

    static TradeView from(
            MerchantSnapshot snapshot, MerchantTarget target, Integer selected, String reason) {
        ContainerSnapshot container = snapshot.container();
        ContainerSlot resultSlot = container.slot(2);
        ItemDetail cursor = container.cursorEmpty() ? null : container.cursor().detail();
        return new TradeView(
                true,
                snapshot.containerId(),
                snapshot.type(),
                snapshot.title(),
                target == null ? null : target.entityId(),
                target == null ? null : target.entityType(),
                target == null ? null : target.profession(),
                snapshot.level(),
                snapshot.xp(),
                snapshot.canRestock(),
                snapshot.offers(),
                selected,
                resultSlot.detail(),
                cursor,
                reason);
    }

    JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("open", open);
        json.addProperty("container_id", containerId);
        json.addProperty("type", type);
        json.addProperty("title", title);
        json.addProperty("entity_id", entityId);
        json.addProperty("entity_type", entityType);
        json.addProperty("profession", profession);
        json.addProperty("level", level);
        json.addProperty("xp", xp);
        json.addProperty("can_restock", canRestock);
        JsonArray offerArray = new JsonArray();
        for (MerchantOfferFacts offer : offers) {
            offerArray.add(offer.toJson());
        }
        json.add("offers", offerArray);
        json.addProperty("selected", selected);
        json.add("result", result == null ? JsonNull.INSTANCE : result.toJson());
        json.add("cursor", cursor == null ? JsonNull.INSTANCE : cursor.toJson());
        json.addProperty("reason", reason);
        return json;
    }
}
