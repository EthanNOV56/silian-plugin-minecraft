package dev.silian.client;

import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Thread-safe L2 v2 event push bus emitting typed JSON envelopes with strictly
 * monotonic {@code seq} numbers starting at 1.
 *
 * <p>Callers on the Minecraft client tick thread never block: frames are
 * serialized once and handed to the non-blocking active WebSocket session
 * consumer (Netty channel {@code writeAndFlush}) plus any registered listeners.
 */
public final class EventPushBus {
    public static final int PROTOCOL_VERSION = 2;

    public static final String TOPIC_ACTION_PROGRESS = "action.progress";
    public static final String TOPIC_ACTION_FINISHED = "action.finished";
    public static final String TOPIC_GAME_CHAT = "game.chat";
    public static final String TOPIC_GAME_DAMAGE = "game.damage";
    public static final String TOPIC_GAME_DEATH = "game.death";
    public static final String TOPIC_GAME_WORLD_STATE = "game.world_state";
    public static final String TOPIC_GAME_COMBAT = "game.combat";

    private final AtomicLong sequence = new AtomicLong(0L);
    private final LongSupplier clock;
    private final AtomicReference<Consumer<String>> activeSession = new AtomicReference<>();
    private final CopyOnWriteArrayList<Consumer<JsonObject>> listeners = new CopyOnWriteArrayList<>();

    public EventPushBus() {
        this(System::currentTimeMillis);
    }

    public EventPushBus(LongSupplier clock) {
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** Binds the active WebSocket frame consumer, replacing any prior consumer. */
    public void setActiveSession(Consumer<String> sessionConsumer) {
        activeSession.set(sessionConsumer);
    }

    /** Unbinds the active WebSocket consumer only if it matches {@code expected}. */
    public void clearActiveSession(Consumer<String> expected) {
        activeSession.compareAndSet(expected, null);
    }

    /** Registers an optional listener (for tests or local observers). */
    public void addListener(Consumer<JsonObject> listener) {
        if (listener != null) {
            listeners.add(listener);
        }
    }

    public void removeListener(Consumer<JsonObject> listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    public long currentSequence() {
        return sequence.get();
    }

    /** Emits a v2 event frame for {@code topic} with {@code data}. */
    public JsonObject emit(String topic, JsonObject data) {
        Objects.requireNonNull(topic, "topic");
        JsonObject frame = new JsonObject();
        frame.addProperty("v", PROTOCOL_VERSION);
        frame.addProperty("kind", "event");
        frame.addProperty("seq", sequence.incrementAndGet());
        frame.addProperty("ts_ms", clock.getAsLong());
        frame.addProperty("topic", topic);
        frame.add("data", data == null ? new JsonObject() : data);

        Consumer<String> session = activeSession.get();
        if (session != null) {
            String encoded = JsonSupport.toJson(frame);
            try {
                session.accept(encoded);
            } catch (Throwable ignored) {
                // Never propagate transport failures onto the Minecraft tick thread.
            }
        }
        for (Consumer<JsonObject> listener : listeners) {
            try {
                listener.accept(frame.deepCopy());
            } catch (Throwable ignored) {
                // Keep observers isolated from the publisher.
            }
        }
        return frame;
    }

    public JsonObject emitActionProgress(
            String actionId, String action, String state, Double progress, String detail) {
        JsonObject data = new JsonObject();
        data.addProperty("action_id", actionId);
        data.addProperty("action", action);
        data.addProperty("state", state);
        if (progress != null) {
            data.addProperty("progress", progress);
        }
        if (detail != null) {
            data.addProperty("detail", detail);
        }
        return emit(TOPIC_ACTION_PROGRESS, data);
    }

    public JsonObject emitActionFinished(
            String actionId, String action, String status, String reason, JsonObject summary) {
        JsonObject data = new JsonObject();
        data.addProperty("action_id", actionId);
        data.addProperty("action", action);
        data.addProperty("status", status);
        if (reason == null) {
            data.add("reason", JsonNull.INSTANCE);
        } else {
            data.addProperty("reason", reason);
        }
        data.add("summary", summary == null ? new JsonObject() : summary);
        return emit(TOPIC_ACTION_FINISHED, data);
    }

    public JsonObject emitGameChat(String sender, String message, boolean isSystem) {
        JsonObject data = new JsonObject();
        if (sender == null) {
            data.add("sender", JsonNull.INSTANCE);
        } else {
            data.addProperty("sender", sender);
        }
        data.addProperty("message", message == null ? "" : message);
        data.addProperty("is_system", isSystem);
        return emit(TOPIC_GAME_CHAT, data);
    }

    public JsonObject emitGameDamage(
            String source, float health, float maxHealth, boolean fromPlayer, String attacker) {
        JsonObject data = new JsonObject();
        data.addProperty("source", source == null ? "unknown" : source);
        data.addProperty("health", health);
        data.addProperty("max_health", maxHealth);
        data.addProperty("from_player", fromPlayer);
        if (attacker == null) {
            data.add("attacker", JsonNull.INSTANCE);
        } else {
            data.addProperty("attacker", attacker);
        }
        return emit(TOPIC_GAME_DAMAGE, data);
    }

    public JsonObject emitGameDeath(String reason, boolean killedByPlayer, String killer) {
        JsonObject data = new JsonObject();
        data.addProperty("reason", reason == null ? "died" : reason);
        data.addProperty("killed_by_player", killedByPlayer);
        if (killer == null) {
            data.add("killer", JsonNull.INSTANCE);
        } else {
            data.addProperty("killer", killer);
        }
        return emit(TOPIC_GAME_DEATH, data);
    }

    public JsonObject emitGameWorldState(
            String state, String dimension, Long timeOfDay, String dayPhase, boolean playerPresent) {
        JsonObject data = new JsonObject();
        data.addProperty("state", state);
        if (dimension == null) {
            data.add("dimension", JsonNull.INSTANCE);
        } else {
            data.addProperty("dimension", dimension);
        }
        if (timeOfDay == null) {
            data.add("time_of_day", JsonNull.INSTANCE);
        } else {
            data.addProperty("time_of_day", timeOfDay);
        }
        if (dayPhase == null) {
            data.add("day_phase", JsonNull.INSTANCE);
        } else {
            data.addProperty("day_phase", dayPhase);
        }
        data.addProperty("player_present", playerPresent);
        return emit(TOPIC_GAME_WORLD_STATE, data);
    }

    public JsonObject emitGameCombat(String state, String hostileType, String revengeTarget) {
        JsonObject data = new JsonObject();
        data.addProperty("state", state == null ? "idle" : state);
        if (hostileType == null) {
            data.add("hostile_type", JsonNull.INSTANCE);
        } else {
            data.addProperty("hostile_type", hostileType);
        }
        if (revengeTarget == null) {
            data.add("revenge_target", JsonNull.INSTANCE);
        } else {
            data.addProperty("revenge_target", revengeTarget);
        }
        return emit(TOPIC_GAME_COMBAT, data);
    }

    /** Maps Minecraft 24000-tick day time into a coarse day phase label. */
    public static String dayPhaseFor(long dayTime) {
        long mod = Math.floorMod(dayTime, 24_000L);
        if (mod < 12_000L) {
            return "day";
        }
        if (mod < 13_000L) {
            return "dusk";
        }
        if (mod < 23_000L) {
            return "night";
        }
        return "dawn";
    }
}
