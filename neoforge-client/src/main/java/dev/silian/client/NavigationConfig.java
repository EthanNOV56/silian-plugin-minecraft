package dev.silian.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.silian.client.nav.NavSettings;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Owner-facing v2 navigation policy read from
 * {@code <gameDir>/silian-client/navigation.json}.
 *
 * <p>The file is optional. A missing file resolves to {@link #safe()} without a
 * warning and without creating anything. The file is security-sensitive, so it
 * must be a regular non-symlink file, at most 16 KB, and its POSIX permissions
 * must be exactly {@code 0600}. Every other problem (unreadable file, malformed
 * JSON, duplicate JSON field, unknown field, wrong JSON type, unknown preset,
 * out-of-range integer, wrong permissions) resolves to {@link #safe()} plus
 * <strong>one</strong> warning through the supplied sink. Loading never throws
 * and never writes, chmods, repairs, or creates the file. Integer fields must be
 * written as JSON integer literals; {@code 1.5}, {@code 1.0} and {@code 1e3} are
 * all rejected as non-integers.
 *
 * <p>{@link #load(Path)} logs each distinct warning message at most once per JVM
 * so M2b can re-read an invalid file on every navigation request without
 * flooding the log. The explicit
 * {@link #load(Path, Consumer)} overload remains unthrottled and reports one
 * warning per call; tests and callers that need every failure use that overload.
 * A missing file is silent.
 *
 * <p>The accepted shape is a single object:
 *
 * <pre>
 * {
 *   "preset": "safe" | "acceptance" | "custom",
 *   "engine": "v1" | "v2",
 *   "allow_break": false,
 *   "allow_place": false,
 *   "allow_parkour": false,
 *   "allow_water": false,
 *   "allow_ladder": false,
 *   "allow_door": false,
 *   "allow_backplace": false,
 *   "sprint": true,
 *   "max_fall_blocks": 3,
 *   "max_nodes": 20000,
 *   "plan_timeout_ms": 500,
 *   "replan_attempts": 2,
 *   "combat_navigator": false,
 *   "break_cost_scale": 1.0,
 *   "place_cost": 20.0,
 *   "protect_home": true,
 *   "home_radius": 16,
 *   "secondary_threat_radius": 10
 * }
 * </pre>
 *
 * <p>M4b1b2 wires the live block-operation executor
 * ({@code NavBlockOps}/{@code NavBlockExecutor}/{@code NavPathRevalidator}) and
 * flips {@link #BLOCK_OPS_EXECUTOR_AVAILABLE} to true. The capability still
 * only passes through the owner's {@code allow_break}/{@code allow_place}:
 * {@code safe} keeps both false, {@code acceptance} enables break but keeps
 * placement off until a real denied-place/rollback case is recorded, and an
 * explicit {@code custom} file can enable either independently.
 *
 * <p>All keys are optional. {@code preset} defaults to {@code safe}. The
 * {@code safe} and {@code acceptance} presets are authoritative: when one of
 * them is selected every value comes from the preset, and the remaining keys, if
 * present, are still strictly type/range checked but their values are ignored.
 * This keeps the safe preset safe even if an old or hand-edited file carries
 * stale overrides. {@code custom} applies the explicit values from the file and
 * fills every missing key with the corresponding {@code safe} value.
 *
 * <p>Preset values:
 *
 * <ul>
 *   <li>{@code safe}: engine {@code v2} (the default), break/place/parkour/
 *       water/ladder/door/backplace disabled, break cost scale 1.0, placement
 *       penalty 20 ticks, home
 *       protection on with radius 16, sprint enabled, max fall 3, max nodes
 *       20000, plan timeout 500 ms, replans 2, combat navigator disabled.</li>
 *   <li>{@code acceptance}: engine {@code v2}, break/parkour/water and the
 *       B4a ladder/door/backplace flags enabled and passed to the planner
 *       because the M4b1b2 executor capability is on; placement stays disabled
 *       until a real denied-place/rollback test is recorded, so a backplace
 *       still needs an explicit {@code custom} {@code allow_place=true}, break
 *       cost scale 1.0, placement penalty 20 ticks, home
 *       protection on with radius 16, sprint enabled, max fall 3, max nodes
 *       50000, plan timeout 500 ms, replans 3, combat navigator enabled. This is
 *       the owner-confirmed "one-pass" integration profile;
 *       {@code combat_navigator} is intentionally true here.</li>
 * </ul>
 *
 * <p>M4b1a adds the four block-operation/home keys. {@code break_cost_scale} and
 * {@code place_cost} are JSON numbers (an integer literal such as {@code 20} is
 * accepted); the integer-only rule documented above still applies to
 * {@code max_nodes}, {@code max_fall_blocks}, {@code plan_timeout_ms},
 * {@code replan_attempts} and {@code home_radius}. The two cost fields are
 * checked for type and range for every preset, but like the other override keys
 * they are ignored by {@code safe}/{@code acceptance}; only {@code custom}
 * applies them.
 *
 * <p>M5 L2 adds one combat-only integer key,
 * {@code secondary_threat_radius} (4..16, default 10). It bounds the nearby
 * secondary-hostile collection used by {@code combat_navigator}; it does not
 * choose the primary target, change ordinary v2 planning, or affect behavior
 * when {@code combat_navigator=false}. Like the other override keys it is
 * type/range-validated for every preset but only {@code custom} applies a
 * non-preset value; {@code safe} and {@code acceptance} use 10.
 *
 * <p>{@link #load(Path)} is deliberately uncached: M2b2 calls it at the start of
 * every {@code /v1/navigate} request so an owner edit applies to the next
 * request without restarting the client. The returned object is immutable and
 * safe to share. All default routing is v2: a missing file, an invalid file,
 * the {@code safe} preset and the {@code acceptance} preset all resolve to
 * {@code engine=v2}; a {@code custom} file with no {@code engine} field also
 * defaults to v2. The M2 core handles both {@code kind=point} and
 * {@code kind=tree} targets. Tree requests resolve the target through the
 * shared v1 landmark parser ({@link TreeGoalResolver}) and then use the v2 A*
 * to the resolved stand, so the status reports {@code engine="v2"} for that
 * run. v1 is an explicit fallback only: {@code preset=custom} with
 * {@code engine=v1}, or a legacy start overload that does not read
 * {@code navigation.json}. A {@code safe}/{@code acceptance} preset is
 * authoritative, so an {@code engine} key in those presets is validated but
 * ignored. The explicit v1 path keeps the historical v1 point/tree pipeline
 * exactly and reproduces its status/error vocabulary.
 */
public record NavigationConfig(
        Preset preset,
        Engine engine,
        boolean allowBreak,
        boolean allowPlace,
        boolean allowParkour,
        boolean allowWater,
        boolean allowLadder,
        boolean allowDoor,
        boolean allowBackplace,
        boolean sprint,
        int maxFallBlocks,
        int maxNodes,
        int planTimeoutMs,
        int replanAttempts,
        boolean combatNavigator,
        double breakCostScale,
        double placeCost,
        boolean protectHome,
        int homeRadius,
        int secondaryThreatRadius) {

    private static final Logger LOG = LoggerFactory.getLogger(NavigationConfig.class);

    static final String DIRECTORY = "silian-client";
    static final String FILE_NAME = "navigation.json";
    static final long MAX_CONFIG_BYTES = 16_384L;

    static final int MIN_MAX_FALL_BLOCKS = 1;
    static final int MAX_MAX_FALL_BLOCKS = 4;
    static final int MIN_MAX_NODES = 1_000;
    static final int MAX_MAX_NODES = 200_000;
    static final int MIN_PLAN_TIMEOUT_MS = 50;
    static final int MAX_PLAN_TIMEOUT_MS = 5_000;
    static final int MIN_REPLAN_ATTEMPTS = 0;
    static final int MAX_REPLAN_ATTEMPTS = 5;
    static final double MIN_BREAK_COST_SCALE = 0.0;
    static final double MAX_BREAK_COST_SCALE = 100.0;
    static final double MIN_PLACE_COST = 0.0;
    static final double MAX_PLACE_COST = 10_000.0;
    static final boolean DEFAULT_PROTECT_HOME = true;
    static final int MIN_HOME_RADIUS = 1;
    static final int MAX_HOME_RADIUS = 64;
    static final int DEFAULT_HOME_RADIUS = 16;
    static final int MIN_SECONDARY_THREAT_RADIUS = 4;
    static final int MAX_SECONDARY_THREAT_RADIUS = 16;
    static final int DEFAULT_SECONDARY_THREAT_RADIUS = 10;

    /**
     * M4b1b2 capability gate: the live block-operation executor is wired
     * (NavigationV2Engine capture with facts, live world provider,
     * NavBlockExecutor, live break/place ops, follower movement after
     * {@code DONE}).
     *
     * <p>This flag is a capability, not an owner opt-in. It only lets
     * {@link #toNavSettings()} pass through the owner's
     * {@code allow_break}/{@code allow_place}; {@code safe} still has both
     * {@code false} and therefore never plans a MINE/PLACE edge. Only the
     * {@code acceptance} preset and an explicit {@code custom} file can enable
     * them.
     */
    static final boolean BLOCK_OPS_EXECUTOR_AVAILABLE = true;

    private static final Set<String> FIELDS = Set.of(
            "preset",
            "engine",
            "allow_break",
            "allow_place",
            "allow_parkour",
            "allow_water",
            "allow_ladder",
            "allow_door",
            "allow_backplace",
            "sprint",
            "max_fall_blocks",
            "max_nodes",
            "plan_timeout_ms",
            "replan_attempts",
            "combat_navigator",
            "break_cost_scale",
            "place_cost",
            "protect_home",
            "home_radius",
            "secondary_threat_radius");

    private static final Set<PosixFilePermission> PRIVATE_FILE_PERMISSIONS =
            PosixFilePermissions.fromString("rw-------");

    private static final Set<String> LOGGED_WARNINGS = ConcurrentHashMap.newKeySet();

    private static final Pattern INTEGER_LITERAL = Pattern.compile("-?(0|[1-9][0-9]*)");

    private static final String WARNING_PREFIX = "Silian navigation configuration: ";

    /** Configuration source selected by {@code preset}. */
    public enum Preset {
        /**
         * Conservative v2 defaults: the engine is v2 with break/place/parkour/
         * water/combat navigation disabled. This is also the missing/invalid
         * file fallback.
         */
        SAFE,
        /** v2 acceptance profile used for owner-authorized testing. */
        ACCEPTANCE,
        /** Explicit per-field values with safe fallbacks for missing keys. */
        CUSTOM
    }

    /** Navigation engine selection for M2b2; v2 is the default. */
    public enum Engine {
        /**
         * The existing v1 NavigationController engine; explicit fallback only
         * ({@code preset=custom} plus {@code engine=v1}, or a legacy start
         * overload).
         */
        V1,
        /**
         * The clean-room M2 engine and the default for point and tree goals;
         * safe/acceptance/missing or invalid configuration resolves here.
         */
        V2
    }

    public NavigationConfig {
        Objects.requireNonNull(preset, "preset");
        Objects.requireNonNull(engine, "engine");
        if (maxFallBlocks < MIN_MAX_FALL_BLOCKS || maxFallBlocks > MAX_MAX_FALL_BLOCKS) {
            throw new IllegalArgumentException("maxFallBlocks is out of range: " + maxFallBlocks);
        }
        if (maxNodes < MIN_MAX_NODES || maxNodes > MAX_MAX_NODES) {
            throw new IllegalArgumentException("maxNodes is out of range: " + maxNodes);
        }
        if (planTimeoutMs < MIN_PLAN_TIMEOUT_MS || planTimeoutMs > MAX_PLAN_TIMEOUT_MS) {
            throw new IllegalArgumentException("planTimeoutMs is out of range: " + planTimeoutMs);
        }
        if (replanAttempts < MIN_REPLAN_ATTEMPTS || replanAttempts > MAX_REPLAN_ATTEMPTS) {
            throw new IllegalArgumentException("replanAttempts is out of range: " + replanAttempts);
        }
        if (!Double.isFinite(breakCostScale)
                || breakCostScale < MIN_BREAK_COST_SCALE
                || breakCostScale > MAX_BREAK_COST_SCALE) {
            throw new IllegalArgumentException(
                    "breakCostScale is out of range: " + breakCostScale);
        }
        if (!Double.isFinite(placeCost)
                || placeCost < MIN_PLACE_COST
                || placeCost > MAX_PLACE_COST) {
            throw new IllegalArgumentException("placeCost is out of range: " + placeCost);
        }
        if (homeRadius < MIN_HOME_RADIUS || homeRadius > MAX_HOME_RADIUS) {
            throw new IllegalArgumentException("homeRadius is out of range: " + homeRadius);
        }
        if (secondaryThreatRadius < MIN_SECONDARY_THREAT_RADIUS
                || secondaryThreatRadius > MAX_SECONDARY_THREAT_RADIUS) {
            throw new IllegalArgumentException(
                    "secondaryThreatRadius is out of range: " + secondaryThreatRadius);
        }
    }

    /**
     * Backward-compatible constructor for callers compiled against the
     * pre-B4a shape: the ladder/door/backplace flags default to
     * {@code false} and the secondary-threat radius defaults to
     * {@link #DEFAULT_SECONDARY_THREAT_RADIUS}.
     */
    public NavigationConfig(
            Preset preset,
            Engine engine,
            boolean allowBreak,
            boolean allowPlace,
            boolean allowParkour,
            boolean allowWater,
            boolean sprint,
            int maxFallBlocks,
            int maxNodes,
            int planTimeoutMs,
            int replanAttempts,
            boolean combatNavigator,
            double breakCostScale,
            double placeCost,
            boolean protectHome,
            int homeRadius) {
        this(
                preset,
                engine,
                allowBreak,
                allowPlace,
                allowParkour,
                allowWater,
                false,
                false,
                false,
                sprint,
                maxFallBlocks,
                maxNodes,
                planTimeoutMs,
                replanAttempts,
                combatNavigator,
                breakCostScale,
                placeCost,
                protectHome,
                homeRadius,
                DEFAULT_SECONDARY_THREAT_RADIUS);
    }

    /**
     * Backward-compatible constructor for callers compiled against the
     * pre-B4a M5 shape: the ladder/door/backplace flags default to
     * {@code false}.
     */
    public NavigationConfig(
            Preset preset,
            Engine engine,
            boolean allowBreak,
            boolean allowPlace,
            boolean allowParkour,
            boolean allowWater,
            boolean sprint,
            int maxFallBlocks,
            int maxNodes,
            int planTimeoutMs,
            int replanAttempts,
            boolean combatNavigator,
            double breakCostScale,
            double placeCost,
            boolean protectHome,
            int homeRadius,
            int secondaryThreatRadius) {
        this(
                preset,
                engine,
                allowBreak,
                allowPlace,
                allowParkour,
                allowWater,
                false,
                false,
                false,
                sprint,
                maxFallBlocks,
                maxNodes,
                planTimeoutMs,
                replanAttempts,
                combatNavigator,
                breakCostScale,
                placeCost,
                protectHome,
                homeRadius,
                secondaryThreatRadius);
    }

    /**
     * Returns the documented {@code safe} preset: the v2 engine with every
     * optional capability (break/place/parkour/water/combat navigation) off.
     * This is the default and the missing/invalid file fallback.
     */
    public static NavigationConfig safe() {
        return new NavigationConfig(
                Preset.SAFE,
                Engine.V2,
                false,
                false,
                false,
                false,
                false,
                false,
                false,
                true,
                3,
                20_000,
                500,
                2,
                false,
                1.0,
                20.0,
                true,
                16,
                DEFAULT_SECONDARY_THREAT_RADIUS);
    }

    /**
     * Returns the documented {@code acceptance} preset.
     *
     * <p>M4b1b2 keeps {@code allow_place=false} here until a real denied-place /
     * rollback case proves the client prediction window; break, water/parkour
     * and the B4a ladder/door/backplace flags stay enabled. Because backplace
     * also requires placement, this preset alone cannot generate one; an owner
     * can opt into placement explicitly with the {@code custom} preset.
     */
    public static NavigationConfig acceptance() {
        return new NavigationConfig(
                Preset.ACCEPTANCE,
                Engine.V2,
                true,
                false,
                true,
                true,
                true,
                true,
                true,
                true,
                3,
                50_000,
                500,
                3,
                true,
                1.0,
                20.0,
                true,
                16,
                DEFAULT_SECONDARY_THREAT_RADIUS);
    }

    /** Resolves {@code <gameDir>/silian-client/navigation.json}. */
    public static Path pathInGameDirectory(Path gameDirectory) {
        Objects.requireNonNull(gameDirectory, "gameDirectory");
        return gameDirectory.resolve(DIRECTORY).resolve(FILE_NAME);
    }

    /**
     * Reads the config from the game directory and logs each distinct warning at
     * most once per JVM. A missing file is silent. This keeps a repeated M2b
     * re-read of the same invalid file from flooding the log.
     */
    public static NavigationConfig load(Path gameDirectory) {
        return loadThrottled(gameDirectory, LOG::warn, LOGGED_WARNINGS);
    }

    /**
     * Reads the config and reports at most one warning through {@code warningSink}
     * per call when the file is present but invalid. This overload is
     * deliberately unthrottled so tests and diagnostics see every failure; it
     * never throws and never writes.
     */
    public static NavigationConfig load(Path gameDirectory, Consumer<String> warningSink) {
        Objects.requireNonNull(warningSink, "warningSink");
        try {
            return parse(gameDirectory);
        } catch (InvalidConfigException exception) {
            warningSink.accept(WARNING_PREFIX + exception.getMessage() + "; using the safe preset");
        } catch (IOException | RuntimeException exception) {
            warningSink.accept(WARNING_PREFIX + "unreadable; using the safe preset");
        }
        return safe();
    }

    /**
     * Internal throttled variant used by {@link #load(Path)} and tests. Only a
     * warning message that was not already in {@code seen} is forwarded.
     */
    static NavigationConfig loadThrottled(
            Path gameDirectory, Consumer<String> warningSink, Set<String> seen) {
        Objects.requireNonNull(warningSink, "warningSink");
        Objects.requireNonNull(seen, "seen");
        return load(gameDirectory, message -> {
            if (seen.add(message)) {
                warningSink.accept(message);
            }
        });
    }

    /**
     * Maps this policy into the M2 core search settings.
     *
     * <p>M2b2 raises the core {@code maxPath} budget from the core default 128
     * to {@link #V2_MAX_PATH} (512) because the v2 executor consumes the dense
     * node-by-node A* route; a long but valid surface route must not be rejected
     * by a budget that was sized for v1's string-pulled path. Replanning, engine
     * selection and the combat navigator stay controller concerns and are not
     * part of {@link NavSettings}.
     *
     * <p>M4b1a maps the four block-operation knobs:
     * {@code allowBreak}, {@code allowPlace}, {@code breakCostScale} and
     * {@code placeCost}. The two cost values are always passed through, but the
     * two booleans are ANDed with
     * {@link #BLOCK_OPS_EXECUTOR_AVAILABLE}. M4b1b2 wires live execution and
     * sets that capability true, so {@code acceptance} and an explicit
     * {@code custom} file can enable MINE/PLACE; {@code safe} still keeps both
     * false. The package-private overload still takes the capability explicitly
     * so tests can verify the mapping independent of the production constant.
     *
     * <p>B4a maps the three live movement flags. {@code allowLadder} is a pure
     * movement fact (a climbable cell) and is passed through directly;
     * {@code allowDoor} and {@code allowBackplace} are live block-operation
     * capabilities and are ANDed with
     * {@link #BLOCK_OPS_EXECUTOR_AVAILABLE} like break/place. A backplace also
     * needs {@code allowPlace}, so {@code acceptance} still does not generate
     * one (its placement stays off) and only an explicit {@code custom} file can
     * turn all four on.
     *
     * <p>Home protection is not a {@link NavSettings} concern; the v2 engine
     * builds a {@link HomeGuard} from {@link #protectHome()} and
     * {@link #homeRadius()} and passes it explicitly to
     * {@link ClientNavWorld#of(NavSnapshot, NavSettings, HomeGuard)} (initial
     * plan and every live snapshot refresh).
     */
    public NavSettings toNavSettings() {
        return toNavSettings(BLOCK_OPS_EXECUTOR_AVAILABLE);
    }

    /**
     * Package-private mapping seam for tests and the live engine wiring.
     *
     * <p>{@code blockOpsExecutorAvailable} is a capability, not an owner knob:
     * the owner's {@code allow_break}/{@code allow_place} still have to be true
     * at the same time. Passing {@code false} reproduces the pre-M4b1b2
     * fail-closed mapping; {@link #toNavSettings()} passes the production
     * capability.
     */
    NavSettings toNavSettings(boolean blockOpsExecutorAvailable) {
        return NavSettings.builder()
                .maxNodes(maxNodes)
                .maxPath(V2_MAX_PATH)
                .maxFallBlocks(maxFallBlocks)
                .allowSprint(sprint)
                .timeoutMs(planTimeoutMs)
                .allowWater(allowWater)
                .allowParkour(allowParkour)
                .allowBreak(allowBreak && blockOpsExecutorAvailable)
                .allowPlace(allowPlace && blockOpsExecutorAvailable)
                .allowLadder(allowLadder)
                .allowDoor(allowDoor && blockOpsExecutorAvailable)
                .allowBackplace(allowBackplace && blockOpsExecutorAvailable)
                .breakCostScale(breakCostScale)
                .placeCost(placeCost)
                .build();
    }

    /** Maximum dense v2 waypoints per route (start included). */
    public static final int V2_MAX_PATH = 512;

    /** True when this config selects the v2 engine. */
    public boolean isV2() {
        return engine == Engine.V2;
    }

    private static NavigationConfig parse(Path gameDirectory)
            throws IOException, InvalidConfigException {
        if (gameDirectory == null) {
            throw invalid("missing game directory");
        }
        Path file = pathInGameDirectory(gameDirectory);
        if (Files.isSymbolicLink(file)) {
            throw invalid("file is a symbolic link");
        }
        if (!Files.exists(file)) {
            return safe();
        }
        if (!Files.isRegularFile(file)) {
            throw invalid("not a regular file");
        }
        requirePrivatePermissions(file);
        if (Files.size(file) > MAX_CONFIG_BYTES) {
            throw invalid("file is larger than 16 KB");
        }

        JsonObject json;
        try {
            json = JsonSupport.parseObject(
                    SecureFiles.readStringLimited(file, (int) MAX_CONFIG_BYTES));
        } catch (RuntimeException exception) {
            throw invalid("malformed JSON");
        }
        if (!FIELDS.containsAll(json.keySet())) {
            throw invalid("unknown field");
        }

        Preset preset = presetField(json);
        // Parse every present field even for safe/acceptance: a malformed
        // override must not silently pass, but a preset's values stay
        // authoritative so a stale file can never weaken `safe`.
        Engine engine = engineField(json);
        boolean allowBreak = boolField(json, "allow_break", false);
        boolean allowPlace = boolField(json, "allow_place", false);
        boolean allowParkour = boolField(json, "allow_parkour", false);
        boolean allowWater = boolField(json, "allow_water", false);
        boolean allowLadder = boolField(json, "allow_ladder", false);
        boolean allowDoor = boolField(json, "allow_door", false);
        boolean allowBackplace = boolField(json, "allow_backplace", false);
        boolean sprint = boolField(json, "sprint", true);
        int maxFallBlocks = intField(json, "max_fall_blocks", 3,
                MIN_MAX_FALL_BLOCKS, MAX_MAX_FALL_BLOCKS);
        int maxNodes = intField(json, "max_nodes", 20_000, MIN_MAX_NODES, MAX_MAX_NODES);
        int planTimeoutMs = intField(json, "plan_timeout_ms", 500,
                MIN_PLAN_TIMEOUT_MS, MAX_PLAN_TIMEOUT_MS);
        int replanAttempts = intField(json, "replan_attempts", 2,
                MIN_REPLAN_ATTEMPTS, MAX_REPLAN_ATTEMPTS);
        boolean combatNavigator = boolField(json, "combat_navigator", false);
        double breakCostScale = doubleField(json, "break_cost_scale", 1.0,
                MIN_BREAK_COST_SCALE, MAX_BREAK_COST_SCALE);
        double placeCost = doubleField(json, "place_cost", 20.0,
                MIN_PLACE_COST, MAX_PLACE_COST);
        boolean protectHome = boolField(json, "protect_home", DEFAULT_PROTECT_HOME);
        int homeRadius = intField(json, "home_radius", DEFAULT_HOME_RADIUS,
                MIN_HOME_RADIUS, MAX_HOME_RADIUS);
        int secondaryThreatRadius = intField(
                json,
                "secondary_threat_radius",
                DEFAULT_SECONDARY_THREAT_RADIUS,
                MIN_SECONDARY_THREAT_RADIUS,
                MAX_SECONDARY_THREAT_RADIUS);

        if (preset == Preset.SAFE) {
            return safe();
        }
        if (preset == Preset.ACCEPTANCE) {
            return acceptance();
        }
        return new NavigationConfig(
                Preset.CUSTOM,
                engine,
                allowBreak,
                allowPlace,
                allowParkour,
                allowWater,
                allowLadder,
                allowDoor,
                allowBackplace,
                sprint,
                maxFallBlocks,
                maxNodes,
                planTimeoutMs,
                replanAttempts,
                combatNavigator,
                breakCostScale,
                placeCost,
                protectHome,
                homeRadius,
                secondaryThreatRadius);
    }

    private static void requirePrivatePermissions(Path file)
            throws IOException, InvalidConfigException {
        Set<PosixFilePermission> actual;
        try {
            actual = Files.getPosixFilePermissions(file);
        } catch (UnsupportedOperationException exception) {
            // Non-POSIX filesystems cannot express 0600; there is nothing to check.
            return;
        }
        if (!actual.equals(PRIVATE_FILE_PERMISSIONS)) {
            throw invalid("file permissions are not 0600");
        }
    }

    private static Preset presetField(JsonObject json) throws InvalidConfigException {
        if (!json.has("preset")) {
            return Preset.SAFE;
        }
        return switch (stringField(json, "preset")) {
            case "safe" -> Preset.SAFE;
            case "acceptance" -> Preset.ACCEPTANCE;
            case "custom" -> Preset.CUSTOM;
            default -> throw invalid("unknown preset");
        };
    }

    private static Engine engineField(JsonObject json) throws InvalidConfigException {
        if (!json.has("engine")) {
            // Default routing is v2; only an explicit "v1" opts out.
            return Engine.V2;
        }
        return switch (stringField(json, "engine")) {
            case "v1" -> Engine.V1;
            case "v2" -> Engine.V2;
            default -> throw invalid("unknown engine");
        };
    }

    private static String stringField(JsonObject json, String field) throws InvalidConfigException {
        JsonElement element = json.get(field);
        if (element == null
                || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isString()) {
            throw invalid("field " + field + " must be a string");
        }
        return element.getAsString();
    }

    private static boolean boolField(JsonObject json, String field, boolean fallback)
            throws InvalidConfigException {
        JsonElement element = json.get(field);
        if (element == null) {
            return fallback;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) {
            throw invalid("field " + field + " must be a boolean");
        }
        return element.getAsBoolean();
    }

    /**
     * Parses a finite JSON number. Unlike the integer fields this accepts
     * decimal/exponent literals and plain integers (for example {@code 20}).
     */
    private static double doubleField(
            JsonObject json, String field, double fallback, double min, double max)
            throws InvalidConfigException {
        JsonElement element = json.get(field);
        if (element == null) {
            return fallback;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw invalid("field " + field + " must be a number");
        }
        double value;
        try {
            value = element.getAsDouble();
        } catch (RuntimeException exception) {
            throw invalid("field " + field + " must be a number");
        }
        if (!Double.isFinite(value) || value < min || value > max) {
            throw invalid("field " + field + " is out of range");
        }
        return value;
    }

    private static int intField(
            JsonObject json, String field, int fallback, int min, int max)
            throws InvalidConfigException {
        JsonElement element = json.get(field);
        if (element == null) {
            return fallback;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw invalid("field " + field + " must be an integer");
        }
        String raw = element.getAsString();
        if (!INTEGER_LITERAL.matcher(raw).matches()) {
            throw invalid("field " + field + " must be an integer literal");
        }
        int value;
        try {
            value = Integer.parseInt(raw);
        } catch (NumberFormatException exception) {
            throw invalid("field " + field + " must be an integer");
        }
        if (value < min || value > max) {
            throw invalid("field " + field + " is out of range");
        }
        return value;
    }

    private static InvalidConfigException invalid(String reason) {
        return new InvalidConfigException(reason);
    }

    /** Internal checked failure carrying the one warning reason. */
    private static final class InvalidConfigException extends Exception {
        private InvalidConfigException(String message) {
            super(message);
        }
    }
}
