package dev.silian.client;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * In-memory per-player temporary aggro. The first attack fact gets one
 * immediate counter-attack opportunity; a second fact from the same UUID
 * inside the window returns REPEAT (controller duel). Facts closer than
 * {@link #EDGE_COOLDOWN_TICKS} are deduplicated so a multi-tick swing/draw/hurt
 * does not count twice. Entries expire after the configured window.
 */
final class TemporaryAggroTracker {
    static final int EDGE_COOLDOWN_TICKS = 20;
    static final int DEFAULT_WINDOW_TICKS = 1200;
    static final int MAX_ENTRIES = 64;

    enum Decision {
        FIRST,
        REPEAT,
        AIM_ONLY,
        DEDUP,
        EXPIRED
    }

    record Result(Decision decision, int hits) {}

    private record Entry(int firstTick, int lastHitTick, int hits, boolean damaging) {}

    private final Map<UUID, Entry> entries = new LinkedHashMap<>();

    Result observe(UUID uuid, int tick, int windowTicks) {
        return observe(uuid, tick, windowTicks, true);
    }

    Result observe(UUID uuid, int tick, int windowTicks, boolean damaging) {
        if (uuid == null) {
            return new Result(Decision.DEDUP, 0);
        }
        int window = Math.max(1, windowTicks);
        Entry previous = entries.get(uuid);
        if (previous != null && tick < previous.lastHitTick()) {
            // Respawn can restart tickCount. Preserve the UUID entry but rebase
            // its window to the new tick domain.
            entries.put(uuid, new Entry(tick, tick, previous.hits(), previous.damaging()));
            return new Result(Decision.DEDUP, previous.hits());
        }
        boolean expired = previous != null && tick - previous.firstTick() >= window;
        entries.entrySet().removeIf(entry -> tick - entry.getValue().firstTick() >= window);
        if (expired) {
            previous = null;
        } else if (previous != null
                && tick - previous.lastHitTick() < EDGE_COOLDOWN_TICKS) {
            if (!damaging || previous.damaging()) {
                return new Result(Decision.DEDUP, previous.hits());
            }
            // An aim-only first fact followed by a real hit is already the
            // second, damaging fact: duel even inside the generic edge cooldown.
        }
        if (previous == null) {
            if (entries.size() >= MAX_ENTRIES) {
                UUID eldest = entries.keySet().iterator().next();
                entries.remove(eldest);
            }
            entries.put(uuid, new Entry(tick, tick, 1, damaging));
            return new Result(expired ? Decision.EXPIRED : Decision.FIRST, 1);
        }
        int hits = previous.hits() + 1;
        entries.put(uuid, new Entry(previous.firstTick(), tick, hits, previous.damaging() || damaging));
        if (damaging) {
            return new Result(Decision.REPEAT, hits);
        }
        return new Result(Decision.AIM_ONLY, hits);
    }

    static boolean counters(Decision decision) {
        return decision == Decision.FIRST || decision == Decision.EXPIRED;
    }

    static boolean startsDuel(Decision decision) {
        return decision == Decision.REPEAT;
    }

    void clear() {
        entries.clear();
    }

    /** Drops one target after a confirmed kill/cleanup, keeping others. */
    void forget(UUID uuid) {
        if (uuid != null) {
            entries.remove(uuid);
        }
    }

    int size() {
        return entries.size();
    }

    java.util.Set<UUID> uuids() {
        return java.util.Set.copyOf(entries.keySet());
    }
}
