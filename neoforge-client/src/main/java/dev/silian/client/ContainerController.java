package dev.silian.client;

import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;
import net.minecraft.world.inventory.ClickType;

/**
 * Bounded generic container-window state machine: open an existing container
 * block, expose its slots read-only, send explicit click/shift-click
 * primitives and execute a transfer plan with one normal click per client tick.
 *
 * <p>Fail-closed rules: any other screen, a closed menu, a player position jump
 * or a server that does not reach the planned slot state aborts the operation.
 * A transfer never uses shift-click, so it cannot trigger repeated crafting;
 * the explicit {@code shift_click} primitive refuses a crafting-result slot.
 *
 * <p>This controller only owns window mechanics. It never places a container,
 * decides what to deposit/withdraw, organizes the inventory or crafts.
 */
final class ContainerController implements AutoCloseable {
    static final long MAX_OPERATION_MS = 15_000L;
    static final int OPEN_WAIT_TICKS = 40;
    static final int OPEN_RESEND_TICKS = 10;
    static final int SETTLE_TICKS = 20;
    static final int MAX_CURSOR_RECOVERY_CLICKS = 8;
    /** Player drift (blocks) that aborts an owned window as player_moved. */
    static final double PLAYER_MOVE_EPSILON = 0.5;

    private final ContainerBody body;
    private final LongSupplier clock;
    private final ContainerDiagnostics diagnostics;
    private final Object lock = new Object();
    private volatile ContainerStatus status = ContainerStatus.idle();

    private boolean active;
    private String state = ContainerStatus.IDLE;
    private String action = ContainerStatus.ACTION_NONE;
    private String correlationId;
    private String error;
    private String stopReason;
    private boolean menuOpen;
    private Integer containerId;
    private String containerType;
    private String title;

    private ContainerTarget target;
    private boolean openSent;
    private int openWait;
    private NavPlayerState openPosition;
    private long operationStartedAt;

    private String item;
    private int requested;
    private int moved;
    private String from;
    private String to;
    private int clickSlot = -1;
    private int clickButton;
    private boolean quick;
    private ContainerPlanner.Plan plan;
    private int clickIndex;
    private int settleWait;
    private ContainerSnapshot before;

    ContainerController(ContainerBody body, LongSupplier clock) {
        this(body, clock, ContainerDiagnostics.NONE);
    }

    ContainerController(ContainerBody body, LongSupplier clock, ContainerDiagnostics diagnostics) {
        this.body = body;
        this.clock = clock == null ? System::currentTimeMillis : clock;
        this.diagnostics = diagnostics == null ? ContainerDiagnostics.NONE : diagnostics;
    }

    ContainerStatus status() {
        return status;
    }

    boolean isActive() {
        synchronized (lock) {
            return active;
        }
    }

    ContainerStatus startOpen(ContainerTarget target, String correlationId) throws ClientException {
        if (target == null) {
            throw new ClientException(409, "no_container", "No supported container block is in range");
        }
        synchronized (lock) {
            if (active) {
                throw new ClientException(409, "container_busy", "A container operation is already active");
            }
        }
        if (!body.playerReady()) {
            throw new ClientException(409, "player_not_ready", "Connect and wait for the real LocalPlayer first");
        }
        String cancellation = body.cancellationReason(false);
        if (cancellation != null) {
            throw new ClientException(409, cancellation, "The container cannot be opened: " + cancellation);
        }
        if (body.containerMenuOpen()) {
            throw new ClientException(409, "container_open", "Close the current container before opening another");
        }
        synchronized (lock) {
            if (active) {
                throw new ClientException(409, "container_busy", "A container operation is already active");
            }
            active = true;
            this.correlationId = correlationId;
            this.target = target;
            this.state = ContainerStatus.OPENING;
            this.action = ContainerStatus.ACTION_OPEN;
            this.error = null;
            this.stopReason = null;
            this.menuOpen = false;
            this.containerId = null;
            this.containerType = null;
            this.title = null;
            this.openSent = false;
            this.openWait = 0;
            this.openPosition = null;
            this.operationStartedAt = clock.getAsLong();
            this.item = null;
            this.requested = 0;
            this.moved = 0;
            this.from = null;
            this.to = null;
            this.clickSlot = -1;
            this.clickButton = 0;
            this.quick = false;
            this.plan = null;
            this.clickIndex = 0;
            this.settleWait = 0;
            this.before = null;
            updateStatusLocked();
            return status;
        }
    }

    /** One explicit left/right PICKUP click; no state delta is assumed. */
    ContainerStatus click(int menuSlot, int button, String correlationId) throws ClientException {
        return click(menuSlot, button, false, correlationId);
    }

    /**
     * One explicit click. {@code quickMove} sends vanilla QUICK_MOVE
     * (shift-click) and is refused for a crafting-result slot so a single
     * primitive cannot repeat crafting.
     */
    ContainerStatus click(int menuSlot, int button, boolean quickMove, String correlationId)
            throws ClientException {
        synchronized (lock) {
            requireOpenedLocked();
            if (correlationId != null) {
                this.correlationId = correlationId;
            }
            ContainerSnapshot snapshot;
            try {
                snapshot = body.snapshot();
            } catch (ClientException exception) {
                throw exception;
            } catch (Throwable throwable) {
                throw new ClientException(409, "container_closed", "The container menu is no longer readable");
            }
            if (menuSlot < 0 || menuSlot >= snapshot.slots().size()) {
                throw new ClientException(400, "invalid_slot", "slot is outside the open container menu");
            }
            if (button != 0 && button != 1) {
                throw new ClientException(400, "invalid_button", "button must be 0 (left) or 1 (right)");
            }
            ContainerSlot slot = snapshot.slot(menuSlot);
            if (quickMove && slot.craftingResult()) {
                throw new ClientException(
                        409,
                        "result_slot_guard",
                        "A quick-move on a crafting result slot may repeat crafting; use a normal click");
            }
            try {
                body.clickSlot(
                        menuSlot,
                        button,
                        quickMove ? ClickType.QUICK_MOVE : ClickType.PICKUP);
            } catch (ClientException exception) {
                throw exception;
            } catch (Throwable throwable) {
                throw new ClientException(409, "container_failed", "The client could not send the click");
            }
            this.action = ContainerStatus.ACTION_CLICK;
            this.item = null;
            this.requested = 0;
            this.moved = 0;
            this.from = null;
            this.to = null;
            this.clickSlot = menuSlot;
            this.clickButton = button;
            this.quick = quickMove;
            this.plan = null;
            this.error = null;
            this.stopReason = null;
            this.menuOpen = body.containerMenuOpen();
            updateStatusLocked();
            return status;
        }
    }

    ContainerStatus startTransfer(
            String item, Integer count, String src, String dst, String correlationId)
            throws ClientException {
        ContainerPlanner.Range source = ContainerPlanner.Range.parse(src);
        ContainerPlanner.Range destination = ContainerPlanner.Range.parse(dst);
        int requestedCount = count == null ? 1 : count;
        synchronized (lock) {
            requireOpenedLocked();
            if (correlationId != null) {
                this.correlationId = correlationId;
            }
            if (!body.cursorEmpty()) {
                throw new ClientException(
                        409, "cursor_occupied", "The container cursor already holds an item");
            }
            ContainerSnapshot snapshot;
            try {
                snapshot = body.snapshot();
            } catch (ClientException exception) {
                throw exception;
            } catch (Throwable throwable) {
                throw new ClientException(409, "container_closed", "The container menu is no longer readable");
            }
            Set<Integer> placeable;
            try {
                placeable = destination == ContainerPlanner.Range.CONTAINER
                        ? body.placeableSlots(item)
                        : null;
            } catch (ClientException exception) {
                throw exception;
            } catch (Throwable throwable) {
                placeable = Set.of();
            }
            ContainerPlanner.Plan planned = ContainerPlanner.planTransfer(
                    snapshot, item, requestedCount, source, destination, placeable);
            if (!planned.success()) {
                throw plannerException(planned.error());
            }
            this.state = ContainerStatus.APPLYING;
            this.action = ContainerStatus.ACTION_TRANSFER;
            this.item = item;
            this.requested = planned.requested();
            this.moved = 0;
            this.from = planned.src();
            this.to = planned.dst();
            this.clickSlot = -1;
            this.clickButton = 0;
            this.quick = false;
            this.plan = planned;
            this.clickIndex = 0;
            this.settleWait = 0;
            this.before = snapshot;
            this.error = null;
            this.stopReason = null;
            this.operationStartedAt = clock.getAsLong();
            updateStatusLocked();
            return status;
        }
    }

    /** Closes the owned window and returns the terminal closed status. */
    ContainerStatus close(String correlationId) {
        synchronized (lock) {
            if (correlationId != null) {
                this.correlationId = correlationId;
            }
            recoverCursorQuietlyLocked();
            try {
                body.closeContainer();
            } catch (Throwable ignored) {
                // The status still records that the caller asked to close.
            }
            active = false;
            state = ContainerStatus.CLOSED;
            action = ContainerStatus.ACTION_CLOSE;
            menuOpen = false;
            plan = null;
            error = null;
            stopReason = null;
            updateStatusLocked();
            return status;
        }
    }

    /** Cancels any owned operation, returns the cursor and closes the window. */
    ContainerStatus stop(String correlationId) {
        synchronized (lock) {
            if (correlationId != null) {
                this.correlationId = correlationId;
            }
            recoverCursorQuietlyLocked();
            try {
                body.closeContainer();
            } catch (Throwable ignored) {
                // Best-effort terminal cleanup.
            }
            active = false;
            state = ContainerStatus.CANCELLED;
            menuOpen = false;
            plan = null;
            error = null;
            stopReason = "stop_requested";
            updateStatusLocked();
            return status;
        }
    }

    void disconnect() {
        synchronized (lock) {
            if (!active) {
                return;
            }
            active = false;
            state = ContainerStatus.DISCONNECTED;
            menuOpen = false;
            plan = null;
            error = "connection_lost";
            stopReason = "connection_lost";
            updateStatusLocked();
        }
    }

    void reset() {
        synchronized (lock) {
            active = false;
            state = ContainerStatus.IDLE;
            action = ContainerStatus.ACTION_NONE;
            correlationId = null;
            error = null;
            stopReason = null;
            menuOpen = false;
            containerId = null;
            containerType = null;
            title = null;
            target = null;
            openSent = false;
            openWait = 0;
            openPosition = null;
            item = null;
            requested = 0;
            moved = 0;
            from = null;
            to = null;
            clickSlot = -1;
            clickButton = 0;
            quick = false;
            plan = null;
            clickIndex = 0;
            settleWait = 0;
            before = null;
            status = ContainerStatus.idle();
        }
    }

    @Override
    public void close() {
        reset();
    }

    /** Read-only snapshot of the currently open window, or a closed view. */
    ContainerView view() throws ClientException {
        if (!body.containerMenuOpen()) {
            return ContainerView.closed();
        }
        ContainerSnapshot snapshot = body.snapshot();
        return ContainerView.from(snapshot);
    }

    void onClientTick() {
        synchronized (lock) {
            if (!active) {
                return;
            }
            String cancellation = body.cancellationReason(expectsScreen());
            if (cancellation != null) {
                if ("disconnected".equals(cancellation) || "player_not_ready".equals(cancellation)) {
                    finishLocked(ContainerStatus.DISCONNECTED, cancellation, cancellation);
                } else {
                    failClosedLocked(cancellation);
                }
                return;
            }
            if (openPosition != null && playerMovedLocked()) {
                failClosedLocked("player_moved");
                return;
            }
            if (ContainerStatus.OPENING.equals(state)) {
                tickOpeningLocked();
            } else if (ContainerStatus.OPENED.equals(state)) {
                tickOpenedLocked();
            } else if (ContainerStatus.APPLYING.equals(state)) {
                tickApplyingLocked();
            }
        }
    }

    private void tickOpeningLocked() {
        if (body.containerMenuOpen()) {
            openSent = false;
            openWait = 0;
            try {
                captureOpenedLocked();
            } catch (ClientException exception) {
                failClosedLocked(exception.code());
                return;
            } catch (Throwable throwable) {
                failClosedLocked("container_unavailable");
            }
            return;
        }
        if (clock.getAsLong() - operationStartedAt > MAX_OPERATION_MS) {
            failClosedLocked("timeout");
            return;
        }
        if (openWait >= OPEN_WAIT_TICKS) {
            failClosedLocked("container_unavailable");
            return;
        }
        boolean aim;
        try {
            aim = body.aimContainer(target);
        } catch (Throwable throwable) {
            aim = false;
        }
        if (aim && (!openSent || openWait % OPEN_RESEND_TICKS == 0)) {
            try {
                body.openContainer(target);
                openSent = true;
            } catch (ClientException exception) {
                failClosedLocked(exception.code());
                return;
            } catch (Throwable throwable) {
                failClosedLocked("container_unavailable");
                return;
            }
        }
        openWait++;
    }

    private void captureOpenedLocked() throws ClientException {
        ContainerSnapshot snapshot = body.snapshot();
        containerId = snapshot.containerId();
        containerType = snapshot.type();
        title = snapshot.title();
        menuOpen = true;
        openPosition = snapshot.player();
        state = ContainerStatus.OPENED;
        action = ContainerStatus.ACTION_OPEN;
        error = null;
        stopReason = null;
        updateStatusLocked();
        recordDiagnosticsQuietly();
    }

    private void tickOpenedLocked() {
        if (!body.containerMenuOpen()) {
            active = false;
            state = ContainerStatus.CLOSED;
            menuOpen = false;
            stopReason = "container_closed";
            error = null;
            plan = null;
            updateStatusLocked();
            return;
        }
        menuOpen = true;
    }

    private void tickApplyingLocked() {
        if (!body.containerMenuOpen()) {
            failClosedLocked("container_closed");
            return;
        }
        if (clock.getAsLong() - operationStartedAt > MAX_OPERATION_MS) {
            failClosedLocked("timeout");
            return;
        }
        if (plan == null) {
            failClosedLocked("container_failed");
            return;
        }
        if (clickIndex < plan.clicks().size()) {
            ContainerPlanner.Click click = plan.clicks().get(clickIndex);
            try {
                body.clickSlot(click.slot(), click.button(), click.type());
                clickIndex++;
            } catch (ClientException exception) {
                failClosedLocked(exception.code());
                return;
            } catch (Throwable throwable) {
                failClosedLocked("container_failed");
                return;
            }
            updateStatusLocked();
            return;
        }
        ContainerSnapshot after;
        try {
            after = body.snapshot();
        } catch (ClientException exception) {
            failClosedLocked(exception.code());
            return;
        } catch (Throwable throwable) {
            failClosedLocked("container_closed");
            return;
        }
        if (matchesExpected(after)) {
            state = ContainerStatus.OPENED;
            action = ContainerStatus.ACTION_TRANSFER;
            moved = plan.moved();
            error = null;
            stopReason = null;
            settleWait = 0;
            plan = null;
            before = null;
            updateStatusLocked();
            recordDiagnosticsQuietly();
            return;
        }
        settleWait++;
        if (settleWait > SETTLE_TICKS) {
            failClosedLocked("server_rejected");
            return;
        }
        updateStatusLocked();
    }

    private boolean matchesExpected(ContainerSnapshot after) {
        if (!after.cursorEmpty()) {
            return false;
        }
        if (plan == null) {
            return false;
        }
        for (Map.Entry<Integer, ContainerPlanner.Expected> entry : plan.expected().entrySet()) {
            ContainerPlanner.Expected expected = entry.getValue();
            ContainerSlot actual = after.slot(expected.slot());
            if (!sameId(expected.id(), actual.id()) || expected.count() != actual.count()) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameId(String left, String right) {
        return left == null ? right == null : left.equals(right);
    }

    private boolean playerMovedLocked() {
        NavPlayerState now;
        try {
            now = body.playerState();
        } catch (Throwable throwable) {
            return false;
        }
        if (now == null || openPosition == null) {
            return false;
        }
        double dx = now.x() - openPosition.x();
        double dy = now.y() - openPosition.y();
        double dz = now.z() - openPosition.z();
        return dx * dx + dy * dy + dz * dz > PLAYER_MOVE_EPSILON * PLAYER_MOVE_EPSILON;
    }

    private boolean expectsScreen() {
        // While opening, a missing screen is the expected transient state; only
        // an owned opened window treats a vanished screen as a fail-closed
        // cancellation. This keeps the bounded open timeout meaningful.
        return ContainerStatus.OPENED.equals(state) || ContainerStatus.APPLYING.equals(state);
    }

    private void requireOpenedLocked() throws ClientException {
        if (!active || !ContainerStatus.OPENED.equals(state)) {
            throw new ClientException(409, "container_not_open", "Open a container before sending window clicks");
        }
        if (!body.containerMenuOpen()) {
            active = false;
            state = ContainerStatus.CLOSED;
            menuOpen = false;
            stopReason = "container_closed";
            updateStatusLocked();
            throw new ClientException(409, "container_closed", "The container menu is no longer open");
        }
    }

    private void recoverCursorQuietlyLocked() {
        try {
            if (!body.containerMenuOpen()) {
                return;
            }
            for (int attempt = 0; attempt < MAX_CURSOR_RECOVERY_CLICKS; attempt++) {
                if (body.cursorEmpty()) {
                    return;
                }
                ContainerSnapshot snapshot = body.snapshot();
                int destination = firstPlayerDestination(snapshot);
                if (destination < 0) {
                    return;
                }
                body.clickSlot(destination, 0, ClickType.PICKUP);
            }
        } catch (Throwable ignored) {
            // Best effort: the terminal status still reports the failure.
        }
    }

    private static int firstPlayerDestination(ContainerSnapshot snapshot) {
        for (ContainerSlot slot : snapshot.playerSlots()) {
            if (slot.freeCapacity() > 0) {
                return slot.menuSlot();
            }
        }
        return -1;
    }

    private void failClosedLocked(String code) {
        recoverCursorQuietlyLocked();
        try {
            body.closeContainer();
        } catch (Throwable ignored) {
            // Best-effort fail-closed cleanup.
        }
        menuOpen = false;
        plan = null;
        before = null;
        finishLocked(ContainerStatus.FAILED, code, code);
    }

    private void finishLocked(String finishState, String reason, String finishError) {
        active = false;
        state = finishState;
        error = finishError;
        stopReason = reason;
        menuOpen = false;
        updateStatusLocked();
    }

    private void recordDiagnosticsQuietly() {
        try {
            diagnostics.record(correlationId, status);
        } catch (Throwable ignored) {
            // Diagnostics must never affect the window primitive.
        }
    }

    private void updateStatusLocked() {
        status = new ContainerStatus(
                state,
                action,
                menuOpen,
                containerId,
                containerType,
                title,
                item,
                requested,
                moved,
                from,
                to,
                clickSlot,
                clickButton,
                quick,
                error,
                stopReason);
        if (!active && !ContainerStatus.OPENED.equals(state)) {
            try {
                diagnostics.record(correlationId, status);
            } catch (Throwable ignored) {
                // Diagnostics must never affect the window primitive.
            }
        }
    }

    private static ClientException plannerException(String code) {
        int httpStatus = switch (code) {
            case ContainerPlanner.INVALID_ITEM,
                    ContainerPlanner.INVALID_COUNT,
                    ContainerPlanner.INVALID_RANGE,
                    ContainerPlanner.SAME_RANGE -> 400;
            default -> 409;
        };
        String message = switch (code) {
            case ContainerPlanner.INVALID_ITEM -> "item must be a namespace:path resource id";
            case ContainerPlanner.INVALID_COUNT -> "count must be 0 (all) or between 1 and 2304";
            case ContainerPlanner.INVALID_RANGE -> "src/dst must be container, inventory or hotbar";
            case ContainerPlanner.SAME_RANGE -> "src and dst must differ";
            case ContainerPlanner.ITEM_NOT_FOUND -> "no matching item exists in the source range";
            case ContainerPlanner.DESTINATION_FULL -> "the destination range has no room for the item";
            case ContainerPlanner.CURSOR_OCCUPIED -> "the container cursor already holds an item";
            case ContainerPlanner.TOO_MANY_CLICKS -> "the transfer needs too many clicks; split it";
            default -> "the container transfer is invalid";
        };
        return new ClientException(httpStatus, code, message);
    }

    @Override
    public String toString() {
        return "ContainerController[" + status + "]";
    }

}
