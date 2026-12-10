package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class NotifyDeliveryTest {
    @Test
    void singleplayerAlwaysUsesChatEvenWithTarget() {
        NotifyDelivery.Plan withTarget = NotifyDelivery.plan(true, "hello", "OwnerName");
        assertEquals(NotifyResult.Delivery.CHAT, withTarget.delivery());
        assertNull(withTarget.command());

        NotifyDelivery.Plan withoutTarget = NotifyDelivery.plan(true, "hello", null);
        assertEquals(NotifyResult.Delivery.CHAT, withoutTarget.delivery());
        assertNull(withoutTarget.command());
    }

    @Test
    void multiplayerTargetUsesOnlyFixedPrivateMessageCommand() {
        NotifyDelivery.Plan plan = NotifyDelivery.plan(false, "exploring north", "Owner_1");
        assertEquals(NotifyResult.Delivery.PRIVATE, plan.delivery());
        assertEquals("msg Owner_1 exploring north", plan.command());
        assertTrue(plan.command().startsWith("msg "));
        assertNull(NotifyDelivery.plan(false, "exploring north", null).command());
    }

    @Test
    void multiplayerWithoutTargetFallsBackToActionBar() {
        NotifyDelivery.Plan plan = NotifyDelivery.plan(false, "exploring north", null);
        assertEquals(NotifyResult.Delivery.ACTION_BAR, plan.delivery());
        assertNull(plan.command());

        NotifyDelivery.Plan blankTarget = NotifyDelivery.plan(false, "exploring north", " ");
        assertEquals(NotifyResult.Delivery.ACTION_BAR, blankTarget.delivery());
        assertNull(blankTarget.command());
    }

    @Test
    void wireNamesMatchRpcContract() {
        assertEquals("chat", NotifyResult.Delivery.CHAT.wireName());
        assertEquals("private", NotifyResult.Delivery.PRIVATE.wireName());
        assertEquals("action_bar", NotifyResult.Delivery.ACTION_BAR.wireName());
    }
}
