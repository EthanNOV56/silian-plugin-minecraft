package dev.silian.client;

import java.util.function.LongSupplier;
import net.minecraft.world.inventory.ClickType;

/**
 * Bounded L2 merchant window state machine. It opens one nearby
 * villager/wandering trader, exposes the merchant offers read-only, selects one
 * offer and executes a single trade by clicking the result slot (normal
 * left-click only) and moving the produced stack into the player inventory.
 *
 * <p>Reference behaviour: mineflayer's {@code bot.openVillager} (bounded entity
 * activation + offers), {@code villager.trade} (stock/price checks, select then
 * click result 2) and {@code putAway(2)} (normal result click, then deposit the
 * carried output; never shift-click a result slot). The E1 container seam owns
 * menu snapshots/clicks/close.
 *
 * <p>This controller only provides primitives. It does not choose which
 * villager to target from across a scan (only the nearest bounded one), which
 * offer L1 should negotiate, or what to do with the purchased item afterward.
 * It never attacks or removes a villager.
 *
 * <p>Fail-closed: a different screen, a closed menu, player drift, a moved
 * villager, a missing result slot, insufficient payment, an occupied cursor or
 * a server state that never matches the expected trade closes the owned window
 * and reports a stable reason.
 */
final class TradeController implements AutoCloseable {
    static final long MAX_OPERATION_MS = 15_000L;
    static final int OPEN_WAIT_TICKS = 40;
    static final int OPEN_RESEND_TICKS = 10;
    /** A merchant menu opens before the trailing offers packet; wait briefly. */
    static final int OFFERS_WAIT_TICKS = 10;
    static final int SETTLE_TICKS = 20;
    static final int MAX_DEPOSIT_CLICKS = 8;
    static final int MAX_CURSOR_RECOVERY_CLICKS = 8;
    /** Hard upper bound for an RPC offer index before the live list is checked. */
    static final int MAX_OFFERS = 64;
    /** Player drift (blocks) that aborts an owned merchant window as player_moved. */
    static final double PLAYER_MOVE_EPSILON = 0.5;

    static final double MIN_OPEN_RADIUS = 1.0;
    static final double MAX_OPEN_RADIUS = 6.0;
    static final double DEFAULT_OPEN_RADIUS = 4.5;

    private final MerchantBody body;
    private final LongSupplier clock;
    private final TradeDiagnostics diagnostics;
    private final Object lock = new Object();
    private volatile TradeStatus status = TradeStatus.idle();

    private boolean active;
    private String state = TradeStatus.IDLE;
    private String action = TradeStatus.ACTION_NONE;
    private String correlationId;
    private String error;
    private String stopReason;
    private boolean menuOpen;
    private Integer containerId;
    private String type;
    private String title;
    private MerchantTarget target;
    private int level;
    private int xp;
    private int offersCount;
    private Integer selected;

    private boolean openSent;
    private int openWait;
    private int openAimFailures;
    private int offersWait;
    private NavPlayerState openPosition;
    private long operationStartedAt;

    private int tradePhase;
    private int expectedUses;
    private String outputId;
    private int outputCount;
    private int settleWait;
    private int depositClicks;
    private int lastCursorCount;
    private int slot = -1;
    private String item;
    private int count;
    private int uses;
    private int maxUses;

    TradeController(MerchantBody body, LongSupplier clock) {
        this(body, clock, TradeDiagnostics.NONE);
    }

    TradeController(MerchantBody body, LongSupplier clock, TradeDiagnostics diagnostics) {
        this.body = body;
        this.clock = clock == null ? System::currentTimeMillis : clock;
        this.diagnostics = diagnostics == null ? TradeDiagnostics.NONE : diagnostics;
    }

    static boolean isValidOpenRadius(double radius) {
        return !Double.isNaN(radius) && radius >= MIN_OPEN_RADIUS && radius <= MAX_OPEN_RADIUS;
    }

    TradeStatus status() {
        return status;
    }

    boolean isActive() {
        synchronized (lock) {
            return active;
        }
    }

    TradeStatus startOpen(MerchantTarget requested, double radius, String correlationId)
            throws ClientException {
        if (!isValidOpenRadius(radius)) {
            throw new ClientException(400, "invalid_radius", "radius must be between 1.0 and 6.0");
        }
        if (requested == null) {
            throw new ClientException(
                    409, "no_villager", "No tradeable villager or wandering trader is in range");
        }
        if (requested.distance() > radius) {
            throw new ClientException(
                    409, "out_of_reach", "The merchant is outside the bounded interaction radius");
        }
        synchronized (lock) {
            if (active) {
                throw new ClientException(409, "trade_busy", "A trade operation is already active");
            }
        }
        if (!body.playerReady()) {
            throw new ClientException(409, "player_not_ready", "Connect and wait for the real LocalPlayer first");
        }
        String cancellation = body.cancellationReason(false);
        if (cancellation != null) {
            throw new ClientException(409, cancellation, "The merchant cannot be opened: " + cancellation);
        }
        if (body.merchantMenuOpen()) {
            throw new ClientException(409, "trade_open", "Close the current merchant before opening another");
        }
        if (body.containerMenuOpen()) {
            throw new ClientException(409, "container_open", "Close the current container before trading");
        }
        synchronized (lock) {
            if (active) {
                throw new ClientException(409, "trade_busy", "A trade operation is already active");
            }
            active = true;
            this.correlationId = correlationId;
            this.target = requested;
            this.state = TradeStatus.OPENING;
            this.action = TradeStatus.ACTION_OPEN;
            this.error = null;
            this.stopReason = null;
            this.menuOpen = false;
            this.containerId = null;
            this.type = null;
            this.title = null;
            this.level = 0;
            this.xp = 0;
            this.offersCount = 0;
            this.selected = null;
            this.openSent = false;
            this.openWait = 0;
            this.openAimFailures = 0;
            this.offersWait = 0;
            this.openPosition = null;
            this.operationStartedAt = clock.getAsLong();
            resetTradeLocked();
            updateStatusLocked();
            return status;
        }
    }

    /** Select one 0-based offer; does not trade by itself. */
    TradeStatus select(int offer, String correlationId) throws ClientException {
        synchronized (lock) {
            requireOpenedLocked();
            if (correlationId != null) {
                this.correlationId = correlationId;
            }
            MerchantSnapshot snapshot = merchantSnapshotLocked();
            if (snapshot.offers().isEmpty()) {
                throw new ClientException(409, "no_offers", "The merchant has no offers");
            }
            if (offer < 0 || offer >= snapshot.offers().size()) {
                throw new ClientException(400, "invalid_offer", "offer is outside the merchant offer list");
            }
            MerchantOfferFacts facts = snapshot.offers().get(offer);
            if (facts.outOfStock()) {
                throw new ClientException(409, "out_of_stock", "The selected offer is out of stock");
            }
            selectLocked(offer);
            offersCount = snapshot.offers().size();
            action = TradeStatus.ACTION_SELECT;
            state = TradeStatus.OPENED;
            error = null;
            stopReason = null;
            updateStatusLocked();
            return status;
        }
    }

    /**
     * Execute one trade on the current selection. {@code offer} optionally
     * selects a different 0-based offer first, mirroring mineflayer's
     * {@code trade(villager, index, count)} index argument while keeping one
     * trade per call.
     */
    TradeStatus startTrade(Integer offer, String correlationId) throws ClientException {
        synchronized (lock) {
            requireOpenedLocked();
            if (correlationId != null) {
                this.correlationId = correlationId;
            }
            MerchantSnapshot snapshot = merchantSnapshotLocked();
            if (snapshot.offers().isEmpty()) {
                throw new ClientException(409, "no_offers", "The merchant has no offers");
            }
            if (!body.cursorEmpty()) {
                throw new ClientException(
                        409, "result_slot_guard", "The cursor is not empty; place the carried item first");
            }
            if (offer != null) {
                if (offer < 0 || offer >= snapshot.offers().size()) {
                    throw new ClientException(400, "invalid_offer", "offer is outside the merchant offer list");
                }
                if (snapshot.offers().get(offer).outOfStock()) {
                    throw new ClientException(409, "out_of_stock", "The selected offer is out of stock");
                }
                if (!offer.equals(selected)) {
                    selectLocked(offer);
                    snapshot = merchantSnapshotLocked();
                }
            }
            if (selected == null) {
                throw new ClientException(
                        409, "no_offer_selected", "Select a merchant offer before trading");
            }
            if (selected < 0 || selected >= snapshot.offers().size()) {
                throw new ClientException(409, "invalid_offer", "The selected offer no longer exists");
            }
            MerchantOfferFacts facts = snapshot.offers().get(selected);
            if (facts.outOfStock()) {
                throw new ClientException(409, "out_of_stock", "The selected offer is out of stock");
            }
            if (!facts.inputsSatisfied()) {
                throw new ClientException(
                        409,
                        "not_enough_items",
                        "The payment slots do not satisfy the selected offer");
            }
            ContainerSnapshot container = snapshot.container();
            ContainerSlot resultSlot = container.slot(2);
            if (resultSlot.isEmpty()
                    || !sameId(facts.output().id(), resultSlot.id())
                    || resultSlot.count() != facts.output().count()) {
                throw new ClientException(
                        409, "result_slot_guard", "The trade result slot does not match the selected offer");
            }
            if (!resultSlot.mayPickup()) {
                throw new ClientException(409, "result_slot_guard", "The trade result slot is not pickable");
            }
            body.clickSlot(2, 0, ClickType.PICKUP);
            this.state = TradeStatus.APPLYING;
            this.action = TradeStatus.ACTION_TRADE;
            this.tradePhase = 0;
            this.expectedUses = facts.uses() + 1;
            this.outputId = facts.output().id();
            this.outputCount = facts.output().count();
            this.settleWait = 0;
            this.depositClicks = 0;
            this.lastCursorCount = 0;
            this.slot = 2;
            this.item = outputId;
            this.count = outputCount;
            this.uses = facts.uses();
            this.maxUses = facts.maxUses();
            this.offersCount = snapshot.offers().size();
            this.error = null;
            this.stopReason = null;
            this.operationStartedAt = clock.getAsLong();
            updateStatusLocked();
            return status;
        }
    }

    /** Closes the owned merchant window and returns the terminal closed status. */
    TradeStatus close(String correlationId) {
        synchronized (lock) {
            if (correlationId != null) {
                this.correlationId = correlationId;
            }
            if (active) {
                recoverCursorQuietlyLocked();
                try {
                    body.closeContainer();
                } catch (Throwable ignored) {
                    // The status still records that the caller asked to close.
                }
            }
            active = false;
            state = TradeStatus.CLOSED;
            action = TradeStatus.ACTION_CLOSE;
            menuOpen = false;
            error = null;
            stopReason = null;
            resetTradeLocked();
            updateStatusLocked();
            return status;
        }
    }

    /** Cancels any owned operation, returns the cursor and closes the window. */
    TradeStatus stop(String correlationId) {
        synchronized (lock) {
            if (correlationId != null) {
                this.correlationId = correlationId;
            }
            if (active) {
                recoverCursorQuietlyLocked();
                try {
                    body.closeContainer();
                } catch (Throwable ignored) {
                    // Best-effort terminal cleanup.
                }
            }
            active = false;
            state = TradeStatus.CANCELLED;
            action = TradeStatus.ACTION_CLOSE;
            menuOpen = false;
            error = null;
            stopReason = "stop_requested";
            resetTradeLocked();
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
            state = TradeStatus.DISCONNECTED;
            menuOpen = false;
            error = "connection_lost";
            stopReason = "connection_lost";
            resetTradeLocked();
            updateStatusLocked();
        }
    }

    void reset() {
        synchronized (lock) {
            active = false;
            state = TradeStatus.IDLE;
            action = TradeStatus.ACTION_NONE;
            correlationId = null;
            error = null;
            stopReason = null;
            menuOpen = false;
            containerId = null;
            type = null;
            title = null;
            target = null;
            level = 0;
            xp = 0;
            offersCount = 0;
            selected = null;
            openSent = false;
            openWait = 0;
            openAimFailures = 0;
            offersWait = 0;
            openPosition = null;
            resetTradeLocked();
            status = TradeStatus.idle();
        }
    }

    @Override
    public void close() {
        reset();
    }

    /**
     * Read-only snapshot of the currently open merchant window. It never opens,
     * selects, clicks or closes anything; when no merchant menu is open it
     * reports {@code open=false} with a stable reason.
     */
    TradeView view() {
        synchronized (lock) {
            String reason = error != null ? error : stopReason;
            boolean merchantOpen;
            try {
                merchantOpen = body.merchantMenuOpen();
            } catch (Throwable throwable) {
                return TradeView.closed("trade_unavailable");
            }
            if (!merchantOpen) {
                boolean containerOpen = false;
                try {
                    containerOpen = body.containerMenuOpen();
                } catch (Throwable ignored) {
                    // Read-only probe; an unavailable body keeps the view closed.
                }
                return TradeView.closed(containerOpen ? "screen_open" : reason);
            }
            try {
                return TradeView.from(body.merchant(), target, selected, reason);
            } catch (ClientException exception) {
                return TradeView.closed(exception.code());
            } catch (Throwable throwable) {
                return TradeView.closed("trade_unavailable");
            }
        }
    }

    void onClientTick() {
        synchronized (lock) {
            if (!active) {
                return;
            }
            String cancellation = body.cancellationReason(expectsScreen());
            if (cancellation != null) {
                if ("disconnected".equals(cancellation) || "player_not_ready".equals(cancellation)) {
                    finishLocked(TradeStatus.DISCONNECTED, cancellation, cancellation);
                } else {
                    failClosedLocked(cancellation);
                }
                return;
            }
            if (openPosition != null && playerMovedLocked()) {
                failClosedLocked("player_moved");
                return;
            }
            if (TradeStatus.OPENING.equals(state)) {
                tickOpeningLocked();
            } else if (TradeStatus.OPENED.equals(state)) {
                tickOpenedLocked();
            } else if (TradeStatus.APPLYING.equals(state)) {
                tickApplyingLocked();
            }
        }
    }

    private void tickOpeningLocked() {
        if (body.merchantMenuOpen()) {
            openSent = false;
            openWait = 0;
            try {
                MerchantSnapshot snapshot = merchantSnapshotLocked();
                if (snapshot.offers().isEmpty()) {
                    if (offersWait++ >= OFFERS_WAIT_TICKS) {
                        failClosedLocked("no_offers");
                    }
                    return;
                }
                captureOpenedLocked(snapshot);
            } catch (ClientException exception) {
                failClosedLocked(exception.code());
            } catch (Throwable throwable) {
                failClosedLocked("trade_unavailable");
            }
            return;
        }
        if (clock.getAsLong() - operationStartedAt > MAX_OPERATION_MS) {
            failClosedLocked("timeout");
            return;
        }
        if (openWait >= OPEN_WAIT_TICKS) {
            failClosedLocked("timeout");
            return;
        }
        boolean aim;
        try {
            aim = body.aimMerchant(target);
        } catch (Throwable throwable) {
            aim = false;
        }
        if (!aim) {
            if (++openAimFailures >= OPEN_WAIT_TICKS) {
                failClosedLocked("out_of_reach");
                return;
            }
        } else {
            openAimFailures = 0;
            if (!openSent || openWait % OPEN_RESEND_TICKS == 0) {
                try {
                    body.interactMerchant(target);
                    openSent = true;
                } catch (ClientException exception) {
                    failClosedLocked(exception.code());
                    return;
                } catch (Throwable throwable) {
                    failClosedLocked("trade_unavailable");
                    return;
                }
            }
        }
        openWait++;
    }

    private void captureOpenedLocked(MerchantSnapshot snapshot) {
        if (snapshot.offers().isEmpty()) {
            failClosedLocked("no_offers");
            return;
        }
        containerId = snapshot.containerId();
        type = snapshot.type();
        title = snapshot.title();
        level = snapshot.level();
        xp = snapshot.xp();
        offersCount = snapshot.offers().size();
        if (selected != null && selected >= offersCount) {
            selected = null;
        }
        menuOpen = true;
        openPosition = snapshot.container().player();
        state = TradeStatus.OPENED;
        action = TradeStatus.ACTION_OPEN;
        error = null;
        stopReason = null;
        updateStatusLocked();
        recordDiagnosticsQuietly();
    }

    private void tickOpenedLocked() {
        if (!body.merchantMenuOpen()) {
            active = false;
            state = TradeStatus.CLOSED;
            menuOpen = false;
            stopReason = "screen_closed";
            error = null;
            selected = null;
            resetTradeLocked();
            updateStatusLocked();
        }
    }

    private void tickApplyingLocked() {
        if (!body.merchantMenuOpen()) {
            failClosedLocked("screen_closed");
            return;
        }
        if (clock.getAsLong() - operationStartedAt > MAX_OPERATION_MS) {
            failClosedLocked("timeout");
            return;
        }
        if (tradePhase == 0) {
            ContainerSnapshot container;
            try {
                container = snapshotLocked();
            } catch (ClientException exception) {
                failClosedLocked(exception.code());
                return;
            }
            ContainerSlot cursor = container.cursor();
            if (!cursor.isEmpty() && sameId(outputId, cursor.id()) && cursor.count() >= outputCount) {
                tradePhase = 1;
                settleWait = 0;
                updateStatusLocked();
                return;
            }
            settleWait++;
            if (settleWait > SETTLE_TICKS) {
                failClosedLocked("server_rejected");
                return;
            }
            updateStatusLocked();
            return;
        }
        ContainerSnapshot container;
        try {
            container = snapshotLocked();
        } catch (ClientException exception) {
            failClosedLocked(exception.code());
            return;
        }
        ContainerSlot cursor = container.cursor();
        if (cursor.isEmpty()) {
            completeTradeLocked();
            return;
        }
        if (!sameId(outputId, cursor.id())) {
            failClosedLocked("result_slot_guard");
            return;
        }
        if (depositClicks > 0 && cursor.count() >= lastCursorCount) {
            settleWait++;
            if (settleWait > SETTLE_TICKS) {
                failClosedLocked("server_rejected");
                return;
            }
            updateStatusLocked();
            return;
        }
        if (depositClicks >= MAX_DEPOSIT_CLICKS) {
            failClosedLocked("inventory_full");
            return;
        }
        int destination = depositDestination(container, cursor.id(), cursor.count());
        if (destination < 0) {
            failClosedLocked("inventory_full");
            return;
        }
        try {
            body.clickSlot(destination, 0, ClickType.PICKUP);
        } catch (ClientException exception) {
            failClosedLocked(exception.code());
            return;
        } catch (Throwable throwable) {
            failClosedLocked("trade_unavailable");
            return;
        }
        lastCursorCount = cursor.count();
        depositClicks++;
        settleWait = 0;
        slot = destination;
        updateStatusLocked();
    }

    private void completeTradeLocked() {
        try {
            MerchantSnapshot snapshot = merchantSnapshotLocked();
            offersCount = snapshot.offers().size();
            if (selected != null && selected < offersCount) {
                MerchantOfferFacts facts = snapshot.offers().get(selected);
                uses = facts.uses();
                maxUses = facts.maxUses();
            }
        } catch (ClientException | RuntimeException ignored) {
            // The window may have just closed; the trade itself already settled.
            uses = expectedUses;
        }
        state = TradeStatus.OPENED;
        action = TradeStatus.ACTION_TRADE;
        menuOpen = body.merchantMenuOpen();
        tradePhase = 0;
        slot = 2;
        item = outputId;
        count = outputCount;
        error = null;
        stopReason = null;
        updateStatusLocked();
        recordDiagnosticsQuietly();
    }

    private int depositDestination(ContainerSnapshot snapshot, String itemId, int cursorCount) {
        int fallback = -1;
        for (ContainerSlot slot : snapshot.playerSlots()) {
            if (!itemId.equals(slot.id()) && !slot.isEmpty()) {
                continue;
            }
            int capacity = slot.freeCapacity();
            if (capacity <= 0) {
                continue;
            }
            if (slot.isEmpty() || itemId.equals(slot.id())) {
                if (capacity >= cursorCount) {
                    return slot.menuSlot();
                }
                if (fallback < 0) {
                    fallback = slot.menuSlot();
                }
            }
        }
        return fallback;
    }

    private void selectLocked(int offer) throws ClientException {
        try {
            body.selectTrade(offer);
        } catch (ClientException exception) {
            throw exception;
        } catch (Throwable throwable) {
            throw new ClientException(409, "trade_failed", "The client could not select the merchant offer");
        }
        selected = offer;
    }

    private void requireOpenedLocked() throws ClientException {
        if (!active || !TradeStatus.OPENED.equals(state)) {
            throw new ClientException(409, "trade_not_open", "Open a merchant and select an offer first");
        }
        if (!body.merchantMenuOpen()) {
            active = false;
            state = TradeStatus.CLOSED;
            menuOpen = false;
            stopReason = "screen_closed";
            updateStatusLocked();
            throw new ClientException(409, "trade_closed", "The merchant menu is no longer open");
        }
    }

    private MerchantSnapshot merchantSnapshotLocked() throws ClientException {
        try {
            return body.merchant();
        } catch (ClientException exception) {
            throw exception;
        } catch (Throwable throwable) {
            throw new ClientException(409, "trade_unavailable", "The merchant menu is not readable");
        }
    }

    private ContainerSnapshot snapshotLocked() throws ClientException {
        try {
            return body.snapshot();
        } catch (ClientException exception) {
            throw exception;
        } catch (Throwable throwable) {
            throw new ClientException(409, "trade_closed", "The merchant menu is no longer readable");
        }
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
        return TradeStatus.OPENED.equals(state) || TradeStatus.APPLYING.equals(state);
    }

    private void recoverCursorQuietlyLocked() {
        try {
            if (!body.merchantMenuOpen()) {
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
        tradePhase = 0;
        settleWait = 0;
        depositClicks = 0;
        lastCursorCount = 0;
        finishLocked(TradeStatus.FAILED, code, code);
    }

    private void finishLocked(String finishState, String reason, String finishError) {
        active = false;
        state = finishState;
        error = finishError;
        stopReason = reason;
        menuOpen = false;
        updateStatusLocked();
    }

    private void resetTradeLocked() {
        tradePhase = 0;
        expectedUses = 0;
        outputId = null;
        outputCount = 0;
        settleWait = 0;
        depositClicks = 0;
        lastCursorCount = 0;
        slot = -1;
        item = null;
        count = 0;
        uses = 0;
        maxUses = 0;
    }

    private void recordDiagnosticsQuietly() {
        try {
            diagnostics.record(correlationId, status);
        } catch (Throwable ignored) {
            // Diagnostics must never affect the merchant primitive.
        }
    }

    private void updateStatusLocked() {
        status = new TradeStatus(
                state,
                action,
                menuOpen,
                containerId,
                type,
                title,
                selected,
                offersCount,
                target == null ? null : target.entityId(),
                target == null ? null : target.entityType(),
                target == null ? null : target.profession(),
                level,
                xp,
                slot,
                item,
                count,
                uses,
                maxUses,
                error,
                stopReason);
        if (!active && !TradeStatus.OPENED.equals(state)) {
            try {
                diagnostics.record(correlationId, status);
            } catch (Throwable ignored) {
                // Diagnostics must never affect the merchant primitive.
            }
        }
    }

    private static boolean sameId(String left, String right) {
        return left == null ? right == null : left.equals(right);
    }

    @Override
    public String toString() {
        return "TradeController[" + status + "]";
    }
}
