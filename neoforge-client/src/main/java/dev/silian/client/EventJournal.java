package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public final class EventJournal {
    public static final int DEFAULT_CAPACITY = 256;
    private static final int DEDUPE_CAPACITY = 64;

    private final int capacity;
    private final Deque<ChatEvent> events = new ArrayDeque<>();
    private final Set<Object> recentSources = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Deque<Object> sourceOrder = new ArrayDeque<>();
    private long nextCursor = 1;
    private long droppedCount;

    public EventJournal() {
        this(DEFAULT_CAPACITY);
    }

    public EventJournal(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
    }

    public synchronized Optional<ChatEvent> offer(
            Object source,
            String type,
            String senderName,
            UUID senderUuid,
            String message,
            String server,
            String dimension,
            boolean self) {
        return offer(source, type, senderName, senderUuid, message, server, dimension, self, null);
    }

    /**
     * Same bounded/deduped queue with the additive {@code reason} field used by
     * control events such as {@code client_stopping}. Chat/combat events pass
     * null and serialize exactly the legacy shape.
     */
    public synchronized Optional<ChatEvent> offer(
            Object source,
            String type,
            String senderName,
            UUID senderUuid,
            String message,
            String server,
            String dimension,
            boolean self,
            String reason) {
        if (source == null || type == null || message == null) {
            throw new IllegalArgumentException("source, type and message are required");
        }
        if (recentSources.contains(source)) {
            return Optional.empty();
        }
        recentSources.add(source);
        sourceOrder.addLast(source);
        if (sourceOrder.size() > DEDUPE_CAPACITY) {
            recentSources.remove(sourceOrder.removeFirst());
        }

        boolean system = "inbound_system".equals(type);
        boolean outboundSelf = "outbound_self".equals(type);
        ChatEvent event = new ChatEvent(
                nextCursor++,
                UUID.randomUUID().toString(),
                type,
                senderName,
                system ? null : senderUuid,
                message,
                server,
                dimension,
                Instant.now().toString(),
                outboundSelf || (!system && self),
                reason);
        events.addLast(event);
        while (events.size() > capacity) {
            events.removeFirst();
            droppedCount++;
        }
        return Optional.of(event);
    }

    public synchronized Page poll(long cursor, int limit) {
        if (cursor < 0) {
            throw new IllegalArgumentException("cursor must be non-negative");
        }
        if (limit < 1 || limit > 100) {
            throw new IllegalArgumentException("limit must be between 1 and 100");
        }
        List<ChatEvent> selected = new ArrayList<>();
        for (ChatEvent event : events) {
            if (event.cursor() >= cursor) {
                selected.add(event);
                if (selected.size() == limit) {
                    break;
                }
            }
        }
        long responseNext = selected.isEmpty() ? cursor : selected.getLast().cursor() + 1;
        long oldest = events.isEmpty() ? nextCursor : events.getFirst().cursor();
        return new Page(selected, responseNext, oldest, droppedCount);
    }

    public synchronized void reset() {
        events.clear();
        recentSources.clear();
        sourceOrder.clear();
        droppedCount = 0;
    }

    public synchronized long droppedCount() {
        return droppedCount;
    }

    public record Page(List<ChatEvent> events, long nextCursor, long oldestCursor, long droppedCount) {
        public JsonObject toJson() {
            JsonObject json = new JsonObject();
            JsonArray eventArray = new JsonArray();
            for (ChatEvent event : events) {
                eventArray.add(event.toJson());
            }
            json.add("events", eventArray);
            json.addProperty("next_cursor", nextCursor);
            json.addProperty("oldest_cursor", oldestCursor);
            json.addProperty("dropped_count", droppedCount);
            return json;
        }
    }
}
