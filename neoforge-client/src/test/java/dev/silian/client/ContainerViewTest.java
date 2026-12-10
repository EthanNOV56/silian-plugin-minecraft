package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import org.junit.jupiter.api.Test;

final class ContainerViewTest {
    @Test
    void closedViewHasStableShape() {
        ContainerView closed = ContainerView.closed();
        assertFalse(closed.open());
        assertNull(closed.containerId());
        assertNull(closed.type());
        assertNull(closed.title());
        assertEquals(0, closed.size());
        assertTrue(closed.slots().isEmpty());
        assertNull(closed.cursor());

        JsonObject json = closed.toJson();
        assertFalse(json.get("open").getAsBoolean());
        assertTrue(json.get("container_id").isJsonNull());
        assertTrue(json.get("type").isJsonNull());
        assertTrue(json.get("title").isJsonNull());
        assertEquals(0, json.getAsJsonArray("slots").size());
        assertTrue(json.get("cursor").isJsonNull());
    }

    @Test
    void openViewReportsBoundariesSlotsAndItemFacts() {
        ContainerSnapshot snapshot = snapshotWithItems();
        ContainerView view = ContainerView.from(snapshot);
        assertTrue(view.open());
        assertEquals(7, view.containerId());
        assertEquals("minecraft:generic_9x3", view.type());
        assertEquals("Chest", view.title());
        assertEquals(63, view.size());
        assertEquals(27, view.containerSlots());
        assertEquals(27, view.inventoryStart());
        assertEquals(63, view.inventoryEnd());
        assertEquals(54, view.hotbarStart());
        assertNull(view.cursor());

        assertEquals("minecraft:iron_pickaxe", view.slots().get(0).item().id());
        assertEquals(1, view.slots().get(0).item().count());
        assertEquals(250, view.slots().get(0).item().durability().max());
        assertEquals(10, view.slots().get(0).item().durability().used());
        assertEquals(240, view.slots().get(0).item().durability().remaining());
        assertEquals(0.96, view.slots().get(0).item().durability().ratio(), 1.0E-9);
        assertTrue(view.slots().get(0).mayPickup());
        assertFalse(view.slots().get(0).craftingResult());

        assertEquals("minecraft:bread", view.slots().get(27).item().id());
        assertEquals(5, view.slots().get(27).item().food().nutrition());
        assertEquals(6.0F, view.slots().get(27).item().food().saturation(), 0.0F);

        JsonObject json = view.toJson();
        assertEquals(7, json.get("container_id").getAsInt());
        assertEquals("Chest", json.get("title").getAsString());
        JsonArray slots = json.getAsJsonArray("slots");
        assertEquals(63, slots.size());
        JsonObject first = slots.get(0).getAsJsonObject();
        assertEquals("container", first.get("kind").getAsString());
        assertEquals(0, first.get("container_index").getAsInt());
        assertFalse(first.get("empty").getAsBoolean());
        assertEquals("minecraft:iron_pickaxe", first.get("id").getAsString());
        assertEquals(1, first.get("max_stack_size").getAsInt());
        assertEquals(250, first.getAsJsonObject("durability").get("max").getAsInt());
        JsonObject emptyContainerSlot = slots.get(1).getAsJsonObject();
        assertTrue(emptyContainerSlot.get("empty").getAsBoolean());
        assertTrue(emptyContainerSlot.get("id").isJsonNull());
        assertTrue(emptyContainerSlot.get("durability").isJsonNull());
        JsonObject foodSlot = slots.get(27).getAsJsonObject();
        assertEquals(5, foodSlot.getAsJsonObject("food").get("nutrition").getAsInt());
        assertFalse(json.has("uuid"));
    }

    @Test
    void cursorStackIsExposedAsASlot() {
        ContainerSnapshot snapshot = snapshotWithItems();
        ContainerSnapshot withCursor = new ContainerSnapshot(
                snapshot.containerId(),
                snapshot.type(),
                snapshot.title(),
                snapshot.slots(),
                new ContainerSlot(
                        -1, "cursor", -1, "minecraft:diamond", 3, 64, 0, 0, false, 0, 0.0F, false, false),
                snapshot.player());
        ContainerView view = ContainerView.from(withCursor);
        assertEquals("minecraft:diamond", view.cursor().item().id());
        assertEquals(3, view.cursor().item().count());
        assertEquals(3, view.toJson()
                .getAsJsonObject("cursor")
                .get("count")
                .getAsInt());
    }

    static ContainerSnapshot snapshotWithItems() {
        java.util.List<ContainerSlot> slots = new java.util.ArrayList<>();
        slots.add(slot(0, "container", 0, "minecraft:iron_pickaxe", 1, 1, 250, 10, false, 0, 0.0F));
        for (int index = 1; index < 27; index++) {
            slots.add(slot(index, "container", index, null, 0, 64, 0, 0, false, 0, 0.0F));
        }
        slots.add(slot(27, "inventory", 9, "minecraft:bread", 5, 64, 0, 0, true, 5, 6.0F));
        for (int menuSlot = 28; menuSlot < 54; menuSlot++) {
            slots.add(slot(menuSlot, "inventory", 9 + (menuSlot - 27), null, 0, 64, 0, 0, false, 0, 0.0F));
        }
        for (int menuSlot = 54; menuSlot < 63; menuSlot++) {
            slots.add(slot(menuSlot, "hotbar", menuSlot - 54, null, 0, 64, 0, 0, false, 0, 0.0F));
        }
        return new ContainerSnapshot(
                7,
                "minecraft:generic_9x3",
                "Chest",
                slots,
                ContainerSlot.empty(-1, "cursor", -1),
                new NavPlayerState(0.5, 64.0, 0.5, 0.0F, 0.0F, true, 0, 64, 0));
    }

    private static ContainerSlot slot(
            int menuSlot,
            String kind,
            int containerIndex,
            String id,
            int count,
            int maxStack,
            int maxDamage,
            int damage,
            boolean edible,
            int nutrition,
            float saturation) {
        return new ContainerSlot(
                menuSlot,
                kind,
                containerIndex,
                id,
                count,
                maxStack,
                maxDamage,
                damage,
                edible,
                nutrition,
                saturation,
                true,
                false);
    }
}
