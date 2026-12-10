package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class EventJournalTest {
    @Test
    void dedupesEventObjectsWithoutDroppingRepeatedTextAndEnforcesIdentity() {
        EventJournal journal = new EventJournal();
        UUID playerUuid = UUID.randomUUID();
        Object firstSource = new Object();
        Optional<ChatEvent> first = journal.offer(
                firstSource, "inbound_player_chat", "player", playerUuid, "same text", "server", "dimension", false);
        assertTrue(first.isPresent());
        assertEquals(1L, first.orElseThrow().cursor());
        assertTrue(journal.offer(
                        firstSource, "inbound_player_chat", "player", playerUuid, "same text", "server", "dimension", false)
                .isEmpty());

        Optional<ChatEvent> repeatedText = journal.offer(
                new Object(), "inbound_player_chat", "player", playerUuid, "same text", "server", "dimension", false);
        assertTrue(repeatedText.isPresent());
        assertEquals(2L, repeatedText.orElseThrow().cursor());

        ChatEvent system = journal.offer(
                        new Object(), "inbound_system", "system", playerUuid, "system text", "server", "dimension", true)
                .orElseThrow();
        assertNull(system.senderUuid());
        assertFalse(system.self());

        ChatEvent self = journal.offer(
                        new Object(), "outbound_self", "me", playerUuid, "self text", "server", "dimension", false)
                .orElseThrow();
        assertEquals(playerUuid, self.senderUuid());
        assertTrue(self.self());

        EventJournal.Page page = journal.poll(0, 100);
        assertEquals(4, page.events().size());
        assertEquals(5L, page.nextCursor());
        assertEquals(1L, page.oldestCursor());
        assertEquals(0L, page.droppedCount());
        assertEquals(1L, page.events().get(0).cursor());
        assertEquals(2L, page.events().get(1).cursor());
        assertEquals(3L, page.events().get(2).cursor());
        assertEquals(4L, page.events().get(3).cursor());
    }

    @Test
    void cursorPaginationOverflowAndReconnectResetAreExplicit() {
        EventJournal journal = new EventJournal(2);
        for (int index = 1; index <= 4; index++) {
            journal.offer(new Object(), "inbound_player_chat", "player", UUID.randomUUID(), "message " + index,
                    "server", "dimension", false);
        }
        EventJournal.Page page = journal.poll(0, 100);
        assertEquals(2, page.events().size());
        assertEquals(3L, page.events().get(0).cursor());
        assertEquals(4L, page.events().get(1).cursor());
        assertEquals(5L, page.nextCursor());
        assertEquals(3L, page.oldestCursor());
        assertEquals(2L, page.droppedCount());

        EventJournal.Page firstPage = journal.poll(2, 1);
        assertEquals(3L, firstPage.events().get(0).cursor());
        assertEquals(4L, firstPage.nextCursor());
        EventJournal.Page secondPage = journal.poll(firstPage.nextCursor(), 1);
        assertEquals(4L, secondPage.events().get(0).cursor());
        assertEquals(5L, secondPage.nextCursor());
        assertTrue(journal.poll(5, 1).events().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> journal.poll(0, 0));
        assertThrows(IllegalArgumentException.class, () -> journal.poll(-1, 1));

        journal.reset();
        EventJournal.Page resetPage = journal.poll(0, 100);
        assertTrue(resetPage.events().isEmpty());
        assertEquals(0L, resetPage.droppedCount());
        assertEquals(5L, resetPage.oldestCursor());
        ChatEvent afterReset = journal.offer(
                        new Object(), "inbound_player_chat", "player", UUID.randomUUID(), "new connection", "server2",
                        "dimension2", false)
                .orElseThrow();
        assertEquals(5L, afterReset.cursor());
        assertEquals("server2", afterReset.server());
        assertEquals("dimension2", afterReset.dimension());
        assertEquals(5L, journal.poll(0, 100).oldestCursor());
    }


    @Test
    void clientStoppingEventCarriesReasonAndNoCoordinates() {
        EventJournal journal = new EventJournal();
        ChatEvent stopping =
                ClientEvents.stopping(journal, ClientEvents.REASON_DISCONNECT).orElseThrow();

        assertEquals("client_stopping", stopping.type());
        assertEquals("disconnect", stopping.reason());
        assertNull(stopping.senderName());
        assertNull(stopping.senderUuid());
        assertFalse(stopping.self());
        assertNotNull(UUID.fromString(stopping.eventId()));
        assertFalse(stopping.message().contains("x="));
        JsonObject json = stopping.toJson();
        assertEquals("disconnect", json.get("reason").getAsString());
        assertFalse(json.has("x"));
        assertFalse(json.has("y"));
        assertFalse(json.has("z"));
        assertFalse(json.has("sender_uuid") && !json.get("sender_uuid").isJsonNull());
        EventJournal.Page page = journal.poll(0, 100);
        assertEquals(1, page.events().size());
        assertEquals(2L, page.nextCursor());
    }

    @Test
    void stoppingReasonsAreTheFrozenLifecycleSet() {
        assertEquals("disconnect", ClientEvents.REASON_DISCONNECT);
        assertEquals("shutdown", ClientEvents.REASON_SHUTDOWN);
        EventJournal journal = new EventJournal();
        ChatEvent disconnect =
                ClientEvents.stopping(journal, ClientEvents.REASON_DISCONNECT).orElseThrow();
        ChatEvent shutdown =
                ClientEvents.stopping(journal, ClientEvents.REASON_SHUTDOWN).orElseThrow();
        assertEquals("disconnect", disconnect.reason());
        assertEquals("shutdown", shutdown.reason());
        // /v1/stop never closes the RPC server and must not publish a
        // lifecycle event; unknown (old rpc_stop) reasons are ignored.
        assertTrue(ClientEvents.stopping(journal, "rpc_stop").isEmpty());
        assertEquals(3L, journal.poll(0, 100).nextCursor());
    }

    @Test
    void combatAutoRetaliatePublishesOncePerDuelTokenWithoutCoordinates() {
        EventJournal journal = new EventJournal();
        Object duelToken = new Object();
        UUID attacker = UUID.randomUUID();
        assertTrue(CombatEvents.autoRetaliate(journal, duelToken, "Steve", attacker).isPresent());
        assertTrue(CombatEvents.autoRetaliate(journal, duelToken, "Steve", attacker).isEmpty());

        EventJournal.Page page = journal.poll(0, 100);
        assertEquals(1, page.events().size());
        ChatEvent event = page.events().get(0);
        assertEquals("combat_auto_retaliate", event.type());
        assertEquals("Steve", event.senderName());
        assertEquals(attacker, event.senderUuid());
        assertFalse(event.self());
        assertNotNull(UUID.fromString(event.eventId()));
        assertTrue(event.message().contains("Steve"));
        JsonObject json = event.toJson();
        assertFalse(json.has("x"));
        assertFalse(json.has("y"));
        assertFalse(json.has("z"));
        assertFalse(json.has("health"));
        assertFalse(json.has("equipment"));
        assertFalse(json.has("position"));
        assertEquals(2L, page.nextCursor());

        Object nextDuel = new Object();
        assertTrue(CombatEvents.autoRetaliate(journal, nextDuel, "Alex", UUID.randomUUID()).isPresent());
        EventJournal.Page after = journal.poll(page.nextCursor(), 100);
        assertEquals(1, after.events().size());
        assertEquals("Alex", after.events().get(0).senderName());
    }
    @Test
    void combatKilledByPlayerPublishesForL0DecisionWithoutAutoStart() {
        EventJournal journal = new EventJournal();
        Object deathToken = new Object();
        UUID killer = UUID.randomUUID();
        assertTrue(CombatEvents.killedByPlayer(journal, deathToken, "Steve", killer).isPresent());
        assertTrue(CombatEvents.killedByPlayer(journal, deathToken, "Steve", killer).isEmpty());

        EventJournal.Page page = journal.poll(0, 100);
        assertEquals(1, page.events().size());
        ChatEvent event = page.events().get(0);
        assertEquals("combat_killed_by_player", event.type());
        assertEquals("Steve", event.senderName());
        assertEquals(killer, event.senderUuid());
        assertFalse(event.self());
        assertTrue(event.message().contains("Killed by Steve"));
        JsonObject json = event.toJson();
        assertFalse(json.has("x"));
        assertFalse(json.has("y"));
        assertFalse(json.has("z"));
        assertFalse(json.has("health"));
        assertFalse(json.has("equipment"));
        assertFalse(json.has("auto_start"));
        assertEquals(2L, page.nextCursor());
    }

    @Test
    void sensitiveMessageAndBindingCodesNeverReachJsonl(@TempDir Path temporaryDirectory) throws Exception {
        String message = "private message and binding codes";
        ClientLogger logger = new ClientLogger(temporaryDirectory, "run-id", "server-version");
        JsonObject details = new JsonObject();
        details.addProperty("event_id", "event-id");
        details.addProperty("type", "inbound_player_chat");
        details.addProperty("sender_uuid", UUID.randomUUID().toString());
        details.addProperty("message_length", message.length());
        details.addProperty("self", false);
        logger.logWithRedactions(
                "INFO",
                "chat_event",
                null,
                "inbound_player_chat",
                "received",
                null,
                null,
                details,
                Set.of(message));
        logger.logWithRedactions(
                "WARN",
                "chat_event",
                null,
                "inbound_player_chat",
                "error",
                null,
                "验证码: 123456 bind=ABCD-1234",
                null,
                Set.of());

        String content = Files.readString(Files.list(temporaryDirectory.resolve("silian-client").resolve("logs"))
                .findFirst()
                .orElseThrow());
        assertFalse(content.contains(message));
        assertFalse(content.contains("123456"));
        assertFalse(content.contains("ABCD-1234"));
        assertFalse(content.contains("private message and binding codes"));
    }
}
