package dev.silian.client;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * L2 single-block place primitive: one active target, one support face and one
 * normal use-item-on click. It never navigates, picks up items or moves items
 * between inventory slots. Preflight safety gates either start the primitive or
 * reject the request with a typed {@link ClientException}; the same terminal
 * reason is recorded in the status so a later status poll sees the refusal.
 * Once started, aim/placement/confirmation failures stay in the status and
 * never throw from {@link #onClientTick()}.
 */
final class PlaceController {
    static final int MAX_BLOCK_ID_LENGTH = 128;
    static final Pattern BLOCK_ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    /** Ticks allowed for the server block update to confirm the requested block. */
    static final int CONFIRM_TIMEOUT_TICKS = 20;

    private final PlaceBody body;
    private final PlaceDiagnostics diagnostics;
    private final Object lock = new Object();

    private volatile PlaceStatus status = PlaceStatus.idle();
    private boolean active;
    private PlaceSpec spec;
    private PlaceSupport support;
    private GatherBlock target;
    private String state = PlaceStatus.IDLE;
    private String face;
    private String error;
    private String stopReason;
    private int progress;
    private int confirmTicks;
    private boolean confirming;

    PlaceController(PlaceBody body) {
        this(body, PlaceDiagnostics.NONE);
    }

    PlaceController(PlaceBody body, PlaceDiagnostics diagnostics) {
        this.body = body;
        this.diagnostics = diagnostics == null ? PlaceDiagnostics.NONE : diagnostics;
    }

    PlaceStatus status() {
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
     * Same interaction reach margin as break: keep the click point inside
     * the real block interaction range.
     */
    static double reachFor(double blockInteractionRange) {
        return Math.max(0.5, blockInteractionRange - 0.25);
    }

    PlaceStatus start(PlaceSpec request) throws ClientException {
        if (request == null || !isValidBlockId(request.block())) {
            throw new ClientException(400, "invalid_block", "block must be a namespace:path block id");
        }
        synchronized (lock) {
            if (active) {
                throw new ClientException(409, "place_busy", "A place operation is already active");
            }
            GatherBlock requestedTarget = new GatherBlock(request.x(), request.y(), request.z());
            NavPlayerState player;
            try {
                player = body.playerState();
            } catch (ClientException exception) {
                recordRejectedLocked(request, exception.code());
                throw exception;
            } catch (Throwable throwable) {
                recordRejectedLocked(request, "place_unavailable");
                throw new ClientException(503, "place_unavailable", "The client could not inspect the target");
            }
            if (player == null) {
                recordRejectedLocked(request, "player_not_ready");
                throw new ClientException(409, "player_not_ready", "Connect and wait for the real LocalPlayer first");
            }
            try {
                String cancellation = body.cancellationReason();
                if (cancellation != null) {
                    throw new ClientException(
                            409, "player_not_ready", "The player cannot place a block: " + cancellation);
                }
                support = preflight(request, requestedTarget, player);
            } catch (ClientException exception) {
                recordRejectedLocked(request, exception.code());
                throw exception;
            } catch (Throwable throwable) {
                recordRejectedLocked(request, "place_unavailable");
                throw new ClientException(503, "place_unavailable", "The client could not inspect the target");
            }
            active = true;
            spec = request;
            target = requestedTarget;
            state = PlaceStatus.PLACING;
            face = support.faceName();
            error = null;
            stopReason = null;
            progress = 0;
            confirmTicks = 0;
            confirming = false;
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
            if (!confirming) {
                aimAndPlaceLocked();
                return;
            }
            try {
                if (spec.block().equals(body.blockIdAt(target))) {
                    active = false;
                    state = PlaceStatus.DONE;
                    progress = 100;
                    error = null;
                    stopReason = null;
                    updateStatusLocked(true);
                    return;
                }
            } catch (ClientException exception) {
                finishFailedLocked(exception.code(), "place_rejected");
                updateStatusLocked(true);
                return;
            } catch (Throwable throwable) {
                finishFailedLocked("place_failed", "place_rejected");
                updateStatusLocked(true);
                return;
            }
            confirmTicks++;
            if (confirmTicks >= CONFIRM_TIMEOUT_TICKS) {
                finishFailedLocked("unplaceable", "unplaceable");
                updateStatusLocked(true);
                return;
            }
            state = PlaceStatus.PLACING;
            updateStatusLocked(false);
        }
    }

    /**
     * Stops the current place, if any, and records {@code cancelled}. The
     * method is intentionally terminal even when nothing was active so the stop
     * endpoint always answers with the cancelled state. A click already sent is
     * never undone.
     */
    void cancel(String reason) {
        synchronized (lock) {
            cancelLocked(reason);
            updateStatusLocked(true);
        }
    }

    private void aimAndPlaceLocked() {
        boolean aimed;
        try {
            aimed = body.aim(support);
        } catch (ClientException exception) {
            finishFailedLocked(exception.code(), "place_rejected");
            updateStatusLocked(true);
            return;
        } catch (Throwable throwable) {
            finishFailedLocked("place_failed", "place_rejected");
            updateStatusLocked(true);
            return;
        }
        if (!aimed) {
            state = PlaceStatus.PLACING;
            updateStatusLocked(false);
            return;
        }
        try {
            // The world may have changed while aiming; re-run the position and
            // world gates before sending the single click.
            revalidateLocked();
            body.place(spec.block(), support);
        } catch (ClientException exception) {
            finishFailedLocked(exception.code(), "place_rejected");
            updateStatusLocked(true);
            return;
        } catch (Throwable throwable) {
            finishFailedLocked("place_failed", "place_rejected");
            updateStatusLocked(true);
            return;
        }
        confirming = true;
        confirmTicks = 0;
        progress = 50;
        state = PlaceStatus.PLACING;
        updateStatusLocked(false);
    }

    private void revalidateLocked() throws ClientException {
        if (!body.isLoaded(target) || body.blockIdAt(target) == null) {
            throw new ClientException(400, "invalid_target", "The target block is missing or not loaded");
        }
        if (!body.isReplaceable(target)) {
            throw new ClientException(400, "target_occupied", "The target cell is already occupied");
        }
        GatherBlock above = new GatherBlock(target.x(), target.y() + 1, target.z());
        if (!body.withinWorldBorder(target)
                || !body.withinWorldBorder(above)
                || !body.withinWorldBorder(new GatherBlock(
                        support.baseX(), support.baseY(), support.baseZ()))) {
            throw new ClientException(400, "world_border", "The placement is outside the world border");
        }
        if (body.entityCollision(target) || body.entityCollision(above)) {
            throw new ClientException(
                    400, "entity_collision", "The target cell collides with the player or an entity");
        }
        if (body.hazardNear(target, support)) {
            throw new ClientException(
                    400, "unsafe_hazard", "A neighbouring block is lava, fire, TNT or water");
        }
        double reach = reachFor(body.blockInteractionRange());
        if (!(body.distanceFromEye(support) <= reach)) {
            throw new ClientException(400, "out_of_range", "Move closer to the placement face");
        }
        if (!body.hasLineOfSight(support)) {
            throw new ClientException(400, "not_visible", "The placement face is not visible");
        }
    }

    private PlaceSupport preflight(PlaceSpec request, GatherBlock requestedTarget, NavPlayerState player)
            throws ClientException {
        // Gate 1: the target must be a loaded, replaceable cell.
        if (!body.isLoaded(requestedTarget) || body.blockIdAt(requestedTarget) == null) {
            throw new ClientException(400, "invalid_target", "The target block is missing or not loaded");
        }
        if (!body.isReplaceable(requestedTarget)) {
            throw new ClientException(400, "target_occupied", "The target cell is already occupied");
        }
        GatherBlock requestedAbove = new GatherBlock(
                requestedTarget.x(), requestedTarget.y() + 1, requestedTarget.z());
        if (!body.withinWorldBorder(requestedTarget) || !body.withinWorldBorder(requestedAbove)) {
            throw new ClientException(400, "world_border", "The placement is outside the world border");
        }
        // Gate 2: the expected block id must be placeable and the matching item
        // must already be in the hotbar or offhand (no automatic item moves).
        if (!body.isPlaceableBlock(request.block())) {
            throw new ClientException(400, "invalid_block", "block must be a placeable block id");
        }
        if (!body.itemAvailable(request.block())) {
            throw new ClientException(400, "item_unavailable", "The block item is not in the hotbar or offhand");
        }
        // Gate 3: at least one adjacent support must be able to hold the block.
        List<PlaceSupport> returned = body.supports(requestedTarget, request.block());
        List<PlaceSupport> supports = new ArrayList<>();
        if (returned != null) {
            for (PlaceSupport candidate : returned) {
                if (isConsistent(requestedTarget, candidate)) {
                    supports.add(candidate);
                }
            }
        }
        if (supports.isEmpty()) {
            throw new ClientException(400, "no_support", "No adjacent block can support the requested block");
        }
        List<PlaceSupport> insideBorder = new ArrayList<>(supports.size());
        for (PlaceSupport candidate : supports) {
            if (body.withinWorldBorder(
                    new GatherBlock(candidate.baseX(), candidate.baseY(), candidate.baseZ()))) {
                insideBorder.add(candidate);
            }
        }
        if (insideBorder.isEmpty()) {
            throw new ClientException(400, "world_border", "The placement support is outside the world border");
        }
        supports = insideBorder;
        // Gate 4: neither the target nor the cell above may collide with the
        // player or another entity.
        GatherBlock above = new GatherBlock(requestedTarget.x(), requestedTarget.y() + 1, requestedTarget.z());
        boolean playerFootOrHead = requestedTarget.x() == player.footX()
                && requestedTarget.z() == player.footZ()
                && (requestedTarget.y() == player.footY() || requestedTarget.y() == player.footY() + 1);
        if (playerFootOrHead
                || PlacePlanner.intersectsPlayer(
                        player, requestedTarget.x(), requestedTarget.y(), requestedTarget.z())
                || PlacePlanner.intersectsPlayer(player, above.x(), above.y(), above.z())
                || body.entityCollision(requestedTarget)
                || body.entityCollision(above)) {
            throw new ClientException(400, "entity_collision", "The target cell collides with the player or an entity");
        }
        // Gate 5: lava/fire/TNT/water next to the target or its support is a
        // dangerous placement; water is rejected conservatively as well.
        for (PlaceSupport candidate : supports) {
            if (body.hazardNear(requestedTarget, candidate)) {
                throw new ClientException(400, "unsafe_hazard", "A neighbouring block is lava, fire, TNT or water");
            }
        }
        // Gate 6: prefer the nearest candidate that is both in reach and
        // visible; report the more specific reason when none qualifies.
        double reach = reachFor(body.blockInteractionRange());
        boolean anyInRange = false;
        for (PlaceSupport candidate : supports) {
            if (!(body.distanceFromEye(candidate) <= reach)) {
                continue;
            }
            anyInRange = true;
            if (body.hasLineOfSight(candidate)) {
                return candidate;
            }
        }
        if (anyInRange) {
            throw new ClientException(400, "not_visible", "The placement face is not visible");
        }
        throw new ClientException(400, "out_of_range", "Move closer to the placement face");
    }

    private static boolean isConsistent(GatherBlock target, PlaceSupport candidate) {
        if (candidate == null || candidate.face() == null) {
            return false;
        }
        return candidate.baseX() + candidate.face().getStepX() == candidate.x()
                && candidate.baseY() + candidate.face().getStepY() == candidate.y()
                && candidate.baseZ() + candidate.face().getStepZ() == candidate.z()
                && candidate.x() == target.x()
                && candidate.y() == target.y()
                && candidate.z() == target.z();
    }

    private void recordRejectedLocked(PlaceSpec request, String code) {
        active = false;
        spec = request;
        support = null;
        target = null;
        state = PlaceStatus.FAILED;
        face = null;
        error = code;
        stopReason = code;
        progress = 0;
        confirmTicks = 0;
        confirming = false;
        updateStatusLocked(true);
    }

    private void cancelLocked(String reason) {
        active = false;
        state = PlaceStatus.CANCELLED;
        error = null;
        stopReason = reason == null ? "stop_requested" : reason;
        confirming = false;
    }

    private void finishFailedLocked(String failure, String reason) {
        active = false;
        state = PlaceStatus.FAILED;
        error = failure;
        stopReason = reason == null ? failure : reason;
        confirming = false;
    }

    private void updateStatusLocked(boolean notify) {
        status = new PlaceStatus(
                state,
                spec == null ? null : spec.block(),
                Math.max(0, Math.min(100, progress)),
                face,
                error,
                stopReason);
        if (notify) {
            try {
                diagnostics.status(status);
            } catch (Throwable ignored) {
                // Diagnostics must never affect placing.
            }
        }
    }
}
