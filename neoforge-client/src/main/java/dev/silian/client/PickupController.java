package dev.silian.client;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * L2 nearby-drop pickup primitive. In the historical scan mode it never
 * navigates, moves, clicks or touches the inventory: after one player-centred
 * scan it only watches the tracked item entities disappear through vanilla
 * auto-pickup. A drop that is already outside the vanilla pickup box ends the
 * operation as a partial {@code done} with {@code stop_reason=out_of_range}; it
 * is never chased. A bounded timeout ends the same way with
 * {@code pickup_timeout}.
 *
 * <p>With {@link PickupSpec#walk()} the primitive additionally walks to the
 * drop: it asks {@link PickupBody#safeStandsNearDrop} for safe stands (the
 * existing L2 stand planner), starts exact point navigation once, and lets
 * vanilla auto-pickup collect the item when the player reaches the stand. It
 * never decides that a block break must be followed by a pickup; that policy
 * stays with L1/L0. Walking is bounded by {@link #WALK_TIMEOUT_MS}; when no
 * drop has a usable stand the primitive reports a partial {@code done} with
 * {@code stop_reason=unreachable}. When the inventory truly cannot accept any
 * tracked item it fails closed with {@code error=inventory_full}.
 *
 * <p>{@link PickupStatus} only exposes the contract states
 * idle/picking/done/failed/cancelled. "Partial" is therefore a {@code done}
 * with {@code remaining > 0} and a non-null stop reason, not a sixth state.
 */
final class PickupController {
    static final int MAX_FILTER_LENGTH = 128;
    static final Pattern FILTER = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    /** Bound on how long vanilla auto-pickup gets to collect the scanned drops. */
    static final long TIMEOUT_MS = 10_000L;
    /** Larger bound for {@code walk=true}: stand search + bounded navigation. */
    static final long WALK_TIMEOUT_MS = 30_000L;
    /** Per drop, try at most this many planner-approved stands. */
    static final int MAX_STANDS_PER_DROP = 3;
    /** After arrival, give vanilla auto-pickup this many ticks before retrying. */
    static final int ARRIVE_GRACE_TICKS = 10;

    private final PickupBody body;
    private final LongSupplier clock;
    private final PickupDiagnostics diagnostics;
    private final Object lock = new Object();
    private final Set<UUID> tracked = new LinkedHashSet<>();
    private final Set<UUID> walkExhausted = new LinkedHashSet<>();

    private volatile PickupStatus status = PickupStatus.idle();
    private boolean active;
    private PickupSpec spec;
    private String state = PickupStatus.IDLE;
    private String error;
    private String stopReason;
    private int initialTotal;
    private int remaining;
    private int collected;
    private long startedAt;
    private String correlationId;

    /** Walk-mode state. Unused (and untouched) for scan-only requests. */
    private boolean walk;
    private boolean navigating;
    private UUID walkDrop;
    private List<NavPoint> walkStands = List.of();
    private int walkStandIndex;
    private int arriveGrace;

    PickupController(PickupBody body) {
        this(body, System::currentTimeMillis, PickupDiagnostics.NONE);
    }

    PickupController(PickupBody body, LongSupplier clock) {
        this(body, clock, PickupDiagnostics.NONE);
    }

    PickupController(PickupBody body, LongSupplier clock, PickupDiagnostics diagnostics) {
        this.body = body;
        this.clock = clock == null ? System::currentTimeMillis : clock;
        this.diagnostics = diagnostics == null ? PickupDiagnostics.NONE : diagnostics;
    }

    PickupStatus status() {
        return status;
    }

    boolean isActive() {
        synchronized (lock) {
            return active;
        }
    }

    /** Null is a valid wildcard filter; otherwise a lowercase namespace:path item id. */
    static boolean isValidFilter(String filter) {
        return filter == null
                || (!filter.isBlank()
                        && filter.length() <= MAX_FILTER_LENGTH
                        && FILTER.matcher(filter).matches());
    }

    static boolean isValidRadius(double radius) {
        return Double.isFinite(radius)
                && radius >= PickupSpec.MIN_RADIUS
                && radius <= PickupSpec.MAX_RADIUS;
    }

    PickupStatus start(PickupSpec request) throws ClientException {
        return start(request, null);
    }

    PickupStatus start(PickupSpec request, String correlationId) throws ClientException {
        if (request == null) {
            throw new ClientException(400, "invalid_fields", "A pickup request is required");
        }
        if (!isValidFilter(request.filter())) {
            throw new ClientException(400, "invalid_filter", "filter must be a namespace:path item id");
        }
        if (!isValidRadius(request.radius())) {
            throw new ClientException(400, "invalid_radius", "radius must be between 1.0 and 6.0");
        }
        synchronized (lock) {
            if (active) {
                throw new ClientException(409, "pickup_busy", "A pickup operation is already active");
            }
            this.correlationId = correlationId;
            NavPlayerState player;
            try {
                player = body.playerState();
            } catch (ClientException exception) {
                recordRejectedLocked(request, exception.code());
                throw exception;
            } catch (Throwable throwable) {
                recordRejectedLocked(request, "pickup_unavailable");
                throw new ClientException(503, "pickup_unavailable", "The client could not inspect nearby drops");
            }
            if (player == null) {
                recordRejectedLocked(request, "player_not_ready");
                throw new ClientException(409, "player_not_ready", "Connect and wait for the real LocalPlayer first");
            }
            List<UUID> scanned;
            try {
                String cancellation = body.cancellationReason();
                if (cancellation != null) {
                    throw new ClientException(
                            409, "player_not_ready", "The player cannot pick up items: " + cancellation);
                }
                scanned = body.scanDropsNear(request.filter(), request.radius());
            } catch (ClientException exception) {
                recordRejectedLocked(request, exception.code());
                throw exception;
            } catch (Throwable throwable) {
                recordRejectedLocked(request, "pickup_unavailable");
                throw new ClientException(503, "pickup_unavailable", "The client could not inspect nearby drops");
            }
            active = true;
            spec = request;
            walk = request.walk();
            tracked.clear();
            walkExhausted.clear();
            if (scanned != null) {
                for (UUID uuid : scanned) {
                    if (uuid != null) {
                        tracked.add(uuid);
                    }
                }
            }
            initialTotal = tracked.size();
            remaining = initialTotal;
            collected = 0;
            startedAt = clock.getAsLong();
            error = null;
            stopReason = null;
            resetWalkLocked();
            if (remaining == 0) {
                // Nothing to wait for: report done immediately instead of
                // leaving a silent picking state behind.
                finishDoneLocked(null);
                updateStatusLocked(true);
                return status;
            }
            state = PickupStatus.PICKING;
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
            try {
                tracked.removeIf(uuid -> !body.dropExists(uuid));
            } catch (Throwable throwable) {
                finishFailedLocked("pickup_failed", "pickup_rejected");
                updateStatusLocked(true);
                return;
            }
            remaining = tracked.size();
            collected = Math.max(collected, initialTotal - remaining);
            if (remaining == 0) {
                finishDoneLocked(null);
                updateStatusLocked(true);
                return;
            }
            if (walk && inventoryCannotAcceptAnyTrackedLocked()) {
                finishFailedLocked("inventory_full", "inventory_full");
                updateStatusLocked(true);
                return;
            }
            boolean anyInRange;
            try {
                anyInRange = anyTrackedInPickupRangeLocked();
            } catch (Throwable throwable) {
                finishFailedLocked("pickup_failed", "pickup_rejected");
                updateStatusLocked(true);
                return;
            }
            if (anyInRange) {
                // Vanilla auto-pickup owns the item now; stop walking so the
                // primitive never overshoots a drop that is already in range.
                stopWalkNavigationLocked();
                resetWalkLocked();
            } else if (walk) {
                if (!tickWalkLocked()) {
                    updateStatusLocked(true);
                    return;
                }
            } else {
                // Vanilla auto-pickup only reaches the inflated player box. If
                // no tracked drop is inside it, stop as a partial result instead
                // of navigating or waiting for the full timeout.
                finishDoneLocked("out_of_range");
                updateStatusLocked(true);
                return;
            }
            if (clock.getAsLong() - startedAt >= timeoutMs()) {
                finishDoneLocked("pickup_timeout");
                updateStatusLocked(true);
                return;
            }
            state = PickupStatus.PICKING;
            updateStatusLocked(false);
        }
    }

    /**
     * Stops the current pickup, if any, and records {@code cancelled}. The
     * method is intentionally terminal even when nothing was active so the stop
     * endpoint always answers with the cancelled state. No item or player state
     * is modified; owned navigation is stopped.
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

    private boolean anyTrackedInPickupRangeLocked() {
        for (UUID uuid : tracked) {
            if (body.dropInPickupRange(uuid)) {
                return true;
            }
        }
        return false;
    }

    /**
     * True only when every tracked drop reports a concrete item id and that id
     * cannot be merged into any existing stack or empty slot. Unknown facts
     * fail open (the primitive keeps waiting/times out instead of aborting).
     */
    private boolean inventoryCannotAcceptAnyTrackedLocked() {
        boolean checked = false;
        for (UUID uuid : tracked) {
            String id;
            try {
                id = body.dropItemId(uuid);
            } catch (Throwable throwable) {
                return false;
            }
            if (id == null) {
                return false;
            }
            checked = true;
            try {
                if (body.canAcceptItem(id)) {
                    return false;
                }
            } catch (Throwable throwable) {
                return false;
            }
        }
        return checked;
    }

    /**
     * One walk decision. Returns true while the operation may continue; false
     * when it reached a terminal state (the caller then publishes status).
     */
    private boolean tickWalkLocked() {
        if (navigating) {
            NavigationStatus navigation;
            try {
                navigation = body.navigationStatus();
            } catch (Throwable throwable) {
                navigation = null;
            }
            if (navigation == null) {
                walkStandFailedLocked();
                return true;
            }
            String navigationState = navigation.state();
            if (NavigationStatus.ARRIVED.equals(navigationState)) {
                navigating = false;
                arriveGrace = ARRIVE_GRACE_TICKS;
                return true;
            }
            if (isNavigationTerminalFailure(navigationState)) {
                walkStandFailedLocked();
                return true;
            }
            return true;
        }
        if (arriveGrace > 0) {
            arriveGrace--;
            if (arriveGrace == 0) {
                walkStandFailedLocked();
            }
            return true;
        }
        return startNextWalkLocked();
    }

    /**
     * Starts navigation to the next untried stand, or to the next tracked drop
     * when the current one is exhausted. Finishes the primitive with a partial
     * {@code done/unreachable} when nothing is left.
     */
    private boolean startNextWalkLocked() {
        while (true) {
            if (walkDrop == null) {
                UUID next = firstWalkableDropLocked();
                if (next == null) {
                    finishDoneLocked("unreachable");
                    return false;
                }
                walkDrop = next;
                walkStandIndex = 0;
                walkStands = safeStandsLocked(next);
                if (walkStands.isEmpty()) {
                    walkExhausted.add(next);
                    walkDrop = null;
                    continue;
                }
            }
            if (walkStandIndex >= walkStands.size()) {
                walkExhausted.add(walkDrop);
                walkDrop = null;
                continue;
            }
            NavPoint stand = walkStands.get(walkStandIndex++);
            NavigationStatus started;
            try {
                started = body.navigatePointExact(stand);
            } catch (Throwable throwable) {
                continue;
            }
            if (started == null) {
                continue;
            }
            String startedState = started.state();
            if (NavigationStatus.ARRIVED.equals(startedState)) {
                arriveGrace = ARRIVE_GRACE_TICKS;
                return true;
            }
            if (isNavigationTerminalFailure(startedState)) {
                continue;
            }
            navigating = true;
            return true;
        }
    }

    private UUID firstWalkableDropLocked() {
        for (UUID uuid : tracked) {
            if (!walkExhausted.contains(uuid)) {
                return uuid;
            }
        }
        return null;
    }

    private List<NavPoint> safeStandsLocked(UUID uuid) {
        try {
            List<NavPoint> stands = body.safeStandsNearDrop(uuid, spec.radius(), MAX_STANDS_PER_DROP);
            return stands == null ? List.of() : stands;
        } catch (Throwable throwable) {
            return List.of();
        }
    }

    private void walkStandFailedLocked() {
        navigating = false;
        arriveGrace = 0;
        try {
            body.stopNavigation();
        } catch (Throwable ignored) {
            // Best effort: a failed stand must never wedge the primitive.
        }
    }

    private void stopWalkNavigationLocked() {
        if (!navigating) {
            return;
        }
        navigating = false;
        arriveGrace = 0;
        try {
            body.stopNavigation();
        } catch (Throwable ignored) {
            // Best effort: terminal cleanup must not mask the terminal status.
        }
    }

    private void resetWalkLocked() {
        navigating = false;
        walkDrop = null;
        walkStands = List.of();
        walkStandIndex = 0;
        arriveGrace = 0;
    }

    private boolean isNavigationTerminalFailure(String navigationState) {
        return NavigationStatus.TARGET_UNREACHABLE.equals(navigationState)
                || NavigationStatus.NO_PATH.equals(navigationState)
                || NavigationStatus.DANGEROUS_TERRAIN.equals(navigationState)
                || NavigationStatus.STUCK.equals(navigationState)
                || NavigationStatus.OFF_PATH.equals(navigationState)
                || NavigationStatus.TIMEOUT.equals(navigationState)
                || NavigationStatus.TARGET_LOST.equals(navigationState)
                || NavigationStatus.CANCELLED.equals(navigationState)
                || NavigationStatus.DISCONNECTED.equals(navigationState)
                || NavigationStatus.UNSUPPORTED_STATE.equals(navigationState)
                || NavigationStatus.IDLE.equals(navigationState);
    }

    private long timeoutMs() {
        return walk ? WALK_TIMEOUT_MS : TIMEOUT_MS;
    }

    private void recordRejectedLocked(PickupSpec request, String code) {
        active = false;
        spec = request;
        walk = request.walk();
        tracked.clear();
        walkExhausted.clear();
        resetWalkLocked();
        initialTotal = 0;
        remaining = 0;
        collected = 0;
        state = PickupStatus.FAILED;
        error = code;
        stopReason = code;
        updateStatusLocked(true);
    }

    private void cancelLocked(String reason) {
        stopWalkNavigationLocked();
        active = false;
        state = PickupStatus.CANCELLED;
        error = null;
        stopReason = reason == null ? "stop_requested" : reason;
    }

    private void finishFailedLocked(String failure, String reason) {
        stopWalkNavigationLocked();
        active = false;
        state = PickupStatus.FAILED;
        error = failure;
        stopReason = reason == null ? failure : reason;
    }

    private void finishDoneLocked(String reason) {
        stopWalkNavigationLocked();
        active = false;
        state = PickupStatus.DONE;
        error = null;
        stopReason = reason;
        if (reason == null) {
            collected = initialTotal;
            remaining = 0;
        }
    }

    private void updateStatusLocked(boolean notify) {
        status = new PickupStatus(
                state,
                spec == null ? null : spec.filter(),
                spec == null ? PickupSpec.DEFAULT_RADIUS : spec.radius(),
                Math.max(0, remaining),
                Math.max(0, collected),
                error,
                stopReason);
        if (notify) {
            try {
                diagnostics.record(correlationId, status);
            } catch (Throwable ignored) {
                // Diagnostics must never affect pickup.
            }
        }
    }

    @Override
    public String toString() {
        return "PickupController[" + status + "]";
    }
}
