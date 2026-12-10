package dev.silian.client;

import java.util.List;
import java.util.function.LongSupplier;

/**
 * Bounded crafting state machine. Recipe selection happens once on the client
 * thread; afterwards one bounded action runs per client tick: open an existing
 * station, fill the crafting grid (recipe book first, fixed early-game manual
 * fallback second), move results and close. The controller never places a
 * station and never equips the crafted result: 3x3 crafts require an existing
 * crafting table in the world, and the crafted items stay in the inventory.
 * A screen opened by this controller (CraftingScreen) is allowed; any other
 * screen, pause, death or disconnect cancels the operation.
 */
final class CraftController implements AutoCloseable {
    static final long MAX_DURATION_MS = 30_000L;
    static final int MAX_ITEM_ID_LENGTH = 128;
    static final String STATION_ITEM = "minecraft:crafting_table";
    static final int OPEN_WAIT_TICKS = 40;
    static final int PLACE_RECIPE_WAIT_TICKS = 5;
    static final int MANUAL_RESULT_WAIT_TICKS = 10;
    static final int CRAFT_RESULT_WAIT_TICKS = 20;
    static final int MAX_EMPTY_RECIPE_CYCLES = 2;
    static final int MAX_CLEANUP_CLICKS = 16;

    private final CraftBody body;
    private final LongSupplier clock;
    private final CraftDiagnostics diagnostics;
    private final Object lock = new Object();
    private volatile CraftStatus status = CraftStatus.idle();

    private boolean active;
    private String item;
    private int requested;
    private CraftPlanner.Selection selection;
    private long startedAt;
    private String state = CraftStatus.IDLE;
    private String method = CraftStatus.METHOD_NONE;
    private String station = CraftStatus.STATION_NONE;
    private String missing;
    private String error;
    private String stopReason;
    private String partialReason;


    private int crafted;
    private int baseline;
    private StationPlacement currentPlacement;
    private int openWait;
    private boolean openSent;
    private int recipeWait;
    private List<CraftClick> manualSteps = List.of();
    private int manualIndex;
    private int manualWait;
    private int craftWait;
    private int resultWaitTicks;
    private int emptyRecipeCycles;
    private boolean closeSent;
    private int closeWait;
    private String correlationId;

    CraftController(CraftBody body, LongSupplier clock) {
        this(body, clock, CraftDiagnostics.NONE);
    }

    CraftController(CraftBody body, LongSupplier clock, CraftDiagnostics diagnostics) {
        this.body = body;
        this.clock = clock;
        this.diagnostics = diagnostics == null ? CraftDiagnostics.NONE : diagnostics;
    }

    CraftStatus status() {
        return status;
    }

    boolean isActive() {
        synchronized (lock) {
            return active;
        }
    }

    CraftStatus start(String item, int count, String station) throws ClientException {
        return start(item, count, station, null);
    }

    CraftStatus start(String item, int count, String station, String correlationId) throws ClientException {
        if (item == null || item.length() > MAX_ITEM_ID_LENGTH || !EquipController.ITEM_ID.matcher(item).matches()) {
            throw new ClientException(400, "invalid_item", "item must be a namespace:path resource id");
        }
        if (count < 1 || count > 64) {
            throw new ClientException(400, "invalid_count", "count must be between 1 and 64");
        }
        if (!CraftStatus.STATION_INVENTORY.equals(station)
                && !CraftStatus.STATION_TABLE.equals(station)
                && !"auto".equals(station)) {
            throw new ClientException(400, "invalid_station", "station must be auto, inventory or table");
        }
        synchronized (lock) {
            if (active) {
                throw new ClientException(409, "craft_busy", "A craft operation is already active");
            }
        }
        CraftPlanner.Selection resolved = body.resolve(item, count, station);
        synchronized (lock) {
            if (active) {
                throw new ClientException(409, "craft_busy", "A craft operation is already active");
            }
            active = true;
            this.correlationId = correlationId;
            this.item = item;
            this.requested = count;
            this.selection = resolved;
            this.startedAt = clock.getAsLong();
            this.state = CraftStatus.PREPARING;
            this.method = resolved.method();
            this.station = resolved.station();
            this.missing = resolved.missing();
            this.error = null;
            this.stopReason = null;
            this.partialReason = null;
            this.crafted = 0;
            this.baseline = 0;
            this.currentPlacement = null;
            this.openWait = 0;
            this.openSent = false;
            this.recipeWait = 0;
            this.manualSteps = List.of();
            this.manualIndex = 0;
            this.manualWait = 0;
            this.craftWait = 0;
            this.resultWaitTicks = 0;
            this.emptyRecipeCycles = 0;
            this.closeSent = false;
            this.closeWait = 0;
            // A craft must never start on top of leftovers from a previous
            // operation: park a carried stack back into the inventory and
            // clear the crafting grid before continuing.
            cleanupQuietly();
            if (!body.cursorEmpty()) {
                finishLocked(CraftStatus.FAILED, "cursor_occupied", "cursor_occupied");
                return status;
            }
            if (!resolved.success()) {
                if (CraftPlanner.CRAFTING_TABLE_REQUIRED.equals(resolved.error())) {
                    missing = STATION_ITEM;
                }
                finishLocked(CraftStatus.FAILED, resolved.error(), resolved.error());
                return status;
            }
            try {
                this.baseline = body.countItem(resolved.resultId());
            } catch (Throwable throwable) {
                this.baseline = 0;
            }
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
            if (now - startedAt > MAX_DURATION_MS) {
                failLocked("timeout", "timeout");
                return;
            }
            try {
                switch (state) {
                    case CraftStatus.PREPARING -> tickPreparing();
                    case CraftStatus.OPENING -> tickOpening();
                    case CraftStatus.PLACING_RECIPE -> tickPlacingRecipe();
                    case CraftStatus.CRAFTING -> tickCrafting();
                    case CraftStatus.CLOSING -> tickClosing();
                    default -> {
                        // terminal states do nothing
                    }
                }
            } catch (ClientException exception) {
                if (CraftPlanner.MISSING_MATERIALS.equals(exception.code())) {
                    if (missing == null) {
                        missing = missingIngredientsQuietly();
                    }
                    partialOrMissingLocked("missing_materials");
                } else {
                    failLocked(exception.code(), exception.code());
                }
            } catch (Throwable throwable) {
                failLocked("craft_failed", "craft_failed");
            }
            if (active) {
                updateCraftedLocked();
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
            finishLocked(CraftStatus.CANCELLED, "stop_requested", null);
        }
    }

    void disconnect() {
        synchronized (lock) {
            if (!active) {
                return;
            }
            finishLocked(CraftStatus.DISCONNECTED, "connection_lost", "connection_lost");
        }
    }

    void reset() {
        synchronized (lock) {
            if (active) {
                cleanupQuietly();
            }
            active = false;
            state = CraftStatus.IDLE;
            correlationId = null;
            item = null;
            requested = 0;
            selection = null;
            method = CraftStatus.METHOD_NONE;
            station = CraftStatus.STATION_NONE;
            missing = null;
            error = null;
            stopReason = null;
            partialReason = null;
            crafted = 0;
            baseline = 0;
            manualSteps = List.of();
            status = CraftStatus.idle();
        }
    }

    @Override
    public void close() {
        reset();
    }

    private void tickPreparing() throws ClientException {
        if (CraftStatus.STATION_INVENTORY.equals(station)) {
            if (body.craftingMenuOpen()) {
                // A crafting-table screen left over from an earlier operation
                // would hide the 2x2 inventory grid; close it first.
                body.closeCraftingMenu();
                return;
            }
            if (!body.inventoryMenuOpen()) {
                return;
            }
            state = CraftStatus.PLACING_RECIPE;
            manualSteps = null;
            recipeWait = 0;
            return;
        }
        StationPlacement existing = body.findExistingStation(STATION_ITEM);
        if (existing == null) {
            // Automatic station placement is intentionally not supported:
            // the owner (or the generic /v1/block/place primitive) must place
            // the crafting table first. Never consume a table item here.
            missing = STATION_ITEM;
            failLocked(CraftPlanner.CRAFTING_TABLE_REQUIRED, CraftPlanner.CRAFTING_TABLE_REQUIRED);
            return;
        }
        currentPlacement = existing;
        state = CraftStatus.OPENING;
        openSent = false;
        openWait = 0;
    }

    private void tickOpening() throws ClientException {
        if (body.craftingMenuOpen()) {
            state = CraftStatus.PLACING_RECIPE;
            manualSteps = null;
            recipeWait = 0;
            return;
        }
        if (currentPlacement == null) {
            failLocked("station_unavailable", "station_unavailable");
            return;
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
            // The table exists but could not be opened within the bounded
            // window. Never fall back to placing another one.
            failLocked("station_unavailable", "station_unavailable");
        }
    }

    private void tickPlacingRecipe() throws ClientException {
        int width = body.menuWidth();
        int height = body.menuHeight();
        if (CraftStatus.METHOD_RECIPE_BOOK.equals(method)) {
            if (recipeWait > 0) {
                recipeWait--;
                if (!body.gridEmpty()) {
                    state = CraftStatus.CRAFTING;
                    craftWait = 0;
                    return;
                }
                if (recipeWait == 0) {
                    switchToManual(width, height);
                }
                return;
            }
            body.placeRecipe(selection.handle(), false);
            recipeWait = PLACE_RECIPE_WAIT_TICKS;
            return;
        }
        CraftPlanner.ManualRecipe recipe = CraftPlanner.manualRecipe(selection.resultId());
        if (recipe == null) {
            failLocked(CraftPlanner.RECIPE_UNAVAILABLE, CraftPlanner.RECIPE_UNAVAILABLE);
            return;
        }
        if (!fits(recipe, width, height)) {
            missing = STATION_ITEM;
            failLocked(CraftPlanner.CRAFTING_TABLE_REQUIRED, CraftPlanner.CRAFTING_TABLE_REQUIRED);
            return;
        }
        if (manualSteps == null) {
            manualSteps = body.planManualPlacement(
                    selection.resultId(), selection.handle(), width, height, body.gridSlots());
            manualIndex = 0;
            manualWait = 0;
        }
        if (manualIndex < manualSteps.size()) {
            CraftClick click = manualSteps.get(manualIndex++);
            body.clickMenuSlot(click.slot(), click.button(), click.quickMove());
            return;
        }
        manualWait++;
        if (body.resultPresent()) {
            state = CraftStatus.CRAFTING;
            craftWait = 0;
            return;
        }
        if (manualWait > MANUAL_RESULT_WAIT_TICKS) {
            failLocked("craft_rejected", "craft_rejected");
        }
    }

    private void switchToManual(int width, int height) throws ClientException {
        CraftPlanner.ManualRecipe recipe = CraftPlanner.manualRecipe(selection.resultId());
        if (recipe == null || !fits(recipe, width, height)) {
            failLocked(CraftPlanner.RECIPE_UNAVAILABLE, CraftPlanner.RECIPE_UNAVAILABLE);
            return;
        }
        method = CraftStatus.METHOD_MANUAL;
        manualSteps = null;
        manualWait = 0;
        state = CraftStatus.PLACING_RECIPE;
    }

    private void tickCrafting() throws ClientException {
        if (body.resultPresent()) {
            int before = crafted;
            body.moveResult();
            updateCraftedLocked();
            if (crafted > before) {
                resultWaitTicks = 0;
                craftWait = 0;
                emptyRecipeCycles = 0;
                if (crafted >= requested) {
                    beginClosing();
                }
            } else {
                resultWaitTicks++;
                if (resultWaitTicks > CRAFT_RESULT_WAIT_TICKS) {
                    if (body.inventoryFull()) {
                        failLocked("inventory_full", "inventory_full");
                    } else {
                        failLocked("craft_rejected", "craft_rejected");
                    }
                }
            }
            return;
        }
        updateCraftedLocked();
        if (crafted >= requested) {
            beginClosing();
            return;
        }
        if (!body.gridEmpty()) {
            craftWait++;
            if (craftWait > CRAFT_RESULT_WAIT_TICKS) {
                failLocked("craft_rejected", "craft_rejected");
            }
            return;
        }
        craftWait = 0;
        emptyRecipeCycles++;
        if (emptyRecipeCycles > MAX_EMPTY_RECIPE_CYCLES) {
            partialOrMissingLocked("missing_materials");
            return;
        }
        if (CraftStatus.METHOD_RECIPE_BOOK.equals(method)) {
            state = CraftStatus.PLACING_RECIPE;
            recipeWait = 0;
            manualSteps = null;
        } else {
            state = CraftStatus.PLACING_RECIPE;
            manualSteps = null;
            manualWait = 0;
        }
    }

    private void beginClosing() {
        state = CraftStatus.CLOSING;
        closeSent = false;
        closeWait = 0;
    }

    private void tickClosing() throws ClientException {
        // Never close a menu while it still holds grid stacks or a carried
        // stack: put both back into the inventory first. This applies to both
        // the 2x2 inventory grid and the 3x3 crafting-table grid.
        int filled = body.firstFilledGridSlot();
        if (filled >= 0) {
            body.clickMenuSlot(filled, 0, true);
            return;
        }
        if (!body.cursorEmpty()) {
            int slot = body.emptyInventorySlot();
            if (slot >= 0) {
                body.clickMenuSlot(slot, 0, false);
                return;
            }
            // No empty inventory slot: closing is the only way to let the
            // server return/drop the carried stack.
            if (!closeSent) {
                body.closeCraftingMenu();
                closeSent = true;
                closeWait = 1;
                return;
            }
        }
        if (!CraftStatus.STATION_INVENTORY.equals(station)) {
            if (!closeSent) {
                body.closeCraftingMenu();
                closeSent = true;
                closeWait = 1;
                return;
            }
            if (closeWait > 0) {
                closeWait--;
                return;
            }
        }
        // Crafted results stay in the inventory: no automatic equip/hotbar
        // selection happens here (or anywhere else in the craft flow).
        finishLocked(CraftStatus.ARRIVED, partialReason, null);
    }

    private void partialOrMissingLocked(String reason) {
        if (crafted > 0) {
            partialReason = reason;
            missing = null;
            if (!CraftStatus.CLOSING.equals(state)) {
                beginClosing();
            }
            updateStatusLocked();
            return;
        }
        failLocked(reason, reason);
    }

    private void cancelLocked(String reason) {
        String finishState = switch (reason) {
            case "disconnected", "player_not_ready" -> CraftStatus.DISCONNECTED;
            default -> CraftStatus.CANCELLED;
        };
        finishLocked(finishState, reason, reason);
    }

    private void failLocked(String reason, String finishError) {
        finishLocked(CraftStatus.FAILED, reason, finishError);
    }

    private void finishLocked(String finishState, String reason, String finishError) {
        cleanupQuietly();
        state = finishState;
        stopReason = reason;
        error = finishError;
        active = false;
        updateStatusLocked();
        try {
            diagnostics.record(correlationId, status);
        } catch (Throwable ignored) {
            // Diagnostics must not affect crafting.
        }
    }

    private void updateCraftedLocked() {
        if (selection == null || selection.resultId() == null) {
            return;
        }
        try {
            int count = Math.max(0, body.countItem(selection.resultId()) - baseline);
            if (count > crafted) {
                crafted = count;
            }
        } catch (Throwable ignored) {
            // status keeps the last observed count
        }
    }

    private void updateStatusLocked() {
        status = new CraftStatus(
                state,
                item,
                requested,
                crafted,
                selection == null ? null : selection.recipeId(),
                selection != null && selection.recipeKnown(),
                method,
                station,
                false,
                false,
                missing,
                error,
                stopReason);
    }

    private boolean expectsScreen() {
        return CraftStatus.STATION_TABLE.equals(station) && openSent && !closeSent;
    }

    private static boolean fits(CraftPlanner.ManualRecipe recipe, int width, int height) {
        return recipe.width() <= width && recipe.height() <= height;
    }

    /**
     * Terminal/boundary hygiene: park a carried stack in an empty inventory
     * slot, quick-move every crafting-grid stack back to the inventory and
     * close the container. Every step is best-effort; a stale cursor is the
     * only condition callers must still verify, so it can never leak into the
     * next craft.
     */
    private void cleanupQuietly() {
        try {
            for (int attempt = 0; attempt < MAX_CLEANUP_CLICKS && !body.cursorEmpty(); attempt++) {
                int slot = body.emptyInventorySlot();
                if (slot < 0) {
                    break;
                }
                body.clickMenuSlot(slot, 0, false);
            }
            for (int attempt = 0; attempt < MAX_CLEANUP_CLICKS; attempt++) {
                int filled = body.firstFilledGridSlot();
                if (filled < 0) {
                    break;
                }
                body.clickMenuSlot(filled, 0, true);
            }
        } catch (Throwable ignored) {
            // Terminal cleanup must continue; the cursor check above/below is
            // the authoritative guard.
        }
        try {
            body.closeCraftingMenu();
        } catch (Throwable ignored) {
            // terminal cleanup must continue
        }
    }

    private String missingIngredientsQuietly() {
        if (selection == null || selection.resultId() == null) {
            return missing;
        }
        try {
            String detail = body.missingIngredients(selection.resultId());
            if (detail != null && !detail.isBlank()) {
                return detail;
            }
        } catch (Throwable ignored) {
            // Status keeps the resolver-provided missing value.
        }
        return missing;
    }
}
