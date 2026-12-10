package dev.silian.client.debug;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Pure status-transition tracker for the debug event stream.
 *
 * <p>Frames are sampled every client tick, but an event is only emitted when an
 * observed status value actually changes. The very first observation of a
 * stream establishes a baseline silently so a session does not start with a
 * burst of synthetic transitions. Error tokens are emitted exactly once per
 * distinct token:
 *
 * <ul>
 *   <li>navigation {@code state} changes to {@code no_path}, {@code stuck},
 *       {@code off_path} or {@code target_lost};</li>
 *   <li>the navigation replan counter increases ({@code reason="replan"});</li>
 *   <li>a non-empty navigation {@code error}/{@code blocked_reason} appears;</li>
 *   <li>a block operation reaches a failure with a stable reason such as
 *       {@code block_op_rejected} or {@code block_op_timeout};</li>
 *   <li>combat {@code stop_reason} contains {@code target_lost}.</li>
 * </ul>
 */
final class DebugEventTracker {
    static final Set<String> NAV_ERROR_STATES =
            Set.of("no_path", "stuck", "off_path", "target_lost");

    private String navState;
    private Integer navReplans;
    private String navErrorToken;
    private String blockOpState;
    private String blockOpReason;
    private String combatState;
    private String combatStopReason;
    private String combatErrorToken;
    private boolean baseline;

    /** One event: {@code type} is the events.jsonl {@code type} field. */
    record Event(String type, JsonObject fields) {}

    List<Event> onFrame(DebugFrame frame) {
        Objects.requireNonNull(frame, "frame");
        List<Event> events = new ArrayList<>(2);
        DebugFrame.Nav nav = frame.nav();
        if (nav != null) {
            if (!baseline) {
                navState = nav.state();
                navReplans = nav.replans();
                navErrorToken = firstErrorToken(nav);
            } else {
                if (!Objects.equals(navState, nav.state())) {
                    JsonObject fields = new JsonObject();
                    fields.addProperty("state", nav.state());
                    fields.addProperty("previous_state", navState);
                    fields.addProperty("engine", nav.engine());
                    fields.addProperty("error", nav.error());
                    fields.addProperty("blocked_reason", nav.blockedReason());
                    events.add(new Event("nav", fields));
                    navState = nav.state();
                    if (NAV_ERROR_STATES.contains(nav.state())) {
                        JsonObject errorState = new JsonObject();
                        errorState.addProperty("reason", nav.state());
                        errorState.addProperty("state", nav.state());
                        events.add(new Event("error", errorState));
                    }
                }
                if (navReplans != null && nav.replans() > navReplans) {
                    JsonObject fields = new JsonObject();
                    fields.addProperty("reason", "replan");
                    fields.addProperty("replans", nav.replans());
                    fields.addProperty("engine", nav.engine());
                    events.add(new Event("error", fields));
                }
                navReplans = nav.replans();
                String token = firstErrorToken(nav);
                if (token != null && !token.equals(navErrorToken)) {
                    JsonObject fields = new JsonObject();
                    fields.addProperty("reason", token);
                    fields.addProperty("state", nav.state());
                    events.add(new Event("error", fields));
                    navErrorToken = token;
                } else if (token == null) {
                    navErrorToken = null;
                }
            }
            DebugFrame.BlockOp blockOp = nav.blockOp();
            if (blockOp != null) {
                boolean stateChanged = !Objects.equals(blockOpState, blockOp.state())
                        || !Objects.equals(blockOpReason, blockOp.reason());
                if (stateChanged && baseline) {
                    JsonObject fields = new JsonObject();
                    fields.addProperty("kind", blockOp.kind());
                    fields.addProperty("state", blockOp.state());
                    fields.addProperty("reason", blockOp.reason());
                    fields.addProperty("index", blockOp.index());
                    events.add(new Event("block_op", fields));
                    if (isFailure(blockOp.state()) && blockOp.reason() != null && !blockOp.reason().isBlank()) {
                        JsonObject error = new JsonObject();
                        error.addProperty("reason", blockOp.reason());
                        error.addProperty("kind", blockOp.kind());
                        events.add(new Event("error", error));
                    }
                }
                blockOpState = blockOp.state();
                blockOpReason = blockOp.reason();
            }
        }
        DebugFrame.Combat combat = frame.combat();
        if (combat != null) {
            if (!baseline) {
                combatState = combat.state();
                combatStopReason = combat.stopReason();
                combatErrorToken = firstErrorToken(combat.stopReason(), combat.error());
            } else {
                if (!Objects.equals(combatState, combat.state())) {
                    JsonObject fields = new JsonObject();
                    fields.addProperty("state", combat.state());
                    fields.addProperty("previous_state", combatState);
                    fields.addProperty("mode", combat.mode());
                    fields.addProperty("style", combat.style());
                    events.add(new Event("combat", fields));
                    combatState = combat.state();
                }
                String token = firstErrorToken(combat.stopReason(), combat.error());
                if (token != null && !token.equals(combatErrorToken)) {
                    JsonObject fields = new JsonObject();
                    fields.addProperty("reason", token);
                    fields.addProperty("state", combat.state());
                    fields.addProperty("stop_reason", combat.stopReason());
                    events.add(new Event("error", fields));
                    combatErrorToken = token;
                } else if (token == null) {
                    combatErrorToken = null;
                }
                combatStopReason = combat.stopReason();
            }
        }
        baseline = true;
        return events;
    }

    private static boolean isFailure(String state) {
        return "needs_replan".equals(state) || "failed".equals(state) || "timeout".equals(state);
    }

    private static String firstErrorToken(DebugFrame.Nav nav) {
        if (nav.blockedReason() != null && !nav.blockedReason().isBlank()) {
            return nav.blockedReason();
        }
        String error = nav.error();
        if (error == null || error.isBlank()) {
            return null;
        }
        int separator = error.indexOf(':');
        return separator < 0 ? error : error.substring(0, separator);
    }

    private static String firstErrorToken(String stopReason, String error) {
        if (stopReason != null && !stopReason.isBlank()) {
            return stopReason;
        }
        if (error == null || error.isBlank()) {
            return null;
        }
        int separator = error.indexOf(':');
        return separator < 0 ? error : error.substring(0, separator);
    }
}
