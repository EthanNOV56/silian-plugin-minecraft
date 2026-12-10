package dev.silian.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Dedicated combat switch and duel allowlist read from
 * {@code <gameDir>/silian-client/combat.json}. A missing file means combat is
 * disabled, not an error. The file is security-sensitive, so it must be a
 * regular non-symlink file, at most 16 KB, and is tightened to 0600 before it
 * is parsed.
 *
 * <p>The optional third key {@code allow_test_targets} (default false) gates
 * the benchmark-only {@code passive}/{@code creeper}/{@code test_all} target
 * profiles. Optional {@code auto_retaliate} and
 * {@code auto_retaliate_allowlist_only} default to false for the allowlist-only restriction (auto can retaliate against any player on an explicitly private server), while auto itself defaults true. Optional
 * {@code temp_aggro_ticks} controls the in-memory temporary aggro window
 * (default 1200 ticks / 60s). Missing {@code enabled}/{@code duel_allowlist} is still
 * invalid; unknown keys are still rejected.
 *
 * <p>The optional C1a keys {@code projectile_defense} (default true) and
 * {@code projectile_latency_ticks} (0..5, default 1) gate the predicted
 * incoming-projectile defense and its conservative one-way latency estimate.
 * With {@code projectile_defense=false} the controller keeps the legacy linear
 * parry path exactly (no projectile scan, no evade/shield override).
 *
 * <p>The optional C1b key {@code combat_execution} (default false) gates the
 * shared melee execution mechanics: terrain-aware sticky strafe, the crit-jump
 * falling-window latch, the pre-swing AABB/LOS/latency hit validation and the
 * attack scheduler/target guard. It is independent of the combat navigator:
 * pathfinding may be off while attack execution is on, and vice versa. With it
 * off every C1b/scheduler path is skipped.
 *
 * <p>The optional C2 keys are additive and conservative. {@code auto_totem}
 * (default true) swaps a vanilla totem into the offhand at
 * {@code auto_totem_health} or before an estimated lethal hit; {@code auto_armor}
 * (default false) equips known vanilla armour in a safe gap and replaces a
 * worn piece with a fresher one; {@code auto_gapple} and {@code auto_potion}
 * (both default false) consume only exact safe items in a safe gap;
 * {@code shield_smart} (default true) enables the C2 axe/backstab/durability
 * shield rules. {@code duel_sprint_reset}, {@code duel_w_tap},
 * {@code duel_block_hit}, {@code duel_rotation} and
 * {@code latency_compensation} all default false, so every C2 execution edge is
 * off unless the owner enables it. With every C2 key absent/false (except the
 * two documented safe-on defaults) the pre-C2 controller behaviour is
 * unchanged.
 *
 * <p>Hot-write semantics: {@link #load(Path)} has no cache and returns a fresh
 * immutable snapshot on every call. {@code LocalPlayerController.attack}
 * re-reads the file on every start, so an owner edit takes effect on the next
 * start without restarting the client. A duel that is already running keeps
 * the snapshot captured at start: writing the file never retargets the current
 * opponent and never revokes a running session. File contents are never
 * logged.
 */
public record CombatConfig(
        boolean enabled,
        List<UUID> duelAllowlist,
        boolean allowTestTargets,
        boolean autoRetaliate,
        boolean autoRetaliateAllowlistOnly,
        boolean autoRespawn,
        boolean autoEat,
        int tempAggroTicks,
        boolean autoPve,
        int autoPveRadius,
        int autoPveIntervalTicks,
        boolean projectileDefense,
        int projectileLatencyTicks,
        boolean combatExecution,
        boolean autoTotem,
        boolean autoArmor,
        boolean autoGapple,
        boolean autoPotion,
        int autoTotemHealth,
        int autoGappleHealth,
        int autoPotionHealth,
        int autoArmorMinDurability,
        boolean shieldSmart,
        boolean duelSprintReset,
        boolean duelWTap,
        boolean duelBlockHit,
        boolean duelRotation,
        boolean latencyCompensation) {
    static final int MAX_ALLOWLIST = 32;
    private static final long MAX_CONFIG_BYTES = 16_384L;
    private static final Set<String> FIELDS =
            Set.of(
                    "enabled",
                    "duel_allowlist",
                    "allow_test_targets",
                    "auto_retaliate",
                    "auto_retaliate_allowlist_only",
                    "auto_respawn",
                    "auto_eat",
                    "temp_aggro_ticks",
                    "auto_pve",
                    "auto_pve_radius",
                    "auto_pve_interval_ticks",
                    "projectile_defense",
                    "projectile_latency_ticks",
                    "combat_execution",
                    "auto_totem",
                    "auto_armor",
                    "auto_gapple",
                    "auto_potion",
                    "auto_totem_health",
                    "auto_gapple_health",
                    "auto_potion_health",
                    "auto_armor_min_durability",
                    "shield_smart",
                    "duel_sprint_reset",
                    "duel_w_tap",
                    "duel_block_hit",
                    "duel_rotation",
                    "latency_compensation");
    private static final Set<String> REQUIRED_FIELDS = Set.of("enabled", "duel_allowlist");
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /** Shape before the C2 safety/duel keys were added; documented defaults. */
    @SuppressWarnings("checkstyle:ParameterNumber")
    public CombatConfig(
            boolean enabled,
            List<UUID> duelAllowlist,
            boolean allowTestTargets,
            boolean autoRetaliate,
            boolean autoRetaliateAllowlistOnly,
            boolean autoRespawn,
            boolean autoEat,
            int tempAggroTicks,
            boolean autoPve,
            int autoPveRadius,
            int autoPveIntervalTicks,
            boolean projectileDefense,
            int projectileLatencyTicks,
            boolean combatExecution) {
        this(
                enabled,
                duelAllowlist,
                allowTestTargets,
                autoRetaliate,
                autoRetaliateAllowlistOnly,
                autoRespawn,
                autoEat,
                tempAggroTicks,
                autoPve,
                autoPveRadius,
                autoPveIntervalTicks,
                projectileDefense,
                projectileLatencyTicks,
                combatExecution,
                true,
                false,
                false,
                false,
                10,
                12,
                8,
                15,
                true,
                false,
                false,
                false,
                false,
                false);
    }

    /** Shape before the C1b combat-execution key was added. */
    public CombatConfig(
            boolean enabled,
            List<UUID> duelAllowlist,
            boolean allowTestTargets,
            boolean autoRetaliate,
            boolean autoRetaliateAllowlistOnly,
            boolean autoRespawn,
            boolean autoEat,
            int tempAggroTicks,
            boolean autoPve,
            int autoPveRadius,
            int autoPveIntervalTicks,
            boolean projectileDefense,
            int projectileLatencyTicks) {
        this(
                enabled,
                duelAllowlist,
                allowTestTargets,
                autoRetaliate,
                autoRetaliateAllowlistOnly,
                autoRespawn,
                autoEat,
                tempAggroTicks,
                autoPve,
                autoPveRadius,
                autoPveIntervalTicks,
                projectileDefense,
                projectileLatencyTicks,
                false);
    }

    /** Shape before the C1a projectile-defense keys were added. */
    public CombatConfig(
            boolean enabled,
            List<UUID> duelAllowlist,
            boolean allowTestTargets,
            boolean autoRetaliate,
            boolean autoRetaliateAllowlistOnly,
            boolean autoRespawn,
            boolean autoEat,
            int tempAggroTicks,
            boolean autoPve,
            int autoPveRadius,
            int autoPveIntervalTicks) {
        this(
                enabled,
                duelAllowlist,
                allowTestTargets,
                autoRetaliate,
                autoRetaliateAllowlistOnly,
                autoRespawn,
                autoEat,
                tempAggroTicks,
                autoPve,
                autoPveRadius,
                autoPveIntervalTicks,
                true,
                ProjectilePredictor.DEFAULT_LATENCY_TICKS);
    }

    /** Shape before opt-in auto PvE was added. */
    public CombatConfig(
            boolean enabled,
            List<UUID> duelAllowlist,
            boolean allowTestTargets,
            boolean autoRetaliate,
            boolean autoRetaliateAllowlistOnly,
            boolean autoRespawn,
            boolean autoEat,
            int tempAggroTicks) {
        this(
                enabled,
                duelAllowlist,
                allowTestTargets,
                autoRetaliate,
                autoRetaliateAllowlistOnly,
                autoRespawn,
                autoEat,
                tempAggroTicks,
                true,
                16,
                20);
    }

    /** Shape before the temporary aggro window was added. */
    public CombatConfig(
            boolean enabled,
            List<UUID> duelAllowlist,
            boolean allowTestTargets,
            boolean autoRetaliate,
            boolean autoRetaliateAllowlistOnly,
            boolean autoRespawn,
            boolean autoEat) {
        this(
                enabled,
                duelAllowlist,
                allowTestTargets,
                autoRetaliate,
                autoRetaliateAllowlistOnly,
                autoRespawn,
                autoEat,
                TemporaryAggroTracker.DEFAULT_WINDOW_TICKS);
    }

    /** Shape before auto eat was added. */
    public CombatConfig(
            boolean enabled,
            List<UUID> duelAllowlist,
            boolean allowTestTargets,
            boolean autoRetaliate,
            boolean autoRetaliateAllowlistOnly,
            boolean autoRespawn) {
        this(
                enabled,
                duelAllowlist,
                allowTestTargets,
                autoRetaliate,
                autoRetaliateAllowlistOnly,
                autoRespawn,
                true);
    }

    /** Shape before auto respawn was added. */
    public CombatConfig(
            boolean enabled,
            List<UUID> duelAllowlist,
            boolean allowTestTargets,
            boolean autoRetaliate,
            boolean autoRetaliateAllowlistOnly) {
        this(enabled, duelAllowlist, allowTestTargets, autoRetaliate, autoRetaliateAllowlistOnly, true);
    }

    /** Historical three-key shape; auto retaliation defaults to enabled. */
    public CombatConfig(boolean enabled, List<UUID> duelAllowlist, boolean allowTestTargets) {
        this(enabled, duelAllowlist, allowTestTargets, true, false);
    }

    /** Historical two-key shape; {@code allow_test_targets} defaults to false. */
    public CombatConfig(boolean enabled, List<UUID> duelAllowlist) {
        this(enabled, duelAllowlist, false);
    }

    public CombatConfig {
        duelAllowlist = List.copyOf(duelAllowlist);
    }

    static CombatConfig disabled() {
        return new CombatConfig(
                false,
                List.of(),
                false,
                true,
                false,
                true,
                true,
                TemporaryAggroTracker.DEFAULT_WINDOW_TICKS,
                true,
                16,
                20);
    }

    public boolean allowsDuel(UUID uuid) {
        return uuid != null && duelAllowlist.contains(uuid);
    }

    static CombatConfig load(Path file) throws IOException {
        if (Files.isSymbolicLink(file)) {
            throw invalid();
        }
        if (!Files.exists(file)) {
            return disabled();
        }
        if (!Files.isRegularFile(file)) {
            throw invalid();
        }
        SecureFiles.requirePrivateFile(file);
        if (Files.size(file) > MAX_CONFIG_BYTES) {
            throw invalid();
        }
        JsonObject json;
        try {
            json = JsonSupport.parseObject(SecureFiles.readStringLimited(file, (int) MAX_CONFIG_BYTES));
        } catch (RuntimeException exception) {
            throw invalid();
        }
        if (!json.keySet().containsAll(REQUIRED_FIELDS) || !FIELDS.containsAll(json.keySet())) {
            throw invalid();
        }
        try {
            JsonElement enabledElement = json.get("enabled");
            if (!enabledElement.isJsonPrimitive() || !enabledElement.getAsJsonPrimitive().isBoolean()) {
                throw invalid();
            }
            boolean enabled = enabledElement.getAsBoolean();

            boolean autoRetaliate = boolField(json, "auto_retaliate", true);
            boolean autoRetaliateAllowlistOnly =
                    boolField(json, "auto_retaliate_allowlist_only", false);
            boolean autoRespawn = boolField(json, "auto_respawn", true);
            boolean autoEat = boolField(json, "auto_eat", true);
            boolean autoPve = boolField(json, "auto_pve", true);
            int autoPveRadius = intField(json, "auto_pve_radius", 16, 8, 64);
            int autoPveIntervalTicks = intField(json, "auto_pve_interval_ticks", 20, 1, 200);
            boolean projectileDefense = boolField(json, "projectile_defense", true);
            int projectileLatencyTicks = intField(
                    json,
                    "projectile_latency_ticks",
                    ProjectilePredictor.DEFAULT_LATENCY_TICKS,
                    0,
                    ProjectilePredictor.MAX_LATENCY_TICKS);
            boolean combatExecution = boolField(json, "combat_execution", false);
            boolean autoTotem = boolField(json, "auto_totem", true);
            boolean autoArmor = boolField(json, "auto_armor", false);
            boolean autoGapple = boolField(json, "auto_gapple", false);
            boolean autoPotion = boolField(json, "auto_potion", false);
            int autoTotemHealth = intField(json, "auto_totem_health", 10, 1, 20);
            int autoGappleHealth = intField(json, "auto_gapple_health", 12, 1, 20);
            int autoPotionHealth = intField(json, "auto_potion_health", 8, 1, 20);
            int autoArmorMinDurability = intField(json, "auto_armor_min_durability", 15, 0, 100);
            boolean shieldSmart = boolField(json, "shield_smart", true);
            boolean duelSprintReset = boolField(json, "duel_sprint_reset", false);
            boolean duelWTap = boolField(json, "duel_w_tap", false);
            boolean duelBlockHit = boolField(json, "duel_block_hit", false);
            boolean duelRotation = boolField(json, "duel_rotation", false);
            boolean latencyCompensation = boolField(json, "latency_compensation", false);
            int tempAggroTicks = intField(
                    json,
                    "temp_aggro_ticks",
                    TemporaryAggroTracker.DEFAULT_WINDOW_TICKS,
                    1,
                    72_000);
            boolean allowTestTargets = false;
            if (json.has("allow_test_targets")) {
                JsonElement testElement = json.get("allow_test_targets");
                if (!testElement.isJsonPrimitive()
                        || !testElement.getAsJsonPrimitive().isBoolean()) {
                    throw invalid();
                }
                allowTestTargets = testElement.getAsBoolean();
            }

            JsonElement allowlistElement = json.get("duel_allowlist");
            if (!allowlistElement.isJsonArray()) {
                throw invalid();
            }
            JsonArray allowlist = allowlistElement.getAsJsonArray();
            if (allowlist.size() > MAX_ALLOWLIST) {
                throw invalid();
            }
            List<UUID> parsed = new ArrayList<>(allowlist.size());
            for (JsonElement element : allowlist) {
                if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
                    throw invalid();
                }
                String raw = element.getAsString();
                if (raw == null || !UUID_PATTERN.matcher(raw).matches()) {
                    throw invalid();
                }
                parsed.add(UUID.fromString(raw.toLowerCase(java.util.Locale.ROOT)));
            }
            // Duplicate entries are harmless and are collapsed while keeping
            // the configured order; the cap applies to the stored entries.
            List<UUID> deduplicated = new ArrayList<>(new LinkedHashSet<>(parsed));
            return new CombatConfig(
                    enabled,
                    deduplicated,
                    allowTestTargets,
                    autoRetaliate,
                    autoRetaliateAllowlistOnly,
                    autoRespawn,
                    autoEat,
                    tempAggroTicks,
                    autoPve,
                    autoPveRadius,
                    autoPveIntervalTicks,
                    projectileDefense,
                    projectileLatencyTicks,
                    combatExecution,
                    autoTotem,
                    autoArmor,
                    autoGapple,
                    autoPotion,
                    autoTotemHealth,
                    autoGappleHealth,
                    autoPotionHealth,
                    autoArmorMinDurability,
                    shieldSmart,
                    duelSprintReset,
                    duelWTap,
                    duelBlockHit,
                    duelRotation,
                    latencyCompensation);
        } catch (RuntimeException exception) {
            throw invalid();
        }
    }

    private static int intField(JsonObject json, String field, int fallback, int min, int max)
            throws IOException {
        if (!json.has(field)) {
            return fallback;
        }
        JsonElement element = json.get(field);
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw invalid();
        }
        int value;
        try {
            double raw = element.getAsDouble();
            if (raw != Math.rint(raw) || raw < min || raw > max) {
                throw invalid();
            }
            value = (int) raw;
        } catch (IOException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw invalid();
        }
        return value;
    }

    private static boolean boolField(JsonObject json, String field, boolean fallback)
            throws IOException {
        if (!json.has(field)) {
            return fallback;
        }
        JsonElement element = json.get(field);
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isBoolean()) {
            throw invalid();
        }
        return element.getAsBoolean();
    }

    private static IOException invalid() {
        return new IOException("Invalid Silian combat configuration");
    }
}
