package dev.silian.client.debug;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.util.List;
import org.junit.jupiter.api.Test;

final class DebugEventTrackerTest {

    private static DebugFrame frame(
            DebugFrame.Nav nav, DebugFrame.Combat combat, DebugFrame.BlockOp blockOp) {
        return new DebugFrame(null, null, nav, combat, blockOp, null);
    }

    private static DebugFrame.Nav nav(String state, int replans, String error, String blocked) {
        return new DebugFrame.Nav(state, "v2", 2, 4.0, replans, 3L, blocked, error, null);
    }

    private static DebugFrame.Nav nav(
            String state, int replans, String error, String blocked, DebugFrame.BlockOp blockOp) {
        return new DebugFrame.Nav(state, "v2", 2, 4.0, replans, 3L, blocked, error, blockOp);
    }

    private static DebugFrame.Combat combat(String state, String stopReason) {
        return new DebugFrame.Combat(
                state, "pve", "minecraft:zombie", 1, 0, 20.0, false, "sword", stopReason, null,
                "melee", "pure_melee");
    }

    @Test
    void baselineFrameEmitsNothing() {
        DebugEventTracker tracker = new DebugEventTracker();
        assertTrue(tracker.onFrame(frame(nav("idle", 0, null, null), combat("idle", null), null)).isEmpty());
    }

    @Test
    void navigationStateChangeEmitsOneNavEvent() {
        DebugEventTracker tracker = new DebugEventTracker();
        tracker.onFrame(frame(nav("idle", 0, null, null), null, null));
        List<DebugEventTracker.Event> events =
                tracker.onFrame(frame(nav("navigating", 0, null, null), null, null));
        assertEquals(1, events.size());
        assertEquals("nav", events.get(0).type());
        assertEquals("navigating", events.get(0).fields().get("state").getAsString());
        assertEquals("idle", events.get(0).fields().get("previous_state").getAsString());
    }

    @Test
    void replanCounterIncreaseEmitsErrorReasonReplan() {
        DebugEventTracker tracker = new DebugEventTracker();
        tracker.onFrame(frame(nav("navigating", 0, null, null), null, null));
        List<DebugEventTracker.Event> events =
                tracker.onFrame(frame(nav("navigating", 2, null, null), null, null));
        assertEquals(1, events.size());
        assertEquals("error", events.get(0).type());
        assertEquals("replan", events.get(0).fields().get("reason").getAsString());
        assertEquals(2, events.get(0).fields().get("replans").getAsInt());
    }

    @Test
    void errorStatesAndBlockedReasonsAreEmittedOnce() {
        DebugEventTracker tracker = new DebugEventTracker();
        tracker.onFrame(frame(nav("navigating", 0, null, null), null, null));
        List<DebugEventTracker.Event> first =
                tracker.onFrame(frame(nav("stuck", 0, "step_too_high", null), null, null));
        assertTrue(first.stream().anyMatch(event -> "nav".equals(event.type())));
        assertTrue(first.stream().anyMatch(event ->
                "error".equals(event.type()) && "step_too_high".equals(event.fields().get("reason").getAsString())));
        assertTrue(first.stream().anyMatch(event ->
                "error".equals(event.type()) && "stuck".equals(event.fields().get("reason").getAsString())));
        // Repeated identical state does not duplicate the events.
        assertTrue(tracker.onFrame(frame(nav("stuck", 0, "step_too_high", null), null, null)).isEmpty());
    }

    @Test
    void blockOpFailureEmitsBlockOpAndErrorWithStableToken() {
        DebugEventTracker tracker = new DebugEventTracker();
        tracker.onFrame(frame(nav("navigating", 0, null, null), null, null));
        DebugFrame.BlockOp failing =
                new DebugFrame.BlockOp("mine", "needs_replan", "block_op_timeout", 4, 10, 64, 10);
        List<DebugEventTracker.Event> events =
                tracker.onFrame(frame(nav("navigating", 0, null, null, failing), null, null));
        assertTrue(events.stream().anyMatch(event -> "block_op".equals(event.type())));
        assertTrue(events.stream().anyMatch(event ->
                "error".equals(event.type())
                        && "block_op_timeout".equals(event.fields().get("reason").getAsString())));
    }

    @Test
    void combatTransitionAndTargetLostAreReported() {
        DebugEventTracker tracker = new DebugEventTracker();
        tracker.onFrame(frame(null, combat("fighting", null), null));
        List<DebugEventTracker.Event> events =
                tracker.onFrame(frame(null, combat("failed", "target_lost"), null));
        assertTrue(events.stream().anyMatch(event -> "combat".equals(event.type())));
        assertTrue(events.stream().anyMatch(event ->
                "error".equals(event.type())
                        && "target_lost".equals(event.fields().get("reason").getAsString())));
    }

    @Test
    void eventFieldsAreJsonObjects() {
        DebugEventTracker tracker = new DebugEventTracker();
        JsonObject notUsed = new JsonObject();
        tracker.onFrame(frame(nav("idle", 0, null, null), null, null));
        assertTrue(notUsed.isEmpty());
        List<DebugEventTracker.Event> events =
                tracker.onFrame(frame(nav("arrived", 0, null, null), null, null));
        assertEquals("arrived", events.get(0).fields().get("state").getAsString());
    }
}
