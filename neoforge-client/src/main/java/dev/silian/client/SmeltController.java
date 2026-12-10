package dev.silian.client;

import java.util.function.LongSupplier;

/**
 * Bounded furnace smelting state machine. Opens an existing furnace block in
 * the world, inserts input/fuel with normal shift-clicks, waits for the vanilla
 * burn/cook timers, collects finished results into the inventory and closes the
 * screen. The controller never places a furnace and never moves the result into
 * the player's hand: a missing furnace fails with {@code furnace_required}.
 */
final class SmeltController implements AutoCloseable {
    static final long MAX_DURATION_MS = 150_000L;
    static final int MAX_ITEM_ID_LENGTH = 128;
    static final String DEFAULT_FUEL = "minecraft:coal";
    static final String FURNACE_ITEM = "minecraft:furnace";
    static final String FURNACE_REQUIRED = "furnace_required";
    static final String STATION_UNAVAILABLE = "station_unavailable";
    static final int OPEN_WAIT_TICKS = 40;
    static final int IDLE_END_TICKS = 40;

    private final SmeltBody body;
    private final LongSupplier clock;
    private final SmeltDiagnostics diagnostics;
    private final Object lock = new Object();
    private volatile SmeltStatus status = SmeltStatus.idle();

    private boolean active;
    private String input;
    private String fuel;
    private int requested;
    private int inserted;
    private int collected;
    private long startedAt;
    private String state = SmeltStatus.IDLE;
    private String error;
    private String stopReason;
    private String partialReason;
    private String correlationId;
    private boolean lit;
    private double burnProgress;
    private double cookProgress;

    private StationPlacement currentPlacement;
    private boolean openSent;
    private int openWait;
    private boolean closeSent;
    private int closeWait;
    private int idleTicks;

    SmeltController(SmeltBody body, LongSupplier clock) {
        this(body, clock, SmeltDiagnostics.NONE);
    }

    SmeltController(SmeltBody body, LongSupplier clock, SmeltDiagnostics diagnostics) {
        this.body = body;
        this.clock = clock;
        this.diagnostics = diagnostics == null ? SmeltDiagnostics.NONE : diagnostics;
    }

    SmeltStatus status() {
        return status;
    }

    boolean isActive() {
        synchronized (lock) {
            return active;
        }
    }

    SmeltStatus start(String input, int count, String fuel) throws ClientException {
        return start(input, count, fuel, null);
    }

    SmeltStatus start(String input, int count, String fuel, String correlationId) throws ClientException {
        if (input == null
                || input.length() > MAX_ITEM_ID_LENGTH
                || !EquipController.ITEM_ID.matcher(input).matches()) {
            throw new ClientException(400, "invalid_item", "item must be a namespace:path resource id");
        }
        if (count < 1 || count > 64) {
            throw new ClientException(400, "invalid_count", "count must be between 1 and 64");
        }
        String requestedFuel = fuel == null ? DEFAULT_FUEL : fuel;
        if (requestedFuel.length() > MAX_ITEM_ID_LENGTH
                || !EquipController.ITEM_ID.matcher(requestedFuel).matches()) {
            throw new ClientException(400, "invalid_item", "fuel must be a namespace:path resource id");
        }
        if (!body.playerReady()) {
            throw new ClientException(409, "player_not_ready", "Connect and wait for the real LocalPlayer first");
        }
        synchronized (lock) {
            if (active) {
                throw new ClientException(409, "smelt_busy", "A smelt operation is already active");
            }
            active = true;
            this.correlationId = correlationId;
            this.input = input;
            this.fuel = requestedFuel;
            this.requested = count;
            this.inserted = 0;
            this.collected = 0;
            this.startedAt = clock.getAsLong();
            this.state = SmeltStatus.OPENING;
            this.error = null;
            this.stopReason = null;
            this.partialReason = null;
            this.lit = false;
            this.burnProgress = 0.0;
            this.cookProgress = 0.0;
            this.currentPlacement = null;
            this.openSent = false;
            this.openWait = 0;
            this.closeSent = false;
            this.closeWait = 0;
            this.idleTicks = 0;
            updateStatusLocked();
        }
        return status;
    }

    void onClientTick() {
        long now = clock.getAsLong();
        synchronized (lock) {
            if (!active) {
                return;
            }
            String cancellation = body.cancellationReason(expectsScreen());
            if (cancellation != null) {
                cancelLocked(cancellation);
                return;
            }
            String hazard = body.hazardReason();
            if (hazard != null) {
                failLocked(hazard, hazard);
                return;
            }
            if (now - startedAt > MAX_DURATION_MS) {
                failLocked("timeout", "timeout");
                return;
            }
            try {
                switch (state) {
                    case SmeltStatus.OPENING -> tickOpening();
                    case SmeltStatus.INSERTING -> tickInserting();
                    case SmeltStatus.SMELTING, SmeltStatus.COLLECTING -> tickSmelting();
                    case SmeltStatus.CLOSING -> tickClosing();
                    default -> {
                        // terminal states do nothing
                    }
                }
            } catch (ClientException exception) {
                failLocked(exception.code(), exception.code());
            } catch (Throwable throwable) {
                failLocked("smelt_failed", "smelt_failed");
            }
            if (active) {
                updateProgressLocked();
                updateStatusLocked();
            }
        }
    }

    void stop() {
        stop(null);
    }

    void stop(String correlationId) {
        synchronized (lock) {
            if (!active) {
                return;
            }
            if (correlationId != null) {
                this.correlationId = correlationId;
            }
            finishLocked(SmeltStatus.CANCELLED, "stop_requested", null);
        }
    }

    void disconnect() {
        disconnect(null);
    }

    void disconnect(String correlationId) {
        synchronized (lock) {
            if (!active) {
                return;
            }
            if (correlationId != null) {
                this.correlationId = correlationId;
            }
            finishLocked(SmeltStatus.DISCONNECTED, "connection_lost", "connection_lost");
        }
    }

    void reset() {
        synchronized (lock) {
            if (active) {
                closeQuietly();
                }
            active = false;
            state = SmeltStatus.IDLE;
            correlationId = null;
            input = null;
            fuel = null;
            requested = 0;
            inserted = 0;
            collected = 0;
            error = null;
            stopReason = null;
            partialReason = null;
            lit = false;
            burnProgress = 0.0;
            cookProgress = 0.0;
            status = SmeltStatus.idle();
        }
    }

    @Override
    public void close() {
        reset();
    }

    private void tickOpening() throws ClientException {
        if (body.furnaceMenuOpen()) {
            state = SmeltStatus.INSERTING;
            return;
        }
        if (currentPlacement == null) {
            // Only an existing furnace in the world may be used. Automatic
            // furnace placement is intentionally not supported; the owner (or
            // the generic /v1/block/place primitive) places it first.
            StationPlacement existing = body.findExistingStation(FURNACE_ITEM);
            if (existing == null) {
                failLocked(FURNACE_REQUIRED, FURNACE_REQUIRED);
                return;
            }
            currentPlacement = existing;
            openSent = false;
            openWait = 0;
        }
        if (!openSent) {
            if (!body.aimStation(currentPlacement)) {
                return;
            }
            body.openStation(currentPlacement);
            openSent = true;
            openWait = 0;
            return;
        }
        openWait++;
        if (openWait % 10 == 0) {
            body.openStation(currentPlacement);
        }
        if (openWait > OPEN_WAIT_TICKS) {
            // The furnace exists but could not be opened within the bounded
            // window. Never fall back to placing another one.
            failLocked(STATION_UNAVAILABLE, STATION_UNAVAILABLE);
        }
    }

    private void tickInserting() throws ClientException {
        if (!body.furnaceMenuOpen()) {
            failLocked("smelt_rejected", "smelt_rejected");
            return;
        }
        if (!body.smeltable(input)) {
            failLocked("not_smeltable", "not_smeltable");
            return;
        }
        if (body.slotCount(body.inputSlot()) > 0 && !body.slotItemMatches(body.inputSlot(), input)) {
            failLocked("smelt_rejected", "smelt_rejected");
            return;
        }
        if (body.slotCount(body.inputSlot()) <= 0) {
            int moved = body.insertInput(input);
            if (moved < 0) {
                failLocked("smelt_rejected", "smelt_rejected");
                return;
            }
            if (moved == 0) {
                failLocked("not_smeltable", "not_smeltable");
                return;
            }
            inserted += moved;
        }
        if (!body.fuel(fuel)) {
            failLocked("missing_fuel", "missing_fuel");
            return;
        }
        if (body.slotCount(body.fuelSlot()) <= 0) {
            int moved = body.insertFuel(fuel);
            if (moved < 0) {
                failLocked("missing_fuel", "missing_fuel");
                return;
            }
            if (moved == 0) {
                failLocked("fuel_exhausted", "fuel_exhausted");
                return;
            }
        }
        state = SmeltStatus.SMELTING;
        idleTicks = 0;
    }

    private void tickSmelting() throws ClientException {
        if (!body.furnaceMenuOpen()) {
            failLocked("smelt_rejected", "smelt_rejected");
            return;
        }
        if (body.resultPresent()) {
            int moved = body.collectResult();
            if (moved <= 0) {
                failLocked("inventory_full", "inventory_full");
                return;
            }
            collected += moved;
            idleTicks = 0;
            if (collected >= requested) {
                state = SmeltStatus.CLOSING;
                closeSent = false;
                closeWait = 0;
                return;
            }
        }
        boolean hasInput = body.slotCount(body.inputSlot()) > 0;
        if (!hasInput) {
            int moved = body.insertInput(input);
            if (moved > 0) {
                inserted += moved;
                idleTicks = 0;
                hasInput = true;
            } else if (moved == 0) {
                failLocked("not_smeltable", "not_smeltable");
                return;
            }
        }
        if (hasInput && body.slotCount(body.fuelSlot()) <= 0 && !body.lit()) {
            int moved = body.insertFuel(fuel);
            if (moved <= 0) {
                failLocked("fuel_exhausted", "fuel_exhausted");
                return;
            }
        }
        boolean idle = !hasInput && !body.lit() && !body.resultPresent();
        if (idle) {
            idleTicks++;
            if (idleTicks >= IDLE_END_TICKS) {
                if (collected > 0) {
                    partialReason = "input_empty";
                    state = SmeltStatus.CLOSING;
                    closeSent = false;
                    closeWait = 0;
                } else {
                    failLocked("smelt_rejected", "smelt_rejected");
                }
            }
        } else {
            idleTicks = 0;
        }
    }

    private void tickClosing() throws ClientException {
        if (!closeSent) {
            body.closeFurnaceMenu();
            closeSent = true;
            closeWait = 1;
            return;
        }
        if (closeWait > 0) {
            closeWait--;
            return;
        }
        finishLocked(SmeltStatus.ARRIVED, partialReason, null);
    }

    private void updateProgressLocked() {
        if (!body.furnaceMenuOpen()) {
            lit = false;
            burnProgress = 0.0;
            cookProgress = 0.0;
            return;
        }
        lit = body.lit();
        burnProgress = clamp(body.litProgress());
        cookProgress = clamp(body.burnProgress());
    }

    private void cancelLocked(String reason) {
        closeQuietly();
        String finishState = switch (reason) {
            case "disconnected", "player_not_ready" -> SmeltStatus.DISCONNECTED;
            default -> SmeltStatus.CANCELLED;
        };
        finishLocked(finishState, reason, reason);
    }

    private void failLocked(String reason, String finishError) {
        closeQuietly();
        finishLocked(SmeltStatus.FAILED, reason, finishError);
    }

    private void finishLocked(String finishState, String reason, String finishError) {
        closeQuietly();
        state = finishState;
        stopReason = reason;
        error = finishError;
        active = false;
        updateStatusLocked();
        try {
            diagnostics.record(correlationId, status);
        } catch (Throwable ignored) {
            // Diagnostics must not affect smelting.
        }
    }

    private void updateStatusLocked() {
        status = new SmeltStatus(
                state,
                input,
                fuel,
                requested,
                inserted,
                collected,
                lit,
                burnProgress,
                cookProgress,
                false,
                error,
                stopReason);
    }

    private boolean expectsScreen() {
        return openSent && !closeSent;
    }

    private void closeQuietly() {
        try {
            body.closeFurnaceMenu();
        } catch (Throwable ignored) {
            // terminal cleanup must continue
        }
    }

    private static double clamp(float value) {
        if (!Float.isFinite(value)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, value));
    }
}
