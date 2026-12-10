package dev.silian.client;

import com.google.gson.JsonObject;
import dev.silian.client.debug.DebugBlockOpHooks;
import dev.silian.client.debug.DebugRecorder;
import dev.silian.client.debug.DebugRecorderConfig;
import dev.silian.client.debug.DebugRuntimeInfo;
import dev.silian.client.debug.DebugStartResult;
import dev.silian.client.debug.DebugStatus;
import dev.silian.client.debug.DebugStopResult;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.DisconnectionDetails;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientChatEvent;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;

public final class LocalPlayerController implements ClientActions {
    public static final String ALLOWED_HOST =
            System.getProperty("silian.mc.allowedHost", "127.0.0.1");
    public static final int ALLOWED_PORT =
            Integer.getInteger("silian.mc.allowedPort", 25565);

    private final Minecraft minecraft;
    private final ClientLogger logger;
    private final FollowController followController;
    private final EventJournal eventJournal;
    private final Set<String> publishedStoppingReasons = ConcurrentHashMap.newKeySet();
    private final ScreenshotController screenshotController;
    private final SingleplayerController singleplayerController;
    private final ManualMovementController manualMovementController;
    private final MinecraftNavBody navBody;
    private final MinecraftSceneBody sceneBody;
    private final NavigationController navigationController;
    private final MinecraftNavBlockOps navBlockOps;
    private final DebugRecorder debugRecorder;
    private final MinecraftGatherBody gatherBody;
    private final BreakController breakController;
    private final MinecraftInventoryBody inventoryBody;
    private final InventoryActionController inventoryActionController;
    private final EquipController equipController;
    private final MinecraftStationBody stationBody;
    private final MinecraftContainerBody containerBody;
    private final ContainerController containerController;
    private final MinecraftMerchantBody tradeBody;
    private final TradeController tradeController;
    private final MinecraftVehicleBody vehicleBody;
    private final VehicleController vehicleController;
    private final MinecraftElytraBody elytraBody;
    private final ElytraController elytraController;
    private final MinecraftPlaceBody placeBody;
    private final PlaceController placeController;
    private final MinecraftFarmBody farmBody;
    private final FarmController farmController;
    private final PickupController pickupController;
    private final CraftController craftController;
    private final SmeltController smeltController;
    private final CombatBody combatBody;
    private final CombatUseLock combatUseLock = new CombatUseLock();
    private final CombatNavService combatNavService;
    private final CombatController combatController;
    private final EatController eatController;
    private final UseItemController useItemController;
    private volatile boolean lastItemUseExplicit;
    private volatile boolean connecting;
    private volatile boolean disconnectRequested;
    private volatile boolean spawnReported;
    private volatile boolean failureReported;
    private volatile String lastCorrelationId;
    private volatile String lastServer;
    private volatile String lastError;
    private CombatConfig autoRetaliateConfig = CombatConfig.disabled();
    private int autoRetaliateConfigTicks;
    private int autoRetaliateCooldownTicks;
    private int lastAutoHurtTime;
    private int lastAutoHurtTimestamp;

    /** Idle attack-attempt scan cadence; hurtTime alone misses Resistance-0 hits. */
    private int lastAutoAttackScanTick;
    private int autoEatCheckTicks;
    private final AutoEatBackoff autoEatBackoff = new AutoEatBackoff();
    private boolean autoEatCombatWasActive;
    /** One INFO defer per combat-use episode; avoids 3x item_use_busy spam. */
    private boolean autoEatDeferredLogged;
    private int autoRespawnCooldownTicks;
    private int lastDeathTick = -1;
    private int lastRespawnTick = -1;
    private int autoShieldTicks;
    private boolean autoShieldActive;
    private boolean autoShieldDone;
    private UUID revengeTargetUuid;
    private final DeathEventGate deathEventGate = new DeathEventGate();
    private String activeAutoDuelToken;
    private UUID pendingDuelResumeUuid;
    private int pendingDuelResumeCooldownTicks;
    private String lastPublishedAutoRetaliateToken;
    private long autoDuelSequence;
    private final TemporaryAggroTracker temporaryAggro = new TemporaryAggroTracker();
    private UUID lastTemporaryAttacker;
    private UUID pendingRetaliationUuid;
    private int pendingRetaliationUntilTick;
    private CombatTarget idleAimer;
    private boolean autoPveActive;
    private int autoPveCooldownTicks;
    private int autoPveScanCountdown;
    private int lastAutoPveThreatScanTick;
    private List<CombatTarget> cachedPlayerTargets = List.of();
    private int cachedPlayerTargetsTick = -1;
    private int cachedPlayerTargetsRadius = -1;
    private volatile EventPushBus eventPushBus;
    private final ConcurrentHashMap<String, TrackedAction> trackedActions = new ConcurrentHashMap<>();
    private volatile boolean l1CombatActive;
    private boolean deathEventPushed;
    private String lastPushedWorldState;
    private String lastPushedDimension;
    private String lastPushedDayPhase;
    private boolean lastPushedPlayerPresent;
    private String lastPushedCombatState;
    private String lastPushedCombatHostile;
    private String lastPushedRevengeTarget;

    private static final class TrackedAction {
        private final String actionId;
        private final String action;
        private volatile String lastState;

        private TrackedAction(String actionId, String action) {
            this.actionId = actionId;
            this.action = action;
        }
    }

    private static final int PENDING_RETALIATION_TICKS = 40;
    private static final float RETALIATION_CHARGE = 0.9F;

    public LocalPlayerController(Minecraft minecraft, ClientLogger logger) {
        this(minecraft, logger, DebugRuntimeInfo.unknown());
    }

    public LocalPlayerController(
            Minecraft minecraft, ClientLogger logger, DebugRuntimeInfo debugRuntimeInfo) {
        this.minecraft = minecraft;
        this.logger = logger;
        this.followController = new FollowController(minecraft, logger);
        this.manualMovementController = new ManualMovementController(
                System::currentTimeMillis,
                () -> {
                    followController.stop();
                    clearMovementInput(minecraft.player);
                });
        NavigationDiagnostics navigationDiagnostics = navigationDiagnostics();
        this.navBody = new MinecraftNavBody(minecraft, navigationDiagnostics);
        this.sceneBody = new MinecraftSceneBody(minecraft, navBody);
        this.navigationController = NavigationController.create(navBody, navigationDiagnostics);
        this.gatherBody = new MinecraftGatherBody(minecraft, navBody, navigationController);
        this.breakController = new BreakController(gatherBody, (correlationId, status) -> {
            JsonObject details = new JsonObject();
            details.addProperty("block", status.block());
            details.addProperty("state", status.state());
            details.addProperty("face", status.face());
            logger.log(
                    "INFO",
                    "block_break",
                    correlationId,
                    "block_break",
                    status.state(),
                    null,
                    status.error(),
                    details);
        });
        this.inventoryBody = new MinecraftInventoryBody(minecraft);
        this.inventoryActionController =
                new InventoryActionController(inventoryBody, System::currentTimeMillis);
        this.farmBody = new MinecraftFarmBody(minecraft, navBody, inventoryBody);
        this.farmController = new FarmController(farmBody, gatherBody);
        this.equipController = new EquipController(inventoryBody, System::currentTimeMillis);
        this.stationBody = new MinecraftStationBody(minecraft, navBody);
        this.containerBody = new MinecraftContainerBody(minecraft, stationBody, navBody);
        this.containerController = new ContainerController(
                containerBody,
                System::currentTimeMillis,
                (correlationId, status) -> {
                    JsonObject details = status.toJson();
                    details.addProperty("action", "container");
                    logger.log(
                            "INFO",
                            "container_state",
                            correlationId,
                            "container",
                            status.state(),
                            null,
                            status.error(),
                            details);
                });
        this.tradeBody = new MinecraftMerchantBody(minecraft, stationBody, containerBody);
        this.tradeController = new TradeController(
                tradeBody,
                System::currentTimeMillis,
                (correlationId, status) -> {
                    JsonObject details = status.toJson();
                    details.addProperty("action", "trade");
                    logger.log(
                            "INFO",
                            "trade_state",
                            correlationId,
                            "trade",
                            status.state(),
                            null,
                            status.error(),
                            details);
                });
        this.elytraBody = new MinecraftElytraBody(minecraft, inventoryBody);
        this.elytraController = new ElytraController(
                elytraBody,
                inventoryBody,
                System::currentTimeMillis,
                status -> {
                    JsonObject details = new JsonObject();
                    details.addProperty("elytra_state", status.state());
                    details.addProperty("elytra_action", status.action());
                    details.addProperty("elytra_equipped", status.equipped());
                    details.addProperty("elytra_fall_flying", status.fallFlying());
                    details.addProperty("elytra_reason", status.reason());
                    logger.log(
                            "INFO",
                            "elytra_state",
                            null,
                            "elytra",
                            status.state(),
                            null,
                            status.error(),
                            details);
                });
        this.vehicleBody = new MinecraftVehicleBody(minecraft);
        this.vehicleController = new VehicleController(
                vehicleBody,
                System::currentTimeMillis,
                status -> {
                    JsonObject details = new JsonObject();
                    details.addProperty("vehicle_state", status.state());
                    details.addProperty("vehicle_action", status.action());
                    details.addProperty("vehicle_entity_id", status.entityId());
                    details.addProperty("vehicle_type", status.type());
                    details.addProperty("vehicle_reason", status.reason());
                    logger.log(
                            "INFO",
                            "vehicle_state",
                            null,
                            "vehicle",
                            status.state(),
                            null,
                            status.error(),
                            details);
                });
        this.placeBody = new MinecraftPlaceBody(minecraft, navBody);
        this.placeController = new PlaceController(placeBody, status -> {
            JsonObject details = new JsonObject();
            details.addProperty("block", status.block());
            details.addProperty("state", status.state());
            details.addProperty("face", status.face());
            logger.log(
                    "INFO",
                    "block_place",
                    null,
                    "block_place",
                    status.state(),
                    null,
                    status.error(),
                    details);
        });
        // M4b1b2: the v2 engine owns a separate break/place session per route;
        // the owner-facing controllers above stay untouched. D1 wires an
        // optional debug observer after the recorder is constructed below.
        this.navBlockOps = new MinecraftNavBlockOps(minecraft, gatherBody, placeBody, navBody);
        this.navigationController.setBlockOps(navBlockOps);
        this.pickupController = new PickupController(gatherBody, System::currentTimeMillis, (correlationId, status) -> {
            JsonObject details = new JsonObject();
            details.addProperty("filter", status.filter());
            details.addProperty("radius", status.radius());
            details.addProperty("remaining", status.remaining());
            details.addProperty("collected", status.collected());
            logger.log(
                    "INFO",
                    "item_pickup",
                    correlationId,
                    "item_pickup",
                    status.state(),
                    null,
                    status.error(),
                    details);
        });
        this.craftController = new CraftController(
                new MinecraftCraftBody(minecraft, stationBody),
                System::currentTimeMillis,
                (correlationId, status) -> {
                    JsonObject details = status.toJson();
                    details.addProperty("action", "craft");
                    logger.log(
                            "INFO",
                            "craft_state",
                            correlationId,
                            "craft",
                            "terminal",
                            null,
                            status.error(),
                            details);
                });
        this.smeltController = new SmeltController(
                new MinecraftSmeltBody(minecraft, stationBody),
                System::currentTimeMillis,
                (correlationId, status) -> {
                    JsonObject details = status.toJson();
                    details.addProperty("action", "smelt");
                    logger.log(
                            "INFO",
                            "smelt_state",
                            correlationId,
                            "smelt",
                            "terminal",
                            null,
                            status.error(),
                            details);
                });
        this.combatBody = new MinecraftCombatBody(minecraft);
        // M3b: the combat navigator reuses the live nav body for bounded
        // snapshots and reads combat_navigator from navigation.json at each
        // combat start. It has its own daemon A* worker so it never blocks
        // owner-requested navigation.
        this.combatNavService = new CombatNavService(
                navBody, minecraft.gameDirectory.toPath());
        this.combatController = new CombatController(
                combatBody,
                System::currentTimeMillis,
                (correlationId, status) -> {
                    JsonObject details = status.toJson();
                    details.addProperty("action", "attack");
                    logger.log(
                            "INFO",
                            "combat_state",
                            correlationId,
                            "attack",
                            status.state(),
                            null,
                            status.error(),
                            details);
                },
                event -> logger.log(
                        "INFO",
                        "combat_style",
                        null,
                        "attack",
                        event.kind(),
                        null,
                        null,
                        event.toJson()),
                combatUseLock,
                combatNavService);
        this.eatController = new EatController(
                combatBody, System::currentTimeMillis, combatUseLock);
        this.useItemController = new UseItemController(
                combatBody, System::currentTimeMillis, combatUseLock);
        UUID restoredRevenge = RevengeStore.load(
                minecraft.gameDirectory.toPath().resolve("silian-client").resolve(RevengeStore.FILE_NAME));
        if (restoredRevenge != null) {
            combatController.restoreRevenge(restoredRevenge);
            revengeTargetUuid = restoredRevenge;
        }
        this.eventJournal = new EventJournal();
        this.screenshotController = new ScreenshotController(new MinecraftScreenshotBackend(minecraft));
        WorldConfig worldConfig;
        String worldConfigError = null;
        try {
            worldConfig = WorldConfig.load(
                    minecraft.gameDirectory.toPath().resolve("silian-client").resolve("world.json"));
        } catch (Exception exception) {
            worldConfig = WorldConfig.disabled();
            worldConfigError = "invalid_world_config";
            logger.log(
                    "ERROR",
                    "world_config",
                    null,
                    "world_config",
                    "error",
                    null,
                    "Invalid Silian world configuration",
                    null);
        }
        this.singleplayerController =
                new SingleplayerController(new MinecraftWorldDriver(minecraft), worldConfig, worldConfigError);
        DebugRecorderConfig debugConfig;
        try {
            debugConfig = DebugRecorderConfig.load(
                    minecraft.gameDirectory.toPath().resolve("silian-client").resolve("debug.json"),
                    minecraft.gameDirectory.toPath());
        } catch (Exception exception) {
            debugConfig = DebugRecorderConfig.defaults();
            logger.log(
                    "WARN",
                    "debug_config",
                    null,
                    "debug",
                    "error",
                    null,
                    "Invalid debug recorder configuration; using defaults",
                    null);
        }
        this.debugRecorder = new DebugRecorder(
                minecraft.gameDirectory.toPath(),
                new MinecraftDebugWorld(minecraft, debugConfig.maxBlockEntities()),
                new MinecraftDebugFrames(
                        minecraft, navigationController::status, combatController::status),
                debugRuntimeInfo,
                debugConfig);
        this.navBlockOps.setDebugObserver(debugRecorder);
    }

    /** Best-effort debug session close on client shutdown. */
    void shutdownDebugRecorder() {
        debugRecorder.shutdown();
    }

    private NavigationDiagnostics navigationDiagnostics() {
        return (correlationId, event, details) -> logger.log(
                "INFO",
                event,
                correlationId,
                "navigate",
                "diagnostic",
                null,
                details.has("rejection") ? details.get("rejection").getAsString() : null,
                details);
    }

    @Override
    public ClientStatus status() throws Exception {
        return callClient(this::statusInternal);
    }

    /**
     * One client-thread round trip for every requested status view. Internal
     * body methods are called directly (never through another {@link
     * #callClient}) and nothing here navigates, starts/cancels a break, edits
     * the inventory, writes input or requires the owner to close a screen.
     */
    @Override
    public StatusViews statusViews(StatusQuery query) throws Exception {
        return callClient(() -> {
            SceneSummary scene = null;
            if (query.requests("scene")) {
                scene = sceneBody.capture(query.sceneRadius());
            }
            InventoryStatus inventory = null;
            if (query.requests("inventory")) {
                inventory = InventoryStatus.from(inventoryBody.snapshot());
            }
            Observation observation = null;
            if (query.requests("observation")) {
                observation = followController.observation();
            }
            BlockReachResult reach = null;
            ReachCandidatesResult reachCandidates = null;
            if (query.requests("reach")) {
                StatusQuery.Reach target = query.reach();
                if (target == null) {
                    throw new ClientException(400, "invalid_fields", "views.reach requires reach");
                }
                if (target.multi()) {
                    reachCandidates = gatherBody.blockReachCandidates(
                            target.targets(),
                            target.maxCandidates(),
                            target.checkReturn(),
                            target.direction(),
                            target.maxWalk());
                } else {
                    reach = gatherBody.blockReach(
                            target.block(), target.x(), target.y(), target.z(), target.checkReturn());
                }
            }
            DropsView drops = null;
            if (query.requests("drops")) {
                drops = dropsView(query.drops());
            }
            WorldStatus world = null;
            if (query.requests("world")) {
                world = singleplayerController.status();
            }
            StandView stand = null;
            if (query.requests("stand")) {
                stand = standView(query.stand());
            }
            StationsView stations = null;
            if (query.requests("stations")) {
                stations = stationBody.stationsView(query.stations());
            }
            PlaceView place = null;
            if (query.requests("place")) {
                place = placeBody.placeView(query.place());
            }
            ContainerView container = null;
            if (query.requests("container")) {
                container = containerController.view();
            }
            PickupCandidatesView pickupCandidates = null;
            if (query.requests("pickup_candidates")) {
                StatusQuery.PickupCandidates candidateQuery = query.pickupCandidates();
                if (candidateQuery == null) {
                    throw new ClientException(
                            400, "invalid_fields", "views.pickup_candidates requires pickup_candidates");
                }
                pickupCandidates = gatherBody.pickupCandidates(
                        candidateQuery.filter(), candidateQuery.radius(), StatusQuery.MAX_DROPS);
            }
            FarmView farm = null;
            if (query.requests("farm")) {
                farm = farmController.view(query.farm());
            }
            TradeView trade = null;
            if (query.requests("trade")) {
                trade = tradeController.view();
            }
            OresView ores = null;
            if (query.requests("ores")) {
                ores = gatherBody.oresView(query.ores());
            }
            VehicleView vehicle = null;
            if (query.requests("vehicle")) {
                vehicle = vehicleView(query.vehicle());
            }
            ElytraView elytra = null;
            if (query.requests("elytra")) {
                elytra = elytraView(query.elytra());
            }
            LandmarkView landmark = null;
            if (query.requests("landmark")) {
                landmark = gatherBody.landmarkView(query.landmark());
            }
            return new StatusViews(
                    scene,
                    inventory,
                    observation,
                    reach,
                    reachCandidates,
                    drops,
                    world,
                    stand,
                    stations,
                    place,
                    container,
                    pickupCandidates,
                    farm,
                    trade,
                    ores,
                    vehicle,
                    elytra,
                    landmark);
        });
    }

    /**
     * E2 read-only tunnel geometry. The plan is calculated on the client thread
     * from one bounded snapshot and never starts a break/place/navigation
     * action; L1/L0 must execute or reject each returned step.
     */
    @Override
    public MineTunnelPlan mineTunnelPlan(TunnelSpec spec) throws Exception {
        if (spec == null) {
            throw new ClientException(400, "invalid_fields", "tunnel plan requires a spec");
        }
        return callClient(() -> gatherBody.mineTunnelPlan(spec));
    }

    /**
     * Read-only vehicle facts on the client thread. A blocking screen or a
     * lowered connection makes the view unavailable ({@code available=false}
     * plus the stable reason); otherwise the current vehicle and a bounded
     * nearby catalog scan are captured without writing input or navigating.
     */
    private VehicleView vehicleView(StatusQuery.Vehicle requested) {
        StatusQuery.Vehicle spec = requested == null ? new StatusQuery.Vehicle() : requested;
        VehicleStatus status = vehicleController.status();
        String reason = vehicleBody.cancellationReason();
        if (reason != null) {
            return VehicleView.unavailable(
                    reason,
                    spec.radius(),
                    spec.maxCandidates(),
                    status.controls(),
                    status.state(),
                    status.reason());
        }
        VehicleFact current = vehicleBody.currentVehicle();
        VehicleScan scan = vehicleBody.scan(spec.radius(), spec.maxCandidates());
        return new VehicleView(
                true,
                null,
                current != null,
                current == null ? null : current.type(),
                current == null ? null : current.seat(),
                current,
                scan.vehicles(),
                spec.radius(),
                spec.maxCandidates(),
                scan.truncated(),
                status.controls(),
                status.state(),
                status.reason());
    }

    /**
     * Read-only E7 elytra facts on the client thread. A blocking screen or a
     * lowered connection makes the view unavailable; otherwise the chest /
     * firework facts, cheap motion/hazard reads and the bounded landing scan
     * are captured without writing input or sending a packet.
     */
    private ElytraView elytraView(ElytraScanOptions requested) {
        return ElytraView.capture(elytraBody, requested, elytraController.status());
    }

    private StandView standView(StatusQuery.Stand requested) throws ClientException {
        if (requested == null) {
            throw new ClientException(400, "invalid_fields", "views.stand requires stand");
        }
        return gatherBody.standView(requested);
    }

    private DropsView dropsView(StatusQuery.Drops requested) throws ClientException {
        StatusQuery.Drops spec = requested == null
                ? new StatusQuery.Drops(StatusQuery.Drops.DEFAULT_RADIUS, null)
                : requested;
        DropScan scan = gatherBody.scanDrops(
                spec.filter(), spec.radius(), StatusQuery.MAX_DROPS, spec.checkReturn());
        return new DropsView(spec.radius(), spec.filter(), scan.items(), scan.truncated());
    }

    @Override
    public ScreenshotResult screenshot() throws Exception {
        return screenshot(null);
    }

    @Override
    public ScreenshotResult screenshot(Integer maxWidth) throws Exception {
        if (minecraft.isSameThread()) {
            throw new ClientException(500, "screenshot_thread_invalid", "A screenshot cannot be captured from the client thread");
        }
        return screenshotController.capture(
                maxWidth == null ? ScreenshotCodec.TARGET_LONG_EDGE : maxWidth);
    }

    @Override
    public void setEventPushBus(EventPushBus eventPushBus) {
        this.eventPushBus = eventPushBus;
    }

    @Override
    public void registerActionId(String action, String actionId) {
        if (action != null && actionId != null) {
            trackedActions.put(action, new TrackedAction(actionId, action));
        }
    }

    @Override
    public void clearActionId(String action, String actionId) {
        if (action == null || actionId == null) {
            return;
        }
        trackedActions.computeIfPresent(
                action, (key, existing) -> actionId.equals(existing.actionId) ? null : existing);
    }

    @Override
    public PerceptionSnapshot perceptionSnapshot() throws Exception {
        return callClient(sceneBody::capturePerception);
    }

    @Override
    public WorldStatus openWorld(String requested) throws Exception {
        if (minecraft.isSameThread()) {
            throw new ClientException(500, "world_thread_invalid", "A singleplayer world cannot be opened from the client thread");
        }
        breakController.cancel("stop_requested");
        placeController.cancel("stop_requested");
        farmController.stop("stop_requested");
        pickupController.cancel("stop_requested");
        craftController.stop();
        smeltController.stop();
        inventoryActionController.stop();
        containerController.stop("stop_requested");
        tradeController.stop("stop_requested");
        vehicleController.cancel("world_changed");
        elytraController.cancel("world_changed");
        equipController.reset();
        cancelCombatOnClientThread("world_changed");
        navigationController.stop();
        manualMovementController.stop();
        followController.stop();
        clearMovementInput(minecraft.player);
        return singleplayerController.open(requested);
    }

    @Override
    public NavigationStatus navigationStatus() {
        return navigationController.status();
    }

    @Override
    public NavigationStatus navigate(
            String kind, int maxDistance, NavPoint point, String correlationId, boolean exact)
            throws Exception {
        return navigate(kind, maxDistance, point, correlationId, exact, false);
    }

    @Override
    public NavigationStatus navigate(
            String kind,
            int maxDistance,
            NavPoint point,
            String correlationId,
            boolean exact,
            boolean allowHomeOverride)
            throws Exception {
        return callClient(() -> {
            rejectOtherAction("navigate");
            if (navigationController.isActive()) {
                throw new ClientException(409, "navigation_busy", "A navigation is already active");
            }
            LocalPlayer player = requirePlayer();
            if (minecraft.screen != null) {
                throw new ClientException(409, "screen_open", "Close the current screen before navigating");
            }
            // M2b2: re-read navigation.json on every request, on the client
            // thread. A missing/invalid file resolves to the safe preset, whose
            // engine is v2; v1 is an explicit custom-config fallback only.
            NavigationConfig navigationConfig =
                    loadNavigationConfig(minecraft.gameDirectory.toPath());
            boolean allowWater = navigationConfig.allowWater()
                    && NavigationController.usesV2(kind, navigationConfig);
            String reason = navBody.cancellationReason(allowWater);
            if (reason != null) {
                throw NavigationController.cancellationException(reason);
            }
            manualMovementController.stop();
            followController.stop();
            clearMovementInput(player);
            return navigationController.start(
                    kind,
                    maxDistance,
                    point,
                    exact,
                    correlationId,
                    navigationConfig,
                    allowHomeOverride);
        });
    }

    /**
     * Fail-safe navigation config read. {@link NavigationConfig#load(java.nio.file.Path)}
     * already returns the safe preset on every failure and never throws; this
     * guard keeps a future regression from turning a bad config into a failed
     * navigate request.
     */
    static NavigationConfig loadNavigationConfig(java.nio.file.Path gameDirectory) {
        try {
            return NavigationConfig.load(gameDirectory);
        } catch (Throwable throwable) {
            return NavigationConfig.safe();
        }
    }

    @Override
    public BreakStatus breakStatus() {
        return breakController.status();
    }

    @Override
    public BreakStatus breakBlock(BreakSpec spec, String correlationId) throws Exception {
        return callClient(() -> {
            rejectOtherAction("break");
            if (breakController.isActive()) {
                throw new ClientException(409, "break_busy", "A break operation is already active");
            }
            LocalPlayer player = requirePlayer();
            if (minecraft.screen != null) {
                throw new ClientException(409, "screen_open", "Close the current screen before breaking a block");
            }
            String reason = navBody.cancellationReason();
            if (reason != null) {
                throw NavigationController.cancellationException(reason);
            }
            navigationController.stop();
            manualMovementController.stop();
            followController.stop();
            clearMovementInput(player);
            // Explicit owner break shares the D1 prediction chain with the
            // navigation adapter: prediction before the primitive starts,
            // confirmed/stable(12)/rollback observed by the recorder tracker.
            DebugBlockOpHooks.prediction(
                    debugRecorder, "break", spec.x(), spec.y(), spec.z(), spec.block());
            try {
                BreakStatus result = breakController.start(spec, correlationId);
                if (!BreakStatus.BREAKING.equals(result.state())) {
                    DebugBlockOpHooks.settled(
                            debugRecorder,
                            "break",
                            spec.x(),
                            spec.y(),
                            spec.z(),
                            spec.block(),
                            false,
                            result.error() != null ? result.error() : "break_rejected",
                            0);
                }
                return result;
            } catch (ClientException exception) {
                DebugBlockOpHooks.settled(
                        debugRecorder,
                        "break",
                        spec.x(),
                        spec.y(),
                        spec.z(),
                        spec.block(),
                        false,
                        exception.code(),
                        0);
                throw exception;
            } catch (RuntimeException exception) {
                DebugBlockOpHooks.settled(
                        debugRecorder,
                        "break",
                        spec.x(),
                        spec.y(),
                        spec.z(),
                        spec.block(),
                        false,
                        "break_unavailable",
                        0);
                throw exception;
            }
        });
    }

    @Override
    public BreakStatus breakStop(String correlationId) throws Exception {
        return callClient(() -> {
            breakController.cancel("stop_requested", correlationId);
            return breakController.status();
        });
    }

    @Override
    public PlaceStatus placeStatus() {
        return placeController.status();
    }

    @Override
    public PlaceStatus placeBlock(PlaceSpec spec) throws Exception {
        return callClient(() -> {
            rejectOtherAction("place");
            if (placeController.isActive()) {
                throw new ClientException(409, "place_busy", "A place operation is already active");
            }
            LocalPlayer player = requirePlayer();
            if (minecraft.screen != null) {
                throw new ClientException(409, "screen_open", "Close the current screen before placing a block");
            }
            navigationController.stop();
            manualMovementController.stop();
            followController.stop();
            clearMovementInput(player);
            // Explicit owner place shares the same best-effort prediction and
            // 12-tick stability window as the navigation adapter.
            DebugBlockOpHooks.prediction(
                    debugRecorder, "place", spec.x(), spec.y(), spec.z(), spec.block());
            try {
                PlaceStatus result = placeController.start(spec);
                if (!PlaceStatus.PLACING.equals(result.state())) {
                    DebugBlockOpHooks.settled(
                            debugRecorder,
                            "place",
                            spec.x(),
                            spec.y(),
                            spec.z(),
                            spec.block(),
                            false,
                            result.error() != null ? result.error() : "place_rejected",
                            0);
                }
                return result;
            } catch (ClientException exception) {
                DebugBlockOpHooks.settled(
                        debugRecorder,
                        "place",
                        spec.x(),
                        spec.y(),
                        spec.z(),
                        spec.block(),
                        false,
                        exception.code(),
                        0);
                throw exception;
            } catch (RuntimeException exception) {
                DebugBlockOpHooks.settled(
                        debugRecorder,
                        "place",
                        spec.x(),
                        spec.y(),
                        spec.z(),
                        spec.block(),
                        false,
                        "place_unavailable",
                        0);
                throw exception;
            }
        });
    }

    @Override
    public PlaceStatus placeStop() throws Exception {
        return callClient(() -> {
            placeController.cancel("stop_requested");
            return placeController.status();
        });
    }

    @Override
    public FarmStatus farmStatus() {
        return farmController.status();
    }

    @Override
    public FarmStatus farmPlant(String seed, int x, int y, int z) throws Exception {
        return callClient(() -> {
            rejectOtherAction("farm");
            stopOwnerMovementForFarm();
            return farmController.plant(seed, x, y, z);
        });
    }

    @Override
    public FarmStatus farmHarvest(int x, int y, int z) throws Exception {
        return callClient(() -> {
            rejectOtherAction("farm");
            stopOwnerMovementForFarm();
            return farmController.harvest(x, y, z);
        });
    }

    @Override
    public FarmStatus farmBonemeal(int x, int y, int z) throws Exception {
        return callClient(() -> {
            rejectOtherAction("farm");
            stopOwnerMovementForFarm();
            return farmController.bonemeal(x, y, z);
        });
    }

    @Override
    public FarmStatus farmFeed(int entityId, String item) throws Exception {
        return callClient(() -> {
            rejectOtherAction("farm");
            stopOwnerMovementForFarm();
            return farmController.feed(entityId, item);
        });
    }

    @Override
    public FarmStatus farmTill(String hoe, int x, int y, int z) throws Exception {
        return callClient(() -> {
            rejectOtherAction("farm");
            stopOwnerMovementForFarm();
            return farmController.till(hoe, x, y, z);
        });
    }

    @Override
    public FarmStatus farmStop(String correlationId) throws Exception {
        return callClient(() -> {
            farmController.stop("stop_requested");
            return farmController.status();
        });
    }

    /** Stops owner-owned movement before a single farm interaction; never navigates. */
    private void stopOwnerMovementForFarm() throws ClientException {
        LocalPlayer player = requirePlayer();
        navigationController.stop();
        manualMovementController.stop();
        followController.stop();
        clearMovementInput(player);
    }

    @Override
    public PickupStatus pickupStatus() {
        return pickupController.status();
    }

    @Override
    public PickupStatus pickup(PickupSpec spec, String correlationId) throws Exception {
        return callClient(() -> {
            rejectOtherAction("pickup");
            if (pickupController.isActive()) {
                throw new ClientException(409, "pickup_busy", "A pickup operation is already active");
            }
            LocalPlayer player = requirePlayer();
            navigationController.stop();
            manualMovementController.stop();
            followController.stop();
            clearMovementInput(player);
            return pickupController.start(spec, correlationId);
        });
    }

    @Override
    public PickupStatus pickupStop(String correlationId) throws Exception {
        return callClient(() -> {
            pickupController.cancel("stop_requested", correlationId);
            return pickupController.status();
        });
    }

    @Override
    public InventoryActionStatus inventoryActionStatus() {
        return inventoryActionController.status();
    }

    @Override
    public InventoryActionStatus moveInventory(int fromSlot, int toSlot, Integer count) throws Exception {
        return callClient(() -> {
            requireInventoryActionReady();
            return inventoryActionController.startMove(fromSlot, toSlot, count);
        });
    }

    @Override
    public InventoryActionStatus dropInventory(int slot, Integer count) throws Exception {
        return callClient(() -> {
            requireInventoryActionReady();
            return inventoryActionController.startDrop(slot, count);
        });
    }

    @Override
    public ContainerStatus containerStatus() {
        return containerController.status();
    }

    @Override
    public ContainerStatus containerOpen(
            String block, Integer x, Integer y, Integer z, String correlationId) throws Exception {
        return callClient(() -> {
            rejectOtherAction("container");
            if (navigationController.isActive()
                    || manualMovementController.isMoving()
                    || "following".equals(followController.state())) {
                throw new ClientException(
                        409, "container_busy", "Another movement or follow action is already active");
            }
            ContainerTarget target;
            if (x != null || y != null || z != null) {
                if (x == null || y == null || z == null) {
                    throw new ClientException(
                            400, "invalid_fields", "x, y and z must be given together");
                }
                target = containerBody.containerAt(x, y, z, block);
            } else {
                target = containerBody.findContainer(block);
            }
            if (target == null) {
                throw new ClientException(
                        409,
                        "no_container",
                        block == null
                                ? "No supported container block is in range"
                                : "No matching container block is in range");
            }
            return containerController.startOpen(target, correlationId);
        });
    }

    @Override
    public ContainerStatus containerClose(String correlationId) throws Exception {
        return callClient(() -> containerController.close(correlationId));
    }

    @Override
    public ContainerStatus containerStop(String correlationId) throws Exception {
        return callClient(() -> containerController.stop(correlationId));
    }

    @Override
    public ContainerStatus containerClick(int slot, int button, String correlationId)
            throws Exception {
        return callClient(() -> containerController.click(slot, button, correlationId));
    }

    @Override
    public ContainerStatus containerShiftClick(int slot, String correlationId) throws Exception {
        return callClient(() -> containerController.click(slot, 0, true, correlationId));
    }

    @Override
    public ContainerStatus containerTransfer(
            String item, Integer count, String src, String dst, String correlationId)
            throws Exception {
        return callClient(
                () -> containerController.startTransfer(item, count, src, dst, correlationId));
    }

    @Override
    public TradeStatus tradeStatus() {
        return tradeController.status();
    }

    @Override
    public TradeStatus tradeOpen(Integer entityId, double radius, String correlationId)
            throws Exception {
        return callClient(() -> {
            rejectOtherAction("trade");
            if (tradeController.isActive()) {
                throw new ClientException(409, "trade_busy", "A trade operation is already active");
            }
            if (tradeBody.merchantMenuOpen()) {
                throw new ClientException(409, "trade_open", "Close the current merchant before opening another");
            }
            if (navigationController.isActive()
                    || manualMovementController.isMoving()
                    || "following".equals(followController.state())) {
                throw new ClientException(
                        409, "trade_busy", "Another movement or follow action is already active");
            }
            MerchantTarget target = tradeBody.findMerchant(entityId, radius);
            return tradeController.startOpen(target, radius, correlationId);
        });
    }

    @Override
    public ElytraStatus elytraStatus() {
        return elytraController.status();
    }

    /**
     * E7 equip: normal E1 inventory PICKUP clicks into the chest armour slot.
     * The controller validates the plan and the server-confirmed chest slot;
     * this method only supplies the client thread and the shared action gates.
     */
    @Override
    public ElytraStatus elytraEquip(String correlationId) throws Exception {
        return callClient(() -> {
            rejectOtherAction("elytra");
            requirePlayer();
            if (minecraft.screen != null) {
                throw new ClientException(409, "screen_open", "Close the current screen before equipping");
            }
            return elytraController.equip(correlationId);
        });
    }

    /**
     * E7 takeoff: vanilla jump-edge start of fall flying, optionally followed
     * by one firework boost. The controller writes the jump edge on client
     * ticks and waits for several fall-flying facts before reporting success.
     */
    @Override
    public ElytraStatus elytraTakeoff(boolean boost, String correlationId) throws Exception {
        return callClient(() -> {
            rejectOtherAction("elytra");
            if (navigationController.isActive()) {
                throw new ClientException(409, "navigation_busy", "A navigation is already active");
            }
            if (manualMovementController.isMoving()) {
                throw new ClientException(409, "movement_busy", "A manual movement is already active");
            }
            LocalPlayer player = requirePlayer();
            if (minecraft.screen != null) {
                throw new ClientException(409, "screen_open", "Close the current screen before taking off");
            }
            clearMovementInput(player);
            followController.stop();
            return elytraController.takeoff(boost, correlationId);
        });
    }

    /** E7 glide: a bounded look-vector pulse, never a velocity write. */
    @Override
    public ElytraStatus elytraGlide(ElytraGlideSpec spec, String correlationId) throws Exception {
        return callClient(() -> {
            rejectOtherAction("elytra");
            if (navigationController.isActive()) {
                throw new ClientException(409, "navigation_busy", "A navigation is already active");
            }
            if (manualMovementController.isMoving()) {
                throw new ClientException(409, "movement_busy", "A manual movement is already active");
            }
            requirePlayer();
            if (minecraft.screen != null) {
                throw new ClientException(409, "screen_open", "Close the current screen before gliding");
            }
            followController.stop();
            return elytraController.glide(spec, correlationId);
        });
    }

    /** E7 boost: exactly one vanilla firework right-click while fall-flying. */
    @Override
    public ElytraStatus elytraBoost(String correlationId) throws Exception {
        return callClient(() -> {
            rejectOtherAction("elytra");
            if (navigationController.isActive()) {
                throw new ClientException(409, "navigation_busy", "A navigation is already active");
            }
            if (manualMovementController.isMoving()) {
                throw new ClientException(409, "movement_busy", "A manual movement is already active");
            }
            requirePlayer();
            if (minecraft.screen != null) {
                throw new ClientException(409, "screen_open", "Close the current screen before boosting");
            }
            followController.stop();
            return elytraController.boost(correlationId);
        });
    }

    /** E7 land: steer toward one bounded safe candidate and wait for touchdown. */
    @Override
    public ElytraStatus elytraLand(ElytraLandSpec spec, String correlationId) throws Exception {
        return callClient(() -> {
            rejectOtherAction("elytra");
            if (navigationController.isActive()) {
                throw new ClientException(409, "navigation_busy", "A navigation is already active");
            }
            if (manualMovementController.isMoving()) {
                throw new ClientException(409, "movement_busy", "A manual movement is already active");
            }
            requirePlayer();
            if (minecraft.screen != null) {
                throw new ClientException(409, "screen_open", "Close the current screen before landing");
            }
            followController.stop();
            return elytraController.land(spec, correlationId);
        });
    }

    /** E7 stop: release the steering/takeoff latch; never stops vanilla glide. */
    @Override
    public ElytraStatus elytraStop(String correlationId) throws Exception {
        return callClient(() -> elytraController.stop(correlationId));
    }

    @Override
    public VehicleStatus vehicleStatus() {
        return vehicleController.status();
    }

    /**
     * E6 mount: a vanilla use-entity interaction (mineflayer {@code bot.mount}),
     * never a hand-written packet. The controller validates the bounded entity
     * fact (reach/seat/rideability) and then waits for the server's passenger
     * update on later client ticks; the caller polls the status.
     */
    @Override
    public VehicleStatus vehicleMount(int entityId, String type, double radius, String correlationId)
            throws Exception {
        return callClient(() -> {
            rejectOtherAction("vehicle");
            if (navigationController.isActive()) {
                throw new ClientException(409, "navigation_busy", "A navigation is already active");
            }
            if (manualMovementController.isMoving()) {
                throw new ClientException(409, "movement_busy", "A manual movement is already active");
            }
            LocalPlayer player = requirePlayer();
            // Sneak is the dismount/secondary-use input; clear stale movement
            // and never hold shift while sending the mount interaction.
            clearMovementInput(player);
            player.setShiftKeyDown(false);
            followController.stop();
            return vehicleController.startMount(entityId, type, radius, correlationId);
        });
    }

    /** E6 dismount: vanilla sneak input, confirmed by the passenger fact. */
    @Override
    public VehicleStatus vehicleDismount(String correlationId) throws Exception {
        return callClient(() -> vehicleController.startDismount(correlationId));
    }

    /** E6 steer: bounded held controls, written on each client tick. */
    @Override
    public VehicleStatus vehicleControl(VehicleControlSpec spec, String correlationId)
            throws Exception {
        return callClient(() -> {
            rejectOtherAction("vehicle");
            if (navigationController.isActive()) {
                throw new ClientException(409, "navigation_busy", "A navigation is already active");
            }
            if (manualMovementController.isMoving()) {
                throw new ClientException(409, "movement_busy", "A manual movement is already active");
            }
            requirePlayer();
            followController.stop();
            return vehicleController.startControl(spec, correlationId);
        });
    }

    @Override
    public TradeStatus tradeSelect(int offer, String correlationId) throws Exception {
        return callClient(() -> tradeController.select(offer, correlationId));
    }

    @Override
    public TradeStatus trade(Integer offer, String correlationId) throws Exception {
        return callClient(() -> tradeController.startTrade(offer, correlationId));
    }

    @Override
    public TradeStatus tradeClose(String correlationId) throws Exception {
        return callClient(() -> tradeController.close(correlationId));
    }

    @Override
    public VehicleStatus vehicleStop(String correlationId) throws Exception {
        return callClient(() -> vehicleController.stop(correlationId));
    }

    private void requireInventoryActionReady() throws ClientException {
        if (combatController.isActive()) {
            throw new ClientException(409, "attack_busy", "A combat session is already active");
        }
        if (breakController.isActive()
                || placeController.isActive()
                || farmController.isActive()
                || pickupController.isActive()
                || containerController.isActive()
                || tradeController.isActive()
                || craftController.isActive()
                || smeltController.isActive()
                || equipController.isActive()
                || elytraController.isActive()
                || navigationController.isActive()
                || manualMovementController.isMoving()
                || "following".equals(followController.state())) {
            throw new ClientException(409, "inventory_busy", "Another action is already active");
        }
        LocalPlayer player = requirePlayer();
        if (minecraft.screen != null) {
            throw new ClientException(409, "screen_open", "Close the current screen before moving items");
        }
        if (player.containerMenu != player.inventoryMenu) {
            throw new ClientException(409, "container_open", "The player inventory menu is not active");
        }
    }

    @Override
    public EquipStatus equip(String item) throws Exception {
        return callClient(() -> {
            rejectOtherAction("equip");
            requirePlayer();
            if (minecraft.screen != null) {
                throw new ClientException(409, "screen_open", "Close the current screen before equipping");
            }
            return equipController.equip(item);
        });
    }

    @Override
    public EquipStatus equipStatus() {
        return equipController.status();
    }

    @Override
    public CraftStatus craftStatus() {
        return craftController.status();
    }

    @Override
    public CraftStatus craft(String item, int count, String station, String correlationId) throws Exception {
        return callClient(() -> {
            rejectOtherAction("craft");
            LocalPlayer player = requirePlayer();
            if (minecraft.screen != null) {
                throw new ClientException(409, "screen_open", "Close the current screen before crafting");
            }
            navigationController.stop();
            manualMovementController.stop();
            followController.stop();
            clearMovementInput(player);
            return craftController.start(item, count, station, correlationId);
        });
    }

    @Override
    public SmeltStatus smeltStatus() {
        return smeltController.status();
    }

    @Override
    public SmeltStatus smelt(String item, int count, String fuel, String correlationId) throws Exception {
        return callClient(() -> {
            rejectOtherAction("smelt");
            LocalPlayer player = requirePlayer();
            if (minecraft.screen != null) {
                throw new ClientException(409, "screen_open", "Close the current screen before smelting");
            }
            navigationController.stop();
            manualMovementController.stop();
            followController.stop();
            clearMovementInput(player);
            return smeltController.start(item, count, fuel, correlationId);
        });
    }

    @Override
    public ItemUseStatus itemUseStatus() {
        // Report the controller of the last manual call. Background auto-eat
        // never flips this flag; an explicit call stays explicit until the
        // next manual /v1/item/use request.
        return lastItemUseExplicit ? useItemController.status() : eatController.status();
    }

    @Override
    public ItemUseStatus itemUse(Integer slot, String item, String correlationId) throws Exception {
        return callClient(() -> {
            rejectOtherAction("item_use");
            LocalPlayer player = requirePlayer();
            if (minecraft.screen != null) {
                throw new ClientException(409, "screen_open", "Close the current screen before using an item");
            }
            navigationController.stop();
            manualMovementController.stop();
            followController.stop();
            clearMovementInput(player);
            // Auto-eat and explicit generic use have separate controllers but
            // share one right-click channel; neither may overlap.
            rejectActiveItemUse(eatController, useItemController);
            boolean explicit = slot != null || item != null;
            lastItemUseExplicit = explicit;
            if (explicit) {
                return useItemController.start(slot, item);
            }
            ItemUseStatus status = eatController.start(null, null);
            if (status != null
                    && (status.active() || ItemUseStatus.NOT_HUNGRY.equals(status.state()))) {
                // A manual auto-food start is a fresh episode; let automatic
                // eating resume even if it had suspended after five failures.
                autoEatCheckTicks = 0;
                autoEatBackoff.reset();
            }
            return status;
        });
    }

    @Override
    public DebugStatus debugStatus() {
        return debugRecorder.status();
    }

    @Override
    public DebugStartResult debugStart(String label, String traceId) throws Exception {
        return debugRecorder.start(label, traceId);
    }

    @Override
    public DebugStopResult debugStop() {
        return debugRecorder.stop();
    }

    @Override
    public void debugRecordRpc(String method, boolean ok, String error, long durationMs) {
        debugRecorder.recordRpc(method, ok, error, durationMs);
    }

    @Override
    public CombatStatus attackStatus() {
        return combatController.status();
    }

    @Override
    public CombatStatus attack(CombatSpec spec, String correlationId) throws Exception {
        return callClient(() -> {
            rejectOtherAction("attack");
            if (combatController.isActive()) {
                CombatStatus attached = combatController.attachToDuel(spec);
                if (attached != null) {
                    return attached;
                }
                throw new ClientException(409, "attack_busy", "A combat session is already active");
            }
            LocalPlayer player = requirePlayer();
            if (minecraft.screen != null) {
                throw new ClientException(409, "screen_open", "Close the current screen before fighting");
            }
            navigationController.stop();
            manualMovementController.stop();
            followController.stop();
            // Item use is preemptible: cancel auto-eat/manual use, release the
            // use key and restore the previous hotbar slot before combat owns
            // the input. rejectOtherAction no longer reports item_use_busy for
            // an attack start.
            preemptItemUseForCombat(eatController, useItemController);
            clearMovementInput(player);
            // combat.json is re-read on every start so an owner edit takes
            // effect between sessions; missing/invalid/enabled=false all fail
            // closed as 403 combat_disabled without leaking the path or body.
            CombatConfig combatConfig = loadCombatConfig(minecraft.gameDirectory.toPath());
            CombatStatus started = combatController.start(spec, combatConfig, correlationId);
            l1CombatActive = true;
            syncRevengePersistence();
            return started;
        });
    }

    @Override
    public CombatStatus attackStop(String correlationId) throws Exception {
        pendingDuelResumeUuid = null;
        pendingDuelResumeCooldownTicks = 0;
        l1CombatActive = false;
        return callClient(() -> {
            if (autoPveActive) {
                autoPveActive = false;
                autoPveCooldownTicks = 40;
                logAutoPve("cancelled", "owner_stop");
                return combatController.stop("owner_stop", correlationId);
            }
            return combatController.stop("owner_stop", correlationId);
        });
    }

    /** Missing/invalid/unreadable combat.json means disabled, never an error detail leak. */
    static CombatConfig loadCombatConfig(java.nio.file.Path gameDirectory) throws ClientException {
        try {
            return CombatConfig.load(gameDirectory.resolve("silian-client").resolve("combat.json"));
        } catch (java.io.IOException | RuntimeException exception) {
            throw new ClientException(403, "combat_disabled", "Combat is disabled");
        }
    }

    /**
     * {@code openWorld} runs on the RPC thread, but combat cancellation writes
     * owned input and must run on the client thread. The world switch also
     * fires LoggingOut/Clone cancellation; this is the early best-effort pass.
     */
    private void cancelCombatOnClientThread(String reason) {
        try {
            callClient(() -> combatController.cancelIfActive(reason));
        } catch (Exception exception) {
            logger.log(
                    "WARN",
                    "combat_cancel",
                    null,
                    "attack",
                    "error",
                    null,
                    "client_busy",
                    null);
        }
    }

    private void rejectOtherAction(String current) throws ClientException {
        if (autoPveActive) {
            cancelAutoPve("owner_action");
        }
        if (!"attack".equals(current) && combatController.isActive()) {
            throw new ClientException(409, "attack_busy", "A combat session is already active");
        }
        if (!"craft".equals(current) && craftController.isActive()) {
            throw new ClientException(409, "craft_busy", "A craft operation is already active");
        }
        if (!"smelt".equals(current) && smeltController.isActive()) {
            throw new ClientException(409, "smelt_busy", "A smelt operation is already active");
        }
        if (!"equip".equals(current) && equipController.isActive()) {
            throw new ClientException(409, "equip_busy", "An equip operation is already active");
        }
        if (!"elytra".equals(current) && elytraController.isActive()) {
            throw new ClientException(
                    409, ElytraPolicy.ELYTRA_BUSY, "An elytra flight or equip is already active");
        }
        if (!"inventory".equals(current) && inventoryActionController.isActive()) {
            throw new ClientException(409, "inventory_busy", "An inventory action is already active");
        }
        if (!"break".equals(current) && breakController.isActive()) {
            throw new ClientException(409, "break_busy", "A break operation is already active");
        }
        if (!"place".equals(current) && placeController.isActive()) {
            throw new ClientException(409, "place_busy", "A place operation is already active");
        }
        if (!"farm".equals(current) && farmController.isActive()) {
            throw new ClientException(409, "farm_busy", "A farm operation is already active");
        }
        if (!"pickup".equals(current) && pickupController.isActive()) {
            throw new ClientException(409, "pickup_busy", "A pickup operation is already active");
        }
        if (!"container".equals(current) && containerController.isActive()) {
            throw new ClientException(409, "container_busy", "A container operation is already active");
        }
        if (!"trade".equals(current) && tradeController.isActive()) {
            throw new ClientException(409, "trade_busy", "A trade operation is already active");
        }
        if (!"item_use".equals(current) && !"attack".equals(current)) {
            rejectActiveItemUse(eatController, useItemController);
        }
    }

    /**
     * The exact 409 gate used by rejectOtherAction for item use. Auto-eat and
     * manual use have separate controllers but share the same right-click
     * channel, so any active one refuses a second start with item_use_busy.
     */
    static void rejectActiveItemUse(EatController eat) throws ClientException {
        rejectActiveItemUse(eat, null);
    }

    static void rejectActiveItemUse(EatController eat, UseItemController use) throws ClientException {
        if ((eat != null && eat.isActive()) || (use != null && use.isActive())) {
            throw new ClientException(409, "item_use_busy", "An item use is already active");
        }
    }

    /**
     * Combat has priority over an in-flight item use. Cancelling releases the
     * use key and restores the borrowed hotbar slot, so the fight starts with
     * the melee weapon and never inherits a food/potion slot.
     */
    static void preemptItemUseForCombat(EatController eat) throws ClientException {
        preemptItemUseForCombat(eat, null);
    }

    static void preemptItemUseForCombat(EatController eat, UseItemController use)
            throws ClientException {
        if (eat != null) {
            eat.cancel("combat_started");
        }
        if (use != null) {
            use.cancel("combat_started");
        }
        // A cancel that could not stop the use must still fail the start
        // rather than let combat attack with a non-weapon item.
        rejectActiveItemUse(eat, use);
    }

    @Override
    public EventJournal.Page events(long cursor, int limit) {
        return eventJournal.poll(cursor, limit);
    }

    @Override
    public ClientStatus follow(String playerName, double distance, int durationMs, String correlationId) throws Exception {
        return callClient(() -> {
            rejectOtherAction("follow");
            if (navigationController.isActive()) {
                throw new ClientException(409, "navigation_busy", "A navigation is already active");
            }
            boolean wasMoving = manualMovementController.isMoving();
            manualMovementController.expireIfNeeded(manualMovementEligible());
            if (wasMoving && !manualMovementController.isMoving()) {
                clearMovementInput(minecraft.player);
            }
            if (manualMovementController.blocksFollow()) {
                throw new ClientException(409, "movement_busy", "A manual movement is already active");
            }
            followController.start(playerName, distance, durationMs, correlationId);
            return statusInternal();
        });
    }

    @Override
    public ClientStatus connect(String host, int port, String correlationId) throws Exception {
        return callClient(() -> connectInternal(host, port, correlationId));
    }

    @Override
    public ClientStatus chat(String message) throws Exception {
        return callClient(() -> {
            LocalPlayer player = requirePlayer();
            if (message.stripLeading().startsWith("/")) {
                throw new ClientException(400, "command_chat_forbidden", "Command chat is forbidden");
            }
            player.connection.sendChat(message);
            return statusInternal();
        });
    }

    @Override
    public ClientStatus testCommand(String command) throws Exception {
        return callClient(() -> {
            // The body owns config re-read, singleplayer/cheats gates and the
            // client-thread send; this class only supplies the client thread.
            combatBody.testCommand(command);
            return statusInternal();
        });
    }

    @Override
    public NotifyResult notify(String message, String target) throws Exception {
        return callClient(() -> {
            LocalPlayer player = requirePlayer();
            NotifyDelivery.Plan plan = NotifyDelivery.plan(minecraft.hasSingleplayerServer(), message, target);
            switch (plan.delivery()) {
                case CHAT -> player.connection.sendChat(message);
                case PRIVATE -> player.connection.sendCommand(plan.command());
                case ACTION_BAR -> player.displayClientMessage(Component.literal(message), true);
            }
            return new NotifyResult(plan.delivery());
        });
    }

    @Override
    public ClientStatus look(double yawDelta, double pitchDelta) throws Exception {
        return callClient(() -> {
            LocalPlayer player = requirePlayer();
            if (elytraController.controlsActive()) {
                throw new ClientException(
                        409,
                        ElytraPolicy.ELYTRA_BUSY,
                        "Release the elytra steering pulse before changing the look");
            }
            if (combatController.isActive()) {
                throw new ClientException(409, "attack_busy", "A combat session is already active");
            }
            float yaw = Mth.wrapDegrees(player.getYRot() + (float) yawDelta);
            float pitch = Mth.clamp(player.getXRot() + (float) pitchDelta, -90.0F, 90.0F);
            player.absRotateTo(yaw, pitch);
            player.setYHeadRot(yaw);
            player.setYBodyRot(yaw);
            player.connection.send(new ServerboundMovePlayerPacket.Rot(yaw, pitch, player.onGround()));
            return statusInternal();
        });
    }

    @Override
    public MovementStatus move(String direction, int durationMs) throws Exception {
        return callClient(() -> {
            rejectOtherAction("move");
            if (navigationController.isActive()) {
                throw new ClientException(409, "navigation_busy", "A navigation is already active");
            }
            LocalPlayer player = requirePlayer();
            if (minecraft.screen != null) {
                throw new ClientException(409, "screen_open", "Close the current screen before moving");
            }
            boolean wasMoving = manualMovementController.isMoving();
            manualMovementController.expireIfNeeded(true);
            if (wasMoving && !manualMovementController.isMoving()) {
                clearMovementInput(player);
            }
            if (manualMovementController.isMoving()) {
                throw new ClientException(409, "movement_busy", "A manual movement is already active");
            }
            MovementStatus status = manualMovementController.start(direction, durationMs);
            player.setSprinting(false);
            return status;
        });
    }

    @Override
    public ClientStatus stop() throws Exception {
        return callClient(this::stopInternal);
    }

    @Override
    public ClientStatus cancelManagedActions(boolean preserveLocalAutonomy) throws Exception {
        return callClient(() -> cancelManagedActionsInternal(preserveLocalAutonomy));
    }

    @Override
    public ClientStatus cancelActions(
            String actionId, boolean all, boolean preserveLocalAutonomy) throws Exception {
        if (all || actionId == null || actionId.isBlank()) {
            return cancelManagedActions(preserveLocalAutonomy);
        }
        return callClient(() -> cancelSingleActionInternal(actionId));
    }

    @Override
    public ClientStatus disconnect() throws Exception {
        return callClient(this::disconnectInternal);
    }

    public void onLoggingIn(ClientPlayerNetworkEvent.LoggingIn event) {
        connecting = false;
        disconnectRequested = false;
        failureReported = false;
        spawnReported = false;
        lastError = null;
        screenshotController.cancel(
                "player_not_ready", "The player changed worlds before the screenshot completed");
        breakController.cancel("player_not_ready");
        placeController.cancel("player_not_ready");
        farmController.stop("player_not_ready");
        pickupController.cancel("player_not_ready");
        craftController.reset();
        smeltController.reset();
        inventoryActionController.reset();
        containerController.reset();
        tradeController.reset();
        vehicleController.disconnect();
        elytraController.disconnect();
        equipController.reset();
        combatController.cancelIfActive("world_changed");
        eatController.cancel("world_changed");
        useItemController.cancel("world_changed");
        clearTemporaryAggro();
        navigationController.stop();
        manualMovementController.stop();
        clearMovementInput(minecraft.player);
        singleplayerController.onClientTick();
        followController.reset();
        eventJournal.reset();
        publishedStoppingReasons.clear();
        activeAutoDuelToken = null;
        lastPublishedAutoRetaliateToken = null;
        autoDuelSequence = 0;
        deathEventGate.reset();
        deathEventPushed = false;
        l1CombatActive = false;
        cancelTrackedActions("world_changed");
        autoEatCheckTicks = 0;
        autoEatBackoff.reset();
        if (minecraft.getCurrentServer() != null) {
            lastServer = minecraft.getCurrentServer().ip;
        }
        emitWorldStateIfChanged("connecting", null, null, null, false);
        logger.log(
                "INFO",
                "login",
                lastCorrelationId,
                "login",
                "success",
                null,
                null,
                lifecycleDetails(statusInternal()));
    }

    public void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        // Stop and flush the debug session before the title screen replaces the
        // world; a later login never resumes recording automatically.
        debugRecorder.worldUnload();
        // The journal survives logout until the next login so L1 can still poll
        // the stopping event; login clears it.
        publishStopping(ClientEvents.REASON_DISCONNECT);
        screenshotController.cancel(
                "player_not_ready", "The player left the world before the screenshot completed");
        singleplayerController.onDisconnected();
        breakController.cancel("connection_lost");
        placeController.cancel("connection_lost");
        farmController.stop("connection_lost");
        pickupController.cancel("connection_lost");
        craftController.disconnect();
        smeltController.disconnect();
        inventoryActionController.disconnect();
        containerController.disconnect();
        tradeController.disconnect();
        vehicleController.disconnect();
        elytraController.disconnect();
        equipController.reset();
        combatController.cancelIfActive("disconnected");
        eatController.cancel("disconnected");
        useItemController.cancel("disconnected");
        clearTemporaryAggro();
        navigationController.disconnect();
        manualMovementController.stop();
        clearMovementInput(minecraft.player);
        DisconnectionDetails details = event.getConnection() == null ? null : event.getConnection().getDisconnectionDetails();
        String reason = details == null ? null : details.reason().getString();
        String localizedQuitReason =
                Component.translatable(DisconnectClassification.QUIT_REASON_KEY).getString();
        DisconnectClassification.Outcome disconnect = DisconnectClassification.classify(
                disconnectRequested, connecting, reason, localizedQuitReason);
        lastError = disconnect.kicked() ? truncate(reason) : null;
        // onLoggingOut is authoritative for this disconnect; do not let the
        // DisconnectedScreen fallback in onClientTick log it a second time
        // (including mislabelling a quit/connect failure as a kick).
        failureReported = true;
        autoEatCheckTicks = 0;
        autoEatBackoff.reset();
        followController.disconnect(reason == null ? "connection_lost" : reason);
        JsonObject detailsJson = lifecycleDetails(statusInternal());
        detailsJson.addProperty("disconnect_reason", disconnect.event());
        logger.log(
                disconnect.level(),
                disconnect.event(),
                lastCorrelationId,
                disconnect.event(),
                disconnect.status(),
                null,
                disconnect.error(),
                detailsJson);
        connecting = false;
        disconnectRequested = false;
        spawnReported = false;
        l1CombatActive = false;
        deathEventPushed = false;
        cancelTrackedActions("disconnected");
        emitWorldStateIfChanged("disconnected", null, null, null, false);
    }

    /**
     * ClientPlayerNetworkEvent.Clone: the LocalPlayer instance is replaced on
     * respawn. Combat owns input and target entity ids from the old instance,
     * so the session is cancelled and its input released (world_changed is the
     * frozen contract reason for a non-owner world/player swap).
     */
    public void onClone() {
        containerController.reset();
        tradeController.reset();
        vehicleController.disconnect();
        elytraController.disconnect();
        eatController.cancel("world_changed");
        useItemController.cancel("world_changed");
        pendingRetaliationUuid = null;
        pendingRetaliationUntilTick = 0;
        deathEventGate.reset();
        deathEventPushed = false;
        l1CombatActive = false;
        activeAutoDuelToken = null;
        pendingDuelResumeUuid = null;
        pendingDuelResumeCooldownTicks = 0;
        autoPveActive = false;
        autoPveCooldownTicks = 0;
        autoPveScanCountdown = 0;
        autoEatCheckTicks = 0;
        autoEatBackoff.reset();
        lastDeathTick = -1;
        lastRespawnTick = -1;
        combatController.onClone();
    }

    public void onClientTick() {
        screenshotController.onClientTick();
        singleplayerController.onClientTick();
        navigationController.onClientTick();
        breakController.onClientTick();
        placeController.onClientTick();
        farmController.onClientTick();
        pickupController.onClientTick();
        craftController.onClientTick();
        smeltController.onClientTick();
        inventoryActionController.onClientTick();
        containerController.onClientTick();
        tradeController.onClientTick();
        vehicleController.onClientTick();
        elytraController.onClientTick();
        equipController.onClientTick();
        combatController.onClientTick();
        eatController.onClientTick();
        useItemController.onClientTick();
        boolean manualWasMoving = manualMovementController.isMoving();
        if (manualWasMoving && !manualMovementController.expireIfNeeded(manualMovementEligible())) {
            clearMovementInput(minecraft.player);
        }
        LocalPlayer player = minecraft.player;
        if (player != null && minecraft.level != null) {
            if (!spawnReported) {
                spawnReported = true;
                connecting = false;
                logger.log(
                        "INFO",
                        "spawn",
                        lastCorrelationId,
                        "spawn",
                        "success",
                        null,
                        null,
                        lifecycleDetails(statusInternal()));
            }
        } else if (!failureReported
                && !disconnectRequested
                && (minecraft.screen instanceof DisconnectedScreen
                        || (minecraft.screen != null
                                && minecraft.screen.getClass().getSimpleName().equals("ModMismatchDisconnectedScreen")))) {
            failureReported = true;
            connecting = false;
            String reason = minecraft.screen instanceof DisconnectedScreen disconnected
                    ? disconnected.getNarrationMessage().getString()
                    : minecraft.screen.getTitle().getString();
            lastError = truncate(reason);
            logger.log(
                    "WARN",
                    "kicked",
                    lastCorrelationId,
                    "kicked",
                    "error",
                    null,
                    reason,
                    lifecycleDetails(statusInternal()));
        }
        followController.onClientTick();
        autoRetaliateTick();
        autoPveTick();
        emitTickPushEvents();
        debugRecorder.onClientTick();
    }

    /**
     * Client-thread idle watcher. It only observes; the pure
     * {@link AutoRetaliatePolicy} decides whether the UUID duel can start.
     */
    private void autoRetaliateTick() {
        if (autoRetaliateCooldownTicks > 0) {
            autoRetaliateCooldownTicks--;
        }
        if (autoRespawnCooldownTicks > 0) {
            autoRespawnCooldownTicks--;
        }
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            lastAutoHurtTime = 0;
            lastAutoHurtTimestamp = 0;
            return;
        }
        if (player.tickCount < lastAutoAttackScanTick) {
            // Respawn installs a fresh LocalPlayer whose tickCount restarts.
            lastAutoAttackScanTick = -2;
        }
        if (autoRetaliateConfigTicks-- <= 0) {
            autoRetaliateConfigTicks = 20;
            try {
                autoRetaliateConfig = loadCombatConfig(minecraft.gameDirectory.toPath());
            } catch (ClientException exception) {
                autoRetaliateConfig = CombatConfig.disabled();
            }
        }
        syncRevengePersistence();
        autoRespawnTick(player);
        autoDuelResumeTick(player);
        UUID killed = combatController.consumeLastKilledUuid();
        if (killed != null) {
            forgetAggroTarget(killed);
        }
        pruneDeadAggroTargets();

        int timestamp = player.getLastHurtByMobTimestamp();
        boolean hurtChanged =
                player.hurtTime > lastAutoHurtTime || timestamp != lastAutoHurtTimestamp;
        lastAutoHurtTime = player.hurtTime;
        lastAutoHurtTimestamp = timestamp;
        UUID attacker = null;
        boolean projectileHurt = hurtChanged && lastDamageWasProjectileSafe();
        if (hurtChanged) {
            attacker = player.getLastHurtByMob() instanceof Player other
                    ? other.getUUID()
                    : null;
            if (attacker == null) {
                attacker = lastHurtByPlayerUuid();
            }
            if (attacker == null && projectileHurt) {
                // Vanilla does not set lastHurtByPlayer for arrows/bolts; use
                // the projectile owner captured from the damage source.
                attacker = lastProjectileOwnerSafe();
            }
            emitGameDamageEvent(player, attacker);
        }
        if (player.isDeadOrDying()) {
            UUID killer = attacker;
            if (killer == null && lastDamageFromPlayer()) {
                killer = lastHurtByPlayerUuid();
                if (killer == null) {
                    killer = lastTemporaryAttacker;
                }
            }
            if (!deathEventPushed) {
                deathEventPushed = true;
                emitGameDeathEvent(player, killer);
            }
            if (killer != null) {
                // Publish immediately and independently of persistence; a
                // sync/IO failure must not drop the L1/L0 decision signal.
                if (deathEventGate.shouldPublish(killer)) {
                    publishKilledByPlayer(killer);
                }
                // The controller already restores the target, so the old
                // shadow-compare path could skip the file write. Persist
                // explicitly and only adopt the shadow on success so a failed
                // write retries on the next dead tick.
                if (persistDeathKiller(
                        minecraft.gameDirectory.toPath(),
                        killer,
                        combatController::restoreRevenge)) {
                    revengeTargetUuid = killer;
                } else {
                    revengeTargetUuid = null;
                }
            }
            pendingRetaliationUuid = null;
            pendingRetaliationUntilTick = 0;
            pendingDuelResumeUuid = null;
            pendingDuelResumeCooldownTicks = 0;
            stopAutoShield();
            return;
        }
        deathEventGate.reset();
        deathEventPushed = false;
        CombatBody.ProjectileThreat projectile = projectileThreatSafe();
        boolean actionBusy = otherActionBusy();
        if (hurtChanged
                && attacker == null
                && HurtFallbackPolicy.canUseNearestPlayer(hurtChanged, lastDamageFromPlayer())) {
            CombatTarget fallback = findHurtFallback(projectile);
            if (fallback != null) {
                attacker = fallback.uuid();
            }
        }
        if (autoPveActive
                && autoPvePlayerThreat(player, hurtChanged, attacker, projectile)) {
            cancelAutoPve("auto_pve_preempted");
        }
        UUID shotOwner = projectile != null
                        && projectile.impactTicks() >= 0.0
                        && projectile.ownerUuid() != null
                ? projectile.ownerUuid()
                : null;
        CombatTarget shotTarget = shotOwner == null ? null : findPlayerTarget(shotOwner);
        boolean shotAtUs = shotTarget != null
                && shotTarget.player()
                && shotTarget.alive()
                && shotTarget.distance() <= 64.0;
        if (!combatController.isActive()
                && minecraft.screen == null
                && player.tickCount - lastAutoAttackScanTick >= 2) {
            lastAutoAttackScanTick = player.tickCount;
            idleAimer = findRangedAimer();
        } else if (combatController.isActive()) {
            idleAimer = null;
        }
        updateIdleShield(projectile, actionBusy, shotAtUs ? shotTarget : idleAimer);
        autoEatTick(player, projectile, actionBusy);
        projectileHurt = projectileHurt && attacker != null;
        UUID shotAggro = shotAtUs ? shotOwner : projectileHurt ? attacker : null;
        if (combatController.isActive()) {
            pendingRetaliationUuid = null;
            pendingRetaliationUntilTick = 0;
        } else if (shotAggro == null && processPendingRetaliation(player, actionBusy)) {
            return;
        }
        boolean shouldStart = AutoRetaliatePolicy.shouldStart(
                AutoRetaliateGate.observation(
                        autoRetaliateConfig,
                        !combatController.isActive(),
                        actionBusy,
                        minecraft.screen != null,
                        minecraft.isPaused(),
                        player.isDeadOrDying(),
                        player.isCreative(),
                        player.isSpectator(),
                        shotAggro != null ? shotAggro : attacker,
                        hurtChanged,
                        shotAggro != null,
                        autoRetaliateCooldownTicks));
        if (!shouldStart) {
            return;
        }
        UUID aggroAttacker = shotAggro != null ? shotAggro : attacker;
        if (aggroAttacker == null) {
            return;
        }
        // Only a real hurt edge is a damaging fact. An in-flight projectile
        // (shotAtUs) is an observed attack for the gate/C1a, not proof of a
        // hit; treating it as damaging made the actual arrow hit a DEDUP and
        // delayed the first duel until a later attack.
        boolean damaging = hurtChanged && attacker != null;
        TemporaryAggroTracker.Result aggro = temporaryAggro.observe(
                aggroAttacker,
                player.tickCount,
                autoRetaliateConfig.tempAggroTicks(),
                damaging);
        lastTemporaryAttacker = aggroAttacker;
        if (aggro.decision() == TemporaryAggroTracker.Decision.DEDUP
                || aggro.decision() == TemporaryAggroTracker.Decision.AIM_ONLY) {
            return;
        }
        // Product decision: the first confirmed PLAYER PROJECTILE hit starts
        // the duel immediately. A melee first hit keeps the original
        // empty-hand counter/pending reaction; only a continuing melee attack
        // escalates to a duel.
        if (projectileHurt
                && TemporaryAggroTracker.counters(aggro.decision())
                && startAutoDuel(aggroAttacker)) {
            pendingRetaliationUuid = null;
            pendingRetaliationUntilTick = 0;
            return;
        }
        CombatTarget attackTarget = findPlayerTarget(aggroAttacker);
        CounterItemPlanner.Plan counterPlan = CounterItemPlanner.plan(inventorySafe());
        boolean counterAvailable = counterPlan.success();
        boolean charged = player.getAttackStrengthScale(1.0F) >= RETALIATION_CHARGE;
        boolean inReach = attackTarget != null && attackTarget.inReach();
        boolean hasLos = attackTarget != null && attackTarget.hasLos();
        TemporaryAggroAction.Action action = TemporaryAggroAction.decide(
                aggro.decision(), inReach, hasLos, charged, counterAvailable);
        if (action == TemporaryAggroAction.Action.EMPTY_ATTACK) {
            if (retaliateOnce(attackTarget)) {
                pendingRetaliationUuid = null;
                pendingRetaliationUntilTick = 0;
                return;
            }
            if (shotAggro == null) {
                pendingRetaliationUuid = aggroAttacker;
                pendingRetaliationUntilTick = player.tickCount + PENDING_RETALIATION_TICKS;
            }
            return;
        }
        if (action == TemporaryAggroAction.Action.PENDING) {
            // A shot from outside melee reach is answered by the shield, not
            // by chasing. A melee first hit may use the short pending window.
            if (shotAggro == null) {
                pendingRetaliationUuid = aggroAttacker;
                pendingRetaliationUntilTick = player.tickCount + PENDING_RETALIATION_TICKS;
            }
            return;
        }
        if (action == TemporaryAggroAction.Action.NONE) {
            return;
        }
        pendingRetaliationUuid = null;
        pendingRetaliationUntilTick = 0;
        startAutoDuel(aggroAttacker);
    }

    /**
     * Continue an auto-duel after the opponent left the world. The old session
     * ends with {@code opponent_lost}; the UUID is retained for as long as the
     * client lives, and the duel restarts without requiring a new hit when the
     * same player reappears. Owner actions, death, clone and mode changes clear
     * the lease through the existing lifecycle hooks.
     */
    private void autoDuelResumeTick(LocalPlayer player) {
        if (activeAutoDuelToken != null && !combatController.isActive()) {
            UUID victim = autoDuelVictim(activeAutoDuelToken);
            CombatStatus status = combatController.status();
            String reason = status == null ? null : status.stopReason();
            activeAutoDuelToken = null;
            if (victim != null && "opponent_lost".equals(reason)) {
                pendingDuelResumeUuid = victim;
                pendingDuelResumeCooldownTicks = 0;
            }
        }
        if (pendingDuelResumeUuid == null
                || combatController.isActive()
                || player.isDeadOrDying()
                || player.isCreative()
                || player.isSpectator()
                || minecraft.screen != null
                || minecraft.isPaused()
                || otherActionBusy()) {
            return;
        }
        if (pendingDuelResumeCooldownTicks > 0) {
            pendingDuelResumeCooldownTicks--;
            return;
        }
        CombatTarget target;
        try {
            target = combatBody.playerTarget(pendingDuelResumeUuid);
        } catch (Throwable ignored) {
            return;
        }
        if (target == null) {
            // Still offline/outside client tracking; keep the lease.
            return;
        }
        if (!target.player() || !target.alive() || target.distance() > 64.0) {
            pendingDuelResumeUuid = null;
            return;
        }
        if (!startAutoDuel(pendingDuelResumeUuid)) {
            pendingDuelResumeCooldownTicks = 20;
        }
    }

    private static UUID autoDuelVictim(String token) {
        if (token == null) {
            return null;
        }
        int colon = token.lastIndexOf(':');
        if (colon < 0 || colon + 1 >= token.length()) {
            return null;
        }
        try {
            return UUID.fromString(token.substring(colon + 1));
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private boolean startAutoDuel(UUID victim) {
        if (victim == null || combatController.isActive()) {
            return false;
        }
        boolean allowed = AutoRetaliatePolicy.shouldStart(
                AutoRetaliateGate.observation(
                        autoRetaliateConfig,
                        true,
                        false,
                        minecraft.screen != null,
                        minecraft.isPaused(),
                        minecraft.player == null || minecraft.player.isDeadOrDying(),
                        minecraft.player != null && minecraft.player.isCreative(),
                        minecraft.player != null && minecraft.player.isSpectator(),
                        victim,
                        false,
                        true,
                        autoRetaliateCooldownTicks));
        if (!allowed) {
            return false;
        }
        autoRetaliateCooldownTicks = 100;
        eatController.cancel("attack_started");
        useItemController.cancel("combat_started");
        try {
            combatController.start(
                    CombatSpec.duelAuto(victim, 0, 64, "auto", true, true),
                    autoRetaliateConfig,
                    "auto_retaliate");
            handOffAutoShield();
            syncRevengePersistence();
            activeAutoDuelToken =
                    "auto_retaliate:" + (++autoDuelSequence) + ":" + victim;
            pendingDuelResumeUuid = null;
            pendingDuelResumeCooldownTicks = 0;
            publishAutoRetaliate(victim);
            return true;
        } catch (Throwable throwable) {
            logger.log(
                    "WARN",
                    "auto_retaliate",
                    null,
                    "attack",
                    "error",
                    null,
                    "auto_retaliate_failed",
                    null);
            return false;
        }
    }

    /**
     * Player-only scan shared by idle auto-defense, ranged-aimer detection and
     * hurt fallback in the same client tick. The live body walks
     * {@code level.players()} instead of scanning all LivingEntities; the
     * one-tick cache keeps the idle watcher from doing the same work twice.
     */
    private List<CombatTarget> playerTargetsSafe(int radius) {
        LocalPlayer player = minecraft.player;
        if (player == null) {
            return List.of();
        }
        int tick = player.tickCount;
        if (tick == cachedPlayerTargetsTick && radius == cachedPlayerTargetsRadius) {
            return cachedPlayerTargets;
        }
        try {
            cachedPlayerTargets = List.copyOf(combatBody.scanPlayers(radius));
        } catch (Throwable ignored) {
            cachedPlayerTargets = List.of();
        }
        cachedPlayerTargetsTick = tick;
        cachedPlayerTargetsRadius = radius;
        return cachedPlayerTargets;
    }

    private CombatTarget findPlayerTarget(UUID uuid) {
        if (uuid == null) {
            return null;
        }
        try {
            return combatBody.playerTarget(uuid);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private InventorySnapshot inventorySafe() {
        try {
            return combatBody.inventory();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private boolean retaliateOnce(CombatTarget target) {
        if (target == null
                || !target.player()
                || !target.alive()
                || !target.inReach()
                || !target.hasLos()) {
            return false;
        }
        // Combat/retaliation has priority over auto-eat or a previous use:
        // cancel it before sampling attack strength, otherwise a food/item use
        // can keep the first counter pending until its window expires.
        stopAutoShield();
        eatController.cancel("attack_started");
        useItemController.cancel("combat_started");
        CombatBody.PlayerState state;
        InventorySnapshot inventory;
        try {
            state = combatBody.playerState();
            inventory = combatBody.inventory();
        } catch (Throwable ignored) {
            return false;
        }
        if (state.attackStrength() < RETALIATION_CHARGE) {
            return false;
        }
        CounterItemPlanner.Plan plan = CounterItemPlanner.plan(inventory);
        if (!plan.success()) {
            return false;
        }
        int original = inventory.selectedSlot();
        if (original < 0 || original > 8) {
            original = state.selectedSlot();
        }
        boolean moved = false;
        boolean attacked = false;
        try {
            for (int menuSlot : plan.preClicks()) {
                combatBody.clickMenuSlot(menuSlot);
                moved = true;
            }
            if (moved && !combatBody.cursorEmpty()) {
                return false;
            }
            combatBody.selectHotbar(plan.attackSlot());
            combatBody.faceToward(target.relativeX(), target.relativeY(), target.relativeZ());
            combatBody.attack(target);
            attacked = true;
        } catch (Throwable ignored) {
            // Best-effort; restore below and let the caller use its short
            // pending window for one retry.
        } finally {
            if (moved) {
                for (int menuSlot : plan.postClicks()) {
                    try {
                        combatBody.clickMenuSlot(menuSlot);
                    } catch (Throwable ignored) {
                        // Keep restore best-effort; never intentionally leave
                        // the cursor occupied or a moved item stranded.
                    }
                }
            }
            try {
                if (original >= 0 && original <= 8) {
                    combatBody.selectHotbar(original);
                }
            } catch (Throwable ignored) {
                // Never leave food or a fallback item selected.
            }
        }
        return attacked;
    }

    private boolean processPendingRetaliation(LocalPlayer player, boolean actionBusy) {
        UUID uuid = pendingRetaliationUuid;
        if (uuid == null) {
            return false;
        }
        if (player.tickCount > pendingRetaliationUntilTick
                || actionBusy
                || minecraft.screen != null
                || minecraft.isPaused()
                || player.isDeadOrDying()
                || player.isCreative()
                || player.isSpectator()
                || combatController.isActive()) {
            pendingRetaliationUuid = null;
            pendingRetaliationUntilTick = 0;
            return false;
        }
        CombatTarget target = findPlayerTarget(uuid);
        if (target != null && !target.alive()) {
            forgetAggroTarget(uuid);
            return false;
        }
        if (target == null || !target.inReach() || !target.hasLos()) {
            return false;
        }
        if (retaliateOnce(target)) {
            pendingRetaliationUuid = null;
            pendingRetaliationUntilTick = 0;
            return true;
        }
        return false;
    }

    private void pruneDeadAggroTargets() {
        Set<UUID> uuids = new java.util.LinkedHashSet<>(temporaryAggro.uuids());
        UUID revenge = revengeTargetUuid != null
                ? revengeTargetUuid
                : combatController.revengeTargetUuid();
        if (revenge != null) {
            uuids.add(revenge);
        }
        for (UUID uuid : uuids) {
            CombatTarget target = findPlayerTarget(uuid);
            if (target != null && !target.alive()) {
                forgetAggroTarget(uuid);
            }
        }
    }

    private void forgetAggroTarget(UUID uuid) {
        if (uuid == null) {
            return;
        }
        temporaryAggro.forget(uuid);
        if (uuid.equals(pendingRetaliationUuid)) {
            pendingRetaliationUuid = null;
            pendingRetaliationUntilTick = 0;
        }
        if (uuid.equals(lastTemporaryAttacker)) {
            lastTemporaryAttacker = null;
        }
        if (uuid.equals(revengeTargetUuid) || uuid.equals(combatController.revengeTargetUuid())) {
            clearRevenge();
        }
    }

    private void autoEatTick(
            LocalPlayer player, CombatBody.ProjectileThreat projectile, boolean actionBusy) {
        boolean combatActive = combatController.isActive();
        if (autoEatCombatWasActive && !combatActive) {
            autoEatCheckTicks = 0;
            autoEatBackoff.reset();
        }
        autoEatCombatWasActive = combatActive;
        boolean incoming = projectile != null && projectile.impactTicks() >= 0.0;
        if (eatController.isActive()) {
            if (!combatController.safeToEat()
                    || incoming
                    || player.getFoodData().getFoodLevel() >= 20
                    || minecraft.screen != null
                    || minecraft.isPaused()
                    || player.isDeadOrDying()
                    || player.isCreative()
                    || player.isSpectator()
                    || actionBusy) {
                eatController.cancel("interrupted");
            }
            return;
        }
        if (autoEatCheckTicks > 0) {
            autoEatCheckTicks--;
            return;
        }
        autoEatCheckTicks = AutoEatBackoff.NORMAL_INTERVAL_TICKS;
        boolean combatSafe = combatController.safeToEat();
        boolean combatUseBusy = combatSafe && combatController.autoEatUseBusy();
        if (combatUseBusy) {
            // A live shield/bow owns the right click. In a safe window ask the
            // combat controller to release that owner first; otherwise defer
            // instead of calling EatController.start and logging a 409.
            combatController.prepareForEat();
            combatUseBusy = combatController.autoEatUseBusy();
        }
        boolean eligible = AutoEatPolicy.shouldStart(
                autoRetaliateConfig.enabled(),
                autoRetaliateConfig.autoEat(),
                player.getFoodData().getFoodLevel(),
                combatSafe,
                actionBusy,
                minecraft.screen != null,
                minecraft.isPaused(),
                player.isDeadOrDying(),
                player.isCreative(),
                player.isSpectator(),
                incoming,
                combatUseBusy);
        if (!eligible) {
            if (combatSafe && combatUseBusy) {
                // Deferral is not a failure: keep the failure counter intact
                // and wait for a combat gap / released shield. Log once per
                // episode so the live 12:02:48/54/56 triple does not repeat.
                int defer = autoEatBackoff.onCombatBusy();
                autoEatCheckTicks = Math.max(autoEatCheckTicks, defer);
                if (!autoEatDeferredLogged) {
                    autoEatDeferredLogged = true;
                    logAutoEatDeferred(combatController.autoEatUseOwner(), defer);
                }
                return;
            }
            autoEatDeferredLogged = false;
            // A changed eligibility episode is a fresh attempt: clear any
            // suspended failure backoff instead of carrying it into the next
            // fight/hunger episode.
            autoEatBackoff.reset();
            return;
        }
        autoEatDeferredLogged = false;
        if (autoEatBackoff.suspended()) {
            // Five consecutive start failures: stay quiet until the eligibility
            // condition changes. This is what prevents the 18-failure loop.
            return;
        }
        try {
            ItemUseStatus status = eatController.start(null, null);
            if (status != null && ItemUseStatus.NO_FOOD.equals(status.state())) {
                logAutoEatFailure("no_food", null);
            } else if (status == null
                    || status.active()
                    || ItemUseStatus.NOT_HUNGRY.equals(status.state())) {
                autoEatBackoff.reset();
            } else {
                logAutoEatFailure(status.state(), null);
            }
        } catch (Throwable throwable) {
            String code = AutoEatBackoff.errorCode(throwable);
            if ("item_use_busy".equals(code)) {
                // Race with a use that appeared after the pre-check: treat it
                // as a deferral, not a failure.
                autoEatCheckTicks = Math.max(
                        autoEatCheckTicks, autoEatBackoff.onCombatBusy());
                if (!autoEatDeferredLogged) {
                    autoEatDeferredLogged = true;
                    logAutoEatDeferred(combatController.autoEatUseOwner(), autoEatCheckTicks);
                }
            } else {
                logAutoEatFailure(code, throwable);
            }
        }
    }

    /**
     * One INFO deferral per combat-use episode. This keeps the auto-eat log
     * actionable (owner + retry gap) without emitting repeated start failures.
     */
    private void logAutoEatDeferred(String owner, int deferTicks) {
        JsonObject details = new JsonObject();
        details.addProperty("reason", "combat_use_busy");
        details.addProperty("owner", owner == null ? "none" : owner);
        details.addProperty("defer_ticks", deferTicks);
        details.addProperty("failure_count", autoEatBackoff.failures());
        logger.log(
                "INFO",
                "auto_eat",
                null,
                "item_use",
                "deferred",
                null,
                "auto_eat_deferred:combat_use_busy",
                details);
    }

    /**
     * Records one failed auto-eat start with its exception class/error code and
     * backs off 20 -> 40 -> 80 ticks. The fifth consecutive failure sets
     * {@code suspended=true}; the next attempt only happens after the eligibility
     * condition changes (see {@link #autoEatTick}).
     */
    private void logAutoEatFailure(String code, Throwable throwable) {
        int backoff = autoEatBackoff.onFailure();
        autoEatCheckTicks = Math.max(autoEatCheckTicks, backoff);
        JsonObject details = new JsonObject();
        details.addProperty("error_code", code == null ? "unknown" : code);
        if (throwable != null) {
            details.addProperty("exception_class", throwable.getClass().getName());
        }
        details.addProperty("failure_count", autoEatBackoff.failures());
        details.addProperty("backoff_ticks", backoff);
        details.addProperty("suspended", autoEatBackoff.suspended());
        logger.log(
                "WARN",
                "auto_eat",
                null,
                "item_use",
                "error",
                null,
                "auto_eat_failed:" + (code == null ? "unknown" : code),
                details);
    }

    private void trackRespawn(LocalPlayer player) {
        if (player.isDeadOrDying()) {
            if (lastDeathTick < 0) {
                lastDeathTick = player.tickCount;
            }
            lastRespawnTick = -1;
        } else if (lastDeathTick >= 0) {
            lastDeathTick = -1;
            lastRespawnTick = player.tickCount;
        }
    }

    private void autoRespawnTick(LocalPlayer player) {
        trackRespawn(player);
        boolean deathScreen = minecraft.screen instanceof DeathScreen;
        if (!AutoRespawnPolicy.shouldRequest(
                autoRetaliateConfig.enabled(),
                autoRetaliateConfig.autoRespawn(),
                player.isDeadOrDying(),
                deathScreen,
                autoRespawnCooldownTicks)) {
            return;
        }
        autoRespawnCooldownTicks = AutoRespawnPolicy.COOLDOWN_TICKS;
        try {
            combatBody.respawn();
        } catch (Throwable throwable) {
            logger.log(
                    "WARN",
                    "auto_respawn",
                    null,
                    "respawn",
                    "error",
                    null,
                    "auto_respawn_failed",
                    null);
        }
    }

    private void updateIdleShield(
            CombatBody.ProjectileThreat projectile, boolean actionBusy, CombatTarget faceTarget) {
        boolean incoming = projectile != null && projectile.impactTicks() >= 0.0;
        boolean aimed = faceTarget != null;
        boolean threat = incoming || aimed;
        if (!threat) {
            stopAutoShield();
            autoShieldDone = false;
            return;
        }
        LocalPlayer player = minecraft.player;
        if (player == null
                || !AutoShieldPolicy.canDefend(
                        threat,
                        !combatController.isActive(),
                        minecraft.screen != null,
                        minecraft.isPaused(),
                        player.isDeadOrDying(),
                        player.isCreative(),
                        player.isSpectator(),
                        actionBusy,
                        autoRetaliateConfig.enabled(),
                        autoRetaliateConfig.autoRetaliate(),
                        offhandShieldSafe(),
                        autoShieldDone)) {
            stopAutoShield();
            return;
        }
        if (faceTarget != null) {
            // Shield is a 180-degree frontal arc: face the nearest actual
            // aimer/shooter before the next projectile tick. No target means no
            // cosmetic rotation.
            combatBody.faceToward(
                    faceTarget.relativeX(), faceTarget.relativeY(), faceTarget.relativeZ());
        }
        if (!autoShieldActive) {
            reconcileIdleUseLock();
            if (!combatUseLock.acquire(CombatUseLock.Owner.SHIELD)) {
                // Combat/eat already owns the right-click use; never steal it.
                return;
            }
            try {
                combatBody.useItem(CombatBody.Hand.OFF_HAND);
                combatBody.holdUseKey(true);
                autoShieldActive = true;
                autoShieldTicks = 12;
            } catch (Throwable ignored) {
                combatUseLock.release(CombatUseLock.Owner.SHIELD);
                autoShieldActive = false;
            }
            return;
        }
        if (!combatUseLock.holds(CombatUseLock.Owner.SHIELD)) {
            // The combat controller/handoff took another owner; this idle
            // shield no longer owns the use and must not write the key.
            autoShieldActive = false;
            autoShieldTicks = 0;
            return;
        }
        if (aimed) {
            // Hold while an aim persists; no movement/look is applied here.
            autoShieldDone = false;
            autoShieldTicks = 12;
            combatBody.holdUseKey(true);
        } else {
            autoShieldTicks--;
            if (autoShieldTicks <= 0) {
                stopAutoShield();
                autoShieldDone = true;
            } else {
                combatBody.holdUseKey(true);
            }
        }
    }

    /**
     * Refreshes the shared lock from the body before the idle shield tries to
     * acquire it. This clears a stale owner after an external/manual use ends
     * without promoting another controller's live use.
     */
    private void reconcileIdleUseLock() {
        try {
            CombatBody.PlayerState state = combatBody.playerState();
            boolean usingShield = combatBody.usingShield();
            combatUseLock.reconcile(
                    CombatUseLock.classify(state, usingShield, false),
                    0,
                    "idle_shield_reconcile");
        } catch (Throwable ignored) {
            // Keep the last known owner; acquire remains owner-gated.
        }
    }

    private void handOffAutoShield() {
        // Leave the existing offhand use animation running: the combat
        // controller samples usingShield and takes over the warmup/parry on
        // the next tick instead of restarting a five-tick warmup.
        if (autoShieldActive) {
            autoShieldActive = false;
            autoShieldTicks = 0;
        }
    }

    private void stopAutoShield() {
        if (!autoShieldActive) {
            return;
        }
        autoShieldActive = false;
        autoShieldTicks = 0;
        if (!combatUseLock.release(CombatUseLock.Owner.SHIELD)) {
            return;
        }
        try {
            combatBody.releaseUsingItem();
            combatBody.holdUseKey(false);
        } catch (Throwable ignored) {
            // Best-effort cleanup.
        }
    }

    private boolean otherActionBusy() {
        return breakController.isActive()
                || placeController.isActive()
                || farmController.isActive()
                || pickupController.isActive()
                || craftController.isActive()
                || smeltController.isActive()
                || equipController.isActive()
                || elytraController.isActive()
                || navigationController.isActive()
                || inventoryActionController.isActive()
                || useItemController.isActive()
                || manualMovementController.isMoving()
                || "following".equals(followController.state());
    }

    private boolean autoPvePlayerThreat(
            LocalPlayer player,
            boolean hurtChanged,
            UUID attacker,
            CombatBody.ProjectileThreat projectile) {
        if (hurtChanged && (attacker != null || lastDamageFromPlayer())) {
            return true;
        }
        if (temporaryAggro.size() > 0 || pendingRetaliationUuid != null) {
            return true;
        }
        if (projectile != null
                && projectile.impactTicks() >= 0.0
                && projectile.ownerUuid() != null) {
            CombatTarget owner = findPlayerTarget(projectile.ownerUuid());
            if (owner != null && owner.player() && owner.alive()) {
                return true;
            }
        }
        if (player.tickCount - lastAutoPveThreatScanTick >= 2) {
            lastAutoPveThreatScanTick = player.tickCount;
            if (findRangedAimer() != null || findPlayerAttackThreat() != null) {
                return true;
            }
        }
        return false;
    }

    private CombatTarget findPlayerAttackThreat() {
        try {
            UUID self = minecraft.player == null ? null : minecraft.player.getUUID();
            return AutoDefense.selectAttacker(
                    playerTargetsSafe(AutoDefense.SCAN_RADIUS), null, self);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void autoPveTick() {
        if (autoPveCooldownTicks > 0) {
            autoPveCooldownTicks--;
        }
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return;
        }
        if (autoPveActive) {
            if (!combatController.isActive()) {
                CombatStatus stopped = combatController.status();
                autoPveActive = false;
                autoPveCooldownTicks = 40;
                logAutoPve("done", stopped == null ? null : stopped.stopReason());
                return;
            }
            if (minecraft.screen != null
                    || minecraft.isPaused()
                    || player.isDeadOrDying()
                    || player.isCreative()
                    || player.isSpectator()
                    || otherActionBusy()
                    || eatController.isActive()
                    || !autoRetaliateConfig.enabled()
                    || !autoRetaliateConfig.autoPve()) {
                cancelAutoPve("auto_pve_cancelled");
                return;
            }
            return;
        }
        boolean scanReady = autoPveScanCountdown <= 0;
        boolean playerThreat = temporaryAggro.size() > 0
                || pendingRetaliationUuid != null
                || idleAimer != null
                || (scanReady && findPlayerAttackThreat() != null);
        if (!AutoPvePolicy.canStart(
                autoRetaliateConfig.enabled(),
                autoRetaliateConfig.autoPve(),
                !combatController.isActive(),
                otherActionBusy(),
                minecraft.screen != null,
                minecraft.isPaused(),
                player.isDeadOrDying(),
                player.isCreative(),
                player.isSpectator(),
                autoPveCooldownTicks,
                playerThreat,
                scanReady)) {
            if (!scanReady) {
                autoPveScanCountdown--;
            }
            return;
        }
        autoPveScanCountdown = autoRetaliateConfig.autoPveIntervalTicks();
        CombatTarget target = autoPveTarget(autoRetaliateConfig.autoPveRadius());
        if (target == null) {
            return;
        }
        eatController.cancel("attack_started");
        useItemController.cancel("combat_started");
        stopAutoShield();
        try {
            combatController.start(
                    CombatSpec.pve(
                            300_000,
                            autoRetaliateConfig.autoPveRadius(),
                            6.0,
                            "auto",
                            true,
                            CombatTargetProfile.HOSTILE,
                            null),
                    autoRetaliateConfig,
                    "auto_pve");
            autoPveActive = true;
            autoPveCooldownTicks = Math.max(20, autoRetaliateConfig.autoPveIntervalTicks());
            logAutoPve("started", "auto_pve");
        } catch (Throwable throwable) {
            autoPveCooldownTicks = 40;
            logAutoPve("error", "auto_pve_failed");
        }
    }

    private CombatTarget autoPveTarget(int radius) {
        try {
            return AutoPvePolicy.selectHostile(
                    combatBody.scanTargets(radius, Set.of()), radius);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void cancelAutoPve(String reason) {
        if (!autoPveActive) {
            return;
        }
        String stop = null;
        try {
            CombatStatus status = combatController.status();
            stop = status == null ? null : status.stopReason();
            combatController.cancelIfActive(reason);
        } catch (Throwable ignored) {
            // Best effort; clear the local flag so a retry is possible.
        }
        autoPveActive = false;
        autoPveCooldownTicks = 40;
        logAutoPve("cancelled", stop == null ? reason : reason + ":" + stop);
    }

    private void logAutoPve(String state, String reason) {
        JsonObject details = new JsonObject();
        details.addProperty("reason", "auto_pve");
        if (reason != null) {
            details.addProperty("detail", reason);
        }
        details.addProperty("radius", autoRetaliateConfig.autoPveRadius());
        logger.log("INFO", "auto_pve", null, "attack", state, null, null, details);
    }

    private void clearTemporaryAggro() {
        pendingDuelResumeUuid = null;
        pendingDuelResumeCooldownTicks = 0;
        temporaryAggro.clear();
        autoPveActive = false;
        autoPveCooldownTicks = 0;
        autoPveScanCountdown = 0;
        lastTemporaryAttacker = null;
        pendingRetaliationUuid = null;
        pendingRetaliationUntilTick = 0;
    }

    private UUID lastProjectileOwnerSafe() {
        try {
            return combatBody.lastProjectileOwner();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private boolean lastDamageWasProjectileSafe() {
        try {
            return combatBody.playerState().lastDamageWasProjectile();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean lastDamageFromPlayer() {
        try {
            return combatBody.playerState().lastDamageFromPlayer();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private UUID lastHurtByPlayerUuid() {
        try {
            String raw = combatBody.playerState().lastHurtByPlayerUuid();
            return raw == null || raw.isBlank() ? null : UUID.fromString(raw);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private CombatTarget findHurtFallback(CombatBody.ProjectileThreat projectile) {
        try {
            return AutoDefense.selectHurtFallback(
                    playerTargetsSafe(AutoDefense.SCAN_RADIUS),
                    projectile != null && projectile.impactTicks() >= 0.0,
                    minecraft.player == null ? null : minecraft.player.getUUID());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private CombatTarget findRangedAimer() {
        try {
            List<CombatTarget> targets = playerTargetsSafe(AutoDefense.SCAN_RADIUS);
            UUID self = minecraft.player == null ? null : minecraft.player.getUUID();
            return AutoDefense.selectRangedAimer(targets, self);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private CombatBody.ProjectileThreat projectileThreatSafe() {
        try {
            return combatBody.projectileThreat();
        } catch (Throwable throwable) {
            return new CombatBody.ProjectileThreat(-1.0, null);
        }
    }

    private boolean offhandShieldSafe() {
        try {
            return combatBody.offhandShield();
        } catch (Throwable throwable) {
            return false;
        }
    }

    /**
     * Exact death-path persistence used by {@link #autoRetaliateTick}: restore
     * the controller target (best-effort) and force-write the same killer even
     * when the controller already held it. Returns true only after the file was
     * written, so the caller's shadow can safely be set to {@code killer}.
     */
    static boolean persistDeathKiller(
            java.nio.file.Path gameDirectory,
            UUID killer,
            java.util.function.Consumer<UUID> restoreRevenge) {
        if (gameDirectory == null || killer == null) {
            return false;
        }
        if (restoreRevenge != null) {
            try {
                restoreRevenge.accept(killer);
            } catch (Throwable ignored) {
                // Persistence is still attempted; the controller can recover
                // the target from its own next scan.
            }
        }
        try {
            RevengeStore.save(
                    gameDirectory.resolve("silian-client").resolve(RevengeStore.FILE_NAME),
                    killer);
            return true;
        } catch (Throwable throwable) {
            return false;
        }
    }

    private void syncRevengePersistence() {
        UUID current = combatController.revengeTargetUuid();
        if (java.util.Objects.equals(current, revengeTargetUuid)) {
            return;
        }
        UUID previous = revengeTargetUuid;
        Path file = minecraft.gameDirectory.toPath()
                .resolve("silian-client")
                .resolve(RevengeStore.FILE_NAME);
        if (current == null) {
            RevengeStore.clear(file);
            revengeTargetUuid = null;
            if (previous != null) {
                temporaryAggro.forget(previous);
                if (previous.equals(pendingRetaliationUuid)) {
                    pendingRetaliationUuid = null;
                    pendingRetaliationUntilTick = 0;
                }
                if (previous.equals(lastTemporaryAttacker)) {
                    lastTemporaryAttacker = null;
                }
            }
            return;
        }
        try {
            RevengeStore.save(file, current);
            revengeTargetUuid = current;
        } catch (java.io.IOException exception) {
            // Keep the in-memory target and retry on a later change/tick.
        }
    }

    private void clearRevenge() {
        UUID previous = revengeTargetUuid;
        combatController.clearRevenge();
        RevengeStore.clear(minecraft.gameDirectory.toPath()
                .resolve("silian-client")
                .resolve(RevengeStore.FILE_NAME));
        revengeTargetUuid = null;
        if (previous != null) {
            temporaryAggro.forget(previous);
            if (previous.equals(pendingRetaliationUuid)) {
                pendingRetaliationUuid = null;
                pendingRetaliationUntilTick = 0;
            }
            if (previous.equals(lastTemporaryAttacker)) {
                lastTemporaryAttacker = null;
            }
        }
    }

    public void onMovementInput(MovementInputUpdateEvent event) {
        LocalPlayer player = minecraft.player;
        if (event.getEntity() != player) {
            return;
        }
        VehicleInputPlan vehiclePlan = vehicleController.inputPlan();
        if (vehiclePlan != null && vehiclePlan.sneak()) {
            // Dismount owns the sneak input for this tick. It must be applied
            // last (after KeyboardInput) because the vanilla passenger packet
            // carries input.shiftKeyDown; the server's Player.rideTick turns it
            // into stopRiding. Other controllers must not clear it this tick.
            applyVehicleDismount(event.getInput(), player);
            return;
        }
        ElytraInputPlan elytraPlan = elytraController.inputPlan();
        if (elytraPlan != null) {
            applyElytraInput(event.getInput(), player, elytraPlan);
            return;
        }
        if (combatController.isActive()) {
            // Combat owns the input while a session runs; its output is
            // re-applied after KeyboardInput so vanilla key handling cannot
            // overwrite the fight movement.
            combatController.onMovementInput();
            return;
        }
        if (navigationController.isActive()) {
            navigationController.onMovementInput();
            return;
        }
        if (manualMovementController.isMoving()) {
            if (!manualMovementController.expireIfNeeded(manualMovementEligible())) {
                clearMovementInput(player);
                return;
            }
            MovementPlan plan = manualMovementController.plan();
            if (plan != null) {
                applyManualMovement(event.getInput(), player, plan);
            }
            return;
        }
        if (vehiclePlan != null && player.isPassenger()) {
            applyVehicleControls(event.getInput(), player, vehiclePlan);
            return;
        }
        followController.applyMovementInput(event.getInput());
    }

    public void onRenderFramePre() {
        screenshotController.onRenderFramePre();
    }

    public void onRenderFramePost() {
        screenshotController.onRenderFramePost();
    }

    public void onChatReceived(ClientChatReceivedEvent event) {
        if (event.isCanceled()) {
            return;
        }
        boolean system = event.isSystem();
        java.util.UUID senderUuid = system ? null : event.getSender();
        String senderName = event.getBoundChatType() == null ? null : event.getBoundChatType().name().getString();
        boolean self = senderUuid != null && minecraft.player != null && senderUuid.equals(minecraft.player.getUUID());
        String message = event.getMessage().getString();
        recordEvent(
                event,
                system ? "inbound_system" : "inbound_player_chat",
                senderName,
                senderUuid,
                message,
                self);
        EventPushBus bus = eventPushBus;
        if (bus != null && !self) {
            String resolvedSender = senderName;
            if ((resolvedSender == null || resolvedSender.isBlank()) && senderUuid != null) {
                resolvedSender = safePlayerName(senderUuid);
            }
            bus.emitGameChat(resolvedSender, message, system);
        }
    }

    public void onChat(ClientChatEvent event) {
        if (event.isCanceled() || event.getMessage().isEmpty() || minecraft.player == null) {
            return;
        }
        recordEvent(
                event,
                "outbound_self",
                minecraft.player.getGameProfile().getName(),
                minecraft.player.getUUID(),
                event.getMessage(),
                true);
    }

    private void recordEvent(
            Object source,
            String type,
            String senderName,
            java.util.UUID senderUuid,
            String message,
            boolean self) {
        String currentServer = minecraft.getCurrentServer() == null ? null : minecraft.getCurrentServer().ip;
        String server = StatusProjection.serverFor(singleplayerController.status().mode(), currentServer, lastServer);
        String dimension = minecraft.level == null ? null : minecraft.level.dimension().location().toString();
        eventJournal.offer(source, type, senderName, senderUuid, message, server, dimension, self)
                .ifPresent(event -> {
                    JsonObject details = new JsonObject();
                    details.addProperty("event_id", event.eventId());
                    details.addProperty("type", event.type());
                    details.addProperty("sender_uuid", senderUuid == null ? null : senderUuid.toString());
                    details.addProperty("message_length", message.codePointCount(0, message.length()));
                    details.addProperty("self", event.self());
                    details.addProperty("dropped_count", eventJournal.droppedCount());
                    logger.logWithRedactions(
                            "INFO",
                            "chat_event",
                            null,
                            type,
                            "received",
                            null,
                            null,
                            details,
                            java.util.Set.of(message));
                });
    }

    /**
     * Publish the additive lifecycle event once per reason. The event is
     * journal-only and carries no coordinates; callers invoke it before the RPC
     * server is closed. A repeated logout after an explicit disconnect is
     * deduped by reason.
     */
    public synchronized void publishStopping(String reason) {
        if (!publishedStoppingReasons.add(reason)) {
            return;
        }
        try {
            ClientEvents.stopping(eventJournal, reason);
        } catch (Throwable ignored) {
            // Lifecycle signalling must never block stop/disconnect/shutdown.
        }
    }

    private void publishAutoRetaliate(UUID victim) {
        String token = activeAutoDuelToken;
        if (token == null || token.equals(lastPublishedAutoRetaliateToken)) {
            return;
        }
        lastPublishedAutoRetaliateToken = token;
        String senderName = null;
        try {
            senderName = combatBody.playerName(victim);
        } catch (Throwable ignored) {
            // Best-effort name; the event still carries the UUID.
        }
        try {
            CombatEvents.autoRetaliate(eventJournal, token, senderName, victim);
        } catch (Throwable ignored) {
            // Notification must never fail an auto duel.
        }
    }

    private void publishKilledByPlayer(UUID killer) {
        String senderName = null;
        try {
            senderName = combatBody.playerName(killer);
        } catch (Throwable ignored) {
            // Best-effort name; the event still carries the UUID.
        }
        try {
            CombatEvents.killedByPlayer(eventJournal, new Object(), senderName, killer);
        } catch (Throwable ignored) {
            // The killer record is already persisted; the event is best-effort.
        }
    }

    private ClientStatus connectInternal(String host, int port, String correlationId) throws ClientException {
        if (!ALLOWED_HOST.equals(host) || port != ALLOWED_PORT) {
            throw new ClientException(
                    400,
                    "server_not_allowed",
                    "Only " + ALLOWED_HOST + ":" + ALLOWED_PORT + " is allowed");
        }
        if (singleplayerController.blocksServerConnect()
                || minecraft.hasSingleplayerServer()
                || minecraft.isLocalServer()) {
            throw new ClientException(
                    409, "singleplayer_active", "Disconnect the singleplayer world before connecting to a server");
        }
        if (minecraft.player != null || minecraft.screen instanceof ConnectScreen || connecting) {
            throw new ClientException(409, "already_connected", "A connection or connection attempt is already active");
        }

        lastCorrelationId = correlationId;
        lastServer = host + ":" + port;
        lastError = null;
        failureReported = false;
        spawnReported = false;
        disconnectRequested = false;
        followController.reset();
        eventJournal.reset();
        connecting = true;
        try {
            ServerData serverData = new ServerData("Silian LAN", lastServer, ServerData.Type.OTHER);
            ConnectScreen.startConnecting(
                    new TitleScreen(), minecraft, new ServerAddress(host, port), serverData, false, null);
            return statusInternal();
        } catch (Throwable throwable) {
            connecting = false;
            throw throwable;
        }
    }

    private ClientStatus stopInternal() throws ClientException {
        breakController.cancel("stop_requested");
        placeController.cancel("stop_requested");
        farmController.stop("stop_requested");
        pickupController.cancel("stop_requested");
        craftController.stop();
        smeltController.stop();
        inventoryActionController.stop();
        containerController.stop("stop_requested");
        tradeController.stop("stop_requested");
        vehicleController.cancel("stop_requested");
        elytraController.cancel("stop_requested");
        equipController.reset();
        if (autoPveActive) {
            autoPveActive = false;
            autoPveCooldownTicks = 40;
            logAutoPve("cancelled", "owner_stop");
        }
        l1CombatActive = false;
        combatController.cancelIfActive("owner_stop");
        eatController.cancel("stop_requested");
        useItemController.cancel("stop_requested");
        navigationController.stop();
        manualMovementController.stop();
        followController.stop();
        cancelTrackedActions("stop_requested");
        LocalPlayer player = requirePlayer();
        clearMovementInput(player);
        KeyMapping.releaseAll();
        player.setDeltaMovement(Vec3.ZERO);
        player.setSprinting(false);
        player.setShiftKeyDown(false);
        player.connection.send(new ServerboundPlayerInputPacket(0.0F, 0.0F, false, false));
        return statusInternal();
    }

    private ClientStatus cancelManagedActionsInternal(boolean preserveLocalAutonomy) {
        breakController.cancel("cancelled");
        placeController.cancel("cancelled");
        farmController.stop("cancelled");
        pickupController.cancel("cancelled");
        craftController.stop();
        smeltController.stop();
        inventoryActionController.stop();
        containerController.stop("cancelled");
        tradeController.stop("cancelled");
        vehicleController.cancel("cancelled");
        elytraController.cancel("cancelled");
        equipController.reset();
        useItemController.cancel("cancelled");
        navigationController.stop();
        manualMovementController.stop();
        followController.stop();

        boolean keepAutoCombat = false;
        if (preserveLocalAutonomy) {
            if (lastItemUseExplicit) {
                eatController.cancel("cancelled");
                lastItemUseExplicit = false;
            }
            if (l1CombatActive && !autoPveActive && activeAutoDuelToken == null) {
                combatController.cancelIfActive("cancelled");
                l1CombatActive = false;
            } else {
                keepAutoCombat = combatController.isActive() && (autoPveActive || activeAutoDuelToken != null);
            }
        } else {
            if (autoPveActive) {
                autoPveActive = false;
                autoPveCooldownTicks = 40;
                logAutoPve("cancelled", "owner_stop");
            }
            l1CombatActive = false;
            activeAutoDuelToken = null;
            combatController.cancelIfActive("owner_stop");
            eatController.cancel("stop_requested");
            stopAutoShield();
            clearTemporaryAggro();
        }

        cancelTrackedActions("cancelled");

        LocalPlayer player = minecraft.player;
        if (player != null && !keepAutoCombat) {
            clearMovementInput(player);
            if (!preserveLocalAutonomy) {
                KeyMapping.releaseAll();
            }
            player.setDeltaMovement(Vec3.ZERO);
            player.setSprinting(false);
            player.setShiftKeyDown(false);
            if (player.connection != null) {
                player.connection.send(new ServerboundPlayerInputPacket(0.0F, 0.0F, false, false));
            }
        }
        return statusInternal();
    }

    private ClientStatus cancelSingleActionInternal(String actionId) {
        TrackedAction target = null;
        for (TrackedAction tracked : trackedActions.values()) {
            if (actionId.equals(tracked.actionId)) {
                target = tracked;
                break;
            }
        }
        if (target == null) {
            return statusInternal();
        }
        switch (target.action) {
            case "navigate" -> navigationController.stop();
            case "break" -> breakController.cancel("cancelled");
            case "place" -> placeController.cancel("cancelled");
            case "pickup" -> pickupController.cancel("cancelled");
            case "farm" -> farmController.stop("cancelled");
            case "craft" -> craftController.stop();
            case "smelt" -> smeltController.stop();
            case "inventory_action" -> inventoryActionController.stop();
            case "container" -> containerController.stop("cancelled");
            case "trade" -> tradeController.stop("cancelled");
            case "vehicle" -> vehicleController.cancel("cancelled");
            case "elytra" -> elytraController.cancel("cancelled");
            case "equip" -> equipController.reset();
            case "use_item" -> {
                useItemController.cancel("cancelled");
                if (lastItemUseExplicit) {
                    eatController.cancel("cancelled");
                    lastItemUseExplicit = false;
                }
            }
            case "follow" -> followController.stop();
            case "move" -> {
                manualMovementController.stop();
                clearMovementInput(minecraft.player);
            }
            case "attack" -> {
                l1CombatActive = false;
                combatController.cancelIfActive("cancelled");
            }
            default -> {}
        }
        trackedActions.remove(target.action, target);
        EventPushBus bus = eventPushBus;
        if (bus != null) {
            bus.emitActionFinished(target.actionId, target.action, "cancelled", "cancelled", new JsonObject());
        }
        return statusInternal();
    }

    private void cancelTrackedActions(String reason) {
        EventPushBus bus = eventPushBus;
        for (var entry : trackedActions.entrySet()) {
            TrackedAction tracked = entry.getValue();
            if (trackedActions.remove(entry.getKey(), tracked) && bus != null) {
                bus.emitActionFinished(
                        tracked.actionId, tracked.action, "cancelled", reason, new JsonObject());
            }
        }
    }

    private void emitTickPushEvents() {
        EventPushBus bus = eventPushBus;
        if (!combatController.isActive()) {
            l1CombatActive = false;
        }
        if (bus == null) {
            return;
        }
        LocalPlayer player = minecraft.player;
        if (player != null && minecraft.level != null) {
            String dimension = minecraft.level.dimension().location().toString();
            long timeOfDay = Math.floorMod(minecraft.level.getDayTime(), 24_000L);
            String dayPhase = EventPushBus.dayPhaseFor(timeOfDay);
            emitWorldStateIfChanged("in_world", dimension, timeOfDay, dayPhase, true);
        }

        CombatStatus combat = combatController.status();
        String combatState = combat == null ? CombatStatus.IDLE : combat.state();
        if (autoPveActive && combatController.isActive()) {
            combatState = "auto_pve";
        } else if (activeAutoDuelToken != null && combatController.isActive()) {
            combatState = "auto_retaliate";
        }
        String hostileType = combat == null ? null : combat.targetType();
        String revengeTarget = revengeTargetUuid == null ? null : revengeTargetUuid.toString();
        if (!java.util.Objects.equals(combatState, lastPushedCombatState)
                || !java.util.Objects.equals(hostileType, lastPushedCombatHostile)
                || !java.util.Objects.equals(revengeTarget, lastPushedRevengeTarget)) {
            lastPushedCombatState = combatState;
            lastPushedCombatHostile = hostileType;
            lastPushedRevengeTarget = revengeTarget;
            bus.emitGameCombat(combatState, hostileType, revengeTarget);
        }

        for (var entry : trackedActions.entrySet()) {
            pollTrackedAction(bus, entry.getValue());
        }
    }

    private void pollTrackedAction(EventPushBus bus, TrackedAction tracked) {
        ActionSnapshot snapshot = snapshotTrackedAction(tracked.action);
        if (snapshot == null) {
            return;
        }
        if (snapshot.terminal()) {
            if (trackedActions.remove(tracked.action, tracked)) {
                bus.emitActionFinished(
                        tracked.actionId,
                        tracked.action,
                        snapshot.outcome(),
                        snapshot.reason(),
                        snapshot.summary());
            }
            return;
        }
        if (!java.util.Objects.equals(snapshot.state(), tracked.lastState)) {
            tracked.lastState = snapshot.state();
            bus.emitActionProgress(
                    tracked.actionId, tracked.action, snapshot.state(), snapshot.progress(), snapshot.reason());
        }
    }

    private record ActionSnapshot(
            String state, boolean terminal, String outcome, String reason, Double progress, JsonObject summary) {}

    private ActionSnapshot snapshotTrackedAction(String action) {
        return switch (action) {
            case "navigate" -> {
                NavigationStatus s = navigationController.status();
                boolean running = NavigationStatus.PLANNING.equals(s.state())
                        || NavigationStatus.NAVIGATING.equals(s.state());
                String outcome = NavigationStatus.ARRIVED.equals(s.state()) || NavigationStatus.IDLE.equals(s.state())
                        ? "ok"
                        : NavigationStatus.CANCELLED.equals(s.state()) || NavigationStatus.DISCONNECTED.equals(s.state())
                                ? "cancelled"
                                : "failed";
                String reason = s.error() != null ? s.error() : s.blockedReason();
                yield new ActionSnapshot(s.state(), !running, outcome, reason, null, s.toJson());
            }
            case "break" -> {
                BreakStatus s = breakController.status();
                boolean running = BreakStatus.BREAKING.equals(s.state());
                String outcome = BreakStatus.DONE.equals(s.state()) || BreakStatus.IDLE.equals(s.state())
                        ? "ok"
                        : BreakStatus.CANCELLED.equals(s.state()) ? "cancelled" : "failed";
                String reason = s.error() != null ? s.error() : s.stopReason();
                yield new ActionSnapshot(s.state(), !running, outcome, reason, s.progress() / 100.0, s.toJson());
            }
            case "place" -> {
                PlaceStatus s = placeController.status();
                boolean running = PlaceStatus.PLACING.equals(s.state());
                String outcome = PlaceStatus.DONE.equals(s.state()) || PlaceStatus.IDLE.equals(s.state())
                        ? "ok"
                        : PlaceStatus.CANCELLED.equals(s.state()) ? "cancelled" : "failed";
                String reason = s.error() != null ? s.error() : s.stopReason();
                yield new ActionSnapshot(s.state(), !running, outcome, reason, s.progress() / 100.0, s.toJson());
            }
            case "pickup" -> {
                PickupStatus s = pickupController.status();
                boolean running = PickupStatus.PICKING.equals(s.state());
                String outcome = PickupStatus.DONE.equals(s.state()) || PickupStatus.IDLE.equals(s.state())
                        ? "ok"
                        : PickupStatus.CANCELLED.equals(s.state()) ? "cancelled" : "failed";
                String reason = s.error() != null ? s.error() : s.stopReason();
                yield new ActionSnapshot(s.state(), !running, outcome, reason, null, s.toJson());
            }
            case "equip" -> {
                EquipStatus s = equipController.status();
                boolean running = EquipStatus.APPLYING.equals(s.state());
                String outcome = EquipStatus.DONE.equals(s.state()) || EquipStatus.IDLE.equals(s.state())
                        ? "ok"
                        : "failed";
                yield new ActionSnapshot(s.state(), !running, outcome, s.error(), null, s.toJson());
            }
            case "use_item" -> {
                ItemUseStatus s = itemUseStatus();
                boolean running = ItemUseStatus.STARTED.equals(s.state())
                        || ItemUseStatus.EATING.equals(s.state())
                        || ItemUseStatus.USING.equals(s.state());
                String outcome = ItemUseStatus.DONE.equals(s.state())
                        ? "ok"
                        : ItemUseStatus.INTERRUPTED.equals(s.state()) ? "cancelled" : "failed";
                yield new ActionSnapshot(s.state(), !running, outcome, s.error(), null, s.toJson());
            }
            case "craft" -> {
                CraftStatus s = craftController.status();
                boolean running = CraftStatus.PREPARING.equals(s.state())
                        || CraftStatus.OPENING.equals(s.state())
                        || CraftStatus.PLACING_RECIPE.equals(s.state())
                        || CraftStatus.CRAFTING.equals(s.state())
                        || CraftStatus.CLOSING.equals(s.state());
                String outcome = CraftStatus.ARRIVED.equals(s.state()) || CraftStatus.IDLE.equals(s.state())
                        ? "ok"
                        : CraftStatus.CANCELLED.equals(s.state()) || CraftStatus.DISCONNECTED.equals(s.state())
                                ? "cancelled"
                                : "failed";
                String reason = s.error() != null ? s.error() : s.stopReason();
                yield new ActionSnapshot(s.state(), !running, outcome, reason, null, s.toJson());
            }
            case "smelt" -> {
                SmeltStatus s = smeltController.status();
                boolean running = SmeltStatus.OPENING.equals(s.state())
                        || SmeltStatus.INSERTING.equals(s.state())
                        || SmeltStatus.SMELTING.equals(s.state())
                        || SmeltStatus.COLLECTING.equals(s.state())
                        || SmeltStatus.CLOSING.equals(s.state());
                String outcome = SmeltStatus.ARRIVED.equals(s.state()) || SmeltStatus.IDLE.equals(s.state())
                        ? "ok"
                        : SmeltStatus.CANCELLED.equals(s.state()) || SmeltStatus.DISCONNECTED.equals(s.state())
                                ? "cancelled"
                                : "failed";
                String reason = s.error() != null ? s.error() : s.stopReason();
                yield new ActionSnapshot(s.state(), !running, outcome, reason, null, s.toJson());
            }
            case "farm" -> {
                FarmStatus s = farmController.status();
                boolean running = FarmStatus.BREAKING.equals(s.state());
                String outcome = FarmStatus.DONE.equals(s.state()) || FarmStatus.IDLE.equals(s.state())
                        ? "ok"
                        : FarmStatus.CANCELLED.equals(s.state()) ? "cancelled" : "failed";
                yield new ActionSnapshot(s.state(), !running, outcome, s.reason(), null, s.toJson());
            }
            case "container" -> {
                ContainerStatus s = containerController.status();
                boolean running = ContainerStatus.OPENING.equals(s.state())
                        || ContainerStatus.APPLYING.equals(s.state());
                String outcome = ContainerStatus.OPENED.equals(s.state())
                                || ContainerStatus.CLOSED.equals(s.state())
                                || ContainerStatus.IDLE.equals(s.state())
                        ? "ok"
                        : ContainerStatus.CANCELLED.equals(s.state()) || ContainerStatus.DISCONNECTED.equals(s.state())
                                ? "cancelled"
                                : "failed";
                yield new ActionSnapshot(s.state(), !running, outcome, s.error(), null, s.toJson());
            }
            case "trade" -> {
                TradeStatus s = tradeController.status();
                boolean running = TradeStatus.OPENING.equals(s.state())
                        || TradeStatus.APPLYING.equals(s.state());
                String outcome = TradeStatus.OPENED.equals(s.state())
                                || TradeStatus.CLOSED.equals(s.state())
                                || TradeStatus.IDLE.equals(s.state())
                        ? "ok"
                        : TradeStatus.CANCELLED.equals(s.state()) || TradeStatus.DISCONNECTED.equals(s.state())
                                ? "cancelled"
                                : "failed";
                yield new ActionSnapshot(s.state(), !running, outcome, s.error(), null, s.toJson());
            }
            case "vehicle" -> {
                VehicleStatus s = vehicleController.status();
                boolean running = VehicleStatus.MOUNTING.equals(s.state())
                        || VehicleStatus.DISMOUNTING.equals(s.state())
                        || (s.controls() != null && s.controls().active());
                String outcome = VehicleStatus.FAILED.equals(s.state()) ? "failed" : "ok";
                String reason = s.error() != null ? s.error() : s.reason();
                yield new ActionSnapshot(s.state(), !running, outcome, reason, null, s.toJson());
            }
            case "elytra" -> {
                ElytraStatus s = elytraController.status();
                boolean running = ElytraStatus.EQUIPPING.equals(s.state())
                        || ElytraStatus.TAKING_OFF.equals(s.state())
                        || ElytraStatus.GLIDING.equals(s.state())
                        || ElytraStatus.BOOSTING.equals(s.state())
                        || ElytraStatus.LANDING.equals(s.state());
                String outcome = ElytraStatus.FAILED.equals(s.state()) ? "failed" : "ok";
                String reason = s.error() != null ? s.error() : s.reason();
                yield new ActionSnapshot(s.state(), !running, outcome, reason, null, s.toJson());
            }
            case "attack" -> {
                CombatStatus s = combatController.status();
                boolean running = CombatStatus.STARTING.equals(s.state())
                        || CombatStatus.FIGHTING.equals(s.state())
                        || CombatStatus.RETREATING.equals(s.state());
                String outcome = CombatStatus.DONE.equals(s.state()) || CombatStatus.IDLE.equals(s.state())
                        ? "ok"
                        : CombatStatus.CANCELLED.equals(s.state()) ? "cancelled" : "failed";
                String reason = s.error() != null ? s.error() : s.stopReason();
                yield new ActionSnapshot(s.state(), !running, outcome, reason, null, s.toJson());
            }
            case "inventory_action" -> {
                InventoryActionStatus s = inventoryActionController.status();
                boolean running = InventoryActionStatus.APPLYING.equals(s.state());
                String outcome = InventoryActionStatus.DONE.equals(s.state()) || InventoryActionStatus.IDLE.equals(s.state())
                        ? "ok"
                        : InventoryActionStatus.CANCELLED.equals(s.state())
                                        || InventoryActionStatus.DISCONNECTED.equals(s.state())
                                ? "cancelled"
                                : "failed";
                String reason = s.error() != null ? s.error() : s.stopReason();
                yield new ActionSnapshot(s.state(), !running, outcome, reason, null, s.toJson());
            }
            case "move" -> {
                MovementStatus s = manualMovementController.status();
                boolean running = MovementStatus.MOVING.equals(s.state());
                yield new ActionSnapshot(s.state(), !running, "ok", null, null, s.toJson());
            }
            case "follow" -> {
                String state = followController.state();
                boolean running = "following".equals(state);
                String outcome = followController.error() == null ? "ok" : "failed";
                yield new ActionSnapshot(state, !running, outcome, followController.error(), null, statusInternal().toJson());
            }
            case "world_open" -> {
                WorldStatus s = singleplayerController.status();
                boolean running = WorldStatus.OPENING.equals(s.state())
                        || WorldStatus.WAITING_PLAYER.equals(s.state());
                String outcome = WorldStatus.LOADED.equals(s.state()) ? "ok" : "failed";
                yield new ActionSnapshot(s.state(), !running, outcome, s.error(), null, s.toJson());
            }
            case "connect" -> {
                ClientStatus s = statusInternal();
                boolean running = "connecting".equals(s.connectionState());
                String outcome = "in_world".equals(s.connectionState()) || "connected".equals(s.connectionState())
                        ? "ok"
                        : "failed";
                yield new ActionSnapshot(s.connectionState(), !running, outcome, s.lastError(), null, s.toJson());
            }
            default -> null;
        };
    }

    private void emitGameDamageEvent(LocalPlayer player, UUID attacker) {
        EventPushBus bus = eventPushBus;
        if (bus == null || player == null) {
            return;
        }
        boolean fromPlayer = attacker != null || lastDamageFromPlayer();
        String attackerName = null;
        if (attacker != null) {
            attackerName = safePlayerName(attacker);
        } else if (player.getLastHurtByMob() != null) {
            attackerName = player.getLastHurtByMob().getName().getString();
        }
        String source = player.getLastDamageSource() != null
                ? player.getLastDamageSource().getMsgId()
                : (fromPlayer ? "player" : "unknown");
        bus.emitGameDamage(source, player.getHealth(), player.getMaxHealth(), fromPlayer, attackerName);
    }

    private void emitGameDeathEvent(LocalPlayer player, UUID killer) {
        EventPushBus bus = eventPushBus;
        if (bus == null || player == null) {
            return;
        }
        boolean killedByPlayer = killer != null || lastDamageFromPlayer();
        String killerName = null;
        if (killer != null) {
            killerName = safePlayerName(killer);
        } else if (player.getLastHurtByMob() != null) {
            killerName = player.getLastHurtByMob().getName().getString();
        }
        String reason = player.getLastDamageSource() != null
                ? player.getLastDamageSource().getMsgId()
                : (killedByPlayer ? "killed_by_player" : "died");
        bus.emitGameDeath(reason, killedByPlayer, killerName);
    }

    private void emitWorldStateIfChanged(
            String state, String dimension, Long timeOfDay, String dayPhase, boolean playerPresent) {
        EventPushBus bus = eventPushBus;
        if (bus == null) {
            return;
        }
        if (java.util.Objects.equals(state, lastPushedWorldState)
                && java.util.Objects.equals(dimension, lastPushedDimension)
                && java.util.Objects.equals(dayPhase, lastPushedDayPhase)
                && playerPresent == lastPushedPlayerPresent) {
            return;
        }
        lastPushedWorldState = state;
        lastPushedDimension = dimension;
        lastPushedDayPhase = dayPhase;
        lastPushedPlayerPresent = playerPresent;
        bus.emitGameWorldState(state, dimension, timeOfDay, dayPhase, playerPresent);
    }

    private String safePlayerName(UUID uuid) {
        if (uuid == null) {
            return null;
        }
        try {
            return combatBody.playerName(uuid);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private ClientStatus disconnectInternal() throws ClientException {
        breakController.cancel("disconnect_requested");
        placeController.cancel("disconnect_requested");
        farmController.stop("disconnect_requested");
        pickupController.cancel("disconnect_requested");
        craftController.disconnect();
        smeltController.disconnect();
        inventoryActionController.disconnect();
        containerController.disconnect();
        tradeController.disconnect();
        vehicleController.disconnect();
        elytraController.disconnect();
        equipController.reset();
        combatController.cancelIfActive("disconnected");
        useItemController.cancel("disconnected");
        navigationController.disconnect();
        manualMovementController.stop();
        followController.disconnect("disconnect_requested");
        clearMovementInput(minecraft.player);
        ClientPacketListener listener = minecraft.getConnection();
        if (listener == null) {
            if (minecraft.screen instanceof ConnectScreen) {
                throw new ClientException(409, "connect_in_progress", "Cannot cancel the official connector through this API");
            }
            disconnectRequested = false;
            return statusInternal();
        }
        // Publish only after the connection/parameter checks above confirmed a
        // real disconnect; a rejected request must not imply RPC teardown.
        publishStopping(ClientEvents.REASON_DISCONNECT);
        disconnectRequested = true;
        KeyMapping.releaseAll();
        minecraft.disconnect(new TitleScreen());
        return statusInternal();
    }

    private LocalPlayer requirePlayer() throws ClientException {
        if (minecraft.player == null || minecraft.level == null || minecraft.getConnection() == null) {
            throw new ClientException(409, "player_not_ready", "Connect and wait for the real LocalPlayer to spawn first");
        }
        return minecraft.player;
    }

    private ClientStatus statusInternal() {
        LocalPlayer player = minecraft.player;
        boolean manualWasMoving = manualMovementController.isMoving();
        if (manualWasMoving && !manualMovementController.expireIfNeeded(manualMovementEligible())) {
            clearMovementInput(player);
        }
        MovementStatus movement = manualMovementController.status();
        WorldStatus worldStatus = singleplayerController.status();
        String mode = worldStatus.mode();
        String screen = StatusProjection.screenName(minecraft.screen);
        boolean paused = minecraft.isPaused();
        String state;
        if (player != null && minecraft.level != null) {
            state = "in_world";
        } else if (WorldStatus.OPENING.equals(worldStatus.state())
                || WorldStatus.WAITING_PLAYER.equals(worldStatus.state())) {
            state = "connecting";
        } else if (connecting || minecraft.screen instanceof ConnectScreen) {
            state = "connecting";
        } else if (minecraft.getConnection() != null) {
            state = "connected";
        } else {
            state = "disconnected";
        }
        String currentServer = minecraft.getCurrentServer() == null ? null : minecraft.getCurrentServer().ip;
        String server = StatusProjection.serverFor(mode, currentServer, lastServer);
        if (player == null) {
            return new ClientStatus(
                    state,
                    false,
                    null,
                    null,
                    server,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    lastError,
                    followController.state(),
                    followController.target(),
                    followController.error(),
                    mode,
                    worldStatus,
                    paused,
                    screen,
                    movement,
                    null,
                    null);
        }
        return new ClientStatus(
                state,
                true,
                player.getGameProfile().getName(),
                player.getUUID(),
                server,
                player.level().dimension().location().toString(),
                player.getX(),
                player.getY(),
                player.getZ(),
                player.getYRot(),
                player.getXRot(),
                player.getHealth(),
                player.getFoodData().getFoodLevel(),
                lastError,
                followController.state(),
                followController.target(),
                followController.error(),
                mode,
                worldStatus,
                paused,
                screen,
                movement,
                !player.isDeadOrDying() && player.getHealth() > 0.0F,
                !player.isDeadOrDying() && player.getHealth() > 0.0F && lastRespawnTick >= 0
                        ? Math.max(0, player.tickCount - lastRespawnTick)
                        : null);
    }

    private JsonObject statusDetails() {
        JsonObject details = baseStatusDetails(statusInternal());
        details.addProperty("navigation_state", navigationController.status().state());
        details.addProperty("navigation_error", navigationController.status().error());
        details.addProperty("break_state", breakController.status().state());
        details.addProperty("break_stop_reason", breakController.status().stopReason());
        details.addProperty("place_state", placeController.status().state());
        details.addProperty("place_stop_reason", placeController.status().stopReason());
        details.addProperty("pickup_state", pickupController.status().state());
        details.addProperty("pickup_stop_reason", pickupController.status().stopReason());
        details.addProperty("craft_state", craftController.status().state());
        details.addProperty("craft_stop_reason", craftController.status().stopReason());
        details.addProperty("smelt_state", smeltController.status().state());
        details.addProperty("smelt_stop_reason", smeltController.status().stopReason());
        details.addProperty("inventory_action_state", inventoryActionController.status().state());
        details.addProperty("equip_state", equipController.status().state());
        details.addProperty("elytra_state", elytraController.status().state());
        return details;
    }

    /**
     * L2 status fields shared by RPC responses and lifecycle logs. Never
     * contains the player name, server address, UUID, coordinates or chat
     * contents; those stay out of L2 logs.
     */
    static JsonObject baseStatusDetails(ClientStatus status) {
        JsonObject details = new JsonObject();
        details.addProperty("connection_state", status.connectionState());
        details.addProperty("player_present", status.playerPresent());
        details.addProperty("mode", status.mode());
        details.addProperty(
                "world_state", status.world() == null ? null : status.world().state());
        details.addProperty(
                "movement_state", status.movement() == null ? null : status.movement().state());
        details.addProperty(
                "movement_direction", status.movement() == null ? null : status.movement().direction());
        return details;
    }

    /**
     * Minimal lifecycle payload: no player name, server address, UUID or
     * coordinates. Only the connection/world/movement state is local
     * diagnostic data.
     */
    static JsonObject lifecycleDetails(ClientStatus status) {
        JsonObject details = baseStatusDetails(status);
        details.addProperty("screen", status.screen());
        details.addProperty("paused", status.paused());
        return details;
    }

    private boolean manualMovementEligible() {
        return minecraft.player != null
                && minecraft.level != null
                && minecraft.getConnection() != null
                && minecraft.screen == null;
    }

    private static void applyManualMovement(Input input, LocalPlayer player, MovementPlan plan) {
        if (input == null) {
            return;
        }
        input.up = plan.up();
        input.down = plan.down();
        input.left = plan.left();
        input.right = plan.right();
        input.forwardImpulse = plan.forwardImpulse();
        input.leftImpulse = plan.leftImpulse();
        input.jumping = false;
        input.shiftKeyDown = false;
        player.xxa = input.leftImpulse;
        player.zza = input.forwardImpulse;
        player.setJumping(false);
        player.setSprinting(false);
        player.setShiftKeyDown(false);
    }

    /**
     * Write one tick of E7 elytra input. {@code input.jumping} is the vanilla
     * takeoff edge; the look target is written exactly like a mouse turn
     * ({@code absRotateTo} plus the normal rotation packet), rate-limited by
     * {@link PlayerAim#turnYaw}/{@link PlayerAim#turnPitch}. No velocity,
     * position or packet is fabricated.
     */
    private static void applyElytraInput(Input input, LocalPlayer player, ElytraInputPlan plan) {
        if (input == null) {
            return;
        }
        input.jumping = plan.jump();
        player.setJumping(plan.jump());
        if (!plan.rotating()) {
            return;
        }
        float yaw = PlayerAim.turnYaw(player.getYRot(), plan.yaw());
        float pitch = PlayerAim.turnPitch(player.getXRot(), plan.pitch());
        if (yaw == player.getYRot() && pitch == player.getXRot()) {
            return;
        }
        player.absRotateTo(yaw, pitch);
        player.setYHeadRot(yaw);
        player.setYBodyRot(yaw);
        player.connection.send(
                new ServerboundMovePlayerPacket.Rot(yaw, pitch, player.onGround()));
    }

    /**
     * Write one tick of E6 riding controls. The boat reads
     * {@code input.up/down/left/right} in {@code LocalPlayer.rideTick}; the
     * server-side horse/pig/strider reads {@code xxa/zza/jumping} from the
     * passenger input packet. Both are the same fields the vanilla client
     * writes, so no packet is hand-rolled.
     */
    private static void applyVehicleControls(
            Input input, LocalPlayer player, VehicleInputPlan plan) {
        if (input == null) {
            return;
        }
        float forward = plan.forwardImpulse();
        float left = plan.leftImpulse();
        input.up = plan.forward();
        input.down = plan.back();
        input.left = plan.left();
        input.right = plan.right();
        input.forwardImpulse = forward;
        input.leftImpulse = left;
        input.jumping = plan.jump();
        input.shiftKeyDown = false;
        player.xxa = left;
        player.zza = forward;
        player.setJumping(plan.jump());
        player.setSprinting(false);
        player.setShiftKeyDown(false);
    }

    /**
     * Write the vanilla sneak input used to dismount. The server only detaches
     * a player whose sneak flag arrives through the normal passenger input; the
     * movement keys are cleared so a boat does not keep paddling during the
     * detach window.
     */
    private static void applyVehicleDismount(Input input, LocalPlayer player) {
        if (input == null) {
            return;
        }
        input.up = false;
        input.down = false;
        input.left = false;
        input.right = false;
        input.forwardImpulse = 0.0F;
        input.leftImpulse = 0.0F;
        input.jumping = false;
        input.shiftKeyDown = true;
        player.xxa = 0.0F;
        player.zza = 0.0F;
        player.setJumping(false);
        player.setSprinting(false);
        player.setShiftKeyDown(true);
    }

    private static void clearMovementInput(LocalPlayer player) {
        if (player == null) {
            return;
        }
        clearMovementInput(player.input);
        player.xxa = 0.0F;
        player.zza = 0.0F;
        player.setJumping(false);
        player.setSprinting(false);
        player.setShiftKeyDown(false);
    }

    private static void clearMovementInput(Input input) {
        if (input == null) {
            return;
        }
        input.up = false;
        input.down = false;
        input.left = false;
        input.right = false;
        input.forwardImpulse = 0.0F;
        input.leftImpulse = 0.0F;
        input.jumping = false;
        input.shiftKeyDown = false;
    }

    private <T> T callClient(Callable<T> action) throws Exception {
        if (minecraft.isSameThread()) {
            return action.call();
        }
        CompletableFuture<T> result = new CompletableFuture<>();
        minecraft.execute(() -> {
            try {
                result.complete(action.call());
            } catch (Throwable throwable) {
                result.completeExceptionally(throwable);
            }
        });
        try {
            return result.get(10, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ClientException(503, "client_busy", "The Minecraft client thread did not answer");
        } catch (TimeoutException exception) {
            throw new ClientException(503, "client_busy", "The Minecraft client thread did not answer within ten seconds");
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof Exception checked) {
                throw checked;
            }
            throw new IllegalStateException("Minecraft client action failed", cause);
        }
    }

    private static String truncate(String value) {
        return value.length() > 2048 ? value.substring(0, 2048) : value;
    }
}
