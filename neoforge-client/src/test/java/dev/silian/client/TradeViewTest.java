package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

final class TradeViewTest {
    private static final String EMERALD = "minecraft:emerald";
    private static final String WHEAT = "minecraft:wheat";
    private static final String BREAD = "minecraft:bread";

    @Test
    void closedViewHasStableShape() {
        TradeView closed = TradeView.closed("no_villager");
        assertFalse(closed.open());
        assertNull(closed.containerId());
        assertNull(closed.type());
        assertNull(closed.title());
        assertNull(closed.entityId());
        assertNull(closed.entityType());
        assertNull(closed.profession());
        assertEquals(0, closed.level());
        assertTrue(closed.offers().isEmpty());
        assertNull(closed.selected());
        assertNull(closed.result());
        assertNull(closed.cursor());
        assertEquals("no_villager", closed.reason());

        JsonObject json = closed.toJson();
        assertFalse(json.get("open").getAsBoolean());
        assertTrue(json.get("container_id").isJsonNull());
        assertTrue(json.get("type").isJsonNull());
        assertTrue(json.get("entity_id").isJsonNull());
        assertTrue(json.get("selected").isJsonNull());
        assertTrue(json.get("result").isJsonNull());
        assertTrue(json.get("cursor").isJsonNull());
        assertEquals("no_villager", json.get("reason").getAsString());
        assertEquals(0, json.getAsJsonArray("offers").size());
    }

    @Test
    void openViewReportsOffersSelectedResultAndCursor() throws Exception {
        TestMerchantBody body = new TestMerchantBody()
                .addOffer(EMERALD, 1, BREAD, 6, 12)
                .setPlayer(9, EMERALD, 10)
                .setPlayer(10, WHEAT, 10);
        TestMerchantBody.OfferState offer = body.offers.get(0);
        offer.second(WHEAT, 2);
        offer.demand = 2;
        offer.specialPrice = 1;
        offer.priceMultiplier = 0.5F;
        body.menuOpen = true;
        body.selectTrade(0);
        body.setCursor("minecraft:dirt", 1);

        TradeView view = TradeView.from(body.merchant(), body.target, 0, null);
        assertTrue(view.open());
        assertEquals(9, view.containerId());
        assertEquals("minecraft:merchant", view.type());
        assertEquals("Farmer", view.title());
        assertEquals(42, view.entityId());
        assertEquals("minecraft:villager", view.entityType());
        assertEquals("minecraft:farmer", view.profession());
        assertEquals(3, view.level());
        assertEquals(120, view.xp());
        assertTrue(view.canRestock());
        assertEquals(0, view.selected());
        assertEquals(BREAD, view.result().id());
        assertEquals(6, view.result().count());
        assertEquals("minecraft:dirt", view.cursor().id());

        assertEquals(1, view.offers().size());
        MerchantOfferFacts facts = view.offers().get(0);
        assertEquals(EMERALD, facts.input().id());
        assertEquals(1, facts.input().count());
        assertEquals(WHEAT, facts.input2().id());
        assertEquals(2, facts.input2().count());
        assertEquals(BREAD, facts.output().id());
        assertEquals(6, facts.output().count());
        assertEquals(3, facts.price());
        assertEquals(0, facts.uses());
        assertEquals(12, facts.maxUses());
        assertEquals(12, facts.stock());
        assertFalse(facts.outOfStock());
        assertEquals(2, facts.demand());
        assertEquals(1, facts.specialPrice());
        assertEquals(0.5F, facts.priceMultiplier(), 0.0F);
        assertTrue(facts.inputsSatisfied());

        JsonObject json = view.toJson();
        assertTrue(json.get("open").getAsBoolean());
        assertEquals("minecraft:merchant", json.get("type").getAsString());
        assertEquals("Farmer", json.get("title").getAsString());
        assertEquals(0, json.get("selected").getAsInt());
        assertEquals(BREAD, json.getAsJsonObject("result").get("id").getAsString());
        assertEquals("minecraft:dirt", json.getAsJsonObject("cursor").get("id").getAsString());
        assertTrue(json.get("reason").isJsonNull());
        JsonArray offers = json.getAsJsonArray("offers");
        assertEquals(1, offers.size());
        JsonObject first = offers.get(0).getAsJsonObject();
        assertEquals(EMERALD, first.getAsJsonObject("input").get("id").getAsString());
        assertEquals(WHEAT, first.getAsJsonObject("input2").get("id").getAsString());
        assertEquals(BREAD, first.getAsJsonObject("output").get("id").getAsString());
        assertEquals(3, first.get("price").getAsInt());
        assertEquals(0, first.get("uses").getAsInt());
        assertEquals(12, first.get("max_uses").getAsInt());
        assertEquals(12, first.get("stock").getAsInt());
        assertFalse(first.get("out_of_stock").getAsBoolean());
        assertEquals(2, first.get("demand").getAsInt());
        assertEquals(1, first.get("special_price").getAsInt());
        assertTrue(first.get("inputs_satisfied").getAsBoolean());
    }

    @Test
    void emptyOfferListIsAnOpenMerchantView() throws Exception {
        TestMerchantBody body = new TestMerchantBody();
        body.menuOpen = true;
        TradeView view = TradeView.from(body.merchant(), body.target, null, null);

        assertTrue(view.open());
        assertTrue(view.offers().isEmpty());
        assertNull(view.selected());
        assertNull(view.result().id());
        assertEquals(0, view.result().count());
        assertEquals("minecraft:merchant", view.type());
        JsonObject json = view.toJson();
        assertEquals(0, json.getAsJsonArray("offers").size());
        assertTrue(json.get("selected").isJsonNull());
        assertTrue(json.getAsJsonObject("result").get("id").isJsonNull());
    }

    @Test
    void wanderingTraderViewHasNoProfession() throws Exception {
        TestMerchantBody body = new TestMerchantBody().addOffer(EMERALD, 1, BREAD, 6, 12);
        body.menuOpen = true;
        MerchantTarget trader = new MerchantTarget(
                7, "minecraft:wandering_trader", null, 0.0, 64.0, 0.0, 2.0);
        TradeView view = TradeView.from(body.merchant(), trader, null, null);

        assertTrue(view.open());
        assertEquals(7, view.entityId());
        assertEquals("minecraft:wandering_trader", view.entityType());
        assertNull(view.profession());
    }

    @Test
    void singleInputOfferSerializesNullSecondCost() {
        MerchantOfferFacts facts = new MerchantOfferFacts(
                0,
                new ItemDetail(EMERALD, 2, 64, null, null),
                null,
                new ItemDetail(BREAD, 4, 64, null, null),
                2,
                1,
                8,
                7,
                false,
                0,
                0,
                0.0F,
                1,
                true);
        JsonObject json = facts.toJson();
        assertTrue(json.get("input2").isJsonNull());
        assertEquals(2, json.getAsJsonObject("input").get("count").getAsInt());
        assertEquals(4, json.getAsJsonObject("output").get("count").getAsInt());
        assertEquals(2, json.get("price").getAsInt());
        assertEquals(7, json.get("stock").getAsInt());
        assertEquals(8, json.get("max_uses").getAsInt());
        assertTrue(json.get("inputs_satisfied").getAsBoolean());
    }
}
