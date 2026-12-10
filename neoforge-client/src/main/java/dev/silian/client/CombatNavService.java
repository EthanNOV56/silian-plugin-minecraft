package dev.silian.client;

import dev.silian.client.nav.AStarCombatPlanner;
import dev.silian.client.nav.CombatNavMode;
import dev.silian.client.nav.CombatNavPlanner;
import dev.silian.client.nav.CombatNavSettings;
import dev.silian.client.nav.CombatNavTarget;
import dev.silian.client.nav.CombatNavThreat;
import dev.silian.client.nav.CombatNavigator;
import dev.silian.client.nav.NavBlockKind;
import dev.silian.client.nav.NavInput;
import dev.silian.client.nav.NavPlayer;
import dev.silian.client.nav.NavWorld;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;

/**
 * M3b client-thread adapter between PvE combat and the M3a
 * {@link CombatNavigator}.
 *
 * <p>Responsibilities:
 *
 * <ul>
 *   <li>read {@code <gameDir>/silian-client/navigation.json} once per combat
 *       start (client thread) and remember whether {@code combat_navigator} is
 *       enabled; the {@code safe} preset and a missing file leave it off;</li>
 *   <li>capture a bounded immutable {@link NavSnapshot} through
 *       {@link NavBody#captureCombatSnapshot(int)} only when the navigator wants
 *       a new route; the A* worker never touches the live world;</li>
 *   <li>run {@link CombatNavigator} on the client thread with the current
 *       {@link NavPlayer} snapshot and a fresh {@link CombatNavTarget}, then map
 *       the returned world-space {@link NavInput} through the player's yaw into
 *       local forward/left and pass jump/sprint through;</li>
 *   <li>fall back completely (return {@code null}) when the flag is off, the
 *       mode is inactive, a plan is pending, no route exists, or the player is
 *       in lava / disallowed water.</li>
 * </ul>
 *
 * <p>Only movement is produced. Attack, aim, shield, ranged use and hotbar
 * selection stay with {@link CombatController}. The class never turns the
 * camera and never writes Minecraft input itself.
 *
 * <p><b>Planner worker.</b> Combat A* runs on a private daemon single-thread
 * executor named {@value #THREAD_NAME}, not the shared
 * {@code silian-nav-planner} worker: a long combat search must not delay
 * owner-requested navigation, and owner navigation must not delay combat. The
 * executor lives for the client process; {@link #stop()} cancels the current
 * route and in-flight task but does not shut the executor down.
 *
 * <p><b>Lifecycle.</b> {@link #begin()} is called from
 * {@code CombatController.start}; {@link #stop()} is called from every terminal
 * combat path. A service instance is reused across sessions; each
 * {@code begin()} reads the config again. The class is used from one client
 * thread only.
 *
 * <p><b>Known boundary.</b> Supported (partial-block) starts are disabled by
 * default; the adapter passes {@code allowSupportedStart=false}. Water is
 * allowed only when the session config has {@code allow_water=true}; lava
 * always falls back. No drowning, fall-damage or real-collision model is added
 * by M3b/M3c.
 *
 * <p><b>M5 secondary threats.</b> {@link #tick(CombatNavTarget, float,
 * CombatNavMode, List)} accepts nearby hostile secondaries captured by the
 * controller from the same combat scan. They are forwarded unchanged to the
 * navigator/planner for body and attack-envelope scoring; they are never
 * attacked, chased or selected as a target. The three-argument overload passes
 * an empty list, so pre-M5 callers are unchanged. {@link #lastThreats()} and
 * {@link #secondaryThreatRadius()} are package-private diagnostics only; the
 * {@code CombatStatus} JSON is unchanged.
 *
 * <p><b>M3c modes.</b> The controller now also requests KITE for ranged and
 * creeper hit-and-run movement and HOLD inside the melee band; HOLD returns
 * {@link Move#HOLD} (zero horizontal input) so the caller can suppress local
 * movement while still keeping the local crit jump. CHASE/RETREAT remain the
 * same. The async goal is refreshed when the target moves more than
 * {@value #TARGET_MOVE_THRESHOLD} blocks or every {@value #RETARGET_TICKS}
 * ticks, never on every client tick.
 *
 * <p><b>C3 duel/PvP.</b> The adapter is no longer PvE-only: a duel session
 * enables it under the same {@code combat_navigator} flag while its own
 * arena/leash/allowlist checks stay in {@link CombatController}. Only the
 * current (already validated) target is ever handed to the planner, so the
 * PvE lease/policy cannot select a different body. Modes are the shared
 * CHASE/HOLD/KITE/RETREAT contract; HOLD is selected only when the target is
 * in reach <em>and visible</em>, and the CHASE/KITE planner goals require a
 * real target line of sight. A missing route falls back to the controller's
 * local movement (including its local step-up jump) rather than freezing.
 */
final class CombatNavService {

    /** Daemon worker thread name for combat A*. */
    static final String THREAD_NAME = "silian-combat-nav-planner";
    /** Smallest horizontal snapshot radius requested from the nav body. */
    static final int MIN_CAPTURE_DISTANCE = 8;
    /** Largest horizontal snapshot radius; keeps the client capture bounded. */
    static final int MAX_CAPTURE_DISTANCE = 20;
    /** Extra goal radius beyond the current target distance. */
    static final int CAPTURE_MARGIN = 2;
    /**
     * Periodic goal-refresh safety net. Target movement beyond
     * {@link #TARGET_MOVE_THRESHOLD} still re-plans immediately; the periodic
     * refresh only catches slow drift and stale world facts. A 4-tick cadence
     * re-captured the 20k-79k cell client-thread snapshot even for a stationary
     * target, so the safety net is deliberately coarse.
     */
    static final int RETARGET_TICKS = 20;
    /** M3c target displacement that forces a fresh goal, in blocks. */
    static final double TARGET_MOVE_THRESHOLD = 2.0;
    /** Bounded target distance for navigator movement; local approach beyond. */
    static final double MAX_TARGET_DISTANCE =
            MAX_CAPTURE_DISTANCE + CAPTURE_MARGIN + 2.0;

    static final String STATE_OFF = "off";
    static final String STATE_IDLE = "idle";
    static final String STATE_PENDING = "pending";
    static final String STATE_ACTIVE = "active";
    static final String STATE_NO_PATH = "no_path";
    static final String STATE_TIMEOUT = "timeout";
    static final String STATE_READY = "ready";

    private final NavBody navBody;
    private final Path gameDirectory;
    private final Executor worker;
    private final LongSupplier clock;
    private final AsyncCombatNavPlanner planner;

    private CombatNavigator navigator;
    private CombatNavSettings settings;
    private boolean sessionRunning;
    private boolean enabledForSession;
    private boolean pvpSession;
    private CombatNavMode activeMode;
    private String lastReason = CombatNavigator.REASON_IDLE;
    private int lastCaptureDistance;
    private Move lastMove;
    private NavPlayer tickPlayer;
    private List<CombatNavThreat> lastThreats = List.of();

    /**
     * Non-null placeholder handed to {@link CombatNavigator}. The navigator only
     * reads it when it calls the planner, and the asynchronous planner captures
     * its own fresh snapshot at that moment.
     */
    private static final NavWorld PLACEHOLDER_WORLD = new NavWorld() {
        @Override
        public NavBlockKind kindAt(int x, int y, int z) {
            return NavBlockKind.SOLID;
        }

        @Override
        public boolean isLoaded(int x, int y, int z) {
            return false;
        }

        @Override
        public int minY() {
            return 0;
        }

        @Override
        public int maxY() {
            return 0;
        }
    };

    /** Production wiring: one daemon executor and the system clock. */
    CombatNavService(NavBody navBody, Path gameDirectory) {
        this(navBody, gameDirectory, newDaemonExecutor(), System::currentTimeMillis,
                new AStarCombatPlanner());
    }

    /** Test/diagnostic wiring with an explicit worker, clock and planner. */
    CombatNavService(
            NavBody navBody,
            Path gameDirectory,
            Executor worker,
            LongSupplier clock,
            CombatNavPlanner planner) {
        this.navBody = navBody;
        this.gameDirectory = gameDirectory;
        this.worker = Objects.requireNonNull(worker, "worker");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.planner = new AsyncCombatNavPlanner(
                Objects.requireNonNull(planner, "planner"),
                this::captureWorld,
                worker,
                clock);
    }

    private static Executor newDaemonExecutor() {
        return Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, THREAD_NAME);
            thread.setDaemon(true);
            return thread;
        });
    }

    /** Starts one PvE combat session (test/diagnostic convenience). */
    void begin() {
        begin(true, false);
    }

    /** Starts one PvE or duel combat session. */
    void begin(boolean pve) {
        begin(pve, false);
    }

    /**
     * Starts one combat session. Reads the navigation config on the caller
     * (client) thread. Never throws: a bad config resolves to {@code safe} and
     * a missing body simply leaves the adapter disabled.
     *
     * @param pve true for {@code mode=pve}
     * @param pvp true for {@code mode=duel}; both false leaves it off. The
     *     controller still owns duel arena/leash/allowlist validation and only
     *     passes its validated primary target to {@link #tick}.
     */
    void begin(boolean pve, boolean pvp) {
        planner.reset();
        navigator = null;
        settings = null;
        activeMode = null;
        lastMove = null;
        tickPlayer = null;
        lastThreats = List.of();
        lastReason = CombatNavigator.REASON_IDLE;
        lastCaptureDistance = 0;
        sessionRunning = true;
        pvpSession = pvp;
        NavigationConfig config = gameDirectory == null
                ? NavigationConfig.safe()
                : NavigationConfig.load(gameDirectory);
        enabledForSession =
                (pve || pvp) && navBody != null && config.combatNavigator();
        if (!enabledForSession) {
            return;
        }
        settings = CombatNavSettings.builder()
                // M3b uses only water from navigation.json. Parkour and the
                // supported (partial-block) start stay off: both need real
                // collision verification that this adapter does not provide.
                .allowWater(config.allowWater())
                .allowParkour(false)
                .allowSupportedStart(false)
                .maxFallBlocks(config.maxFallBlocks())
                .maxNodes(config.maxNodes())
                .timeoutMs(config.planTimeoutMs())
                // M3b owns the asynchronous retry/backoff state, so the
                // synchronous M3a cooldown stays at zero.
                .planRetryCooldownTicks(0)
                .retargetTicks(RETARGET_TICKS)
                .targetMoveThreshold(TARGET_MOVE_THRESHOLD)
                .secondaryThreatRadius(config.secondaryThreatRadius())
                .build();
        navigator = new CombatNavigator(planner, settings);
    }

    /**
     * Ends the current combat session: cancels the route and any in-flight
     * plan. Safe to call repeatedly and when the flag was off.
     */
    void stop() {
        sessionRunning = false;
        pvpSession = false;
        activeMode = null;
        lastMove = null;
        tickPlayer = null;
        lastThreats = List.of();
        lastReason = CombatNavigator.REASON_CANCELLED;
        planner.cancel();
        if (navigator != null) {
            navigator.cancel();
        }
    }

    /**
     * Advances combat movement one client tick.
     *
     * @param target current target in world feet coordinates
     * @param yaw current player yaw in degrees
     * @param mode requested combat navigation mode
     * @return movement to apply, or {@code null} so the caller keeps its local
     *     combat movement for this tick
     */
    Move tick(CombatNavTarget target, float yaw, CombatNavMode mode) {
        return tick(target, yaw, mode, List.of());
    }

    /**
     * M5 threat-aware tick. The caller supplies read-only secondary hostiles
     * captured from the same combat scan as the primary target. The navigator
     * passes them to the planner when it needs a new route; this method does not
     * add per-tick threat processing.
     *
     * @param target current primary target in world feet coordinates
     * @param yaw current player yaw
     * @param mode requested combat movement mode
     * @param threats immutable secondary threats, or {@code null} for none
     * @return movement to apply, or {@code null} for local movement
     */
    Move tick(
            CombatNavTarget target,
            float yaw,
            CombatNavMode mode,
            List<CombatNavThreat> threats) {
        lastMove = null;
        List<CombatNavThreat> activeThreats =
                threats == null ? List.of() : List.copyOf(threats);
        lastThreats = activeThreats;
        if (!enabled() || target == null || mode == null) {
            cancelIfActive();
            return null;
        }
        if (target.dead()) {
            cancelIfActive();
            return null;
        }
        if (mode != activeMode) {
            // Do not tear down the async planner on an ordinary mode change.
            // HOLD<->CHASE flips every few ticks at the attack-band boundary;
            // cancelling here discarded the ready route and forced a fresh
            // 20k-79k cell client-thread capture on the next CHASE tick. The
            // navigator/async planner already reject a ready route whose mode
            // or target no longer matches (sameIntent), so keeping it is safe
            // and lets HOLD->CHASE reuse it without a capture.
            activeMode = mode;
        }
        NavPlayer player;
        try {
            player = Objects.requireNonNull(navBody.navPlayer(), "navPlayer");
        } catch (ClientException | RuntimeException exception) {
            cancelIfActive();
            return null;
        }
        if (player.dead() || player.screenOpen()) {
            cancelIfActive();
            return null;
        }
        // Water follows the M2 allow_water setting; lava always falls back.
        if (player.inLava() || (player.inWater() && !settings.allowWater())) {
            cancelIfActive();
            return null;
        }
        // Reuse the remaining M2 cancellation rules (paused/auto-jump/vehicle/
        // flying/screen/dead/owner input). The combat controller already owns
        // its own session-level gates; this call only decides whether combat
        // navigation falls back for this tick.
        String cancellation;
        try {
            cancellation = navBody.cancellationReason(settings.allowWater());
        } catch (RuntimeException exception) {
            cancellation = "navigation_unavailable";
        }
        if (cancellation != null) {
            cancelIfActive();
            return null;
        }
        NavInput input;
        tickPlayer = player;
        try {
            // The navigator only reads the world when it decides to plan; the
            // async planner then captures a fresh bounded snapshot itself.
            input = navigator.tick(player, PLACEHOLDER_WORLD, target, mode, activeThreats);
        } catch (RuntimeException exception) {
            cancelIfActive();
            return null;
        } finally {
            tickPlayer = null;
        }
        lastReason = navigator.reason();
        if (mode == CombatNavMode.HOLD
                && CombatNavigator.REASON_HOLD.equals(lastReason)) {
            // The pure navigator's HOLD means "do not plan and do not move".
            // Returning a non-null zero move lets the controller own the tick
            // (suppress local horizontal input) while still preserving the
            // local crit jump. A dead/screen/lava fallback above returns null.
            lastMove = Move.HOLD;
            return lastMove;
        }
        if (input == null || input.stop()) {
            return null;
        }
        if (!input.moving() && !input.jump() && !input.sprint()) {
            return null;
        }
        NavigationMovement.NavProjection projection =
                NavigationMovement.project(input.dx(), input.dz(), yaw);
        lastMove = new Move(
                projection.forward(), projection.left(), input.jump(), input.sprint(), false);
        return lastMove;
    }

    /**
     * Client-thread capture callback used by the async planner only when the
     * navigator actually requests a route.
     */
    private NavWorld captureWorld(CombatNavTarget target, int sx, int sy, int sz) {
        NavPlayer player = tickPlayer;
        try {
            if (player == null) {
                player = navBody.navPlayer();
            }
            if (player == null) {
                lastReason = "capture_failed";
                return null;
            }
            double distance = target.distanceTo(player.x(), player.y(), player.z());
            int requested = (int) Math.ceil(Math.max(0.0, distance)) + CAPTURE_MARGIN;
            int radius = Math.max(
                    MIN_CAPTURE_DISTANCE, Math.min(MAX_CAPTURE_DISTANCE, requested));
            NavSnapshot snapshot = navBody.captureCombatSnapshot(radius);
            NavPlayerState snapshotPlayer = snapshot.player();
            if (snapshotPlayer == null
                    || snapshotPlayer.footX() != sx
                    || snapshotPlayer.footY() != sy
                    || snapshotPlayer.footZ() != sz) {
                // The capture and the requested start came from different
                // samples; reject rather than plan from the wrong cell.
                lastReason = AsyncCombatNavPlanner.STATE_STALE_WORLD;
                return null;
            }
            lastCaptureDistance = radius;
            return ClientNavWorld.of(snapshot);
        } catch (Throwable throwable) {
            // The live body can fail (not ready/disconnected). The async planner
            // applies a short backoff; the caller falls back to local movement.
            lastReason = "capture_failed";
            return null;
        }
    }

    /** Cancels only when a route/plan actually exists. */
    void cancelIfActive() {
        if (navigator == null) {
            return;
        }
        if (activeMode == null
                && !navigator.hasPath()
                && !navigator.needsPlan()
                && !planner.pending()
                && !planner.hasReadyPath()) {
            return;
        }
        navigator.cancel();
        planner.cancel();
        activeMode = null;
        lastMove = null;
        lastReason = CombatNavigator.REASON_CANCELLED;
    }

    /** True when this session is running with {@code combat_navigator=true}. */
    boolean enabled() {
        return sessionRunning && enabledForSession && navigator != null;
    }

    /** True when {@code combat_navigator} was true for the current session. */
    boolean configured() {
        return enabledForSession;
    }

    /** True when the current session was started for a duel. */
    boolean pvp() {
        return pvpSession;
    }

    /** Last/current combat navigation mode, or {@code null}. */
    CombatNavMode mode() {
        return activeMode;
    }

    /** Last navigator/follower reason, or a stable adapter label. */
    String reason() {
        return lastReason;
    }

    /** Stable path-state label: off/idle/pending/active/ready/no_path/timeout. */
    String pathState() {
        if (!sessionRunning || !enabledForSession || navigator == null) {
            return STATE_OFF;
        }
        if (navigator.hasPath()) {
            return STATE_ACTIVE;
        }
        if (planner.pending()) {
            return STATE_PENDING;
        }
        String plannerState = planner.state();
        if (AsyncCombatNavPlanner.STATE_TIMEOUT.equals(plannerState)) {
            return STATE_TIMEOUT;
        }
        String reason = navigator.reason();
        if (CombatNavigator.REASON_NO_PATH.equals(reason)
                || CombatNavigator.REASON_PLAN_FAILED.equals(reason)) {
            return STATE_NO_PATH;
        }
        if (planner.hasReadyPath()) {
            return STATE_READY;
        }
        if (navigator.needsPlan()) {
            return STATE_PENDING;
        }
        return STATE_IDLE;
    }

    /** Effective secondary-threat collection radius for this session. */
    double secondaryThreatRadius() {
        return settings == null
                ? CombatNavSettings.DEFAULT_SECONDARY_THREAT_RADIUS
                : settings.secondaryThreatRadius();
    }

    /** Last threat list supplied to {@link #tick}; package-private diagnostics. */
    List<CombatNavThreat> lastThreats() {
        return lastThreats;
    }

    /** Last requested snapshot radius (bounded); 0 before the first capture. */
    int lastCaptureDistance() {
        return lastCaptureDistance;
    }

    /** Last movement returned by {@link #tick}, or {@code null}. */
    Move lastMove() {
        return lastMove;
    }

    /**
     * One tick of local input produced from a world-space navigation vector.
     * {@code hold} is true only for the M3c melee HOLD mode: on an ordinary
     * tick the caller suppresses horizontal movement but may keep a local crit
     * jump. A hazard tick must keep the local step-out input instead.
     */
    record Move(float forward, float left, boolean jump, boolean sprint, boolean hold) {
        static final Move HOLD = new Move(0.0F, 0.0F, false, false, true);
    }
}
