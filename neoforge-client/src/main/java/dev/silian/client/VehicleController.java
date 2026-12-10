package dev.silian.client;

import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * Single-flight vehicle primitive controller. It owns only the mount/
 * dismount/control lifecycle and never plans a route: paths, destinations,
 * speed policy and "where to go" stay with L1/L0 (and L2 navigation for
 * player-on-foot movement). It is deliberately independent from
 * {@link LocalPlayerController}'s navigation and flight core; the player
 * controller only forwards the per-tick input write and calls
 * {@link #onClientTick()}.
 *
 * <p>Wire semantics follow the vanilla client / mineflayer mapping:
 * <ul>
 *   <li>mount = use-entity interaction (mineflayer {@code bot.mount}), then
 *       wait for the server's passenger update on the client tick;</li>
 *   <li>dismount = the vanilla sneak input that makes the server's
 *       {@code Player.rideTick} stop riding (mineflayer {@code bot.dismount});</li>
 *   <li>control = hold the vanilla riding Input fields for a bounded wall-clock
 *       window, released on the tick deadline or by {@code stop}.</li>
 * </ul>
 *
 * <p>All failures are fail closed: unknown target, occupied seat, out-of-reach
 * target, unsupported/not-rideable type, blocked screen, lowered connection,
 * player death/spectator and server non-confirmation are reported as stable
 * reason codes and never silently converted into success. No step retries a
 * rejected mount or fabricates a vehicle.
 */
final class VehicleController {
    static final String REASON_NO_VEHICLE = "no_vehicle";
    static final String REASON_OUT_OF_REACH = "out_of_reach";
    static final String REASON_OCCUPIED = "occupied";
    static final String REASON_NOT_RIDEABLE = "not_rideable";
    static final String REASON_SERVER_REJECTED = "server_rejected";
    static final String REASON_SCREEN_OPEN = "screen_open";
    static final String REASON_DISCONNECTED = "disconnected";
    static final String REASON_VEHICLE_BUSY = "vehicle_busy";
    static final String REASON_ALREADY_MOUNTED = "already_mounted";
    static final String REASON_NOT_CONTROLLABLE = "not_controllable";
    static final String REASON_PLAYER_NOT_READY = "player_not_ready";

    /** 40 client ticks (about 2 s at 20 tps) for the server to attach/detach. */
    static final int MOUNT_TIMEOUT_TICKS = 40;

    static final int DISMOUNT_TIMEOUT_TICKS = 40;

    /**
     * Vanilla horse jump is charged while the jump flag is held and fired on
     * the release edge. E6 therefore holds the requested jump for this many
     * client ticks and then lets the normal input tick clear it, which produces
     * the same press/release edge a player key would. The latch keeps steering
     * for the rest of the requested duration.
     */
    static final int JUMP_HOLD_TICKS = 8;

    private final VehicleBody body;
    private final LongSupplier clock;
    private final Consumer<VehicleStatus> observer;

    private String state = VehicleStatus.IDLE;
    private String action = VehicleStatus.ACTION_NONE;
    private String reason;
    private String error;
    private boolean mounted;
    private Integer entityId;
    private String type;
    private String variant;
    private Integer seat;
    private int targetEntityId = -1;
    private double targetRadius;
    private int ticksRemaining;
    private VehicleControls controls = VehicleControls.NONE;
    private long controlsEndAtMillis;
    private int jumpPulseTicks;

    VehicleController(VehicleBody body, LongSupplier clock, Consumer<VehicleStatus> observer) {
        if (body == null || clock == null) {
            throw new NullPointerException("body and clock are required");
        }
        this.body = body;
        this.clock = clock;
        this.observer = observer == null ? status -> {} : observer;
    }

    synchronized VehicleStatus status() {
        return statusLocked();
    }

    /**
     * Start a use-entity mount of {@code entityId}. The optional
     * {@code expectedType} is a defensive caller guard against entity-id reuse;
     * when set it must match the loaded entity's registry id.
     */
    synchronized VehicleStatus startMount(
            int entityId, String expectedType, double radius, String correlationId)
            throws ClientException {
        if (VehicleStatus.MOUNTING.equals(state) || VehicleStatus.DISMOUNTING.equals(state)) {
            throw new ClientException(
                    409, REASON_VEHICLE_BUSY, "A vehicle mount/dismount is already in progress");
        }
        requireAvailableLocked();
        if (!body.playerReady()) {
            throw new ClientException(
                    409, REASON_PLAYER_NOT_READY, "Connect and wait for the real LocalPlayer first");
        }
        VehicleFact current = body.currentVehicle();
        if (current != null) {
            if (current.entityId() == entityId) {
                syncMountedLocked(current);
                state = VehicleStatus.MOUNTED;
                action = VehicleStatus.ACTION_MOUNT;
                reason = null;
                error = null;
                publishLocked();
                return statusLocked();
            }
            throw new ClientException(
                    409, REASON_ALREADY_MOUNTED, "Dismount the current vehicle before mounting another");
        }
        VehicleFact target = body.target(entityId, radius);
        if (target == null) {
            throw new ClientException(
                    409, REASON_NO_VEHICLE, "No loaded vehicle with that entity id within the bounded radius");
        }
        if (expectedType != null && !expectedType.equals(target.type())) {
            throw new ClientException(
                    409, REASON_NO_VEHICLE, "The loaded entity type does not match the requested vehicle type");
        }
        if (!target.rideable()) {
            throw new ClientException(
                    409, REASON_NOT_RIDEABLE, "That entity cannot be mounted by a use-entity interaction");
        }
        if (target.occupied() && (target.seats() == null || target.passengers() >= target.seats())) {
            throw new ClientException(409, REASON_OCCUPIED, "That vehicle has no free seat");
        }
        if (!target.inReach()) {
            throw new ClientException(
                    409, REASON_OUT_OF_REACH, "Move closer to the vehicle before mounting");
        }
        body.mount(target);
        state = VehicleStatus.MOUNTING;
        action = VehicleStatus.ACTION_MOUNT;
        reason = null;
        error = null;
        mounted = false;
        this.entityId = target.entityId();
        this.type = target.type();
        this.variant = target.variant();
        seat = null;
        targetEntityId = target.entityId();
        targetRadius = radius;
        ticksRemaining = MOUNT_TIMEOUT_TICKS;
        clearControlsLocked();
        publishLocked();
        return statusLocked();
    }

    /** Start the vanilla sneak-based dismount and wait for the passenger fact. */
    synchronized VehicleStatus startDismount(String correlationId) throws ClientException {
        if (VehicleStatus.MOUNTING.equals(state) || VehicleStatus.DISMOUNTING.equals(state)) {
            throw new ClientException(
                    409, REASON_VEHICLE_BUSY, "A vehicle mount/dismount is already in progress");
        }
        requireAvailableLocked();
        VehicleFact current = body.currentVehicle();
        if (current == null) {
            mounted = false;
            state = VehicleStatus.IDLE;
            this.entityId = null;
            type = null;
            variant = null;
            seat = null;
            clearControlsLocked();
            throw new ClientException(409, REASON_NO_VEHICLE, "The player is not riding a vehicle");
        }
        clearControlsLocked();
        body.clearInput();
        syncMountedLocked(current);
        state = VehicleStatus.DISMOUNTING;
        action = VehicleStatus.ACTION_DISMOUNT;
        reason = null;
        error = null;
        targetEntityId = current.entityId();
        ticksRemaining = DISMOUNT_TIMEOUT_TICKS;
        publishLocked();
        return statusLocked();
    }

    /**
     * Hold controls while riding. The vehicle's catalog/vanilla facts decide
     * whether this player is the controlling passenger (boat first seat,
     * saddled horse, saddled pig/strider with the vanilla steering item);
     * minecarts have no steering input in vanilla and report {@code rails}.
     */
    synchronized VehicleStatus startControl(VehicleControlSpec spec, String correlationId)
            throws ClientException {
        if (spec == null) {
            throw new ClientException(400, "invalid_control", "A control request is required");
        }
        spec.validate();
        if (VehicleStatus.MOUNTING.equals(state) || VehicleStatus.DISMOUNTING.equals(state)) {
            throw new ClientException(
                    409, REASON_VEHICLE_BUSY, "A vehicle mount/dismount is already in progress");
        }
        requireAvailableLocked();
        VehicleFact current = body.currentVehicle();
        if (current == null) {
            mounted = false;
            state = VehicleStatus.IDLE;
            this.entityId = null;
            type = null;
            variant = null;
            seat = null;
            clearControlsLocked();
            throw new ClientException(409, REASON_NO_VEHICLE, "The player is not riding a vehicle");
        }
        if (!current.controllable()) {
            throw new ClientException(
                    409,
                    REASON_NOT_CONTROLLABLE,
                    current.controlReason() == null
                            ? "The current vehicle cannot be steered from this seat"
                            : "The current vehicle cannot be steered: " + current.controlReason());
        }
        syncMountedLocked(current);
        state = VehicleStatus.MOUNTED;
        action = VehicleStatus.ACTION_CONTROL;
        reason = null;
        error = null;
        controls = new VehicleControls(
                true, spec.forward(), spec.back(), spec.left(), spec.right(), spec.jump(), 0L);
        jumpPulseTicks = spec.jump() ? JUMP_HOLD_TICKS : 0;
        controlsEndAtMillis = clock.getAsLong() + spec.durationMs();
        publishLocked();
        return statusLocked();
    }

    /** Release the control latch without dismounting. Safe when nothing is held. */
    synchronized VehicleStatus stop(String correlationId) {
        clearControlsLocked();
        body.clearInput();
        action = VehicleStatus.ACTION_STOP;
        reason = null;
        error = null;
        publishLocked();
        return statusLocked();
    }

    /**
     * Owner-stop/disconnect path: release input and collapse an in-flight
     * mount/dismount to the real passenger fact. It never dismounts on its own.
     */
    synchronized VehicleStatus cancel(String stopReason) {
        clearControlsLocked();
        body.clearInput();
        VehicleFact current = body.currentVehicle();
        if (current == null) {
            mounted = false;
            state = VehicleStatus.IDLE;
            entityId = null;
            type = null;
            variant = null;
            seat = null;
            targetEntityId = -1;
        } else {
            syncMountedLocked(current);
            state = VehicleStatus.MOUNTED;
        }
        action = VehicleStatus.ACTION_STOP;
        reason = null;
        error = null;
        publishLocked();
        return statusLocked();
    }

    /** Disconnect/reset: forget mount state, clear input, never send a packet. */
    synchronized void disconnect() {
        clearControlsLocked();
        body.clearInput();
        mounted = false;
        state = VehicleStatus.IDLE;
        action = VehicleStatus.ACTION_NONE;
        entityId = null;
        type = null;
        variant = null;
        seat = null;
        targetEntityId = -1;
        reason = null;
        error = null;
    }

    /**
     * One client tick of lifecycle work: confirm the mount, confirm the
     * dismount, release expired/invalidated controls and adopt an externally
     * mounted vehicle for status/control. Input itself is written by
     * {@link LocalPlayerController} from {@link #inputPlan()} while riding.
     */
    synchronized void onClientTick() {
        if (jumpPulseTicks > 0) {
            jumpPulseTicks--;
        }
        if (VehicleStatus.MOUNTING.equals(state)) {
            tickMountingLocked();
            return;
        }
        if (VehicleStatus.DISMOUNTING.equals(state)) {
            tickDismountingLocked();
            return;
        }
        if (VehicleStatus.MOUNTED.equals(state)) {
            tickMountedLocked();
            return;
        }
        // idle/failed: reflect a vehicle the player entered outside E6 (normal
        // right-click), so status/facts and the control primitive agree.
        VehicleFact current = body.currentVehicle();
        if (current != null) {
            syncMountedLocked(current);
            state = VehicleStatus.MOUNTED;
            action = VehicleStatus.ACTION_NONE;
            reason = null;
            error = null;
        } else if (VehicleStatus.FAILED.equals(state)) {
            // Keep the terminal failure visible until a new operation starts.
            mounted = false;
        }
    }

    private void tickMountingLocked() {
        String cancellation = body.cancellationReason();
        if (cancellation != null) {
            failLocked(cancellation, "The client became unavailable while mounting");
            return;
        }
        VehicleFact current = body.currentVehicle();
        if (current != null) {
            if (current.entityId() != targetEntityId) {
                failLocked(
                        REASON_SERVER_REJECTED,
                        "The server attached the player to a different vehicle");
                return;
            }
            syncMountedLocked(current);
            state = VehicleStatus.MOUNTED;
            action = VehicleStatus.ACTION_MOUNT;
            reason = null;
            error = null;
            publishLocked();
            return;
        }
        if (body.target(targetEntityId, targetRadius) == null) {
            failLocked(REASON_NO_VEHICLE, "The target vehicle is no longer loaded/within radius");
            return;
        }
        if (--ticksRemaining <= 0) {
            failLocked(REASON_SERVER_REJECTED, "The server did not attach the player within the timeout");
        }
    }

    private void tickDismountingLocked() {
        if (!body.mounted()) {
            mounted = false;
            state = VehicleStatus.IDLE;
            action = VehicleStatus.ACTION_DISMOUNT;
            entityId = null;
            type = null;
            variant = null;
            seat = null;
            targetEntityId = -1;
            reason = null;
            error = null;
            clearControlsLocked();
            body.clearInput();
            publishLocked();
            return;
        }
        String cancellation = body.cancellationReason();
        if (cancellation != null) {
            failLocked(cancellation, "The client became unavailable while dismounting");
            return;
        }
        if (--ticksRemaining <= 0) {
            failLocked(REASON_SERVER_REJECTED, "The server did not detach the player within the timeout");
        }
    }

    private void tickMountedLocked() {
        VehicleFact current = body.currentVehicle();
        if (current == null) {
            mounted = false;
            state = VehicleStatus.IDLE;
            action = VehicleStatus.ACTION_NONE;
            entityId = null;
            type = null;
            variant = null;
            seat = null;
            targetEntityId = -1;
            clearControlsLocked();
            reason = null;
            error = null;
            publishLocked();
            return;
        }
        syncMountedLocked(current);
        if (controls.active()) {
            if (clock.getAsLong() >= controlsEndAtMillis) {
                clearControlsLocked();
                // Do not clear input.jumping here: the next vanilla input tick
                // turns the still-set flag into the jump release edge.
                body.releaseControls();
                publishLocked();
            } else if (!current.controllable()) {
                clearControlsLocked();
                body.clearInput();
                reason = REASON_NOT_CONTROLLABLE;
                error = current.controlReason() == null
                        ? "The current seat lost control of the vehicle"
                        : "The current seat lost control: " + current.controlReason();
                publishLocked();
            }
        }
    }

    /**
     * Per-tick input plan for {@link LocalPlayerController}: the control latch
     * while mounted, or the vanilla sneak plan while dismounting. Null means
     * the primitive writes no input this tick.
     */
    synchronized VehicleInputPlan inputPlan() {
        if (VehicleStatus.DISMOUNTING.equals(state) && body.mounted()) {
            return VehicleInputPlan.DISMOUNT;
        }
        if (!VehicleStatus.MOUNTED.equals(state) || !controls.active()) {
            return null;
        }
        if (!body.mounted()) {
            return null;
        }
        long remaining = controlsEndAtMillis - clock.getAsLong();
        if (remaining <= 0) {
            return null;
        }
        return new VehicleInputPlan(
                controls.forward(),
                controls.back(),
                controls.left(),
                controls.right(),
                controls.jump() && jumpPulseTicks > 0,
                false,
                remaining);
    }

    /** Test/diagnostic visibility: whether the sneak dismount is in flight. */
    synchronized boolean isDismounting() {
        return VehicleStatus.DISMOUNTING.equals(state);
    }

    /** Test/diagnostic visibility: live control latch (inactive when null). */
    synchronized VehicleControls activeControls() {
        if (!VehicleStatus.MOUNTED.equals(state) || !controls.active()) {
            return null;
        }
        long remaining = controlsEndAtMillis - clock.getAsLong();
        if (remaining <= 0) {
            return null;
        }
        return new VehicleControls(
                true,
                controls.forward(),
                controls.back(),
                controls.left(),
                controls.right(),
                jumpHeldLocked(),
                remaining);
    }

    /** Jump is a bounded pulse, so the reported latch reflects the real input. */
    private boolean jumpHeldLocked() {
        return controls.jump() && jumpPulseTicks > 0;
    }

    private void requireAvailableLocked() throws ClientException {
        String cancellation = body.cancellationReason();
        if (cancellation != null) {
            throw new ClientException(409, cancellation, "The client cannot run the vehicle primitive now");
        }
    }

    private void syncMountedLocked(VehicleFact current) {
        mounted = true;
        entityId = current.entityId();
        type = current.type();
        variant = current.variant();
        seat = current.seat();
        targetEntityId = current.entityId();
    }

    private void clearControlsLocked() {
        controls = VehicleControls.NONE;
        controlsEndAtMillis = 0L;
        jumpPulseTicks = 0;
    }

    private void failLocked(String reasonCode, String detail) {
        state = VehicleStatus.FAILED;
        reason = reasonCode;
        error = detail;
        mounted = body.mounted();
        clearControlsLocked();
        body.clearInput();
        publishLocked();
    }

    private VehicleStatus statusLocked() {
        VehicleControls snapshot = VehicleControls.NONE;
        if (VehicleStatus.MOUNTED.equals(state) && controls.active()) {
            long remaining = Math.max(0L, controlsEndAtMillis - clock.getAsLong());
            snapshot = new VehicleControls(
                    true,
                    controls.forward(),
                    controls.back(),
                    controls.left(),
                    controls.right(),
                    jumpHeldLocked(),
                    remaining);
        }
        return new VehicleStatus(
                state, action, mounted, entityId, type, variant, seat, snapshot, reason, error);
    }

    private void publishLocked() {
        try {
            observer.accept(statusLocked());
        } catch (Throwable ignored) {
            // Diagnostics must never affect the primitive.
        }
    }
}
