package dev.silian.client;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/**
 * E7 elytra primitive controller. It owns the chest-slot equip lifecycle and
 * the bounded flight primitives (takeoff/glide/boost/land/stop). It never
 * plans a route, never writes a velocity/delta-movement value and never sends a
 * hand-rolled packet: flight control is the vanilla look vector plus the jump
 * key edge; boosting is a normal right-click on a firework rocket.
 *
 * <p>Vanilla mapping (1.21.1):
 * <ul>
 *   <li>START_FALL_FLYING is sent by {@code LocalPlayer.aiStep} only on a jump
 *       edge while airborne with a fly-enabled chest elytra; the takeoff state
 *       machine therefore presses jump, releases it for one tick, then presses
 *       again and waits for several consecutive {@code isFallFlying()} ticks.</li>
 *   <li>Elytra physics use the player's look angle; a glide pulse only moves
 *       {@code xRot}/{@code yRot} at a bounded rate (the same values a mouse
 *       turn writes) and never spoofs movement.</li>
 *   <li>A firework boost is the vanilla use-item path only while fall-flying;
 *       the server spawns the attached rocket and consumes the stack, and the
 *       controller confirms a rocket/count change before reporting success.</li>
 *   <li>Landing chooses one bounded safe candidate from the L2 scan and steers
 *       the look vector toward it; touchdown is the vanilla on-ground fact.</li>
 * </ul>
 *
 * <p>All failures are stable, fail-closed reason codes. Other L2 actions are
 * gated while an operation runs or the player is fall-flying, so a glide never
 * races navigation/combat/vehicle input.
 */
final class ElytraController {
    /** Matches the E1 equip budget: at most two seconds of click/confirm work. */
    static final long MAX_EQUIP_MS = 2_000L;

    /** Client ticks allowed for the server to publish the chest slot update. */
    static final int EQUIP_CONFIRM_TICKS = 20;

    /** Whole-takeoff budget: 40 client ticks (about 2 s at 20 tps). */
    static final int TAKEOFF_TIMEOUT_TICKS = 40;

    /** Consecutive fall-flying ticks required before takeoff is confirmed. */
    static final int TAKEOFF_CONFIRM_TICKS = 3;

    /** Client ticks allowed for the server to spawn/consume the firework. */
    static final int BOOST_CONFIRM_TICKS = 20;

    /** Status refresh cadence for the stored equipped fact. */
    private static final int EQUIPMENT_REFRESH_TICKS = 20;

    private final ElytraBody body;
    private final InventoryBody inventory;
    private final LongSupplier clock;
    private final Consumer<ElytraStatus> observer;

    private String state = ElytraStatus.IDLE;
    private String action = ElytraStatus.ACTION_NONE;
    private String reason;
    private String error;
    private boolean equipped;
    private boolean fallFlying;
    private int boosts;
    private Integer fireworkSlot;
    private int tickCounter;

    // Equip lifecycle.
    private List<Integer> equipClicks = List.of();
    private int equipIndex;
    private long equipStartedAt;
    private int equipConfirmTicks;
    private boolean equipVerifying;

    // Glide/land steering latch.
    private String controlKind;
    private float controlPitch;
    private float controlYaw;
    private long controlEndAt;
    private Integer landTargetX;
    private Integer landTargetY;
    private Integer landTargetZ;

    // Takeoff lifecycle.
    private int takeoffTick;
    private boolean takeoffStartedOnGround;
    private int takeoffFlyTicks;
    private boolean takeoffBoostRequested;

    // Boost lifecycle.
    private int boostConfirmTicks;
    private int boostBaseline;
    private boolean boostOffhand;

    ElytraController(
            ElytraBody body,
            InventoryBody inventory,
            LongSupplier clock,
            Consumer<ElytraStatus> observer) {
        if (body == null || inventory == null || clock == null) {
            throw new NullPointerException("body, inventory and clock are required");
        }
        this.body = body;
        this.inventory = inventory;
        this.clock = clock;
        this.observer = observer == null ? status -> {} : observer;
    }

    synchronized ElytraStatus status() {
        return statusLocked();
    }

    // ---------------------------------------------------------------------
    // Equip
    // ---------------------------------------------------------------------

    /**
     * Start the chest-slot equip. When the chest already holds the best
     * available elytra this is an idempotent success with no clicks.
     */
    synchronized ElytraStatus equip(String correlationId) throws ClientException {
        if (busy()) {
            throw new ClientException(
                    409, ElytraPolicy.ELYTRA_BUSY, "An elytra operation is already in progress");
        }
        requireAvailable();
        if (!body.playerReady()) {
            throw new ClientException(
                    409, ElytraPolicy.PLAYER_NOT_READY, "Connect and wait for the real LocalPlayer first");
        }
        ElytraMotion motion = safeMotion();
        if (motion.fallFlying()) {
            throw new ClientException(
                    409,
                    ElytraPolicy.INVALID_STATE,
                    "Land or stop gliding before swapping the chest slot");
        }
        ElytraEquipPlanner.Plan plan = ElytraEquipPlanner.plan(inventory.snapshot());
        if (!plan.success()) {
            throw new ClientException(
                    409, plan.error(), "Cannot equip an elytra: " + plan.error());
        }
        action = ElytraStatus.ACTION_EQUIP;
        reason = null;
        error = null;
        fireworkSlot = null;
        fallFlying = false;
        if (plan.alreadyEquipped()) {
            state = ElytraStatus.IDLE;
            equipped = true;
            equipClicks = List.of();
            equipIndex = 0;
            equipVerifying = false;
            publishLocked();
            return statusLocked();
        }
        equipClicks = plan.clicks();
        equipIndex = 0;
        equipStartedAt = clock.getAsLong();
        equipConfirmTicks = EQUIP_CONFIRM_TICKS;
        equipVerifying = false;
        equipped = false;
        state = ElytraStatus.EQUIPPING;
        publishLocked();
        return statusLocked();
    }

    // ---------------------------------------------------------------------
    // Takeoff
    // ---------------------------------------------------------------------

    /**
     * Start a vanilla takeoff from the ground or from an existing fall, then
     * optionally use one firework after flight is confirmed. The preflight
     * gate is {@link ElytraPolicy#takeoffReason}; a failure throws before any
     * input is written.
     */
    synchronized ElytraStatus takeoff(boolean boostRequested, String correlationId)
            throws ClientException {
        if (busy()) {
            throw new ClientException(
                    409, ElytraPolicy.ELYTRA_BUSY, "An elytra operation is already in progress");
        }
        requireAvailable();
        if (!body.playerReady()) {
            throw new ClientException(
                    409, ElytraPolicy.PLAYER_NOT_READY, "Connect and wait for the real LocalPlayer first");
        }
        ElytraEquipment equipment = body.equipment();
        ElytraMotion motion = safeMotion();
        ElytraHazards hazards = safeHazards();
        String gate = ElytraPolicy.takeoffReason(equipment, motion, hazards, boostRequested);
        if (gate != null) {
            throw new ClientException(409, gate, gateMessage(gate));
        }
        equipped = equipment.chest().elytra();
        fireworkSlot = null;
        reason = null;
        error = null;
        fallFlying = motion.fallFlying();
        if (fallFlying) {
            if (boostRequested) {
                return startBoostLocked(equipment, motion);
            }
            state = ElytraStatus.GLIDING;
            action = ElytraStatus.ACTION_TAKEOFF;
            publishLocked();
            return statusLocked();
        }
        state = ElytraStatus.TAKING_OFF;
        action = ElytraStatus.ACTION_TAKEOFF;
        takeoffTick = 0;
        takeoffFlyTicks = 0;
        takeoffStartedOnGround = motion.onGround();
        takeoffBoostRequested = boostRequested;
        clearControlLocked();
        publishLocked();
        return statusLocked();
    }

    // ---------------------------------------------------------------------
    // Glide
    // ---------------------------------------------------------------------

    /** Start a bounded look-control pulse. It replaces any previous pulse. */
    synchronized ElytraStatus glide(ElytraGlideSpec spec, String correlationId)
            throws ClientException {
        if (spec == null) {
            throw new ClientException(400, "invalid_control", "A glide request is required");
        }
        spec.validate();
        if (busy()) {
            throw new ClientException(
                    409, ElytraPolicy.ELYTRA_BUSY, "An elytra operation is already in progress");
        }
        requireAvailable();
        if (!body.playerReady()) {
            throw new ClientException(
                    409, ElytraPolicy.PLAYER_NOT_READY, "Connect and wait for the real LocalPlayer first");
        }
        ElytraEquipment equipment = body.equipment();
        ElytraMotion motion = safeMotion();
        String gate = ElytraPolicy.flightReason(equipment, motion);
        if (gate != null) {
            throw new ClientException(409, gate, gateMessage(gate));
        }
        action = ElytraStatus.ACTION_GLIDE;
        state = ElytraStatus.GLIDING;
        reason = null;
        error = null;
        equipped = true;
        fallFlying = true;
        fireworkSlot = null;
        controlKind = ElytraPolicy.CONTROL_GLIDE;
        controlEndAt = clock.getAsLong() + spec.durationMs();
        controlYaw = (float) PlayerAim.wrapDegrees(
                motion.yaw() + (spec.yawDelta() == null ? 0.0F : spec.yawDelta()));
        controlPitch = spec.pitch() == null ? motion.pitch() : spec.pitch();
        clearLandTargetLocked();
        publishLocked();
        return statusLocked();
    }

    // ---------------------------------------------------------------------
    // Boost
    // ---------------------------------------------------------------------

    /** Use exactly one firework rocket through the vanilla right-click path. */
    synchronized ElytraStatus boost(String correlationId) throws ClientException {
        if (busy()) {
            throw new ClientException(
                    409, ElytraPolicy.ELYTRA_BUSY, "An elytra operation is already in progress");
        }
        requireAvailable();
        if (!body.playerReady()) {
            throw new ClientException(
                    409, ElytraPolicy.PLAYER_NOT_READY, "Connect and wait for the real LocalPlayer first");
        }
        ElytraEquipment equipment = body.equipment();
        ElytraMotion motion = safeMotion();
        String gate = ElytraPolicy.flightReason(equipment, motion);
        if (gate != null) {
            throw new ClientException(409, gate, gateMessage(gate));
        }
        return startBoostLocked(equipment, motion);
    }

    private ElytraStatus startBoostLocked(ElytraEquipment equipment, ElytraMotion motion)
            throws ClientException {
        if (equipment.fireworks().rocketActive()) {
            throw new ClientException(
                    409,
                    ElytraPolicy.BOOST_ACTIVE,
                    "A firework rocket of this player is already boosting the glide");
        }
        if (!equipment.fireworks().usable()) {
            throw new ClientException(
                    409,
                    ElytraPolicy.NO_FIREWORK,
                    "No firework rocket in the hotbar or offhand");
        }
        int slot = equipment.fireworks().usableSlot();
        boolean offhand = slot < 0 && equipment.fireworks().offhand();
        if (slot >= 0) {
            inventory.selectHotbar(slot);
        }
        body.useFirework(offhand);
        action = ElytraStatus.ACTION_BOOST;
        state = ElytraStatus.BOOSTING;
        reason = null;
        error = null;
        equipped = equipment.chest().elytra();
        fallFlying = motion.fallFlying();
        fireworkSlot = slot >= 0 ? slot : null;
        boostOffhand = offhand;
        boostBaseline = equipment.fireworks().totalCount();
        boostConfirmTicks = BOOST_CONFIRM_TICKS;
        publishLocked();
        return statusLocked();
    }

    // ---------------------------------------------------------------------
    // Land / stop
    // ---------------------------------------------------------------------

    /**
     * Steer toward the best bounded safe landing candidate. With no safe
     * candidate the primitive fails {@code no_landing} instead of choosing a
     * dangerous spot. Already on the ground is an idempotent success.
     */
    synchronized ElytraStatus land(ElytraLandSpec spec, String correlationId)
            throws ClientException {
        if (spec == null) {
            throw new ClientException(400, "invalid_duration_ms", "A land request is required");
        }
        spec.validate();
        if (busy()) {
            throw new ClientException(
                    409, ElytraPolicy.ELYTRA_BUSY, "An elytra operation is already in progress");
        }
        requireAvailable();
        if (!body.playerReady()) {
            throw new ClientException(
                    409, ElytraPolicy.PLAYER_NOT_READY, "Connect and wait for the real LocalPlayer first");
        }
        ElytraEquipment equipment = body.equipment();
        ElytraMotion motion = safeMotion();
        if (!motion.fallFlying()) {
            if (motion.onGround()) {
                state = ElytraStatus.LANDED;
                action = ElytraStatus.ACTION_LAND;
                equipped = equipment.chest().elytra();
                fallFlying = false;
                reason = null;
                error = null;
                clearControlLocked();
                publishLocked();
                return statusLocked();
            }
            throw new ClientException(
                    409, ElytraPolicy.NOT_GLIDING, gateMessage(ElytraPolicy.NOT_GLIDING));
        }
        String gate = ElytraPolicy.flightReason(equipment, motion);
        if (gate != null) {
            throw new ClientException(409, gate, gateMessage(gate));
        }
        ElytraLandingScan scan = body.landingScan(ElytraScanOptions.defaults());
        if (scan == null || scan.candidates().isEmpty()) {
            throw new ClientException(
                    409,
                    ElytraPolicy.NO_LANDING,
                    "No safe dry landing candidate inside the bounded scan");
        }
        ElytraLanding target = scan.candidates().get(0);
        state = ElytraStatus.LANDING;
        action = ElytraStatus.ACTION_LAND;
        reason = null;
        error = null;
        equipped = true;
        fallFlying = true;
        fireworkSlot = null;
        controlKind = ElytraPolicy.CONTROL_LAND;
        controlEndAt = clock.getAsLong() + spec.durationMs();
        landTargetX = target.x();
        landTargetY = target.y();
        landTargetZ = target.z();
        aimAtLandTargetLocked(motion);
        publishLocked();
        return statusLocked();
    }

    /**
     * Release the steering/takeoff latch. It does not stop vanilla fall flying
     * (there is no safe packet for that and the primitive must not fabricate a
     * flight-state change); a pending boost/equip confirmation is left to
     * finish on its own short timeout.
     */
    synchronized ElytraStatus stop(String correlationId) {
        clearControlLocked();
        ElytraMotion motion = safeMotion();
        fallFlying = motion.fallFlying();
        if (ElytraStatus.TAKING_OFF.equals(state)) {
            state = ElytraStatus.IDLE;
        } else if (ElytraStatus.LANDING.equals(state)) {
            state = fallFlying
                    ? ElytraStatus.GLIDING
                    : motion.onGround() ? ElytraStatus.LANDED : ElytraStatus.IDLE;
        } else if (fallFlying
                && (ElytraStatus.IDLE.equals(state)
                        || ElytraStatus.LANDED.equals(state)
                        || ElytraStatus.FAILED.equals(state))) {
            state = ElytraStatus.GLIDING;
        }
        action = ElytraStatus.ACTION_STOP;
        reason = null;
        error = null;
        publishLocked();
        return statusLocked();
    }

    /**
     * Owner-stop/world change: drop any steering or in-flight takeoff and
     * collapse to the live flight fact. An already-sent firework/equip cannot
     * be undone and is left to its short confirmation path.
     */
    synchronized ElytraStatus cancel(String stopReason) {
        clearControlLocked();
        // Owner/world-change cancellation may run on the RPC thread; it must
        // not read live client state. The stored per-tick fall-flying flag is
        // the last confirmed fact and is enough to collapse the state.
        if (!ElytraStatus.BOOSTING.equals(state)) {
            state = fallFlying ? ElytraStatus.GLIDING : ElytraStatus.IDLE;
        }
        takeoffBoostRequested = false;
        action = ElytraStatus.ACTION_STOP;
        reason = null;
        error = null;
        publishLocked();
        return statusLocked();
    }

    /** Disconnect/reset: forget every operation; never sends a packet. */
    synchronized void disconnect() {
        clearControlLocked();
        equipClicks = List.of();
        equipIndex = 0;
        equipVerifying = false;
        state = ElytraStatus.IDLE;
        action = ElytraStatus.ACTION_NONE;
        reason = null;
        error = null;
        equipped = false;
        fallFlying = false;
        boosts = 0;
        fireworkSlot = null;
        takeoffBoostRequested = false;
        boostOffhand = false;
    }

    /** Owner stop: drop any in-flight operation and return to live facts. */
    synchronized void reset() {
        clearControlLocked();
        equipClicks = List.of();
        equipIndex = 0;
        equipVerifying = false;
        state = ElytraStatus.IDLE;
        action = ElytraStatus.ACTION_NONE;
        reason = null;
        error = null;
        fireworkSlot = null;
        takeoffBoostRequested = false;
    }

    // ---------------------------------------------------------------------
    // Tick
    // ---------------------------------------------------------------------

    /** One client tick of lifecycle work (runs after the vanilla player tick). */
    synchronized void onClientTick() {
        tickCounter++;
        switch (state) {
            case ElytraStatus.EQUIPPING -> tickEquipLocked();
            case ElytraStatus.TAKING_OFF -> tickTakeoffLocked();
            case ElytraStatus.BOOSTING -> tickBoostLocked();
            case ElytraStatus.LANDING -> tickLandLocked();
            case ElytraStatus.GLIDING -> tickGlideLocked();
            default -> tickIdleLocked();
        }
    }

    private void tickEquipLocked() {
        String cancellation = body.cancellationReason();
        if (cancellation != null) {
            failLocked(cancellation, "The client became unavailable while equipping");
            return;
        }
        if (clock.getAsLong() - equipStartedAt > MAX_EQUIP_MS) {
            failLocked(ElytraPolicy.EQUIP_TIMEOUT, "The equip operation did not finish in time");
            return;
        }
        if (equipIndex < equipClicks.size()) {
            try {
                inventory.clickSlot(equipClicks.get(equipIndex));
            } catch (ClientException exception) {
                failLocked(exception.code(), exception.getMessage());
                return;
            } catch (Throwable throwable) {
                failLocked(ElytraPolicy.SERVER_REJECTED, "The inventory click failed");
                return;
            }
            equipIndex++;
            if (equipIndex >= equipClicks.size()) {
                equipVerifying = true;
            }
            return;
        }
        if (!equipVerifying) {
            return;
        }
        try {
            InventorySnapshot snapshot = inventory.snapshot();
            if (ElytraEquipment.ELYTRA_ID.equals(
                            snapshot.slot(ElytraEquipment.CHEST_SLOT).id())
                    && inventory.cursorEmpty()) {
                finishEquipLocked();
                return;
            }
        } catch (ClientException exception) {
            failLocked(exception.code(), exception.getMessage());
            return;
        } catch (Throwable throwable) {
            failLocked(ElytraPolicy.SERVER_REJECTED, "The inventory could not be re-read");
            return;
        }
        if (--equipConfirmTicks <= 0) {
            failLocked(
                    ElytraPolicy.SERVER_REJECTED,
                    "The server did not publish the chest slot update within the timeout");
        }
    }

    private void tickTakeoffLocked() {
        String cancellation = body.cancellationReason();
        if (cancellation != null) {
            failLocked(cancellation, "The client became unavailable during takeoff");
            return;
        }
        ElytraMotion motion = safeMotion();
        if (motion.fallFlying() && !motion.onGround()) {
            takeoffFlyTicks++;
            if (takeoffFlyTicks >= TAKEOFF_CONFIRM_TICKS) {
                finishTakeoffLocked(motion);
                return;
            }
        } else {
            takeoffFlyTicks = 0;
        }
        takeoffTick++;
        if (takeoffTick >= TAKEOFF_TIMEOUT_TICKS) {
            failLocked(
                    takeoffStartedOnGround && motion.onGround()
                            ? ElytraPolicy.ON_GROUND
                            : ElytraPolicy.SERVER_REJECTED,
                    takeoffStartedOnGround && motion.onGround()
                            ? "The player could not leave the ground; check headroom/water"
                            : "The server did not confirm fall flying within the timeout");
        }
    }

    private void finishTakeoffLocked(ElytraMotion motion) {
        state = ElytraStatus.GLIDING;
        action = ElytraStatus.ACTION_TAKEOFF;
        equipped = true;
        fallFlying = true;
        reason = null;
        error = null;
        clearControlLocked();
        if (takeoffBoostRequested) {
            takeoffBoostRequested = false;
            try {
                ElytraEquipment equipment = body.equipment();
                startBoostLocked(equipment, motion);
                return;
            } catch (ClientException exception) {
                failLocked(exception.code(), exception.getMessage());
                return;
            } catch (Throwable throwable) {
                failLocked(ElytraPolicy.SERVER_REJECTED, "The takeoff boost could not start");
                return;
            }
        }
        publishLocked();
    }

    private void tickBoostLocked() {
        String cancellation = body.cancellationReason();
        if (cancellation != null) {
            failLocked(cancellation, "The client became unavailable during the boost");
            return;
        }
        ElytraMotion motion = safeMotion();
        ElytraEquipment equipment;
        try {
            equipment = body.equipment();
        } catch (ClientException exception) {
            failLocked(exception.code(), exception.getMessage());
            return;
        } catch (Throwable throwable) {
            failLocked(ElytraPolicy.SERVER_REJECTED, "The inventory could not be re-read");
            return;
        }
        boolean confirmed = equipment.fireworks().rocketActive()
                || equipment.fireworks().totalCount() < boostBaseline;
        if (confirmed) {
            boostOffhand = false;
            boosts++;
            action = ElytraStatus.ACTION_BOOST;
            reason = null;
            error = null;
            fallFlying = motion.fallFlying();
            state = motion.fallFlying()
                    ? ElytraStatus.GLIDING
                    : motion.onGround() ? ElytraStatus.LANDED : ElytraStatus.IDLE;
            publishLocked();
            return;
        }
        if (!motion.fallFlying()) {
            failLocked(ElytraPolicy.NOT_GLIDING, "Fall flying ended before the boost was confirmed");
            return;
        }
        if (--boostConfirmTicks <= 0) {
            failLocked(
                    ElytraPolicy.SERVER_REJECTED,
                    "The server did not consume or spawn the firework within the timeout");
        }
    }

    private void tickGlideLocked() {
        String cancellation = body.cancellationReason();
        if (cancellation != null) {
            clearControlLocked();
            reason = cancellation;
            error = "The client became unavailable during the glide";
            ElytraMotion motion = safeMotion();
            fallFlying = motion.fallFlying();
            if (!fallFlying) {
                state = motion.onGround() ? ElytraStatus.LANDED : ElytraStatus.IDLE;
            }
            publishLocked();
            return;
        }
        ElytraMotion motion = safeMotion();
        if (!motion.fallFlying()) {
            clearControlLocked();
            fallFlying = false;
            state = motion.onGround() ? ElytraStatus.LANDED : ElytraStatus.IDLE;
            publishLocked();
            return;
        }
        fallFlying = true;
        if (controlActiveLocked() && clock.getAsLong() >= controlEndAt) {
            clearControlLocked();
            publishLocked();
        }
    }

    private void tickLandLocked() {
        String cancellation = body.cancellationReason();
        if (cancellation != null) {
            clearControlLocked();
            reason = cancellation;
            error = "The client became unavailable during landing";
            ElytraMotion motion = safeMotion();
            fallFlying = motion.fallFlying();
            state = fallFlying
                    ? ElytraStatus.GLIDING
                    : motion.onGround() ? ElytraStatus.LANDED : ElytraStatus.IDLE;
            publishLocked();
            return;
        }
        ElytraMotion motion = safeMotion();
        if (motion.onGround()) {
            clearControlLocked();
            state = ElytraStatus.LANDED;
            fallFlying = false;
            reason = null;
            error = null;
            publishLocked();
            return;
        }
        if (!motion.fallFlying()) {
            clearControlLocked();
            fallFlying = false;
            state = ElytraStatus.IDLE;
            reason = ElytraPolicy.NOT_GLIDING;
            error = "Fall flying ended before touchdown";
            publishLocked();
            return;
        }
        if (clock.getAsLong() >= controlEndAt) {
            clearControlLocked();
            state = ElytraStatus.GLIDING;
            fallFlying = true;
            publishLocked();
            return;
        }
        aimAtLandTargetLocked(motion);
    }

    private void tickIdleLocked() {
        ElytraMotion motion = safeMotion();
        if (motion.fallFlying()) {
            // Adopt a glide started outside E7 (normal jump + elytra press) so
            // facts, status and the other-action gate agree.
            fallFlying = true;
            state = ElytraStatus.GLIDING;
            action = ElytraStatus.ACTION_NONE;
            reason = null;
            error = null;
            return;
        }
        fallFlying = false;
        if (tickCounter % EQUIPMENT_REFRESH_TICKS == 0) {
            equipped = safeEquipped();
        }
    }

    // ---------------------------------------------------------------------
    // Input plan
    // ---------------------------------------------------------------------

    /**
     * Per-tick plan for {@link LocalPlayerController}: the takeoff jump edge,
     * a bounded glide/land look target, or null when E7 writes no input.
     */
    synchronized ElytraInputPlan inputPlan() {
        if (ElytraStatus.TAKING_OFF.equals(state)) {
            ElytraMotion motion = safeMotion();
            if (motion.fallFlying()) {
                return ElytraInputPlan.jump(false);
            }
            return ElytraInputPlan.jump(takeoffJumpHeldLocked());
        }
        if (!controlActiveLocked()) {
            return null;
        }
        if (!safeMotion().fallFlying()) {
            return null;
        }
        return new ElytraInputPlan(
                false,
                controlYaw,
                controlPitch,
                Math.max(0L, controlEndAt - clock.getAsLong()));
    }

    private boolean takeoffJumpHeldLocked() {
        if (!takeoffStartedOnGround) {
            return true;
        }
        // Vanilla only sends START_FALL_FLYING when input.jumping was false at
        // the start of the aiStep and is true now: jump, release, press.
        if (takeoffTick == 0) {
            return true;
        }
        if (takeoffTick == 1) {
            return false;
        }
        return true;
    }

    /** True while a glide/land rotation pulse is active. */
    synchronized boolean controlsActive() {
        return controlActiveLocked() && clock.getAsLong() < controlEndAt;
    }

    private boolean controlActiveLocked() {
        return controlKind != null && clock.getAsLong() < controlEndAt;
    }

    // ---------------------------------------------------------------------
    // Gate helpers
    // ---------------------------------------------------------------------

    /**
     * True while an elytra operation owns the client or while the live player
     * is already fall-flying. Other actions call this through
     * {@code rejectOtherAction} so a chest swap/navigation/vehicle mount never
     * starts on top of a glide.
     */
    synchronized boolean isActive() {
        return busy() || safeMotion().fallFlying();
    }

    /** True only for the one-shot lifecycles, used by single-flight gates. */
    synchronized boolean busy() {
        return ElytraStatus.EQUIPPING.equals(state)
                || ElytraStatus.TAKING_OFF.equals(state)
                || ElytraStatus.BOOSTING.equals(state)
                || ElytraStatus.LANDING.equals(state);
    }

    private void finishEquipLocked() {
        state = ElytraStatus.IDLE;
        action = ElytraStatus.ACTION_EQUIP;
        equipped = true;
        fallFlying = false;
        reason = null;
        error = null;
        equipClicks = List.of();
        equipIndex = 0;
        equipVerifying = false;
        publishLocked();
    }

    private void failLocked(String reasonCode, String detail) {
        state = ElytraStatus.FAILED;
        reason = reasonCode;
        error = detail;
        equipClicks = List.of();
        equipIndex = 0;
        equipVerifying = false;
        takeoffBoostRequested = false;
        clearControlLocked();
        fallFlying = safeMotion().fallFlying();
        equipped = safeEquipped();
        publishLocked();
    }

    private void requireAvailable() throws ClientException {
        String cancellation = body.cancellationReason();
        if (cancellation != null) {
            throw new ClientException(
                    409, cancellation, "The client cannot run the elytra primitive now");
        }
    }

    private ElytraMotion safeMotion() {
        try {
            ElytraMotion motion = body.motion();
            return motion == null ? ElytraMotion.EMPTY : motion;
        } catch (Throwable throwable) {
            return ElytraMotion.EMPTY;
        }
    }

    private ElytraHazards safeHazards() {
        try {
            ElytraHazards hazards = body.hazards();
            return hazards == null ? ElytraHazards.empty() : hazards;
        } catch (Throwable throwable) {
            return ElytraHazards.empty();
        }
    }

    private boolean safeEquipped() {
        try {
            return body.equipment().chest().elytra();
        } catch (Throwable throwable) {
            return false;
        }
    }

    private void clearControlLocked() {
        controlKind = null;
        controlEndAt = 0L;
        controlPitch = 0.0F;
        controlYaw = 0.0F;
        clearLandTargetLocked();
    }

    private void clearLandTargetLocked() {
        landTargetX = null;
        landTargetY = null;
        landTargetZ = null;
    }

    private void aimAtLandTargetLocked(ElytraMotion motion) {
        if (landTargetX == null || landTargetY == null || landTargetZ == null) {
            return;
        }
        double targetX = landTargetX + 0.5;
        double targetZ = landTargetZ + 0.5;
        double targetY = landTargetY + 1.0;
        controlYaw = (float) PlayerAim.wrapDegrees(
                PlayerAim.yawTo(motion.x(), motion.eyeY(), motion.z(), targetX, targetY, targetZ));
        double pitch = PlayerAim.pitchTo(
                motion.x(), motion.eyeY(), motion.z(), targetX, targetY, targetZ);
        controlPitch = (float) Math.max(-20.0, Math.min(45.0, pitch));
    }

    private ElytraControls controlsLocked() {
        if (ElytraStatus.TAKING_OFF.equals(state)) {
            return new ElytraControls(
                    true,
                    ElytraPolicy.CONTROL_TAKEOFF,
                    takeoffJumpHeldLocked(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    0L);
        }
        if (!controlActiveLocked()) {
            return ElytraControls.NONE;
        }
        return new ElytraControls(
                true,
                controlKind,
                false,
                controlPitch,
                controlYaw,
                landTargetX,
                landTargetY,
                landTargetZ,
                Math.max(0L, controlEndAt - clock.getAsLong()));
    }

    private ElytraStatus statusLocked() {
        return new ElytraStatus(
                state,
                action,
                equipped,
                fallFlying,
                controlsLocked(),
                boosts,
                fireworkSlot,
                reason,
                error);
    }

    private void publishLocked() {
        try {
            observer.accept(statusLocked());
        } catch (Throwable ignored) {
            // Diagnostics must never affect the primitive.
        }
    }

    private static String gateMessage(String gate) {
        return switch (gate) {
            case ElytraPolicy.NO_ELYTRA -> "No elytra in the inventory";
            case ElytraPolicy.NOT_EQUIPPED -> "The chest slot is not an elytra";
            case ElytraPolicy.NO_FIREWORK -> "No firework rocket in the hotbar or offhand";
            case ElytraPolicy.ON_GROUND -> "The player is on the ground";
            case ElytraPolicy.NOT_GLIDING -> "The player is not fall-flying";
            case ElytraPolicy.LOW_DURABILITY -> "The elytra durability is too low";
            case ElytraPolicy.HAZARD -> "Water/lava/border/ceiling/levitation makes flight unsafe";
            case ElytraPolicy.NO_LANDING -> "No safe landing candidate";
            case ElytraPolicy.SERVER_REJECTED -> "The server did not confirm the operation";
            case ElytraPolicy.SCREEN_OPEN -> "Close the current screen first";
            case ElytraPolicy.INVALID_STATE -> "The player state does not allow this operation";
            case ElytraPolicy.BOOST_ACTIVE -> "A firework rocket is already boosting";
            default -> gate;
        };
    }
}
