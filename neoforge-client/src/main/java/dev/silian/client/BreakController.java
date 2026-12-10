package dev.silian.client;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import net.minecraft.core.Direction;

/**
 * L2 single-block break primitive: one active target, one
 * {@link GatherBreakSession}, no pickup, no navigation and no inventory
 * changes. Preflight safety gates either start the shared session or reject the
 * request with a typed {@link ClientException}; the same terminal reason is
 * recorded in the status so a later status poll sees the refusal. Once the
 * session has started, tool/session failures stay in the status and never throw
 * from {@link #onClientTick()}.
 */
final class BreakController {
    static final int MAX_BLOCK_ID_LENGTH = 128;
    static final Pattern BLOCK_ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");

    private final BreakBody body;
    private final BreakDiagnostics diagnostics;
    private final Object lock = new Object();
    private final GatherBreakSession session;

    private volatile BreakStatus status = BreakStatus.idle();
    private boolean active;
    private BreakSpec spec;
    private String state = BreakStatus.IDLE;
    private String error;
    private String stopReason;
    private String lastTool;
    private String face;
    private String correlationId;
    private int progress;

    BreakController(BreakBody body) {
        this(body, BreakDiagnostics.NONE);
    }

    BreakController(BreakBody body, BreakDiagnostics diagnostics) {
        this.body = body;
        this.diagnostics = diagnostics == null ? BreakDiagnostics.NONE : diagnostics;
        this.session = new GatherBreakSession(body);
    }

    BreakStatus status() {
        return status;
    }

    boolean isActive() {
        synchronized (lock) {
            return active;
        }
    }

    static boolean isValidBlockId(String block) {
        return block != null
                && !block.isBlank()
                && block.length() <= MAX_BLOCK_ID_LENGTH
                && BLOCK_ID.matcher(block).matches();
    }

    /**
     * Keep the controller's precise arrival inside the real block
     * interaction range.
     */
    static double reachFor(double blockInteractionRange) {
        return Math.max(0.5, blockInteractionRange - 0.25);
    }

    BreakStatus start(BreakSpec request) throws ClientException {
        return start(request, null);
    }

    BreakStatus start(BreakSpec request, String correlationId) throws ClientException {
        if (request == null || !isValidBlockId(request.block())) {
            throw new ClientException(400, "invalid_block", "block must be a namespace:path block id");
        }
        synchronized (lock) {
            if (active) {
                throw new ClientException(409, "break_busy", "A break operation is already active");
            }
            this.correlationId = correlationId;
            GatherBlock target = new GatherBlock(request.x(), request.y(), request.z());
            NavPlayerState player;
            try {
                player = body.playerState();
            } catch (ClientException exception) {
                recordRejectedLocked(request, exception.code());
                throw exception;
            } catch (Throwable throwable) {
                recordRejectedLocked(request, "break_unavailable");
                throw new ClientException(503, "break_unavailable", "The client could not inspect the target");
            }
            Direction chosenFace;
            try {
                chosenFace = preflight(request, target, player);
            } catch (ClientException exception) {
                recordRejectedLocked(request, exception.code());
                throw exception;
            } catch (Throwable throwable) {
                recordRejectedLocked(request, "break_unavailable");
                throw new ClientException(503, "break_unavailable", "The client could not inspect the target");
            }
            active = true;
            spec = request;
            state = BreakStatus.BREAKING;
            face = chosenFace.name().toLowerCase(Locale.ROOT);
            error = null;
            stopReason = null;
            lastTool = null;
            progress = 0;
            try {
                session.start(target, chosenFace);
            } catch (ClientException exception) {
                finishFailedLocked(exception.code(), exception.code());
                updateStatusLocked(true);
                return status;
            } catch (Throwable throwable) {
                finishFailedLocked("break_failed", "break_failed");
                updateStatusLocked(true);
                return status;
            }
            GatherTool tool = session.tool();
            if (tool != null) {
                lastTool = tool.display();
            }
            if (session.state() == GatherBreakSession.State.FAILED) {
                String failure = session.error() == null ? "break_failed" : session.error();
                finishFailedLocked(failure, failure);
                updateStatusLocked(true);
                return status;
            }
            updateStatusLocked(true);
            return status;
        }
    }

    void onClientTick() {
        synchronized (lock) {
            if (!active) {
                return;
            }
            String cancellation = body.cancellationReason();
            if (cancellation != null) {
                cancelLocked(cancellation);
                updateStatusLocked(true);
                return;
            }
            String hazard = body.hazardReason();
            if (hazard != null) {
                finishFailedLocked(hazard, hazard);
                updateStatusLocked(true);
                return;
            }
            GatherBreakSession.State sessionState;
            try {
                sessionState = session.tick();
            } catch (ClientException exception) {
                finishFailedLocked(exception.code(), "break_rejected");
                updateStatusLocked(true);
                return;
            } catch (Throwable throwable) {
                finishFailedLocked("break_failed", "break_rejected");
                updateStatusLocked(true);
                return;
            }
            GatherTool tool = session.tool();
            if (tool != null) {
                lastTool = tool.display();
            }
            if (sessionState == GatherBreakSession.State.DONE) {
                progress = 100;
                active = false;
                state = BreakStatus.DONE;
                error = null;
                stopReason = null;
                // The session has already cleared its own crack overlay; clear
                // it now so a later rejected start cannot abort a stale block.
                session.clear();
                updateStatusLocked(true);
                return;
            }
            if (sessionState == GatherBreakSession.State.FAILED) {
                String failure = session.error() == null ? "break_failed" : session.error();
                finishFailedLocked(failure, failure);
                updateStatusLocked(true);
                return;
            }
            state = BreakStatus.BREAKING;
            updateStatusLocked(false);
        }
    }

    /**
     * Stops the current break, if any, and records {@code cancelled}. The
     * method is intentionally terminal even when nothing was active so the
     * stop endpoint always answers with the cancelled state.
     */
    void cancel(String reason) {
        cancel(reason, null);
    }

    void cancel(String reason, String correlationId) {
        synchronized (lock) {
            if (correlationId != null) {
                this.correlationId = correlationId;
            }
            cancelLocked(reason);
            updateStatusLocked(true);
        }
    }

    private Direction preflight(BreakSpec request, GatherBlock target, NavPlayerState player)
            throws ClientException {
        String actual = body.blockIdAt(target);
        if (actual == null || body.isAir(target)) {
            throw new ClientException(400, "invalid_target", "The target block is missing or not loaded");
        }
        if (!request.block().equals(actual)) {
            throw new ClientException(
                    400, "target_mismatch", "The target block is " + actual + ", not " + request.block());
        }
        if (body.destroySpeed(target) < 0.0F) {
            throw new ClientException(400, "unbreakable", "The target block cannot be destroyed");
        }
        if (!(body.distanceFromEye(target) <= reachFor(body.blockInteractionRange()))) {
            throw new ClientException(400, "out_of_range", "Move closer to the target block");
        }
        List<Direction> faces = body.exposedFaces(target);
        if (faces == null || faces.isEmpty()) {
            throw new ClientException(400, "not_exposed", "Every face of the target block is sealed");
        }
        boolean hasCandidate = false;
        for (Direction candidate : faces) {
            if (candidate != null) {
                hasCandidate = true;
                break;
            }
        }
        if (!hasCandidate) {
            throw new ClientException(400, "not_exposed", "Every face of the target block is sealed");
        }
        // Keep the legacy gate order: distance/reach and exposure above, then
        // support/hazard, and only then the line-of-sight gate.
        if (target.x() == player.footX()
                && target.y() == player.footY() - 1
                && target.z() == player.footZ()) {
            throw new ClientException(400, "unsafe_support", "Refusing to break the block under the player");
        }
        if (body.hazardAdjacent(target)) {
            throw new ClientException(400, "unsafe_hazard", "A neighbouring block is lava or fire");
        }
        // Second gate: exposed is not visible. Keep the body's nearest-face
        // order (the Minecraft body sorts by eye-to-face distance) and choose
        // the first face whose outline clip from the current player eye hits
        // the target block. A wall between the player and every exposed face
        // rejects the break instead of allowing x-ray mining.
        for (Direction candidate : faces) {
            if (candidate != null && body.hasLineOfSight(target, candidate)) {
                return candidate;
            }
        }
        throw new ClientException(400, "not_visible", "No exposed face of the target is visible");
    }

    private void recordRejectedLocked(BreakSpec request, String code) {
        session.abort();
        active = false;
        spec = request;
        state = BreakStatus.FAILED;
        face = null;
        error = code;
        stopReason = code;
        lastTool = null;
        progress = 0;
        updateStatusLocked(true);
    }

    private void cancelLocked(String reason) {
        progress = Math.max(progress, session.progressPercent());
        session.abort();
        active = false;
        state = BreakStatus.CANCELLED;
        error = null;
        stopReason = reason == null ? "stop_requested" : reason;
    }

    private void finishFailedLocked(String failure, String reason) {
        progress = Math.max(progress, session.progressPercent());
        session.abort();
        active = false;
        state = BreakStatus.FAILED;
        error = failure;
        stopReason = reason == null ? failure : reason;
    }

    private void updateStatusLocked(boolean notify) {
        GatherTool tool = session.tool();
        if (tool != null) {
            lastTool = tool.display();
        }
        if (session.isActive()) {
            progress = session.progressPercent();
        }
        status = new BreakStatus(
                state,
                spec == null ? null : spec.block(),
                Math.max(0, Math.min(100, progress)),
                lastTool,
                face,
                error,
                stopReason);
        if (notify) {
            try {
                diagnostics.record(correlationId, status);
            } catch (Throwable ignored) {
                // Diagnostics must never affect breaking.
            }
        }
    }
}
