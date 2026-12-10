package dev.silian.client;

import dev.silian.client.debug.DebugBlockOpObserver;
import dev.silian.client.nav.NavBlockOps;
import dev.silian.client.nav.OpResult;
import dev.silian.client.nav.PlaceAckTracker;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Live M4b1b2 {@link NavBlockOps} adapter on top of the existing single-block
 * break/place primitives.
 *
 * <p>The adapter owns one private {@link BreakController} and one private
 * {@link PlaceController}; they are never shared with the owner-facing
 * {@code /v1/break} and {@code /v1/place} controllers. Navigation therefore
 * cannot steal an owner operation, and an owner stop cannot silently complete a
 * navigation operation without a live world observation.
 *
 * <h2>Break</h2>
 * <p>{@link #breakBlock(int, int, int)} reads the actual registry block id,
 * refuses an unloaded/air target, then lets {@link BreakController} perform the
 * existing preflight (id match, destroy speed, face, reach, support/hazard) and
 * the shared {@link GatherBreakSession} (tool selection, aim, START/SWING/STOP
 * packets). {@link #poll()} advances that controller once per client tick.
 * {@link OpResult#done()} is only returned after the live client block state is
 * air; a session failure is {@code FAILED} and a preflight refusal is
 * {@code REJECTED}. A controller that never observes air is cancelled at
 * {@link #CONFIRM_TIMEOUT_TICKS} and reported as {@code TIMEOUT}.
 *
 * <h2>Place</h2>
 * <p>{@link #placeBlock(int, int, int)} chooses an ordered throwaway block id
 * from the hotbar/offhand (selected slot first) using
 * {@link NavBlockOpsPolicy}, verifies that the live placement geometry contains
 * one of the five legal support faces, then starts the existing
 * {@link PlaceController}. That controller owns replaceability, item availability,
 * support/face selection, reach, line of sight, aiming and the single
 * {@code useItemOn} click. Vanilla writes that click as a client prediction
 * before the server ack, so a placement is only {@code DONE} after the chosen
 * block id remains present at the target cell for
 * {@link #PLACE_STABILITY_TICKS} consecutive client ticks and has not rolled
 * back. This is a best-effort prediction/rollback window, not a server-ack
 * proof; placement is disabled in the {@code acceptance} preset until a real
 * denied-place case is recorded, while {@code custom} can still opt in. A
 * rollback or a different block id fails with {@code place_rolled_back}; any
 * confirmation timeout is {@code FAILED}/{@code TIMEOUT}.
 *
 * <p>The selected hotbar slot is restored on every failure, timeout and cancel.
 * Main-inventory-only blocks are not executable: the existing place primitive
 * deliberately never moves items between slots, so a generic block that is only
 * in the main inventory ends as {@code item_unavailable}. The live candidate
 * scan still reads the inventory so the adapter fails closed with that specific
 * reason instead of pretending a block is available.
 *
 * <h2>Door (B4a)</h2>
 * <p>{@link #openDoor(int, int, int)} is a separate, small live session: it
 * refuses unloaded/non-door/iron/out-of-reach targets, no-ops an already-open
 * door, then uses the existing {@link NavBody} aim/cancellation path and one
 * vanilla {@code useItemOn} click from {@link MinecraftDoorBody}. It only
 * reports {@code DONE} after the live door state is observed open, so the
 * executor's fresh-snapshot check cannot see a stale closed door. A door is
 * never broken and no break/place controller is started. The adapter poll
 * budget is the same {@link #CONFIRM_TIMEOUT_TICKS}; reach uses the existing
 * place/break interaction margin.
 *
 * <p>All methods are called on the client tick thread. Exceptions are contained
 * inside the adapter; a broken body/controller returns {@code REJECTED} or
 * {@code FAILED} rather than escaping the navigation tick.
 */
final class MinecraftNavBlockOps implements NavBlockOps {

    /**
     * Adapter-side confirmation budget in client ticks. It is deliberately
     * shorter than {@link dev.silian.client.nav.NavBlockExecutor}'s route budget
     * (the engine configures 120) and leaves room for ordinary server lag.
     */
    static final int CONFIRM_TIMEOUT_TICKS = 80;

    /**
     * Consecutive client ticks the placed block id must remain unchanged before
     * this adapter reports {@code DONE}. Vanilla's {@code useItemOn} writes a
     * client prediction before the server ack, so this is a best-effort
     * rollback/stability window, not a server-ack proof. Placement is therefore
     * disabled in the {@code acceptance} preset until a real denied-place case
     * is recorded; custom owners can still opt in.
     */
    static final int PLACE_STABILITY_TICKS = PlaceAckTracker.DEFAULT_STABILITY_TICKS;

    /** Ordered source of executable place-block ids and the selected hotbar slot. */
    interface PlaceItemSource {
        /** Block ids the existing place primitive can use without moving items. */
        List<String> candidates();

        /** Current hotbar slot, or {@code -1} when no player is available. */
        int selectedSlot();

        /** Selects one hotbar slot (client state plus carried-item packet). */
        void selectSlot(int slot);
    }

    /**
     * B4a live door interaction seam. The adapter only asks for facts, one aim
     * step and one normal use-item-on click; the existing place/break
     * controllers and the B2b door geometry are reused unchanged.
     */
    interface DoorBody {
        /** Null when the interaction may continue, otherwise a cancellation code. */
        String cancellationReason();

        /** Live door facts for one block cell. */
        DoorFacts factsAt(int x, int y, int z) throws ClientException;

        /** One aim step toward the door; true once the crosshair is close enough. */
        boolean aimAt(int x, int y, int z) throws ClientException;

        /** One ordinary use-item-on interaction with the door. */
        void open(int x, int y, int z) throws ClientException;

        double distanceFromEye(int x, int y, int z) throws ClientException;

        double blockInteractionRange();
    }

    /** One immutable live door fact sample. */
    record DoorFacts(boolean loaded, boolean door, boolean wooden, boolean iron, boolean open) {
        static DoorFacts unloaded() {
            return new DoorFacts(false, false, false, false, false);
        }

        static DoorFacts notDoor() {
            return new DoorFacts(true, false, false, false, false);
        }
    }

    private final BreakBody breakBody;
    private final PlaceBody placeBody;
    private final PlaceItemSource items;
    private final DoorBody doorBody;
    private final BreakController breaker;
    private final PlaceController placer;

    private Pending pending;
    private DoorPending doorPending;
    private DebugBlockOpObserver debugObserver;
    private int waitTicks;
    private int previousSlot = -1;
    private PlaceAckTracker placeAck;
    private boolean doorClicked;

    /**
     * Production constructor: wires the existing live gather/place bodies plus
     * the B4a live door body on top of the existing nav body aim/cancel path.
     */
    MinecraftNavBlockOps(
            Minecraft minecraft, BreakBody breakBody, PlaceBody placeBody, NavBody navBody) {
        this(
                breakBody,
                placeBody,
                new LivePlaceItemSource(minecraft),
                new MinecraftDoorBody(minecraft, Objects.requireNonNull(navBody, "navBody")));
    }

    /** Test/DI constructor; every Minecraft dependency is a seam. */
    MinecraftNavBlockOps(
            BreakBody breakBody, PlaceBody placeBody, PlaceItemSource items) {
        this(breakBody, placeBody, items, null);
    }

    /** Full test/DI constructor with an explicit door seam. */
    MinecraftNavBlockOps(
            BreakBody breakBody,
            PlaceBody placeBody,
            PlaceItemSource items,
            DoorBody doorBody) {
        this.breakBody = Objects.requireNonNull(breakBody, "breakBody");
        this.placeBody = Objects.requireNonNull(placeBody, "placeBody");
        this.items = Objects.requireNonNull(items, "items");
        this.doorBody = doorBody;
        this.breaker = new BreakController(breakBody);
        this.placer = new PlaceController(placeBody);
    }

    /**
     * Installs the optional D1 debug observer. The adapter never requires it;
     * observer failures are contained below and cannot affect navigation.
     */
    void setDebugObserver(DebugBlockOpObserver observer) {
        this.debugObserver = observer;
    }

    @Override
    public OpResult breakBlock(int x, int y, int z) {
        if (busy()) {
            return OpResult.rejected("block_op_busy");
        }
        placeAck = null;
        String cancellation = quietCancellation(breakBody);
        if (cancellation != null) {
            return OpResult.rejected(cancellation);
        }
        String blockId;
        try {
            blockId = breakBody.blockIdAt(new GatherBlock(x, y, z));
        } catch (ClientException exception) {
            return OpResult.rejected(exception.code());
        } catch (RuntimeException exception) {
            return OpResult.rejected("break_unavailable");
        }
        if (blockId == null || blockId.isBlank()) {
            return OpResult.rejected("invalid_target");
        }
        notifyPrediction("break", x, y, z, blockId);
        previousSlot = quietSelectedSlot();
        try {
            BreakStatus status = breaker.start(new BreakSpec(blockId, x, y, z));
            OpResult result = mapBreakStart(status, x, y, z);
            if (pending == null) {
                notifySettled(new Pending(true, blockId, x, y, z), result);
            }
            return result;
        } catch (ClientException exception) {
            restoreSelectedSlot();
            notifyRejected("break", x, y, z, blockId, exception.code());
            return OpResult.rejected(exception.code());
        } catch (RuntimeException exception) {
            restoreSelectedSlot();
            notifyRejected("break", x, y, z, blockId, "break_unavailable");
            return OpResult.rejected("break_unavailable");
        }
    }

    @Override
    public OpResult placeBlock(int x, int y, int z) {
        if (busy()) {
            return OpResult.rejected("block_op_busy");
        }
        placeAck = null;
        String cancellation = quietCancellation(placeBody);
        if (cancellation != null) {
            return OpResult.rejected(cancellation);
        }
        String blockId;
        try {
            blockId = NavBlockOpsPolicy.chooseThrowaway(items.candidates());
        } catch (RuntimeException exception) {
            return OpResult.rejected("item_unavailable");
        }
        if (blockId == null) {
            return OpResult.rejected("item_unavailable");
        }
        GatherBlock placementCell = new GatherBlock(x, y, z);
        try {
            List<PlaceSupport> supports = navSupports(placementCell, blockId);
            if (supports.isEmpty()) {
                return OpResult.rejected(
                        sawFiveFaceSupport ? "no_place_against_face" : "no_support");
            }
            if (!placeBody.withinWorldBorder(placementCell)) {
                return OpResult.rejected(PlacementRules.TARGET_OUTSIDE_WORLD_BORDER);
            }
            String targetBlocker = placeBody.placementBlocker(placementCell, null);
            if (targetBlocker != null) {
                return OpResult.rejected(targetBlocker);
            }
            String supportBlocker = null;
            boolean anySupportClear = false;
            for (PlaceSupport support : supports) {
                String blocker = placeBody.placementBlocker(placementCell, support);
                if (blocker == null) {
                    anySupportClear = true;
                    break;
                }
                if (supportBlocker == null) {
                    supportBlocker = blocker;
                }
            }
            if (!anySupportClear) {
                return OpResult.rejected(
                        supportBlocker == null ? "no_place_against_face" : supportBlocker);
            }
        } catch (ClientException exception) {
            return OpResult.rejected(exception.code());
        } catch (RuntimeException exception) {
            return OpResult.rejected("place_unavailable");
        }
        notifyPrediction("place", x, y, z, blockId);
        previousSlot = quietSelectedSlot();
        try {
            PlaceStatus status = placer.start(new PlaceSpec(blockId, x, y, z));
            OpResult result = mapPlaceStart(status, blockId, x, y, z);
            if (pending == null) {
                notifySettled(new Pending(false, blockId, x, y, z), result);
            }
            return result;
        } catch (ClientException exception) {
            restoreSelectedSlot();
            notifyRejected("place", x, y, z, blockId, exception.code());
            return OpResult.rejected(exception.code());
        } catch (RuntimeException exception) {
            restoreSelectedSlot();
            notifyRejected("place", x, y, z, blockId, "place_unavailable");
            return OpResult.rejected("place_unavailable");
        }
    }

    private boolean sawFiveFaceSupport;

    /**
     * Filters the live support candidates to the five legal placement faces and
     * the B4b Baritone place-against rule. The live place body can enumerate
     * every adjacent shape (slabs/stairs included); navigation must use only a
     * face Baritone would use, so those candidates are dropped rather than
     * silently changing the planned edge. {@code sawFiveFaceSupport} keeps the
     * older {@code no_support} reason for a genuinely absent five-face support
     * and reports {@code no_place_against_face} when a face existed but was not
     * shape-full/inside the border.
     */
    private List<PlaceSupport> navSupports(GatherBlock placementCell, String blockId)
            throws ClientException {
        List<PlaceSupport> returned = placeBody.supports(placementCell, blockId);
        List<PlaceSupport> accepted = new ArrayList<>();
        sawFiveFaceSupport = false;
        if (returned == null) {
            return accepted;
        }
        for (PlaceSupport support : returned) {
            if (!NavBlockOpsPolicy.isFiveFaceSupport(placementCell, support)) {
                continue;
            }
            sawFiveFaceSupport = true;
            if (placeBody.canPlaceAgainst(
                    new GatherBlock(support.baseX(), support.baseY(), support.baseZ()))) {
                accepted.add(support);
            }
        }
        return accepted;
    }

    /**
     * B4a open: preflight the live lower door cell, then aim and send one normal
     * use-item-on click on later {@link #poll()} ticks. {@code DONE} is only
     * reported after the live block state is observed open; the executor then
     * revalidates the remaining route and requires {@code isClosedDoor} false
     * again from a fresh snapshot. The adapter never breaks the door and never
     * calls the break controller.
     */
    @Override
    public OpResult openDoor(int x, int y, int z) {
        if (busy()) {
            return OpResult.rejected("block_op_busy");
        }
        DoorBody doors = doorBody;
        if (doors == null) {
            return OpResult.rejected("door_open_unsupported");
        }
        String cancellation = quietCancellation(doors);
        if (cancellation != null) {
            return OpResult.rejected(cancellation);
        }
        DoorFacts facts;
        try {
            facts = doors.factsAt(x, y, z);
        } catch (ClientException exception) {
            return OpResult.rejected(exception.code());
        } catch (RuntimeException exception) {
            return OpResult.rejected("door_unavailable");
        }
        if (facts == null) {
            return OpResult.rejected("door_unavailable");
        }
        if (!facts.loaded()) {
            return OpResult.rejected("door_unloaded");
        }
        if (!facts.door()) {
            return OpResult.rejected("door_unsupported");
        }
        if (facts.iron()) {
            return OpResult.rejected("door_iron");
        }
        if (!facts.wooden()) {
            return OpResult.rejected("door_not_wooden");
        }
        if (facts.open()) {
            return OpResult.done("door_already_open");
        }
        try {
            double reach = PlaceController.reachFor(doors.blockInteractionRange());
            if (!(doors.distanceFromEye(x, y, z) <= reach)) {
                return OpResult.rejected("door_out_of_reach");
            }
        } catch (ClientException exception) {
            return OpResult.rejected(exception.code());
        } catch (RuntimeException exception) {
            return OpResult.rejected("door_unavailable");
        }
        doorPending = new DoorPending(x, y, z);
        doorClicked = false;
        waitTicks = 0;
        return OpResult.accepted("door_opening");
    }

    @Override
    public OpResult poll() {
        if (doorPending != null) {
            return pollDoor();
        }
        Pending current = pending;
        if (current == null) {
            return OpResult.failed("no_operation");
        }
        OpResult result;
        try {
            result = current.breakOp() ? pollBreak() : pollPlace();
        } catch (RuntimeException exception) {
            cancel();
            return OpResult.failed("adapter_exception");
        }
        if (pending == null) {
            notifySettled(current, result);
        }
        return result;
    }

    @Override
    public boolean isBusy() {
        return busy();
    }

    @Override
    public void cancel() {
        Pending current = pending;
        pending = null;
        doorPending = null;
        doorClicked = false;
        waitTicks = 0;
        placeAck = null;
        try {
            if (current != null && current.breakOp()) {
                breaker.cancel("navigation_cancelled");
            } else if (current != null) {
                placer.cancel("navigation_cancelled");
            } else {
                if (breaker.isActive()) {
                    breaker.cancel("navigation_cancelled");
                }
                if (placer.isActive()) {
                    placer.cancel("navigation_cancelled");
                }
            }
        } catch (RuntimeException ignored) {
            // Best effort: cancellation must never throw into the executor.
        } finally {
            restoreSelectedSlot();
        }
        if (current != null) {
            notifyCancelled(current);
        }
    }

    private OpResult pollBreak() {
        Pending current = pending;
        breaker.onClientTick();
        BreakStatus status = breaker.status();
        if (BreakStatus.DONE.equals(status.state())) {
            pending = null;
            waitTicks = 0;
            return OpResult.done("break_confirmed");
        }
        if (BreakStatus.FAILED.equals(status.state())) {
            pending = null;
            waitTicks = 0;
            restoreSelectedSlot();
            return OpResult.failed(reason(status.error(), status.stopReason(), "break_failed"));
        }
        if (BreakStatus.CANCELLED.equals(status.state())) {
            pending = null;
            waitTicks = 0;
            restoreSelectedSlot();
            return OpResult.failed(reason(status.stopReason(), null, "break_cancelled"));
        }
        if (current == null || BreakStatus.IDLE.equals(status.state())) {
            pending = null;
            waitTicks = 0;
            restoreSelectedSlot();
            return OpResult.failed("break_lost");
        }
        waitTicks++;
        if (waitTicks >= CONFIRM_TIMEOUT_TICKS) {
            pending = null;
            waitTicks = 0;
            try {
                breaker.cancel("navigation_timeout");
            } catch (RuntimeException ignored) {
                // Timeout still returns; the session abort is best effort.
            }
            restoreSelectedSlot();
            return OpResult.timeout("break_timeout");
        }
        return OpResult.accepted("breaking");
    }

    private OpResult pollPlace() {
        placer.onClientTick();
        PlaceStatus status = placer.status();
        if (PlaceStatus.DONE.equals(status.state())) {
            Pending current = pending;
            if (current == null) {
                return OpResult.failed("place_lost");
            }
            String actual;
            try {
                actual = placeBody.blockIdAt(
                        new GatherBlock(current.x(), current.y(), current.z()));
            } catch (ClientException exception) {
                pending = null;
                waitTicks = 0;
                placeAck = null;
                restoreSelectedSlot();
                return OpResult.failed(exception.code());
            } catch (RuntimeException exception) {
                pending = null;
                waitTicks = 0;
                placeAck = null;
                restoreSelectedSlot();
                return OpResult.failed("place_unavailable");
            }
            if (placeAck == null) {
                // PlaceController only observed the block once. From here the
                // adapter requires the same id for the full stability window;
                // this is a local prediction window, not a server ack.
                placeAck = PlaceAckTracker.afterPrediction(
                        current.blockId(), PLACE_STABILITY_TICKS);
            }
            PlaceAckTracker.Snapshot ack = placeAck.observe(actual);
            switch (ack.state()) {
                case CONFIRMED -> {
                    pending = null;
                    waitTicks = 0;
                    // Keep the tracker until the debug observer has read the
                    // final stable count; the next operation resets it.
                    return OpResult.done(ack.reason());
                }
                case ROLLED_BACK, REPLACED -> {
                    // The predicted block did not stick (server denial/rollback
                    // or another block change). Never report DONE for that.
                    pending = null;
                    waitTicks = 0;
                    placeAck = null;
                    restoreSelectedSlot();
                    return OpResult.failed(ack.reason());
                }
                case TIMEOUT -> {
                    pending = null;
                    waitTicks = 0;
                    placeAck = null;
                    restoreSelectedSlot();
                    return OpResult.timeout(ack.reason());
                }
                case PENDING -> {
                    waitTicks++;
                    if (waitTicks >= CONFIRM_TIMEOUT_TICKS) {
                        pending = null;
                        waitTicks = 0;
                        placeAck = null;
                        restoreSelectedSlot();
                        return OpResult.timeout("place_timeout");
                    }
                    return OpResult.accepted(ack.reason());
                }
            }
        }
        if (PlaceStatus.FAILED.equals(status.state())) {
            pending = null;
            waitTicks = 0;
            restoreSelectedSlot();
            return OpResult.failed(reason(status.error(), status.stopReason(), "place_failed"));
        }
        if (PlaceStatus.CANCELLED.equals(status.state())) {
            pending = null;
            waitTicks = 0;
            restoreSelectedSlot();
            return OpResult.failed(reason(status.stopReason(), null, "place_cancelled"));
        }
        if (PlaceStatus.IDLE.equals(status.state())) {
            pending = null;
            waitTicks = 0;
            restoreSelectedSlot();
            return OpResult.failed("place_lost");
        }
        waitTicks++;
        if (waitTicks >= CONFIRM_TIMEOUT_TICKS) {
            pending = null;
            waitTicks = 0;
            try {
                placer.cancel("navigation_timeout");
            } catch (RuntimeException ignored) {
                // Timeout still returns; the click confirmation is abandoned.
            }
            restoreSelectedSlot();
            return OpResult.timeout("place_timeout");
        }
        return OpResult.accepted("placing");
    }

    /**
     * One client tick of the door interaction. Aiming and the confirmation wait
     * share the same bounded {@link #CONFIRM_TIMEOUT_TICKS} budget; the engine's
     * route-level operation budget is deliberately larger.
     */
    private OpResult pollDoor() {
        DoorPending current = doorPending;
        if (current == null) {
            return OpResult.failed("no_operation");
        }
        DoorBody doors = doorBody;
        if (doors == null) {
            doorPending = null;
            waitTicks = 0;
            return OpResult.failed("door_open_unsupported");
        }
        DoorFacts facts;
        try {
            facts = doors.factsAt(current.x(), current.y(), current.z());
        } catch (ClientException exception) {
            clearDoor();
            return OpResult.failed(exception.code());
        } catch (RuntimeException exception) {
            clearDoor();
            return OpResult.failed("door_unavailable");
        }
        if (facts == null || !facts.loaded() || !facts.door()) {
            clearDoor();
            return OpResult.failed("door_changed");
        }
        if (facts.open()) {
            clearDoor();
            return OpResult.done("door_confirmed");
        }
        if (!doorClicked) {
            boolean aimed;
            try {
                aimed = doors.aimAt(current.x(), current.y(), current.z());
            } catch (ClientException exception) {
                clearDoor();
                return OpResult.failed(exception.code());
            } catch (RuntimeException exception) {
                clearDoor();
                return OpResult.failed("door_unavailable");
            }
            if (!aimed) {
                waitTicks++;
                if (waitTicks >= CONFIRM_TIMEOUT_TICKS) {
                    clearDoor();
                    return OpResult.timeout("door_timeout");
                }
                return OpResult.accepted("door_aiming");
            }
            try {
                doors.open(current.x(), current.y(), current.z());
            } catch (ClientException exception) {
                clearDoor();
                return OpResult.failed(exception.code());
            } catch (RuntimeException exception) {
                clearDoor();
                return OpResult.failed("door_open_failed");
            }
            doorClicked = true;
            waitTicks = 0;
            return OpResult.accepted("door_opening");
        }
        waitTicks++;
        if (waitTicks >= CONFIRM_TIMEOUT_TICKS) {
            clearDoor();
            return OpResult.timeout("door_timeout");
        }
        return OpResult.accepted("door_opening");
    }

    private void clearDoor() {
        doorPending = null;
        doorClicked = false;
        waitTicks = 0;
    }

    private OpResult mapBreakStart(BreakStatus status, int x, int y, int z) {
        if (status == null) {
            restoreSelectedSlot();
            return OpResult.rejected("break_unavailable");
        }
        return switch (status.state()) {
            case BreakStatus.DONE -> {
                waitTicks = 0;
                yield OpResult.done("break_confirmed");
            }
            case BreakStatus.FAILED -> {
                restoreSelectedSlot();
                yield OpResult.rejected(reason(status.error(), status.stopReason(), "break_rejected"));
            }
            case BreakStatus.CANCELLED -> {
                restoreSelectedSlot();
                yield OpResult.rejected(reason(status.stopReason(), null, "break_cancelled"));
            }
            case BreakStatus.BREAKING -> {
                pending = new Pending(true, status.block(), x, y, z);
                waitTicks = 0;
                yield OpResult.accepted("breaking");
            }
            default -> {
                restoreSelectedSlot();
                yield OpResult.rejected("break_unavailable");
            }
        };
    }

    private OpResult mapPlaceStart(PlaceStatus status, String blockId, int x, int y, int z) {
        if (status == null) {
            restoreSelectedSlot();
            return OpResult.rejected("place_unavailable");
        }
        return switch (status.state()) {
            case PlaceStatus.DONE -> {
                pending = new Pending(false, blockId, x, y, z);
                waitTicks = 0;
                placeAck = null;
                yield OpResult.accepted("place_confirming");
            }
            case PlaceStatus.FAILED -> {
                restoreSelectedSlot();
                yield OpResult.rejected(reason(status.error(), status.stopReason(), "place_rejected"));
            }
            case PlaceStatus.CANCELLED -> {
                restoreSelectedSlot();
                yield OpResult.rejected(reason(status.stopReason(), null, "place_cancelled"));
            }
            case PlaceStatus.PLACING -> {
                pending = new Pending(false, blockId, x, y, z);
                waitTicks = 0;
                placeAck = null;
                yield OpResult.accepted("placing");
            }
            default -> {
                restoreSelectedSlot();
                yield OpResult.rejected("place_unavailable");
            }
        };
    }

    private boolean busy() {
        return pending != null
                || doorPending != null
                || breaker.isActive()
                || placer.isActive();
    }

    private int quietSelectedSlot() {
        try {
            return items.selectedSlot();
        } catch (RuntimeException exception) {
            return -1;
        }
    }

    private void restoreSelectedSlot() {
        int restore = previousSlot;
        previousSlot = -1;
        if (restore < 0) {
            return;
        }
        try {
            if (items.selectedSlot() != restore) {
                items.selectSlot(restore);
            }
        } catch (RuntimeException ignored) {
            // Best-effort client-state restore; never fail the operation twice.
        }
    }

    private static String quietCancellation(BreakBody body) {
        try {
            return body.cancellationReason();
        } catch (RuntimeException exception) {
            return "player_not_ready";
        }
    }

    private static String quietCancellation(PlaceBody body) {
        try {
            return body.cancellationReason();
        } catch (RuntimeException exception) {
            return "player_not_ready";
        }
    }

    private static String quietCancellation(DoorBody body) {
        try {
            return body.cancellationReason();
        } catch (RuntimeException exception) {
            return "player_not_ready";
        }
    }

    private static String reason(String first, String second, String fallback) {
        String value = NavBlockOpsPolicy.reasonOrEmpty(first);
        if (value.isEmpty()) {
            value = NavBlockOpsPolicy.reasonOrEmpty(second);
        }
        return value.isEmpty() ? fallback : value;
    }

    private void notifyPrediction(String kind, int x, int y, int z, String blockId) {
        DebugBlockOpObserver observer = debugObserver;
        if (observer == null) {
            return;
        }
        try {
            observer.onPrediction(kind, x, y, z, blockId);
        } catch (RuntimeException ignored) {
            // Debug observation must never affect navigation.
        }
    }

    private void notifySettled(Pending current, OpResult result) {
        DebugBlockOpObserver observer = debugObserver;
        if (observer == null) {
            return;
        }
        try {
            observer.onSettled(
                    current.breakOp() ? "break" : "place",
                    current.x(),
                    current.y(),
                    current.z(),
                    current.blockId(),
                    result != null && result.isSuccess(),
                    result == null ? null : result.reason(),
                    placeAck == null ? 0 : Math.max(0, placeAck.snapshot().stableTicks()));
        } catch (RuntimeException ignored) {
            // Debug observation must never affect navigation.
        }
    }

    private void notifyRejected(String kind, int x, int y, int z, String blockId, String reason) {
        DebugBlockOpObserver observer = debugObserver;
        if (observer == null) {
            return;
        }
        try {
            observer.onSettled(kind, x, y, z, blockId, false, reason, 0);
        } catch (RuntimeException ignored) {
            // Debug observation must never affect navigation.
        }
    }

    private void notifyCancelled(Pending current) {
        DebugBlockOpObserver observer = debugObserver;
        if (observer == null) {
            return;
        }
        try {
            observer.onSettled(
                    current.breakOp() ? "break" : "place",
                    current.x(),
                    current.y(),
                    current.z(),
                    current.blockId(),
                    false,
                    "cancelled",
                    placeAck == null ? 0 : Math.max(0, placeAck.snapshot().stableTicks()));
        } catch (RuntimeException ignored) {
            // Debug observation must never affect navigation.
        }
    }

    private record Pending(boolean breakOp, String blockId, int x, int y, int z) {}

    private record DoorPending(int x, int y, int z) {}

    /**
     * Live hotbar/offhand candidate source. The order is selected slot first,
     * then the remaining hotbar slots, then the offhand; the first generic
     * throwaway id is the one the place primitive can use without moving items.
     * Only a full-cube {@link BlockItem} without a block entity is executable,
     * so beds/doors/signs/containers and non-full shapes fail closed.
     */
    static final class LivePlaceItemSource implements PlaceItemSource {
        private final Minecraft minecraft;

        LivePlaceItemSource(Minecraft minecraft) {
            this.minecraft = Objects.requireNonNull(minecraft, "minecraft");
        }

        @Override
        public List<String> candidates() {
            LocalPlayer player = minecraft.player;
            if (player == null || minecraft.level == null) {
                return List.of();
            }
            Set<String> ids = new LinkedHashSet<>();
            int selected = player.getInventory().selected;
            add(ids, player.getInventory().getItem(selected), player);
            for (int slot = 0; slot < 9; slot++) {
                add(ids, player.getInventory().getItem(slot), player);
            }
            add(ids, player.getOffhandItem(), player);
            // Main inventory is scanned for diagnostics/eligibility only. The
            // existing place primitive deliberately never moves items between
            // slots, so a main-inventory-only id fails closed as
            // item_unavailable in PlaceController's preflight.
            for (int slot = 9; slot < 36; slot++) {
                add(ids, player.getInventory().getItem(slot), player);
            }
            return List.copyOf(ids);
        }

        @Override
        public int selectedSlot() {
            LocalPlayer player = minecraft.player;
            return player == null ? -1 : player.getInventory().selected;
        }

        @Override
        public void selectSlot(int slot) {
            LocalPlayer player = minecraft.player;
            if (player == null || slot < 0 || slot > 8 || player.getInventory().selected == slot) {
                return;
            }
            player.getInventory().selected = slot;
            if (player.connection != null) {
                player.connection.send(new ServerboundSetCarriedItemPacket(slot));
            }
        }

        private void add(Set<String> ids, ItemStack stack, LocalPlayer player) {
            if (stack == null || stack.isEmpty() || !(stack.getItem() instanceof BlockItem blockItem)) {
                return;
            }
            Block block = blockItem.getBlock();
            if (block == null || block.defaultBlockState().isAir()) {
                return;
            }
            String id = BuiltInRegistries.BLOCK.getKey(block).toString();
            if (!NavBlockOpsPolicy.isGenericThrowaway(id)) {
                return;
            }
            if (block instanceof BedBlock
                    || block instanceof DoorBlock
                    || block instanceof SignBlock
                    || block instanceof FallingBlock) {
                return;
            }
            try {
                BlockState state = block.defaultBlockState();
                if (state.hasBlockEntity()
                        || !state.isCollisionShapeFullBlock(
                                minecraft.level, player.blockPosition())) {
                    return;
                }
            } catch (RuntimeException exception) {
                return;
            }
            ids.add(id);
        }
    }
}
