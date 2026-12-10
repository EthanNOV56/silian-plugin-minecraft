package dev.silian.client;

import dev.silian.client.nav.CombatNavMode;
import dev.silian.client.nav.CombatNavTarget;
import dev.silian.client.nav.CombatNavThreat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * L2 tick combat session state machine. One session can be active at a time.
 * The controller owns no Minecraft types; {@link CombatBody} performs all
 * client-thread reads/writes, so every transition is deterministic in unit
 * tests. Body failures never escape {@link #onClientTick()}: they become a
 * terminal {@code failed} status instead of an exception on the client thread.
 *
 * <p>The only target facts allowed to reach {@link CombatStatus} are the entity
 * type id and counters. Coordinates, UUIDs and entity ids stay inside this
 * package.
 */
final class CombatController {
    static final int STARTING_MAX_TICKS = 20;
    static final int SCAN_INTERVAL_TICKS = 2;
    /**
     * Duel scans only the local threat shell; the requested opponent is read
     * directly by UUID and merged back in. A 64-block all-LivingEntity scan
     * every two ticks was the dominant PvP scan cost, while combat navigation
     * can only act inside 24 blocks anyway.
     */
    static final int DUEL_SCAN_RADIUS = 32;
    /**
     * A duel opponent that disappears for a moment (relog, entity re-track,
     * one bad scan) must not end the fight instantly. Keep the session alive
     * for this bounded grace and reacquire the opponent by UUID.
     */
    static final int DUEL_TARGET_LOST_GRACE_TICKS = 200;
    static final int SHIELD_CLICK_INTERVAL_TICKS = 2;
    static final int RETREAT_MAX_TICKS = 100;
    static final double RETREAT_DISTANCE = 8.0;
    static final int RETREAT_STUCK_TICKS = 20;
    static final double RETREAT_STUCK_DISTANCE = 0.02;
    static final double CREEPER_DANGER_DISTANCE = 4.0;
    static final double CREEPER_SWELLING_DISTANCE = 6.0;
    static final float CREEPER_EXPLOSION_SWELL = 0.5F;
    /** Abandon the forced creeper line if it cannot land a swing in this window. */
    static final int CREEPER_LINE_PATIENCE_TICKS = 20;
    /** A creeper this close to the player/zombie/path must be kept outside. */
    static final double CONTAINMENT_ZOMBIE_RADIUS = 3.0;
    static final double CONTAINMENT_PATH_CLEARANCE = 1.4;
    static final int PARRY_HOLD_MAX_TICKS = 10;
    /** PvE swing guard only at/below this health; duels always keep it. */
    static final float PVE_MELEE_GUARD_HEALTH = 8.0F;
    static final int PVE_MELEE_SHIELD_MAX_HOLD_TICKS = 10;
    static final int PVE_MELEE_SHIELD_COOLDOWN_TICKS = 10;
    /**
     * Post-shot safe window for the hard skeleton: 40 tick cycle (20 tick draw
     * plus 20 tick cooldown) minus a two-tick margin = 38 ticks / 1.9s. The
     * window starts when a target that was drawing a ranged weapon stops
     * drawing (the arrow just left the bow); target switches/end reset it.
     */
    static final int RANGED_SAFE_TICKS = 38;
    /** Minimum hold before MELEE -> RANGED; safety MELEE switches stay immediate. */
    static final int STYLE_MIN_HOLD_TICKS = 12;
    /** Real per-target style lock; close-range noise must not flip weapons. */
    static final int STYLE_LOCK_TICKS = 40;
    static final double STYLE_LOCK_RANGE_ENTER = 7.0;
    static final double STYLE_LOCK_RANGE_EXIT = 4.5;
    /** A successful fight can run 15s+; only truly progressless PvE stalls. */
    static final int AUTO_PVE_STALL_TICKS = 600;
    /**
     * Consecutive blocked draw-want ticks before PvE gives up on the bow and
     * latches melee. Distance must actually improve by
     * {@link #RANGED_DISTANCE_PROGRESS_MIN_GAIN}; a 0.03 oscillation no longer
     * resets the patience forever.
     */
    static final int RANGED_DISTANCE_CREATE_MAX_TICKS = 20;
    /** Real distance gain that counts as progress while creating draw room. */
    static final double RANGED_DISTANCE_PROGRESS_MIN_GAIN = 0.25;
    static final double RANGED_KITE_MAX_DISTANCE = 18.0;
    static final int RANGED_DISTANCE_CREATE_COOLDOWN = 40;
    /**
     * Duel draw fallback: two consecutive blocked draw attempts are enough
     * (about 200 ms at 20 tps). The old path retried an impossible draw for 7s
     * while the target closed from 10 to 8 blocks.
     */
    static final int DRAW_BLOCKED_FALLBACK_ATTEMPTS = 2;
    /** Attempts this close together still count as one repeated block episode. */
    static final int DRAW_BLOCKED_CONSECUTIVE_WINDOW_TICKS = 10;
    /** Attack reach margin that already counts as "in melee" for the fallback. */
    static final double DRAW_BLOCKED_MELEE_MARGIN = 0.25;
    /** Stay melee for this long after an abandoned draw; 40 ticks = 2s @20tps. */
    static final int DRAW_BLOCKED_FALLBACK_COOLDOWN_TICKS = 40;
    /**
     * Auto duel start pre-raise: a player target visibly holding a crossbow is
     * enough for a short shield commitment while the first scan settles.
     */
    static final int DUEL_CROSSBOW_PRE_RAISE_TICKS = 12;
    /** Melee cooldown after an axe fallback; prevents 0-value axe flapping. */
    static final int AXE_GIVE_UP_TICKS = 60;
    /*
     * P0 removed AXE_OUT_OF_REACH_LATCH_TICKS. The old 40-tick latch turned a
     * transient reach exit into two seconds on the sword, which is longer than
     * the target stays in range. The hold now hands the sword back on the
     * same tick and the controller attacks immediately if that hit is legal.
     */
    /**
     * Duel low-health navigator retreat threshold. Duels have no request
     * {@code retreat_health} (it is PvE-only), so the navigator uses the same
     * conservative 8 HP band the PvP style policy already samples.
     */
    static final float DUEL_NAV_RETREAT_HEALTH = 8.0F;
    /** Diagnostic threat-seam range for a merely held ranged weapon. */
    static final double RANGED_WEAPON_THREAT_DISTANCE = 16.0;
    static final double RANGED_AIM_TOLERANCE_DEGREES = 1.0;
    /**
     * A charged crossbow quick shot may wait at most this many aim ticks after
     * its use edge. The first tick writes the look; a body that never reports
     * alignment still fires on the second attempt instead of holding forever.
     */
    static final int RANGED_QUICK_SHOT_AIM_GRACE_TICKS = 2;
    /** Hard skeleton full draw duration, used only to estimate draw impact. */
    static final int RANGED_DRAW_FULL_TICKS = 20;
    /** Other hostile targets farther than this do not influence spacing. */
    static final double POSITIONING_OTHER_DISTANCE = 8.0;
    /** Eye-to-centre margin covering the player half-width and creeper hitbox. */
    static final double PLAYER_HITBOX_MARGIN = 0.6;
    /** Any creeper this close (even dormant) owns the next movement tick. */
    static final double SECONDARY_BLAST_MARGIN = PLAYER_HITBOX_MARGIN;
    /** Auto-eat stays off for any hostile this close (primary or secondary). */
    static final double EAT_SAFE_HOSTILE_DISTANCE = 8.0;
    static final int STRAFE_MIN_TICKS = 20;
    static final int STRAFE_MAX_TICKS = 40;
    /**
     * How long after our own landed hit the optional duel post-hit shield
     * still considers the opponent a melee threat. The live P0 report held
     * the shield for 20 ticks after every hit with zero blocks; 5 ticks
     * (~250 ms at 20 tps) is a reaction window, not a second combat stance.
     * Only {@code duel_block_hit=true} in a duel may use this fact.
     */
    static final int RECENT_HIT_TICKS = 5;
    static final int KILL_VANISH_TICKS = 10;
    static final String SHIELD_CURSOR_OCCUPIED = "cursor_occupied";
    /** Post-consumable gap so a fake/flat health value cannot spam gapples. */
    static final int CONSUMABLE_POST_USE_COOLDOWN_TICKS = 20;

    private static final Set<String> CONTRACT_CANCELLATIONS = Set.of(
            "owner_stop",
            "screen_open",
            "owner_input",
            "paused",
            "disconnected",
            "world_changed");
    private static final List<String> SWORDS = List.of(
            "minecraft:wooden_sword",
            "minecraft:golden_sword",
            "minecraft:stone_sword",
            "minecraft:iron_sword",
            "minecraft:diamond_sword",
            "minecraft:netherite_sword");
    private static final List<String> AXES = List.of(
            "minecraft:wooden_axe",
            "minecraft:golden_axe",
            "minecraft:stone_axe",
            "minecraft:iron_axe",
            "minecraft:diamond_axe",
            "minecraft:netherite_axe");
    private static final List<Integer> WEAPON_RANK = List.of(1, 2, 3, 4, 5, 6);

    private final CombatBody body;
    private final LongSupplier clock;
    private final CombatDiagnostics diagnostics;
    private final CombatStyleTelemetry styleTelemetry;
    private final CombatUseLock useLock;
    private final CombatNavService combatNav;
    private final Object lock = new Object();

    private volatile CombatStatus status = CombatStatus.idle();
    private boolean active;
    private CombatSpec spec;
    private boolean attached;
    private String duelSource;
    private Set<UUID> allowlist = Set.of();
    private String correlationId;
    private String state = CombatStatus.IDLE;
    private String error;
    private String stopReason;
    private String worldAtStart;
    private long startedAtMs;
    private int tickCounter;
    private int startingTicks;
    private float health = 20.0F;
    private double damageTaken;
    private int kills;
    private int targets;
    private List<CombatTarget> scannedHostiles = List.of();
    private CombatTarget target;
    private int targetEntityId = -1;
    private String targetType;
    private boolean shieldReady;
    private boolean shieldPlanDone;
    private String shieldError;
    private List<Integer> shieldClicks = List.of();
    private int shieldClickIndex;
    private int lastShieldClickTick = -1;
    private int shieldUseTicks;
    private int lastAttackTick = -10_000;
    private boolean attackedCurrentTarget;
    private String weapon;
    private List<HotbarWeapon> hotbar = List.of();
    private int swordSlot = -1;
    private int axeSlot = -1;
    private int weaponSlot = -1;
    private CombatLoadout loadout = CombatLoadout.from(null, false);
    private boolean loadoutPlanned;
    private CombatPvpPolicy.Style activeStyle = CombatPvpPolicy.Style.MELEE;
    private String statusStyle = CombatSpec.STYLE_MELEE;
    private int styleTicks;
    private int styleSwitches;
    private int styleLockTargetId = -1;
    private int styleLockUntilTick;
    private int lastProgressTick;
    private double lastProgressDamageTaken;
    private double lastProgressDamageDealt;
    private int lastProgressKills;
    private int lastProgressExplosions;
    private int rangedShots;
    private int arrowsUsed;
    private boolean rangedDrawBudgetBlocked;
    private CombatBody.PlayerState currentPlayer;
    private boolean telemetryShieldRequested;
    private boolean telemetryCreeperDanger;
    private boolean rangedDistanceCreationActive;
    private int rangedDistanceCreateTicks;
    private double rangedDistanceCreateBestDistance;
    private int rangedDistanceGiveUpUntil;
    /** True while the ranged item is being used for the current target. */
    private boolean rangedDrawInProgress;
    /** True only on the tick the current draw was started. */
    private boolean rangedDrawStartedThisTick;
    /** Entity id the in-progress draw was started against; -1 when none. */
    private int rangedDrawTargetId = -1;
    private int rangedCooldownTicks;
    private int rangedQuickShotAimTicks;
    private int rangedReleaseStopTicks;
    private boolean holdMovementForShot;
    /** Consecutive duel draw_budget blocks; reset by a real draw or a fallback. */
    private int drawBlockedCount;
    private int lastDrawBlockedTick = -10_000;
    /** Melee latch after a repeated/impossible duel draw. */
    private int drawBlockedFallbackUntil;
    private String drawFallbackReason;
    /** Package-private C3 diagnostic: last explicit ranged-draw cancel token. */
    private String drawCancelReason;
    /** Package-private C3 diagnostic: why auto-eat deferred, or {@code null}. */
    private String autoEatDeferReason;
    /** Short auto-duel-start shield commitment against a held crossbow. */
    private int duelCrossbowPreRaiseUntilTick;
    private boolean duelCrossbowPreRaiseDecided;
    /** Last duel C1a projectile decision, for deterministic tests/diagnostics. */
    private ProjectileDefense.Decision lastDuelProjectileDecision = ProjectileDefense.Decision.NONE;
    private List<ProjectilePredictor.Prediction> lastDuelProjectiles = List.of();
    private double damageDealt;
    private int damageTargetId = -1;
    private float previousTargetHealth;
    private int axeHits;
    private int shieldBreaks;
    private boolean axeShieldBreakPending;
    private int axeShieldBreakDeadline = -1;
    /** Axe ROI tracking: entry snapshot + reason for the current fallback. */
    private int axeEnteredTick = -1;
    private int axeEntryHits;
    private int axeEntryBreaks;
    private double axeEntryDamage;
    private int lastAxeHitTick = -10_000;
    private int axeGiveUpUntil;
    private String axeFallbackReason;
    /** Package-private C3 diagnostic: last AXE give-up/latch token. */
    private String axeLatchReason;
    /**
     * Package-private per-tick axe diagnostics. They never enter the status or
     * RPC contract; tests and future logs read them through {@link TickFacts}
     * or the small package-private getters below.
     */
    private boolean axeEligibleThisTick;
    private float axeProjectedStrength;
    private int axeTicksUntilReady;
    private int axeHoldTicks;
    private int axeNoReasonTicks;
    private int axeShieldBreakTicks;
    /** Hold tick at which the entered axe should first be swingable. */
    private int axeFirstSwingHoldTicks;
    private String axeExitReason;
    private String styleSwitchReason;
    /**
     * True when this tick's hotbar switch changed to a slower weapon whose
     * normalized attack strength is still the previous item's value. Faster
     * switches (axe -> sword) may swing on the switch tick; the old blanket
     * {@code switchedWeapon} gate lost the same-tick sword hand-back.
     */
    private boolean weaponSettleRequired;
    private int lastAttackSlot = -1;
    private CombatMovement.Output movement = CombatMovement.Output.IDLE;
    private CombatPositioning.Output positioning = CombatPositioning.Output.NONE;
    private CombatTarget formationSecondary;
    private CombatTarget otherCreeperTarget;
    private CombatFormation.Output lineMovement = CombatFormation.Output.NONE;
    private CombatFormation.Order lineOrder = CombatFormation.Order.FREE;
    private CombatFormation.Mode formationMode = CombatFormation.Mode.NONE;
    private CombatFormation.Decision formationDecision = CombatFormation.Decision.NONE;
    private boolean linePolicyActive;
    private boolean linePincered;
    private CombatFormation.Order lineTargetOrder;
    private CombatFormation.Order lineLastLegalOrder;
    private int lineEscapeSide;
    private int creeperLineStartTick = -1;
    private boolean creeperLineSuspended;
    private int lastContainmentAttackTick = -10_000;
    private int containedCreeperId = -1;
    private boolean selfDefenceKite;
    private CombatFormation.Output formation = CombatFormation.Output.NONE;
    private int strafeDirection = 1;
    private int nextStrafeFlipTick = STRAFE_MIN_TICKS;
    private int lastScanTick = -2;
    private int duelTargetLostTick = -1;
    private int retreatTicks;
    private int retreatStuckTicks;
    private double lastRetreatX;
    private double lastRetreatZ;
    private boolean playerPaused;
    private boolean thirdPartyNearby;
    private double nearestCreeperDistance = Double.POSITIVE_INFINITY;
    private boolean creeperSwelling;
    private CombatCreeperPolicy.State creeperState = CombatCreeperPolicy.State.initial();
    private boolean playerBlocking;
    private int previousHurtTime;
    private int attacks;
    private int attacksReceived;
    private int hitsTaken;
    private int blockedHits;
    private int safeWindowTicks;
    private boolean previousTargetDrawing;
    private boolean previousTargetSwinging;
    private int rangedSafeUntilTick;
    private List<CombatThreat> lastThreats = List.of();
    private List<CombatIntent> lastIntents = List.of();
    private List<CombatThreat> lastAggregatedThreats = List.of();
    private CombatTargetSelector.Selection lastSelection = CombatTargetSelector.Selection.empty();
    private boolean parryLatch;
    private int parryLatchTicks;
    private int meleeShieldHoldTicks;
    private int meleeShieldCooldownUntil;
    private int parryBlockedHitsAtLatch;
    private int shieldTicks;
    private int shieldGuards;
    private double nearestHostileDistance = Double.POSITIVE_INFINITY;
    private double nearestHostileLosDistance = Double.POSITIVE_INFINITY;
    private double nearestRangedThreatDistance = Double.POSITIVE_INFINITY;
    private int creeperExplosions;
    private int explosionHits;
    private int explosionsWithShield;
    private float healthBeforeTick;
    private float healthAtTickStart;
    private int pendingExplosionTicks;
    private boolean pendingExplosionHitCounted;
    private float pendingExplosionHealth;
    private final Map<String, Integer> killsByType = new LinkedHashMap<>();
    private final Map<Integer, CreeperSnapshot> creeperSnapshots = new LinkedHashMap<>();
    private Long lastKillMs;
    private UUID revengeTargetUuid;
    private UUID lastKilledUuid;
    private long targetAcquiredAtMs = -1;
    private int requestedWeaponSlot = -1;
    private TickFacts lastTickFacts;
    /** Shared pure PvE decision kernel; the only thing the PvE branch applies. */
    private final PveCombatPolicy pvePolicy = new PveCombatPolicy();
    private final Map<Integer, Integer> pveLastAttackTicks = new LinkedHashMap<>();
    private CombatPlan pveLastPlan;
    private CombatFacts pveLastFacts;
    /** C1a gates: off keeps the legacy linear parry path untouched. */
    private boolean projectileDefenseEnabled = true;
    private int projectileLatencyTicks = ProjectilePredictor.DEFAULT_LATENCY_TICKS;
    /** C1b gates: off keeps strafe/crit/hit-validation pre-C1b. */
    private boolean combatExecutionEnabled;
    /** C2 gates; every flag-off path is the pre-C2 behaviour. */
    private boolean autoTotemEnabled = true;
    private boolean autoArmorEnabled;
    private boolean autoGappleEnabled;
    private boolean autoPotionEnabled;
    private int autoTotemHealth = 10;
    private int autoGappleHealth = 12;
    private int autoPotionHealth = 8;
    private int autoArmorMinDurability = 15;
    private boolean shieldSmartEnabled = true;
    private boolean duelSprintResetEnabled;
    private boolean duelWTapEnabled;
    private boolean duelBlockHitEnabled;
    private boolean duelRotationEnabled;
    private boolean latencyCompensationEnabled;
    /** C2 inventory plan state: at most one click plan at a time, two-tick gap. */
    private List<Integer> c2Clicks = List.of();
    private int c2ClickIndex;
    private int c2ClicksExecuted;
    private int c2LastClickTick = -10_000;
    private int c2LastTotemPlanTick = -10_000;
    private int c2LastArmorPlanTick = -10_000;
    private int c2ConsumableCooldownUntil;
    private String c2Action = "none";
    private String c2ActionError;
    private String c2ActionReason;
    private boolean shieldDisabled;
    private boolean previousShieldDisabled;
    private int ownShieldBreaks;
    /** Private E1 item-use primitive sharing the session's CombatUseLock. */
    private final UseItemController combatConsumable;
    private final CombatStrafe combatStrafe = new CombatStrafe();
    /** Tick on which the current crit jump was requested; -1 when inactive. */
    private int critJumpStartedTick = -1;
    private int critJumpTargetId = -1;
    /** True when a second grounded jump was attempted (blocked-jump stall). */
    private boolean critJumpRetried;
    /**
     * C3: last tick a crit jump was requested. Before C1b the latch does not
     * exist, so a body that reports grounded forever would re-request a jump
     * every tick and never swing. One request is enough; the next grounded
     * tick falls through to the normal attack.
     */
    private int lastCritJumpRequestTick = -1;
    /** Last pre-swing hit-validation token; package-private diagnostic only. */
    private String hitValidationReason;
    /**
     * P0 attack-gate diagnostic: {@code allow} or the first deny token
     * (TARGET/NAV/LOS/REACH/POST_HIT_SHIELD/CHARGE/AXE/SHIELD/RANGED/SWITCH/
     * CRIT/C1B). AIM is advisory and never denies. Package-private only.
     */
    private String attackGate = "idle";
    private String denyReason;
    /** Last recorded attack-gate token, for transition-only telemetry. */
    private String lastTelemetryAttackGate;
    /** Look suggestion sampled for telemetry; never a hit gate. */
    private boolean telemetryAimReady;
    /** Measured client cadence, so debug-sampling slowdown is visible. */
    private long lastTickAtMs = -1L;
    private int tickGapMs;
    private int measuredTps = 20;
    private CombatPlan.Action pveLastAction = CombatPlan.Action.MELEE;
    private int pveTicksTargetId = -1;
    private int pveTicksInTarget;
    /** True when the recorded target feet position belongs to the current entity. */
    private boolean combatNavTargetPositionValid;
    private int combatNavTargetPositionEntityId = -1;
    private double combatNavTargetFeetX;
    private double combatNavTargetFeetY;
    private double combatNavTargetFeetZ;
    /** Scan-time player pose used to turn every secondary eye-relative target into world feet. */
    private double combatNavScanPlayerX;
    private double combatNavScanPlayerY;
    private double combatNavScanPlayerZ;
    private double combatNavScanEyeHeight = CombatBody.DEFAULT_EYE_HEIGHT;
    private int pveRangedNoProgressTicks;
    private int pveRangedGiveUpUntilTick;
    private int pveCommitUntilTick;
    private double pveLastDamageDealt;
    private int pveLastKills;
    private boolean pveWeaponChangedThisTick;
    private boolean pveAttackedThisTick;
    private boolean pveJumpApplied;
    private boolean pveEvading;
    /** True when a parry must wait one tick after releasing the bow. */
    private boolean pvePendingShieldRaise;
    /** M3c melee attack cadence; only consulted when combat_navigator=true. */
    private final AttackScheduler attackScheduler = new AttackScheduler();
    /** Package-private M3c diagnostics; not part of the status/JSON contract. */
    private String attackScheduleState = AttackScheduler.STATE_DISABLED;
    private String targetGuardState = AttackScheduler.STATE_DISABLED;
    private String targetGuardDetail;
    /** True when the last guard result would clear the nav route. */
    private boolean targetGuardRouteCleared;

    /**
     * Package-private per-tick combat decision snapshot used by deterministic
     * fake-world diagnosis tests. It never leaves L2 and is not part of the
     * status/JSON contract.
     */
    record TickFacts(
            int tick,
            String state,
            double distance,
            boolean inReach,
            boolean hasLos,
            boolean charged,
            boolean aimReady,
            boolean attackWindow,
            boolean canAttack,
            boolean jumpRequested,
            boolean switchedWeapon,
            boolean blocking,
            boolean usingShield,
            boolean shieldReady,
            boolean playerPaused,
            boolean otherCreeperDanger,
            CombatCreeperPolicy.Decision creeper,
            CombatMovement.Output movement,
            CombatFormation.Output formation,
            CombatPositioning.Output positioning,
            CombatCreeperPolicy.State creeperState,
            CombatFormation.Order lineOrder,
            CombatFormation.Decision formationDecision,
            String targetType,
            int targetEntityId,
            CombatPvpPolicy.Style style,
            int weaponSlot,
            int selectedSlot,
            boolean usingItem,
            String useItemId,
            double nearestHostileDistance,
            String nearestHostileType,
            int attacks,
            CombatPlan plan,
            /** Sampled vanilla attack strength for the item in hand. */
            float attackStrength,
            /** AXE is the selected tool this tick (hold or fresh entry). */
            boolean axeEligible,
            /** Projected/current axe charge used by the entry gate. */
            float axeCharge,
            /** Ticks in the current AXE episode; 0 outside one. */
            int axeHoldTicks,
            /** Hotbar slot of the last issued swing; -1 before the first. */
            int lastAttackSlot,
            /** Why the most recent style switch happened (axe tokens included). */
            String styleSwitchReason,
            /** Last explicit AXE exit token. */
            String axeExitReason,
            /** P0 attack gate token for this tick. */
            String attackGate,
            /** P0 deny token when the gate did not allow the swing. */
            String denyReason,
            /** Measured client tick rate and gap (debug-sampling visible). */
            int tps,
            int tickGapMs) {}

    CombatController(CombatBody body, LongSupplier clock) {
        this(body, clock, CombatDiagnostics.NONE, CombatStyleTelemetry.NONE);
    }

    CombatController(CombatBody body, LongSupplier clock, CombatDiagnostics diagnostics) {
        this(body, clock, diagnostics, CombatStyleTelemetry.NONE);
    }

    CombatController(
            CombatBody body,
            LongSupplier clock,
            CombatDiagnostics diagnostics,
            CombatStyleTelemetry styleTelemetry) {
        this(body, clock, diagnostics, styleTelemetry, new CombatUseLock());
    }

    CombatController(
            CombatBody body,
            LongSupplier clock,
            CombatDiagnostics diagnostics,
            CombatStyleTelemetry styleTelemetry,
            CombatUseLock useLock) {
        this(body, clock, diagnostics, styleTelemetry, useLock, null);
    }

    /** Test/diagnostic wiring for the M3b combat navigator. */
    CombatController(CombatBody body, LongSupplier clock, CombatNavService combatNav) {
        this(body, clock, CombatDiagnostics.NONE, CombatStyleTelemetry.NONE,
                new CombatUseLock(), combatNav);
    }

    CombatController(
            CombatBody body,
            LongSupplier clock,
            CombatDiagnostics diagnostics,
            CombatStyleTelemetry styleTelemetry,
            CombatUseLock useLock,
            CombatNavService combatNav) {
        this.body = body;
        this.clock = clock;
        this.diagnostics = diagnostics == null ? CombatDiagnostics.NONE : diagnostics;
        this.styleTelemetry = styleTelemetry == null ? CombatStyleTelemetry.NONE : styleTelemetry;
        this.useLock = useLock == null ? new CombatUseLock() : useLock;
        this.combatNav = combatNav;
        this.combatConsumable = new UseItemController(body, clock, this.useLock);
    }

    /** Package-private diagnostic seam for the shared right-click owner. */
    CombatUseLock useLock() {
        return useLock;
    }

    /** M3b diagnostic: true while this session may plan combat navigation. */
    boolean combatNavigatorEnabled() {
        synchronized (lock) {
            return combatNav != null && combatNav.enabled();
        }
    }

    /** M3b diagnostic: {@code chase}/{@code retreat} while navigator-owned. */
    String combatNavMode() {
        synchronized (lock) {
            CombatNavMode mode = combatNav == null ? null : combatNav.mode();
            if (mode == null) {
                return null;
            }
            return switch (mode) {
                case CHASE -> "chase";
                case RETREAT -> "retreat";
                case KITE -> "kite";
                case HOLD -> "hold";
            };
        }
    }

    /** M3b diagnostic: off/idle/pending/active/ready/no_path/timeout. */
    String combatNavPathState() {
        synchronized (lock) {
            return combatNav == null ? CombatNavService.STATE_OFF : combatNav.pathState();
        }
    }

    /** M3b diagnostic: flag read at this session's start. */
    boolean combatNavigatorConfigured() {
        synchronized (lock) {
            return combatNav != null && combatNav.configured();
        }
    }

    /** M3c diagnostic: scheduler state; disabled unless combat_navigator=true. */
    String attackScheduleState() {
        synchronized (lock) {
            return attackScheduleState;
        }
    }

    /** M3c diagnostic: remaining weapon cooldown ticks for the current tick. */
    int attackScheduleCooldown() {
        synchronized (lock) {
            return attackScheduler.cooldownRemaining(tickCounter);
        }
    }

    /** M3c diagnostic: target guard result; disabled when nav is off. */
    String targetGuardState() {
        synchronized (lock) {
            return targetGuardState;
        }
    }

    /** M3c diagnostic: stable guard detail token, or {@code null}. */
    String targetGuardDetail() {
        synchronized (lock) {
            return targetGuardDetail;
        }
    }

    /**
     * M3c diagnostic: true when the last guard result was target_lost or
     * target_changed, i.e. the route-clear decision. {@code out_of_reach}
     * deliberately leaves this false so CHASE can close the gap.
     */
    boolean targetGuardRouteCleared() {
        synchronized (lock) {
            return targetGuardRouteCleared;
        }
    }

    /**
     * M3c diagnostic: true when the attack scheduler/guard path is active.
     * This is the execution flag, not the navigator flag: pathfinding may be
     * disabled independently without changing attack cadence or shield safety.
     */
    boolean attackSchedulingEnabled() {
        synchronized (lock) {
            return combatExecutionEnabled;
        }
    }

    /** C1b diagnostic: flag read at this session's start. */
    boolean combatExecutionEnabled() {
        synchronized (lock) {
            return combatExecutionEnabled;
        }
    }

    /** C1b diagnostic: current sticky strafe side (1 left, -1 right, 0 none). */
    int combatStrafeDirection() {
        synchronized (lock) {
            return strafeDirection;
        }
    }

    /**
     * C1b diagnostic: last pre-swing hit-validation token
     * ({@code ok}/{@code out_of_reach}/{@code no_los}/{@code target_moved}/
     * {@code height}), or {@code null} when no C1b validation ran yet.
     */
    String hitValidationReason() {
        synchronized (lock) {
            return hitValidationReason;
        }
    }

    /** P0 diagnostic: last attack gate token ({@code allow}/{@code idle}/deny). */
    String attackGate() {
        synchronized (lock) {
            return attackGate;
        }
    }

    /** P0 diagnostic: deny token for the last decision, null when allowed. */
    String denyReason() {
        synchronized (lock) {
            return denyReason;
        }
    }

    /** Measured client tps for the last completed tick (0..20). */
    int tps() {
        synchronized (lock) {
            return measuredTps;
        }
    }

    /** Measured milliseconds between the last two client ticks. */
    int tickGapMs() {
        synchronized (lock) {
            return tickGapMs;
        }
    }

    CombatStatus status() {
        return status;
    }

    boolean isActive() {
        synchronized (lock) {
            return active;
        }
    }

    /**
     * True while a combat-owned bow/crossbow draw or a ready ranged attack
     * window is live. Auto-eat must not release either: the live 13:45 duel
     * logged 19 {@code draw_cancel budget} events exactly 20 ticks apart, each
     * one cancelling the same full draw. A live draw is never an eating gap.
     */
    private boolean combatDrawWindowLocked() {
        if (rangedDrawInProgress || useLock.holds(CombatUseLock.Owner.RANGED)) {
            return true;
        }
        CombatBody.PlayerState player = currentPlayer;
        if (player != null
                && player.usingItem()
                && isRangedUseItem(player.useItemId())) {
            return true;
        }
        if (!spec.isDuel() || target == null || !target.alive()) {
            return false;
        }
        if (rangedCooldownTicks > 0) {
            // The post-shot cooldown is the explicit safe gap.
            return false;
        }
        // A duel RANGED window with real LOS inside the effective range is
        // an attack window even before the use edge. Eating through it starts
        // a 32-tick item use that blocks the next draw.
        return activeStyle == CombatPvpPolicy.Style.RANGED
                && target.hasLos()
                && target.distance() >= CombatPvpPolicy.RANGED_ENTER
                && target.distance() <= CombatPvpPolicy.RANGED_MAX_RANGE;
    }

    /**
     * True when auto-eating cannot conflict with the current fight: idle, no
     * live target, or inside the post-shot safe window with no incoming
     * projectile and enough distance. A live draw is always unsafe.
     */
    boolean safeToEat() {
        synchronized (lock) {
            if (!active) {
                return true;
            }
            if (combatDrawWindowLocked()) {
                autoEatDeferReason = "ranged_draw";
                return false;
            }
            // FIGHTING and RETREATING may both eat once the player is actually
            // out of danger. The benchmark retreats at low health and then
            // needs to eat; requiring a fully idle session stranded it.
            if (!CombatStatus.FIGHTING.equals(state)
                    && !CombatStatus.RETREATING.equals(state)) {
                return false;
            }
            if (projectileImpactTicksSafe() >= 0.0) {
                return false;
            }
            if (!lastDuelProjectiles.isEmpty()) {
                // The C1a predictor can see a real incoming arrow even when
                // the legacy linear estimate is -1; do not eat into it.
                return false;
            }
            // Only hostiles with a clear line of sight count: an explicitly
            // blocked/unreachable mob behind terrain is not an eating threat.
            if (nearestHostileLosDistance <= EAT_SAFE_HOSTILE_DISTANCE) {
                return false;
            }
            // PvE's hostile counters exclude players by design. A duel's whole
            // opponent is a player, so fold its distance/ranged facts in here
            // without changing the PvE counters.
            if (spec != null && spec.isDuel() && target != null && target.alive()) {
                if (target.hasLos() && target.distance() <= EAT_SAFE_HOSTILE_DISTANCE) {
                    return false;
                }
                if ((target.rangedWeapon() || target.drawingRanged())
                        && target.distance() <= RANGED_WEAPON_THREAT_DISTANCE) {
                    return false;
                }
            }
            // A held/drawn bow at medium range is an attack window even when
            // it is outside the melee 8-block radius.
            if (nearestRangedThreatDistance <= RANGED_WEAPON_THREAT_DISTANCE) {
                return false;
            }
            if (nearestCreeperDistance <= CREEPER_DANGER_DISTANCE
                    || (creeperSwelling
                            && nearestCreeperDistance <= CREEPER_SWELLING_DISTANCE)) {
                return false;
            }
            return true;
        }
    }

    /**
     * True when a combat-owned right click (shield, bow/crossbow draw or an
     * unrelated item use) is still active. Auto-eat uses this to defer instead
     * of hammering {@code EatController.start} with a 409 {@code item_use_busy}
     * every few ticks (the live 12:02:48/54/56 three-failure sequence).
     */
    boolean autoEatUseBusy() {
        synchronized (lock) {
            if (!active) {
                return false;
            }
            if (useLock.owner() != CombatUseLock.Owner.NONE) {
                return true;
            }
            if (usingShieldSafe()) {
                return true;
            }
            return currentPlayer != null
                    && (currentPlayer.usingItem() || currentPlayer.blocking());
        }
    }

    /** Short diagnostic token for the current right-click owner. */
    String autoEatUseOwner() {
        synchronized (lock) {
            CombatUseLock.Owner owner = useLock.owner();
            if (owner != CombatUseLock.Owner.NONE) {
                return owner.name().toLowerCase(java.util.Locale.ROOT);
            }
            if (usingShieldSafe()) {
                return "shield";
            }
            if (currentPlayer != null && currentPlayer.usingItem()) {
                return "item";
            }
            return "none";
        }
    }

    /**
     * Releases a combat right click only when {@link #safeToEat()} already says
     * the fight is safe. This is the "eat in the combat gap" edge: a shield
     * held by the crossbow guard does not have to starve auto-eat, but a shield
     * facing a live projectile/melee threat is never lowered. Returns false
     * when another owner (e.g. a non-food use) cannot be released yet.
     */
    boolean prepareForEat() {
        synchronized (lock) {
            if (!active || !safeToEat()) {
                return false;
            }
            if (combatDrawWindowLocked()) {
                // Defense in depth: never release a live draw for a meal.
                autoEatDeferReason = "ranged_draw";
                return false;
            }
            if (useLock.holds(CombatUseLock.Owner.SHIELD)) {
                if (releaseShieldLocked()) {
                    shieldUseTicks = 0;
                    parryLatch = false;
                }
            }
            if (useLock.holds(CombatUseLock.Owner.RANGED)) {
                CombatBody.PlayerState player = currentPlayer;
                if (player == null) {
                    try {
                        player = body.playerState();
                    } catch (Throwable ignored) {
                        player = null;
                    }
                }
                cancelRangedUseLocked(player, CombatStyleTelemetry.Reason.BUDGET);
                switchToMeleeWeaponLocked(CombatStyleTelemetry.Reason.BUDGET);
                setStyleLocked(CombatPvpPolicy.Style.MELEE, CombatStyleTelemetry.Reason.BUDGET);
                // A released draw is a style episode, not a one-tick state:
                // latch melee for the same 40-tick hand-back window so the
                // next 20-tick auto-eat attempt cannot re-enter RANGED and
                // cancel another fresh draw.
                drawBlockedFallbackUntil = Math.max(
                        drawBlockedFallbackUntil,
                        tickCounter + DRAW_BLOCKED_FALLBACK_COOLDOWN_TICKS);
                drawCancelReason = "auto_eat";
                autoEatDeferReason = "draw_cancelled_latch";
            }
            CombatUseLock.Owner owner = useLock.owner();
            return owner == CombatUseLock.Owner.NONE || owner == CombatUseLock.Owner.EAT;
        }
    }

    /** Package-private diagnostics: consecutive blocked duel draw attempts. */
    int drawBlockedCount() {
        synchronized (lock) {
            return drawBlockedCount;
        }
    }

    /** Package-private diagnostics: why the draw was abandoned, or null. */
    String drawFallbackReason() {
        synchronized (lock) {
            return drawFallbackReason;
        }
    }

    /**
     * C3 package-private diagnostics: last explicit draw cancel token
     * ({@code shield}/{@code budget}/{@code close_guard}/...), or {@code null}
     * when no live draw was cancelled this session.
     */
    String drawCancelReason() {
        synchronized (lock) {
            return drawCancelReason;
        }
    }

    /**
     * C3 package-private diagnostics: why auto-eat deferred
     * ({@code ranged_draw}/{@code draw_cancelled_latch}), or {@code null}.
     */
    String autoEatDefer() {
        synchronized (lock) {
            return autoEatDeferReason;
        }
    }

    /**
     * C3 package-private diagnostics: last AXE latch token
     * ({@code out_of_reach}/{@code axe_no_hit}/...), or {@code null}.
     */
    String axeLatchReason() {
        synchronized (lock) {
            return axeLatchReason;
        }
    }

    /** Package-private diagnostics: last duel C1a projectile decision. */
    ProjectileDefense.Decision lastDuelProjectileDecision() {
        synchronized (lock) {
            return lastDuelProjectileDecision;
        }
    }

    /** Package-private diagnostics: predicted duel projectiles this tick. */
    List<ProjectilePredictor.Prediction> lastDuelProjectiles() {
        synchronized (lock) {
            return lastDuelProjectiles;
        }
    }

    /** Package-private diagnostics: axe fallback token from the last rollback. */
    String axeFallbackReason() {
        synchronized (lock) {
            return axeFallbackReason;
        }
    }

    /** C3 package-private diagnostic: last combat navigator/follower reason. */
    String combatNavReason() {
        synchronized (lock) {
            return combatNav == null ? CombatNavService.STATE_OFF : combatNav.reason();
        }
    }

    /** Package-private diagnostics: AXE is the wanted tool this tick. */
    boolean axeEligible() {
        synchronized (lock) {
            return axeEligibleThisTick;
        }
    }

    /** Package-private diagnostics: current/projected axe charge. */
    float axeCharge() {
        synchronized (lock) {
            return axeProjectedStrength;
        }
    }

    /** Package-private diagnostics: ticks in the current AXE hold. */
    int axeHoldTicks() {
        synchronized (lock) {
            return axeHoldTicks;
        }
    }

    /** Package-private diagnostics: last explicit AXE exit token, or null. */
    String axeExitReason() {
        synchronized (lock) {
            return axeExitReason;
        }
    }

    /** Package-private diagnostics: reason of the most recent style switch. */
    String styleSwitchReason() {
        synchronized (lock) {
            return styleSwitchReason;
        }
    }

    /** Package-private diagnostics: hotbar slot used by the last swing. */
    int lastAttackSlot() {
        synchronized (lock) {
            return lastAttackSlot;
        }
    }

    UUID revengeTargetUuid() {
        return revengeTargetUuid;
    }

    void restoreRevenge(UUID uuid) {
        revengeTargetUuid = uuid;
    }

    void clearRevenge() {
        revengeTargetUuid = null;
    }

    /** Internal one-shot kill UUID for the idle aggro watcher; never status. */
    UUID consumeLastKilledUuid() {
        synchronized (lock) {
            UUID killed = lastKilledUuid;
            lastKilledUuid = null;
            return killed;
        }
    }

    /** Package-private diagnostic seam; not exposed through status/JSON. */
    List<CombatThreat> lastThreats() {
        synchronized (lock) {
            return lastThreats;
        }
    }

    /** Package-private diagnostic seam; not exposed through status/JSON. */
    List<CombatIntent> lastIntents() {
        synchronized (lock) {
            return lastIntents;
        }
    }

    /** Package-private multi-target diagnostic; execution still uses target. */
    List<CombatThreat> lastAggregatedThreats() {
        synchronized (lock) {
            return lastAggregatedThreats;
        }
    }

    /** Package-private multi-target diagnostic; execution still uses target. */
    CombatTargetSelector.Selection lastSelection() {
        synchronized (lock) {
            return lastSelection;
        }
    }

    /** Package-private per-tick decision trace; null before the first fight tick. */
    TickFacts tickFacts() {
        synchronized (lock) {
            return lastTickFacts;
        }
    }

    /** Package-private PvE facts diagnostic; null before the first fight tick. */
    CombatFacts pveFacts() {
        synchronized (lock) {
            return pveLastFacts;
        }
    }

    /** Package-private PvE plan diagnostic; null before the first fight tick. */
    CombatPlan pvePlan() {
        synchronized (lock) {
            return pveLastPlan;
        }
    }

    CombatStatus start(CombatSpec request, CombatConfig config) throws ClientException {
        return start(request, config, null);
    }

    CombatStatus start(CombatSpec request, CombatConfig config, String correlationId)
            throws ClientException {
        if (request == null) {
            throw new ClientException(400, "invalid_fields", "A combat request is required");
        }
        synchronized (lock) {
            if (active) {
                throw new ClientException(409, "attack_busy", "A combat session is already active");
            }
            if (config == null || !config.enabled()) {
                recordRejectedLocked(request, "combat_disabled", "combat_disabled");
                throw new ClientException(403, "combat_disabled", "Combat is disabled in combat.json");
            }
            if (request.targetProfile().isTestProfile() && !config.allowTestTargets()) {
                recordRejectedLocked(request, "test_profile_not_allowed", "test_profile_not_allowed");
                throw new ClientException(
                        403,
                        "test_profile_not_allowed",
                        "Test target profiles require allow_test_targets in combat.json");
            }
            Set<UUID> requestedAllowlist = Set.copyOf(config.duelAllowlist());
            // UUID duels can be rejected before touching the world; name
            // duels must resolve the live player first (offline = invalid).
            if (request.isDuel()
                    && !request.ownerAuthorized()
                    && !request.revenge()
                    && request.opponent() != null
                    && (requestedAllowlist.isEmpty()
                            || !requestedAllowlist.contains(request.opponent()))) {
                recordRejectedLocked(request, "duel_not_allowed", "duel_not_allowed");
                throw new ClientException(
                        403, "duel_not_allowed", "The opponent is not in the duel allowlist");
            }
            CombatBody.PlayerState player;
            try {
                player = body.playerState();
            } catch (Throwable throwable) {
                recordRejectedLocked(request, "player_not_ready", "player_not_ready");
                throw new ClientException(
                        409, "player_not_ready", "Connect and wait for the real LocalPlayer first");
            }
            if (player.dead()) {
                recordRejectedLocked(request, "dead", "dead");
                throw new ClientException(409, "dead", "The player is dead");
            }
            if (player.spectator()) {
                recordRejectedLocked(request, "player_not_ready", "player_not_ready");
                throw new ClientException(409, "player_not_ready", "Combat requires a survival player");
            }
            String cancellation = body.cancellationReason();
            if ("screen_open".equals(cancellation)) {
                recordRejectedLocked(request, "screen_open", "screen_open");
                throw new ClientException(409, "screen_open", "Close the current screen before fighting");
            }
            if ("paused".equals(cancellation)) {
                recordRejectedLocked(request, "paused", "paused");
                throw new ClientException(409, "paused", "The game is paused");
            }
            if ("disconnected".equals(cancellation)) {
                recordRejectedLocked(request, "player_not_ready", "player_not_ready");
                throw new ClientException(409, "player_not_ready", "The client is not connected");
            }
            int requestedWeapon = -1;
            if (request.weaponItem() != null) {
                InventorySnapshot inventory;
                try {
                    inventory = body.inventory();
                } catch (ClientException exception) {
                    recordRejectedLocked(request, exception.code(), exception.code());
                    throw exception;
                } catch (Throwable throwable) {
                    recordRejectedLocked(request, "player_not_ready", "player_not_ready");
                    throw new ClientException(409, "player_not_ready", "The inventory is not readable");
                }
                requestedWeapon = hotbarSlot(inventory, request.weaponItem());
                if (requestedWeapon < 0) {
                    recordRejectedLocked(request, "weapon_unavailable", "weapon_unavailable");
                    throw new ClientException(
                            400,
                            "weapon_unavailable",
                            "The requested weapon item is not in hotbar slots 0-8");
                }
            }
            UUID resolvedOpponent = request.opponent();
            CombatSpec activeSpec = request;
            Set<UUID> effectiveAllowlist = requestedAllowlist;
            if (request.isDuel()) {
                if (player.creative()) {
                    recordRejectedLocked(request, "player_not_ready", "player_not_ready");
                    throw new ClientException(409, "player_not_ready", "Duel requires a survival player");
                }
                if (request.opponentName() != null
                        && player.playerName() != null
                        && player.playerName().equalsIgnoreCase(request.opponentName())) {
                    // Check the local name before touching the world, and do it
                    // regardless of owner authorization.
                    recordRejectedLocked(request, "invalid_opponent", "invalid_opponent");
                    throw new ClientException(400, "invalid_opponent", "Cannot duel yourself");
                }
                CombatTarget opponent;
                try {
                    opponent = request.opponentName() != null
                            ? body.playerTargetByName(request.opponentName())
                            : body.playerTarget(request.opponent());
                } catch (ClientException exception) {
                    throw exception;
                } catch (Throwable throwable) {
                    recordRejectedLocked(request, "player_not_ready", "player_not_ready");
                    throw new ClientException(409, "player_not_ready", "The opponent could not be inspected");
                }
                if (opponent == null || !opponent.player() || !opponent.alive()) {
                    recordRejectedLocked(request, "invalid_opponent", "invalid_opponent");
                    throw new ClientException(
                            400, "invalid_opponent", "The opponent is not alive in this world");
                }
                if (opponent.creative() || opponent.spectator()) {
                    recordRejectedLocked(request, "opponent_not_attackable", "opponent_not_attackable");
                    throw new ClientException(
                            400,
                            "opponent_not_attackable",
                            "The opponent must not be in creative or spectator mode");
                }
                UUID targetUuid = opponent.uuid();
                if (targetUuid == null) {
                    recordRejectedLocked(request, "invalid_opponent", "invalid_opponent");
                    throw new ClientException(400, "invalid_opponent", "The opponent has no identity");
                }
                if (player.uuid() != null && player.uuid().equals(targetUuid)) {
                    recordRejectedLocked(request, "invalid_opponent", "invalid_opponent");
                    throw new ClientException(400, "invalid_opponent", "Cannot duel yourself");
                }
                if (request.revenge()) {
                    // Local revenge is authorized only for the killer L2
                    // persisted from the death event. This is narrower than a
                    // blanket owner_authorized bypass and cannot be used to
                    // start an arbitrary duel.
                    if (this.revengeTargetUuid == null
                            || !targetUuid.equals(this.revengeTargetUuid)) {
                        recordRejectedLocked(
                                request,
                                "revenge_target_mismatch",
                                "revenge_target_mismatch");
                        throw new ClientException(
                                403,
                                "revenge_target_mismatch",
                                "The opponent is not the persisted revenge target");
                    }
                    Set<UUID> expanded = new HashSet<>(requestedAllowlist);
                    expanded.add(targetUuid);
                    effectiveAllowlist = Set.copyOf(expanded);
                } else if (!request.ownerAuthorized()) {
                    if (requestedAllowlist.isEmpty()
                            || !requestedAllowlist.contains(targetUuid)) {
                        recordRejectedLocked(request, "duel_not_allowed", "duel_not_allowed");
                        throw new ClientException(
                                403,
                                "duel_not_allowed",
                                "The opponent is not in the duel allowlist");
                    }
                } else {
                    Set<UUID> expanded = new HashSet<>(requestedAllowlist);
                    expanded.add(targetUuid);
                    effectiveAllowlist = Set.copyOf(expanded);
                }
                resolvedOpponent = targetUuid;
                if (this.revengeTargetUuid == null) {
                    this.revengeTargetUuid = resolvedOpponent;
                }
                if (request.opponentName() != null) {
                    activeSpec = new CombatSpec(
                            request.mode(),
                            request.durationMs(),
                            request.radius(),
                            request.retreatHealth(),
                            request.weapon(),
                            request.shield(),
                            resolvedOpponent,
                            request.targetProfile(),
                            request.weaponItem(),
                            null,
                            request.ownerAuthorized(),
                            request.style(),
                            request.loadout(),
                            request.outputMode(),
                            request.revenge());
                }
            }
            this.spec = activeSpec;
            this.allowlist = effectiveAllowlist;
            this.correlationId = correlationId;
            this.projectileDefenseEnabled = config.projectileDefense();
            this.projectileLatencyTicks = config.projectileLatencyTicks();
            this.combatExecutionEnabled = config.combatExecution();
            this.autoTotemEnabled = config.autoTotem();
            this.autoArmorEnabled = config.autoArmor();
            this.autoGappleEnabled = config.autoGapple();
            this.autoPotionEnabled = config.autoPotion();
            this.autoTotemHealth = config.autoTotemHealth();
            this.autoGappleHealth = config.autoGappleHealth();
            this.autoPotionHealth = config.autoPotionHealth();
            this.autoArmorMinDurability = config.autoArmorMinDurability();
            this.shieldSmartEnabled = config.shieldSmart();
            this.duelSprintResetEnabled = config.duelSprintReset();
            this.duelWTapEnabled = config.duelWTap();
            this.duelBlockHitEnabled = config.duelBlockHit();
            this.duelRotationEnabled = config.duelRotation();
            this.latencyCompensationEnabled = config.latencyCompensation();
            this.c2Clicks = List.of();
            this.c2ClickIndex = 0;
            this.c2ClicksExecuted = 0;
            this.c2LastClickTick = -10_000;
            this.c2LastTotemPlanTick = -10_000;
            this.c2LastArmorPlanTick = -10_000;
            this.c2ConsumableCooldownUntil = 0;
            this.c2Action = "none";
            this.c2ActionError = null;
            this.c2ActionReason = null;
            this.shieldDisabled = false;
            this.previousShieldDisabled = false;
            this.ownShieldBreaks = 0;
            this.combatConsumable.cancel("stop_requested");
            this.state = CombatStatus.STARTING;
            this.error = null;
            this.stopReason = null;
            this.worldAtStart = body.worldId();
            this.startedAtMs = clock.getAsLong();
            this.tickCounter = 0;
            this.startingTicks = 0;
            this.health = player.health();
            this.damageTaken = 0.0;
            this.kills = 0;
            this.targets = 0;
            this.scannedHostiles = List.of();
            this.target = null;
            this.targetEntityId = -1;
            this.targetType = null;
            this.shieldReady = false;
            this.shieldPlanDone = false;
            this.shieldError = null;
            this.shieldClicks = List.of();
            this.shieldClickIndex = 0;
            this.lastShieldClickTick = -1;
            this.shieldUseTicks = 0;
            this.lastAttackTick = -10_000;
            this.attackedCurrentTarget = false;
            this.weapon = null;
            this.hotbar = List.of();
            this.swordSlot = -1;
            this.axeSlot = -1;
            this.weaponSlot = -1;
            this.loadout = CombatLoadout.from(null, false);
            this.loadoutPlanned = false;
            this.activeStyle = CombatPvpPolicy.Style.MELEE;
            this.statusStyle = CombatSpec.STYLE_MELEE;
            this.styleTicks = 0;
            this.styleSwitches = 0;
            this.styleLockTargetId = -1;
            this.styleLockUntilTick = 0;
            this.lastProgressTick = 0;
            this.lastProgressDamageTaken = 0.0F;
            this.lastProgressDamageDealt = 0.0F;
            this.lastProgressKills = 0;
            this.lastProgressExplosions = 0;
            this.rangedShots = 0;
            this.arrowsUsed = 0;
            this.rangedDrawBudgetBlocked = false;
            this.rangedDistanceCreationActive = false;
            this.rangedDistanceCreateTicks = 0;
            this.rangedDistanceCreateBestDistance = 0.0;
            this.rangedDistanceGiveUpUntil = 0;
            this.rangedDrawInProgress = false;
            this.rangedDrawStartedThisTick = false;
            this.rangedDrawTargetId = -1;
            this.rangedCooldownTicks = 0;
            this.rangedQuickShotAimTicks = 0;
            this.rangedReleaseStopTicks = 0;
            this.holdMovementForShot = false;
            this.drawBlockedCount = 0;
            this.lastDrawBlockedTick = -10_000;
            this.drawBlockedFallbackUntil = 0;
            this.drawFallbackReason = null;
            this.drawCancelReason = null;
            this.autoEatDeferReason = null;
            this.duelCrossbowPreRaiseUntilTick = 0;
            this.duelCrossbowPreRaiseDecided = false;
            this.lastDuelProjectileDecision = ProjectileDefense.Decision.NONE;
            this.lastDuelProjectiles = List.of();
            this.damageDealt = 0.0;
            this.damageTargetId = -1;
            this.previousTargetHealth = 0.0F;
            this.axeHits = 0;
            this.shieldBreaks = 0;
            this.axeShieldBreakPending = false;
            this.axeShieldBreakDeadline = -1;
            this.axeEnteredTick = -1;
            this.axeEntryHits = 0;
            this.axeEntryBreaks = 0;
            this.axeEntryDamage = 0.0;
            this.lastAxeHitTick = -10_000;
            this.axeGiveUpUntil = 0;
            this.axeFallbackReason = null;
            this.axeLatchReason = null;
            this.axeEligibleThisTick = false;
            this.axeProjectedStrength = 0.0F;
            this.axeTicksUntilReady = 0;
            this.axeHoldTicks = 0;
            this.axeNoReasonTicks = 0;
            this.axeShieldBreakTicks = 0;
            this.axeFirstSwingHoldTicks = 0;
            this.axeExitReason = null;
            this.styleSwitchReason = null;
            this.lastAttackSlot = -1;
            this.movement = CombatMovement.Output.IDLE;
            this.positioning = CombatPositioning.Output.NONE;
            this.formationSecondary = null;
            this.otherCreeperTarget = null;
            this.lineMovement = CombatFormation.Output.NONE;
            this.lineOrder = CombatFormation.Order.FREE;
            this.formationMode = CombatFormation.Mode.NONE;
            this.formationDecision = CombatFormation.Decision.NONE;
            this.linePolicyActive = false;
            this.linePincered = false;
            this.creeperLineStartTick = -1;
            this.creeperLineSuspended = false;
            this.lastContainmentAttackTick = -10_000;
            this.lineTargetOrder = null;
            this.lineLastLegalOrder = null;
            this.lineEscapeSide = 0;
            this.formation = CombatFormation.Output.NONE;
            this.strafeDirection = 1;
            this.nextStrafeFlipTick = STRAFE_MIN_TICKS;
            this.combatStrafe.reset();
            this.critJumpStartedTick = -1;
            this.critJumpTargetId = -1;
            this.critJumpRetried = false;
            this.hitValidationReason = null;
            this.attackGate = "idle";
            this.denyReason = null;
            this.lastTelemetryAttackGate = null;
            this.telemetryAimReady = false;
            this.lastTickAtMs = -1L;
            this.tickGapMs = 0;
            this.measuredTps = 20;
            this.lastScanTick = -2;
            this.duelTargetLostTick = -1;
            this.retreatTicks = 0;
            this.retreatStuckTicks = 0;
            this.playerPaused = false;
            this.thirdPartyNearby = false;
            this.nearestCreeperDistance = Double.POSITIVE_INFINITY;
            this.creeperSwelling = false;
            this.creeperState = CombatCreeperPolicy.State.initial();
            this.playerBlocking = player.blocking();
            this.previousHurtTime = player.hurtTime();
            this.attacks = 0;
            this.attacksReceived = 0;
            this.hitsTaken = 0;
            this.blockedHits = 0;
            this.safeWindowTicks = 0;
            this.previousTargetDrawing = false;
            this.previousTargetSwinging = false;
            this.rangedSafeUntilTick = 0;
            this.lastThreats = List.of();
            this.lastIntents = List.of();
            this.lastAggregatedThreats = List.of();
            this.lastSelection = CombatTargetSelector.Selection.empty();
            this.parryLatch = false;
            this.parryLatchTicks = 0;
            this.parryBlockedHitsAtLatch = 0;
            this.meleeShieldHoldTicks = 0;
            this.meleeShieldCooldownUntil = 0;
            this.shieldTicks = 0;
            this.shieldGuards = 0;
            this.nearestHostileDistance = Double.POSITIVE_INFINITY;
            this.nearestHostileLosDistance = Double.POSITIVE_INFINITY;
            this.nearestRangedThreatDistance = Double.POSITIVE_INFINITY;
            this.creeperExplosions = 0;
            this.explosionHits = 0;
            this.explosionsWithShield = 0;
            this.healthBeforeTick = player.health();
            this.healthAtTickStart = player.health();
            this.pendingExplosionTicks = 0;
            this.pendingExplosionHitCounted = false;
            this.pendingExplosionHealth = player.health();
            this.creeperSnapshots.clear();
            this.killsByType.clear();
            this.lastKillMs = null;
            this.targetAcquiredAtMs = -1;
            this.requestedWeaponSlot = requestedWeapon;
            this.lastTickFacts = null;
            this.pveLastAttackTicks.clear();
            this.pveLastPlan = null;
            this.pveLastFacts = null;
            this.pveLastAction = CombatPlan.Action.MELEE;
            this.pveTicksTargetId = -1;
            this.pveTicksInTarget = 0;
            this.combatNavTargetPositionValid = false;
            this.combatNavTargetPositionEntityId = -1;
            this.pveRangedNoProgressTicks = 0;
            this.pveRangedGiveUpUntilTick = 0;
            this.pveCommitUntilTick = 0;
            this.pveLastDamageDealt = 0.0;
            this.pveLastKills = 0;
            this.pveWeaponChangedThisTick = false;
            this.pveAttackedThisTick = false;
            this.pveEvading = false;
            this.pvePendingShieldRaise = false;
            this.critJumpStartedTick = -1;
            this.critJumpTargetId = -1;
            this.critJumpRetried = false;
            this.lastCritJumpRequestTick = -1;
            this.attackScheduler.reset();
            this.attackScheduleState = AttackScheduler.STATE_DISABLED;
            this.targetGuardState = AttackScheduler.STATE_DISABLED;
            this.targetGuardDetail = null;
            this.targetGuardRouteCleared = false;
            if (combatNav != null) {
                // C3: duels now use the same M3c navigator under the owner's
                // combat_navigator flag. The controller keeps arena/leash/
                // allowlist ownership and only passes its validated target.
                combatNav.begin(!spec.isDuel(), spec.isDuel());
            }
            if (attackSchedulingEnabled()) {
                this.attackScheduleState = AttackScheduler.STATE_IDLE;
                this.targetGuardState = AttackScheduler.STATE_IDLE;
            }
            this.active = true;
            this.attached = false;
            this.duelSource = correlationId != null
                            && correlationId.startsWith("auto_retaliate")
                    ? "auto_retaliate"
                    : "api";
            this.status = new CombatStatus(
                    CombatStatus.STARTING,
                    request.mode(),
                    null,
                    0,
                    0,
                    0.0,
                    player.health(),
                    false,
                    null,
                    null,
                    null,
                    request.targetProfile().id(),
                    CombatStats.empty(),
                    request.style(),
                    request.resolvedOutputMode().id(),
                    false,
                    duelSource);
            notifyDiagnosticsLocked();
            return status;
        }
    }

    /**
     * Attaches an API request to an already-running duel for the same
     * opponent instead of returning 409 attack_busy. L1 local revenge uses this
     * to observe/own the deadline of a duel that L2 auto-retaliation already
     * started; no second session and no second input owner is created.
     *
     * @return the existing status when the active duel is for the same
     *     opponent, otherwise {@code null}
     */
    CombatStatus attachToDuel(CombatSpec request) {
        synchronized (lock) {
            if (!active || request == null || spec == null
                    || !spec.isDuel() || !request.isDuel() || !request.revenge()) {
                return null;
            }
            UUID requested = request.opponent();
            UUID activeOpponent = spec.opponent();
            if (requested == null || activeOpponent == null
                    || !requested.equals(activeOpponent)
                    || revengeTargetUuid == null
                    || !requested.equals(revengeTargetUuid)) {
                return null;
            }
            attached = true;
            duelSource = "api";
            updateStatusLocked(false);
            return status;
        }
    }

    CombatStatus stop() {
        return stop("owner_stop");
    }

    CombatStatus stop(String reason) {
        return stop(reason, null);
    }

    CombatStatus stop(String reason, String correlationId) {
        synchronized (lock) {
            if (correlationId != null) {
                this.correlationId = correlationId;
            }
            String normalized = reason == null || reason.isBlank() ? "owner_stop" : reason;
            if (active) {
                cancelLocked(normalized);
            } else {
                state = CombatStatus.CANCELLED;
                stopReason = normalized;
                error = null;
                targets = 0;
                active = false;
                clearInputAndShieldLocked();
            }
            updateStatusLocked(true);
            return status;
        }
    }

    /** ClientPlayerNetworkEvent.Clone: drop the session and all owned input. */
    CombatStatus onClone() {
        return cancelIfActive("world_changed");
    }

    /**
     * Lifecycle cleanup (login/logout/world switch/stop/disconnect). Unlike
     * {@link #stop(String)}, this is a no-op when no session is active so a
     * normal join does not replace the neutral {@code idle} status with a
     * fabricated {@code cancelled} one.
     */
    CombatStatus cancelIfActive(String reason) {
        synchronized (lock) {
            if (!active) {
                return status;
            }
            cancelLocked(reason);
            updateStatusLocked(true);
            return status;
        }
    }

    /** Re-applies the last combat movement after KeyboardInput has run. */
    void onMovementInput() {
        synchronized (lock) {
            if (!active) {
                return;
            }
            try {
                CombatMovement.Output output = movement == null ? CombatMovement.Output.IDLE : movement;
                body.applyInput(output.forward(), output.left(), output.jump(), output.sprint());
            } catch (Throwable ignored) {
                // Movement writes are best-effort; the next tick retries.
            }
        }
    }

    void onClientTick() {
        synchronized (lock) {
            if (!active) {
                return;
            }
            tickCounter++;
            long tickNowMs = clock.getAsLong();
            if (lastTickAtMs >= 0) {
                long rawGap = tickNowMs - lastTickAtMs;
                tickGapMs = rawGap <= 0 ? 0 : (int) Math.min(Integer.MAX_VALUE, rawGap);
                measuredTps = tickGapMs <= 0
                        ? 20
                        : (int) Math.max(0, Math.min(20, Math.round(1000.0 / tickGapMs)));
            }
            lastTickAtMs = tickNowMs;
            try {
                CombatBody.PlayerState player = body.playerState();
                healthBeforeTick = health;
                healthAtTickStart = player.health();
                playerBlocking = player.blocking();
                reconcileUseLockLocked(player);
                try {
                    shieldDisabled = body.shieldDisabled();
                } catch (Throwable ignored) {
                    shieldDisabled = false;
                }
                if (shieldDisabled && !previousShieldDisabled) {
                    ownShieldBreaks++;
                }
                previousShieldDisabled = shieldDisabled;
                if (playerBlocking) {
                    shieldTicks++;
                }
                if (previousHurtTime == 0 && player.hurtTime() > 0) {
                    hitsTaken++;
                    if (playerBlocking) {
                        blockedHits++;
                    }
                }
                previousHurtTime = player.hurtTime();
                observeHealthLocked(player.health());
                if (damageTaken > lastProgressDamageTaken
                        || damageDealt > lastProgressDamageDealt
                        || kills > lastProgressKills
                        || creeperExplosions > lastProgressExplosions) {
                    lastProgressTick = tickCounter;
                    lastProgressDamageTaken = damageTaken;
                    lastProgressDamageDealt = damageDealt;
                    lastProgressKills = kills;
                    lastProgressExplosions = creeperExplosions;
                }
                if (player.dead()) {
                    // The explosion may have removed the creeper in the same
                    // tick that killed us, before the normal scan/death path.
                    // Register it first so telemetry is not a silent 0.
                    registerFatalCreeperExplosionsLocked();
                    finishFailedLocked("player_dead", "player_dead");
                    updateStatusLocked(true);
                    return;
                }
                if (spec.durationMs() > 0
                        && clock.getAsLong() - startedAtMs >= spec.durationMs()) {
                    finishDoneLocked("duration");
                    updateStatusLocked(true);
                    return;
                }
                String cancellation = body.cancellationReason();
                if (cancellation != null) {
                    if ("dead".equals(cancellation)) {
                        finishFailedLocked("player_dead", "player_dead");
                    } else {
                        cancelLocked(sanitizeCancellation(cancellation));
                    }
                    updateStatusLocked(true);
                    return;
                }
                String world = body.worldId();
                if (worldAtStart != null && world != null && !worldAtStart.equals(world)) {
                    cancelLocked("world_changed");
                    updateStatusLocked(true);
                    return;
                }
                if (player.mainHandItem() != null && !player.mainHandItem().isBlank()) {
                    weapon = "minecraft:air".equals(player.mainHandItem()) ? null : player.mainHandItem();
                }
                if (state == CombatStatus.FIGHTING
                        && tickCounter - lastProgressTick >= AUTO_PVE_STALL_TICKS) {
                    finishDoneLocked(spec.isDuel() ? "duel_stalled" : "auto_pve_stalled");
                    updateStatusLocked(true);
                    return;
                }
                if (pendingExplosionTicks > 0) {
                    samplePendingExplosionDamageLocked(player);
                    pendingExplosionTicks--;
                    if (target == null) {
                        if (pendingExplosionTicks <= 0) {
                            finishDoneLocked("no_targets");
                        }
                        updateStatusLocked(true);
                        return;
                    }
                }
                switch (state) {
                    case CombatStatus.STARTING -> startingTickLocked(player);
                    case CombatStatus.FIGHTING -> fightingTickLocked(player);
                    case CombatStatus.RETREATING ->
                            // PvE low-health retreat is a policy plan; the
                            // regular policy tick owns movement and progress.
                            // Duel never enters RETREATING.
                            fightingTickLocked(player);
                    default -> {
                        // Terminal state with active still set; defensive close.
                        finishFailedLocked("combat_failed", "combat_failed");
                    }
                }
                if (active) {
                    combatUpkeepLocked(player);
                }
                updateStatusLocked(!active);
            } catch (ClientException exception) {
                finishFailedLocked(exception.code(), exception.code());
                updateStatusLocked(true);
            } catch (Throwable throwable) {
                finishFailedLocked("combat_failed", "combat_failed");
                updateStatusLocked(true);
            }
        }
    }

    private void startingTickLocked(CombatBody.PlayerState player) {
        startingTicks++;
        if (!loadoutPlanned) {
            planLoadoutLocked();
        }
        if (!shieldPlanDone && spec.shield()) {
            executeShieldClicksLocked();
        }
        if (startingTicks >= STARTING_MAX_TICKS && !shieldPlanDone) {
            shieldPlanDone = true;
            shieldReady = false;
            shieldError = "shield_timeout";
            returnShieldCursorLocked();
        }
        if (loadoutPlanned && shieldPlanDone) {
            enterFightingLocked();
            movement = CombatMovement.Output.IDLE;
            try {
                body.applyInput(0.0F, 0.0F, false, false);
            } catch (Throwable ignored) {
                // Best-effort input reset.
            }
        }
    }

    private void planLoadoutLocked() {
        loadoutPlanned = true;
        InventorySnapshot inventory;
        try {
            inventory = body.inventory();
        } catch (Throwable throwable) {
            shieldPlanDone = true;
            shieldError = "inventory_unavailable";
            return;
        }
        loadout = CombatLoadout.from(
                inventory, shieldReady, spec == null ? CombatSpec.LOADOUT_AUTO : spec.loadout());
        String loadoutMode = loadout.loadout;
        // Only categories allowed by the explicit test loadout enter the
        // controller's hotbar snapshot. This also removes axe shield-break
        // availability for loadout=sword and ranged availability for
        // loadout=melee.
        List<HotbarWeapon> weapons = new ArrayList<>();
        if (loadout.hasSword()) {
            weapons.add(new HotbarWeapon(
                    loadout.sword.slot(), loadout.sword.id(), loadout.sword.rank(), false));
        }
        if (loadout.hasAxe()) {
            weapons.add(new HotbarWeapon(
                    loadout.axe.slot(), loadout.axe.id(), loadout.axe.rank(), true));
        }
        weapons.sort(Comparator.comparingInt(HotbarWeapon::slot));
        hotbar = List.copyOf(weapons);
        swordSlot = bestWeaponSlot(weapons, false, "auto");
        axeSlot = bestWeaponSlot(weapons, true, "auto");
        weaponSlot = inventory.selectedSlot();
        String currentId = inventory.slot(inventory.selectedSlot()).isEmpty()
                ? null
                : inventory.slot(inventory.selectedSlot()).id();
        boolean explicitWeapon = spec != null
                && spec.weaponItem() != null
                && loadoutAllowsItem(loadoutMode, spec.weaponItem());
        if (explicitWeapon) {
            // An explicit weapon item always wins over the weapon category,
            // but only when the active test loadout allows that item category.
            // The fallback slot is the one validated at start; if the stack
            // moved we look it up again in the fresh hotbar snapshot.
            int requested = hotbarSlot(inventory, spec.weaponItem());
            if (requested < 0) {
                requested = requestedWeaponSlot;
            }
            if (requested >= 0) {
                if (requested != inventory.selectedSlot()) {
                    try {
                        body.selectHotbar(requested);
                    } catch (Throwable ignored) {
                        // Keep the current hotbar slot; the attack still works.
                    }
                }
                weaponSlot = requested;
                InventorySlot selectedSlot = inventory.slot(requested);
                currentId = selectedSlot == null || selectedSlot.isEmpty()
                        ? spec.weaponItem()
                        : selectedSlot.id();
            }
        } else {
            String preference =
                    selectionPreference(loadoutMode, spec == null ? "auto" : spec.weapon());
            if (!currentAllowedByLoadout(loadoutMode, currentId, preference)) {
                int selected = selectSlotForLoadout(loadoutMode, preference, weapons);
                if (selected >= 0) {
                    if (selected != inventory.selectedSlot()) {
                        try {
                            body.selectHotbar(selected);
                        } catch (Throwable ignored) {
                            // Retried before the next attack by the guard.
                        }
                    }
                    weaponSlot = selected;
                    InventorySlot selectedSlot = inventory.slot(selected);
                    currentId = selectedSlot == null || selectedSlot.isEmpty()
                            ? null
                            : selectedSlot.id();
                } else {
                    // No allowed melee/empty slot: never keep a food/other
                    // current slot as the attack slot.
                    weaponSlot = -1;
                    currentId = null;
                }
            }
        }
        weapon = currentId;
        if (!spec.shield()) {
            shieldPlanDone = true;
            shieldReady = false;
            return;
        }
        CombatOffhandPlanner.Plan plan;
        try {
            plan = CombatOffhandPlanner.plan(inventory);
        } catch (Throwable throwable) {
            shieldPlanDone = true;
            shieldError = "shield_plan_failed";
            return;
        }
        if (plan.shieldReady()) {
            shieldPlanDone = true;
            shieldReady = true;
        } else if (plan.error() != null) {
            shieldPlanDone = true;
            shieldReady = false;
            shieldError = plan.error();
        } else {
            shieldClicks = plan.clicks();
            shieldClickIndex = 0;
            shieldPlanDone = false;
            shieldReady = false;
        }
    }

    private void executeShieldClicksLocked() {
        if (shieldClicks.isEmpty()) {
            shieldPlanDone = true;
            return;
        }
        if (shieldClickIndex >= shieldClicks.size()) {
            finishShieldPlanLocked();
            return;
        }
        if (lastShieldClickTick >= 0
                && tickCounter - lastShieldClickTick < SHIELD_CLICK_INTERVAL_TICKS) {
            return;
        }
        try {
            body.clickMenuSlot(shieldClicks.get(shieldClickIndex));
            lastShieldClickTick = tickCounter;
            shieldClickIndex++;
        } catch (ClientException exception) {
            shieldPlanDone = true;
            shieldReady = false;
            shieldError = exception.code();
            returnShieldCursorLocked();
            shieldClicks = List.of();
            return;
        } catch (Throwable throwable) {
            shieldPlanDone = true;
            shieldReady = false;
            shieldError = "shield_plan_failed";
            returnShieldCursorLocked();
            shieldClicks = List.of();
            return;
        }
        if (shieldClickIndex >= shieldClicks.size()) {
            finishShieldPlanLocked();
        }
    }

    /**
     * A completed plan is only "ready" when the offhand really holds a shield
     * AND the cursor is empty. A three-click swap temporarily carries the old
     * offhand item; reporting ready early would strand it on the cursor.
     */
    private void finishShieldPlanLocked() {
        shieldPlanDone = true;
        boolean offhand = offhandShieldSafe();
        boolean cursor = cursorEmptySafe();
        shieldReady = offhand && cursor;
        if (!shieldReady) {
            shieldError = offhand ? SHIELD_CURSOR_OCCUPIED : CombatOffhandPlanner.SHIELD_MISSING;
        }
    }

    /**
     * The first plan click moves the shield onto the cursor. Any later click
     * either places it in the offhand (two-click plan) or leaves the previous
     * offhand item on the cursor (three-click swap). In both cases clicking the
     * original source slot puts that stack back, so a failed, timed-out or
     * exceptional equip never strands an item on the cursor. Cleanup is
     * best-effort: if the container is already closed we cannot click.
     */
    private void returnShieldCursorLocked() {
        if (shieldClickIndex < 1 || shieldClicks.isEmpty()) {
            return;
        }
        try {
            body.clickMenuSlot(shieldClicks.get(0));
        } catch (Throwable ignored) {
            // The screen/container may still be closed; leave the cursor state
            // to the vanilla inventory screen rather than throwing on tick.
        }
    }

    private void enterFightingLocked() {
        state = CombatStatus.FIGHTING;
        lastScanTick = tickCounter - SCAN_INTERVAL_TICKS;
        playerPaused = false;
        thirdPartyNearby = false;
        nearestCreeperDistance = Double.POSITIVE_INFINITY;
        creeperSwelling = false;
    }

    private void fightingTickLocked(CombatBody.PlayerState player) {
        if (rangedCooldownTicks > 0) {
            rangedCooldownTicks--;
        }
        double projectileImpactTicks = projectileImpactTicksSafe();
        currentPlayer = player;
        int latencyTicks = latencyCompensationEnabled ? serverLagTicksSafe() : 0;
        lastThreats = List.of();
        lastIntents = List.of();
        boolean parryBlockedThisTick = false;
        if (parryLatch && blockedHits > parryBlockedHitsAtLatch) {
            // The shield really blocked a hit: stop forcing the hold and let
            // the normal attack/release policy run.
            parryLatch = false;
            parryBlockedThisTick = true;
        }
        updateCombatStrafeLocked();
        // The safe window is opened by the scan below; count the ticks that
        // start inside it so a 38-tick window contributes exactly 38 ticks.
        boolean safeWindowTick = tickCounter <= rangedSafeUntilTick
                && target != null
                && target.alive()
                && target.health() > 0.0F
                && !target.creeper();
        if (safeWindowTick) {
            safeWindowTicks++;
        }
        if (tickCounter - lastScanTick >= SCAN_INTERVAL_TICKS || lastScanTick < 0) {
            scanLocked(player);
            if (!active) {
                return;
            }
        }
        if (target == null) {
            return;
        }
        if (!target.alive() || target.health() <= 0.0F) {
            registerTargetDeathLocked(target);
            if (spec.isDuel()) {
                finishDoneLocked("opponent_dead");
            } else {
                clearTargetLocked();
                lastScanTick = tickCounter - SCAN_INTERVAL_TICKS;
            }
            return;
        }
        // The scan may have cleared or switched the window, so re-check the
        // facts that actually govern this tick.
        boolean safeWindow = safeWindowTick
                && tickCounter <= rangedSafeUntilTick
                && target != null
                && !target.creeper();
        if (playerPaused) {
            // A nearby non-target player pauses attacks but not spacing.
        }
        if (spec.shield() && shieldReady) {
            try {
                shieldReady = body.offhandShield();
            } catch (Throwable ignored) {
                // Keep the last known shield fact; the next tick retries.
            }
        }
        if (!spec.isDuel()) {
            // PvE is fully owned by the shared policy engine from this point:
            // no legacy style/shield/ranged/attack/movement decision below may
            // run for a PvE session. The duel path keeps its historical
            // behaviour unchanged.
            pveFightingTickLocked(player, projectileImpactTicks);
            return;
        }

        CombatTarget nearestHostile = nearestHostileLocked(Double.POSITIVE_INFINITY);
        double nearestHostileDistance = nearestHostile == null
                ? Double.POSITIVE_INFINITY
                : nearestHostile.distance();
        String nearestHostileType = nearestHostile == null ? null : nearestHostile.type();
        telemetryShieldRequested = false;
        rangedDrawStartedThisTick = false;
        rangedDrawInProgress = player.usingItem()
                && isRangedUseItem(player.useItemId())
                && target != null
                && rangedDrawTargetId == target.entityId();
        boolean rangedFeasible = rangedDistanceFeasibleLocked();
        boolean wantDistanceCreation = !spec.isDuel()
                && tickCounter >= rangedDistanceGiveUpUntil
                && loadout.hasRanged()
                && ammoRemaining() > 0
                && target != null
                && target.alive()
                && simpleDangerCreeperLocked() == null
                && creeperPresentLocked()
                // P0: never enter/continue distance creation at a range where
                // a full draw cannot finish outside the enemy's reach. An
                // already-charging draw keeps its reserved budget.
                && (rangedDrawInProgress || rangedFeasible);
        if (wantDistanceCreation
                && closeGuardForcesMeleeLocked()
                && !rangedKiteEligibleLocked()) {
            // True melee / no ammo / blocked retreat owns the tick; do not let
            // the distance-creation force fight the close guard. The initial
            // eligible entry is exempt.
            wantDistanceCreation = false;
        }
        if (rangedDrawInProgress && wantDistanceCreation) {
            // The budget was reserved when the draw started. Do not re-run
            // distance creation or count no-progress while the bow is already
            // charging, or a closing zombie cancels the shot every tick.
            rangedDistanceCreateTicks = 0;
            rangedDistanceCreateBestDistance = Math.max(
                    rangedDistanceCreateBestDistance, target.distance());
        } else if (wantDistanceCreation) {
            double distance = target.distance();
            // Only real displacement counts as progress; a 0.03 distance
            // oscillation must not reset the give-up patience forever.
            boolean gained = distance
                    > rangedDistanceCreateBestDistance
                            + RANGED_DISTANCE_PROGRESS_MIN_GAIN;
            if (gained) {
                rangedDistanceCreateBestDistance = distance;
                rangedDistanceCreateTicks = 0;
            } else {
                rangedDistanceCreateTicks++;
            }
            if (!rangedDrawBudgetAllowsLocked(player)) {
                if (rangedDistanceCreateTicks >= RANGED_DISTANCE_CREATE_MAX_TICKS) {
                    giveUpRangedDistanceCreationLocked(player);
                    wantDistanceCreation = false;
                }
            } else {
                // A draw can start this tick; blocked patience does not apply.
                rangedDistanceCreateTicks = 0;
                rangedDistanceCreateBestDistance = distance;
            }
        } else {
            rangedDistanceCreateTicks = 0;
            rangedDistanceCreateBestDistance = target == null ? 0.0 : target.distance();
        }
        rangedDistanceCreationActive = wantDistanceCreation;
        updateStyleLocked(player, projectileImpactTicks);
        updateFormationLocked(player);
        updateAxeShieldBreakLocked();
        // The axe ROI/hold exit now lives in updateStyleLocked so one state
        // machine owns entry, the hold window and every exit trigger.
        // Leaving RANGED must actively put away the bow/crossbow: style
        // selection happens before executeRanged, so waiting for the ranged
        // state machine would leave the ranged item selected (and repeatedly
        // re-quipped) on every melee tick.
        boolean switchedWeapon = false;
        weaponSettleRequired = false;
        if (activeStyle != CombatPvpPolicy.Style.RANGED
                && spec.weaponItem() == null
                && (weaponSlot == loadout.bowSlot()
                        || weaponSlot == loadout.crossbowSlot())) {
            switchedWeapon = switchToMeleeWeaponLocked(CombatStyleTelemetry.Reason.REQUESTED);
        }
        boolean targetCreeper = target.creeper();
        // A dormant non-target creeper cannot explode yet, and a lit creeper
        // outside the blast volume cannot damage the player on the current
        // tick. Pausing the whole fight for either starves the primary attack
        // while the creeper follows at walking speed (the reported 35s
        // shield/retreat run). Only a swelling creeper inside the blast
        // radius plus the player hitbox margin is a reason to abandon the
        // primary. A shield does not stop a blast, so the escape is a direct
        // local-frame move out of the volume, not a shield hold; the escape
        // trigger is early enough because the fuse only advances inside three
        // blocks.
        CombatTarget blastCreeper = mostDangerousBlastCreeperLocked();
        boolean creeperBlastEscape = blastCreeper != null;
        SimplePvePolicy.Decision simplePve = SimplePvePolicy.Decision.NONE;
        if (!spec.isDuel()) {
            CombatTarget dangerous = simpleDangerCreeperLocked();
            if (dangerous != null) {
                simplePve = SimplePvePolicy.creeper(
                        dangerous.swelling(),
                        dangerous.creeperFuseTicks(),
                        dangerous.distance(),
                        dangerous.creeperPowered(),
                        SimplePvePolicy.PLAYER_SPRINT_SPEED,
                        Math.min(
                                SimplePvePolicy.DEFAULT_CREEPER_SPEED,
                                Math.max(0.0, dangerous.movementSpeed())),
                        !hazardAheadSafe(),
                        true,
                        shieldOperationalLocked());
                if (simplePve.sprint() || simplePve.backpedal()) {
                    blastCreeper = dangerous;
                    creeperBlastEscape = true;
                } else {
                    blastCreeper = null;
                    creeperBlastEscape = false;
                }
            }
        }
        boolean secondaryCreeperEscape = creeperBlastEscape;
        double relX = target.relativeX();
        double relY = target.relativeY();
        double relZ = target.relativeZ();
        CombatAim.Look predicted = CombatAim.step(
                player.yaw(), player.pitch(), relX, relY, relZ, player.tickCount());
        boolean aimReady = CombatAim.aimed(
                predicted.yaw(), predicted.pitch(), relX, relY, relZ);
        telemetryAimReady = aimReady;
        boolean keepRetreatFacing = rangedDistanceCreationActive && rangedDrawBudgetBlocked;
        if (!keepRetreatFacing) {
            try {
                if (duelRotationEnabled && target != null) {
                    // C2 rotation: bounded far-target latency lead plus a small
                    // deadzone. The ordinary vanilla-rate look packet is still
                    // the only rotation channel; melee targets are never led.
                    CombatRotation.Aim aim = CombatRotation.aim(
                            player.yaw(),
                            player.pitch(),
                            relX,
                            relY,
                            relZ,
                            target.velocityX(),
                            target.velocityY(),
                            target.velocityZ(),
                            latencyTicks,
                            target.distance());
                    if (aim.write()) {
                        body.lookToward(aim.x(), aim.y(), aim.z());
                    }
                } else {
                    body.lookToward(relX, relY, relZ);
                }
            } catch (Throwable ignored) {
                // Cosmetic/aim write is best-effort.
            }
        }

        boolean hasAxe = axeSlot >= 0;
        // The style owns the hold; a low projected axe charge must keep the
        // axe in hand until the hold policy's explicit exit trigger fires.
        // Re-reading the sword-charge entry gate here caused the live 1-tick
        // AXE/SWORD flap.
        boolean axeWanted = spec.isDuel()
                && activeStyle == CombatPvpPolicy.Style.AXE;
        if (spec.isDuel()
                && weaponSlot == axeSlot
                && !axeWanted
                && swordSlot >= 0) {
            // AXE exited this tick (shield break / no benefit / timeout) or a
            // previous selection failed; restore the sword before attacking.
            try {
                String previousWeapon = weapon;
                body.selectHotbar(swordSlot);
                weaponSlot = swordSlot;
                weapon = idAt(hotbar, swordSlot);
                switchedWeapon = true;
                // A faster sword may swing on the hand-back tick; a slower
                // weapon still needs one settled tick.
                weaponSettleRequired = weaponSwitchNeedsSettle(previousWeapon, weapon);
            } catch (Throwable ignored) {
                // Keep the axe; switching back is retried next tick.
            }
        }
        if (spec.isDuel() && axeWanted && hasAxe && weaponSlot != axeSlot) {
            try {
                String previousWeapon = weapon;
                body.selectHotbar(axeSlot);
                weaponSlot = axeSlot;
                weapon = idAt(hotbar, axeSlot);
                switchedWeapon = true;
                // Swinging the axe on the switch tick was the live 0-damage
                // case: the sampled strength still belongs to the sword.
                weaponSettleRequired = weaponSwitchNeedsSettle(previousWeapon, weapon);
            } catch (Throwable ignored) {
                // Keeping the sword still lets normal attacks continue.
            }
        }

        boolean blocking = player.blocking();
        boolean usingShield = usingShieldSafe();
        if (blocking || usingShield) {
            shieldUseTicks++;
        } else {
            shieldUseTicks = 0;
        }
        double bearing = CombatAim.bearingDegrees(player.yaw(), relX, relZ);
        boolean otherCreeperDanger = creeperBlastEscape || simplePve.dangerous();
        telemetryCreeperDanger = otherCreeperDanger;
        updateLinePolicyLocked(player, otherCreeperDanger);
        // A two-melee pincer may still swing at the nearer primary while it
        // side-steps out of the wedge. If the secondary is the closer body,
        // keep attacks suppressed and disengage first.
        boolean pincerAttack = linePolicyActive
                && lineOrder == CombatFormation.Order.PLAYER_BETWEEN
                && twoMeleeLinePair()
                && target.distance() <= CombatReach.attackReach(target)
                && formationSecondary != null
                && formationSecondary.distance() > target.distance() + 0.25;
        boolean lineHolding = linePolicyActive
                && lineOrder == CombatFormation.Order.PLAYER_BETWEEN
                && !pincerAttack;
        // The selector turned a nearby melee threat into the primary while the
        // ranged target is still far. Without an active three-point line this
        // keeps the old hit-and-run spacing: attack from the shared
        // CombatReach budget and back out again. The line policy owns spacing
        // when it is active, so a screen hold never backs off the line.
        selfDefenceKite = target != null
                && target.monster()
                && !target.player()
                && !target.creeper()
                && !target.rangedWeapon()
                && !target.drawingRanged()
                && target.distance() <= CombatTargetSelector.SELF_DEFENCE_RADIUS
                && formationSecondary != null
                && (formationSecondary.rangedWeapon()
                        || formationSecondary.drawingRanged())
                && formationSecondary.distance()
                        > CombatTargetSelector.SELF_DEFENCE_PRIMARY_DISTANCE
                && !linePolicyActive
                && !creeperBlastEscape;
        boolean charged = player.attackStrength()
                >= (latencyCompensationEnabled
                        ? CombatLatency.minAttackCharge(latencyTicks)
                        : CombatCrit.MIN_CHARGE);
        // One centre-distance budget for every melee decision. The body's
        // inReach fact is a coarser centre test (and used to disagree with
        // C1b for wide bodies); the fresh C1b eye-to-AABB check in
        // attackLocked remains the final authority for an actual swing.
        CombatHitValidation.Verdict swingable =
                CombatAttackability.swing(target, latencyCompensationEnabled ? latencyTicks : 0);
        boolean creeperProfile = spec.targetProfile().allowsCreeper();
        CombatCreeperPolicy.Decision creeper = CombatCreeperPolicy.Decision.inactive();
        boolean creeperCritical = false;
        if (targetCreeper && creeperProfile) {
            CombatCreeperPolicy.Outcome outcome = CombatCreeperPolicy.decide(
                    new CombatCreeperPolicy.Observation(
                            true,
                            true,
                            target.creeperSwell(),
                            target.creeperFuseTicks(),
                            target.swelling(),
                            target.creeperPowered(),
                            target.distance(),
                            target.inReach(),
                            charged,
                            target.hasLos(),
                            tickCounter,
                            shieldOperationalLocked(),
                            blocking),
                    creeperState);
            creeperState = outcome.state();
            creeper = outcome.decision();
            creeperCritical = creeper.critical();
        }
        if (simplePve.dangerous()) {
            creeper = new CombatCreeperPolicy.Decision(
                    CombatCreeperPolicy.Action.INACTIVE,
                    false,
                    false,
                    simplePve.sprint(),
                    simplePve.shield(),
                    true);
            creeperBlastEscape = simplePve.sprint() || simplePve.backpedal();
        } else {
            creeperBlastEscape = creeperBlastEscape
                    || (targetCreeper && creeper.sprintRetreat());
        }
        if (creeperBlastEscape && blastCreeper == null && targetCreeper) {
            blastCreeper = target;
        }
        boolean creeperAttacks = !simplePve.dangerous()
                && (!targetCreeper || creeper.attack());
        // One readiness decision for the whole duel tick. The shield policy
        // consumes attackWindow, the attack path consumes the same flags, and
        // the C1b fresh check later is the only additional swing-time check.
        // No second LOS/reach/charge copy is allowed downstream.
        CombatTarget containment = containmentCreeperLocked();
        boolean containmentActive = containment != null && !creeperBlastEscape;
        boolean targetReady = target != null && target.alive();
        boolean navReady = !playerPaused
                && !thirdPartyNearby
                && !otherCreeperDanger
                && !lineHolding
                && !containmentActive
                && creeperAttacks;
        boolean attackable = targetReady && swingable.ok();
        boolean attackWindow = targetReady && navReady && attackable && charged;
        // Auto-duel-start pre-raise (best effort): the body exposes a target
        // holding/charging a crossbow, so raise before the first bolt instead
        // of waiting for a projectile that is already inside the 5-tick
        // warmup. Unknown target facts simply skip this.
        if (spec.isDuel() && !duelCrossbowPreRaiseDecided) {
            duelCrossbowPreRaiseDecided = true;
            if (target.player()
                    && target.crossbowWeapon()
                    && (target.crossbowCharged() || target.aimingAtPlayer())
                    && target.distance() > CombatShield.SHIELD_DISTANCE
                    && target.distance() <= CombatShield.CROSSBOW_GUARD_DISTANCE) {
                duelCrossbowPreRaiseUntilTick =
                        tickCounter + DUEL_CROSSBOW_PRE_RAISE_TICKS;
            }
        }
        // C1a in a duel: the same predicted incoming-projectile scan the PvE
        // kernel uses. With the flag off this stays empty and the legacy
        // linear parry value below is used exactly as before.
        List<ProjectilePredictor.Prediction> duelProjectiles =
                scanIncomingProjectilesLocked(player);
        lastDuelProjectiles = duelProjectiles;
        if (!duelProjectiles.isEmpty()) {
            projectileImpactTicks = ProjectilePredictor.nearestImpactTicks(duelProjectiles);
        }
        ProjectileDefense.Decision duelProjectile = duelProjectileDecisionLocked(
                player, duelProjectiles, blocking, shieldUseTicks, attackWindow);
        lastDuelProjectileDecision = duelProjectile;
        if (duelProjectile.active()) {
            if (duelProjectile.evading() || duelProjectile.shield().raise()) {
                // A live bow draw and a defensive evade/raise cannot coexist.
                // Release the RANGED owner only; a shield use is never touched.
                if (rangedDrawInProgress
                        || activeStyle == CombatPvpPolicy.Style.RANGED
                        || useLock.holds(CombatUseLock.Owner.RANGED)) {
                    cancelRangedUseLocked(player, CombatStyleTelemetry.Reason.SHIELD);
                    switchToMeleeWeaponLocked(CombatStyleTelemetry.Reason.SHIELD);
                    setStyleLocked(CombatPvpPolicy.Style.MELEE, CombatStyleTelemetry.Reason.SHIELD);
                    rangedDrawInProgress = false;
                }
            }
            if (duelProjectile.shielding()) {
                // Turn before the use edge so the first blocking tick already
                // covers the projectile bearing, not the melee target.
                faceProjectileSourceLocked(duelProjectile.threat(), player);
            }
        }
        boolean duelProjectileActive = duelProjectile.active();
        boolean recentlyHitByUs = attackedCurrentTarget
                && tickCounter - lastAttackTick <= RECENT_HIT_TICKS;
        boolean creeperShieldDemand = targetCreeper && creeper.shieldPriority();
        // The legacy non-target creeper shield hold never released while the
        // creeper stayed nearby and is useless against the explosion itself.
        // A swelling secondary creeper is handled by the sprint escape below;
        // only the engaged creeper policy may demand the shield.
        boolean shieldCreeperNearby = creeperShieldDemand;
        boolean shieldCreeperSwelling = creeperShieldDemand;
        // A critical creeper that is not already holding its shield in the
        // final two fuse ticks must sprint, not walk behind a slow shield.
        // Suppress our own-hit melee shield for every creeper except the one
        // that actually demands a shield hold; other targets are unchanged.
        // Projectile/other-creeper threats still raise.
        boolean suppressCreeperMeleeShield = targetCreeper && !creeperShieldDemand;
        // PvE melee relies on the 2.6-3.0 spacing band and only guards swings at
        // low health; raising the shield for every high-health PvE swing costs
        // the follow-up attack. Player duels always keep the swing guard.
        boolean meleeSwingShield =
                target.player() || player.health() <= PVE_MELEE_GUARD_HEALTH;
        boolean pveMeleeGuard = !target.player();
        boolean rawMeleeSwingThreat = !suppressCreeperMeleeShield
                && meleeSwingShield
                && target.swinging();
        boolean meleeGuardCooling = pveMeleeGuard
                && tickCounter < meleeShieldCooldownUntil;
        boolean meleeGuardTimedOut = pveMeleeGuard
                && meleeShieldHoldTicks >= PVE_MELEE_SHIELD_MAX_HOLD_TICKS;
        boolean allowMeleeShield = !pveMeleeGuard
                || (!meleeGuardCooling && !meleeGuardTimedOut);
        boolean shieldTargetSwinging = rawMeleeSwingThreat && allowMeleeShield;
        // P0: the post-hit shield is opt-in. It is a duel blockhit mechanic,
        // not a default reaction to our own landed hit. With the default
        // duel_block_hit=false this fact is false, so a hit is never followed
        // by a forced 5-tick shield hold. PvE never uses it.
        boolean postHitShieldEnabled = duelBlockHitEnabled && spec.isDuel();
        boolean shieldRecentlyHitByUs = postHitShieldEnabled
                && !suppressCreeperMeleeShield
                && !safeWindow
                && recentlyHitByUs
                && target.player();
        // Phase-1 threat seam: build a read-only snapshot of the existing facts
        // and rank defense intents for diagnostics. The shield/attack execution
        // below still uses the original conditions unchanged.
        boolean frontal = CombatShield.blocksFrom(bearing);
        boolean meleeThreat = target.distance() <= CombatShield.SHIELD_DISTANCE
                && frontal
                && (shieldTargetSwinging || shieldRecentlyHitByUs);
        boolean lateDrawThreat = frontal
                && target.drawingRanged()
                && target.rangedDrawTicks() >= CombatShield.LATE_DRAW_TICKS
                && target.distance() <= CombatShield.DRAW_GUARD_DISTANCE;
        boolean rangedWeaponThreat = frontal
                && target.rangedWeapon()
                && target.distance() <= RANGED_WEAPON_THREAT_DISTANCE;
        List<CombatThreat> threats = new ArrayList<>();
        if (creeperCritical) {
            // Explosion parry is not bearing-gated in the existing policy.
            threats.add(new CombatThreat(
                    CombatThreat.Kind.EXPLOSION,
                    target.creeperFuseTicks(),
                    true,
                    true,
                    target.type()));
        }
        if (projectileImpactTicks >= 0.0) {
            threats.add(new CombatThreat(
                    CombatThreat.Kind.PROJECTILE,
                    (int) Math.ceil(projectileImpactTicks),
                    true,
                    projectileImpactTicks <= CombatShield.WARMUP_TICKS,
                    target.type()));
        }
        if (meleeThreat) {
            threats.add(new CombatThreat(
                    CombatThreat.Kind.MELEE, -1, true, false, target.type()));
        }
        if (lateDrawThreat) {
            threats.add(new CombatThreat(
                    CombatThreat.Kind.RANGED_DRAW,
                    Math.max(0, RANGED_DRAW_FULL_TICKS - target.rangedDrawTicks()),
                    true,
                    false,
                    target.type()));
        }
        if (rangedWeaponThreat) {
            threats.add(new CombatThreat(
                    CombatThreat.Kind.RANGED_WEAPON, -1, true, false, target.type()));
        }
        lastThreats = List.copyOf(threats);
        lastIntents = CombatThreatArbiter.rank(threats);
        CombatShield.Observation shieldObservation = new CombatShield.Observation(
                shieldOperationalLocked(),
                blocking,
                shieldUseTicks,
                target.distance(),
                bearing,
                shieldTargetSwinging,
                shieldRecentlyHitByUs,
                target.drawingRanged(),
                target.rangedDrawTicks(),
                projectileImpactTicks,
                shieldCreeperNearby,
                shieldCreeperSwelling,
                attackWindow,
                spec.isDuel() && target.player() && target.blocking(),
                spec.isDuel() && hasAxe,
                target.crossbowWeapon(),
                target.aimingAtPlayer(),
                target.crossbowCharged(),
                shieldSmartEnabled && target.axeWeapon(),
                !shieldSmartEnabled || target.shieldFacingUs(),
                shieldDurabilityRatioLocked(),
                shieldSmartEnabled && shieldDisabled,
                latencyTicks,
                duelBlockHitEnabled && spec.isDuel());
        CombatShield.Decision shield = CombatShield.decide(shieldObservation);
        // Duel crossbow pre-raise: hold the shield through its warmup while
        // the opponent still visibly holds/aims the crossbow. It is explicitly
        // released as soon as the crossbow disappears or the projectile
        // defense asks for an evade.
        boolean duelPreRaise = spec.isDuel()
                && tickCounter <= duelCrossbowPreRaiseUntilTick;
        if (duelPreRaise && (!target.player() || !target.crossbowWeapon())) {
            duelCrossbowPreRaiseUntilTick = 0;
            duelPreRaise = false;
        }
        if (duelPreRaise
                && !duelProjectile.evading()
                && shieldOperationalLocked()
                && !blocking
                && !usingShield
                && !shield.raise()) {
            shield = new CombatShield.Decision(true, false, shield.warmed(), false, false);
        }
        if (duelProjectile.shielding()) {
            // C1a shield fallback: use the pure decision's raise/hold edge and
            // never allow a melee swing from behind the shield this tick.
            shield = new CombatShield.Decision(
                    duelProjectile.shield().raise(),
                    false,
                    shield.warmed(),
                    false,
                    false);
        } else if (duelProjectile.evading()) {
            shield = new CombatShield.Decision(false, false, shield.warmed(), false, false);
        }
        if (simplePve.dangerous() && simplePve.shield()) {
            shield = new CombatShield.Decision(true, false, shield.warmed(), false, false);
            parryLatch = false;
        }
        if (creeperBlastEscape) {
            // A creeper blast escape outranks any shield. Release the use and
            // drop the parry latch so the next movement tick is full speed,
            // not a 30% blocking walk.
            shield = new CombatShield.Decision(false, true, shield.warmed(), false, false);
            parryLatch = false;
        }
        boolean crossbowGuardThreat = frontal
                && target.crossbowWeapon()
                && target.crossbowCharged()
                && target.aimingAtPlayer()
                && target.distance() <= CombatShield.CROSSBOW_GUARD_DISTANCE;
        // Recomputed after the C1a predicted-projectile scan so a predicted
        // arrow inside the parry window still owns the shield, not the attack.
        boolean realProjectileThreat = projectileImpactTicks >= 0.0
                && projectileImpactTicks <= CombatShield.PARRY_WINDOW_TICKS;
        boolean ownDrawGuardOnly = rangedDrawInProgress
                && !parryLatch
                && !blocking
                && !usingShield
                && !realProjectileThreat
                && !creeperShieldDemand
                && !creeperBlastEscape
                && !simplePve.dangerous()
                && !meleeThreat
                && (lateDrawThreat || crossbowGuardThreat);
        if (ownDrawGuardOnly && shield.raise()) {
            // A target's late-draw/held-crossbow guard must not cancel the bow
            // draw we are already charging. A real incoming projectile (parry
            // window), creeper blast or melee threat still raises the shield;
            // in that case the draw is explicitly released before useItem.
            shield = new CombatShield.Decision(false, false, shield.warmed(), false, false);
        }
        if (pveMeleeGuard && rawMeleeSwingThreat && (blocking || usingShield)) {
            meleeShieldHoldTicks++;
        } else if (!blocking && !usingShield) {
            meleeShieldHoldTicks = 0;
        }
        if (pveMeleeGuard
                && blocking
                && shield.release()
                && (rawMeleeSwingThreat || meleeGuardTimedOut)) {
            // A released shield must not be immediately re-raised next tick;
            // otherwise the attack window is starved forever.
            meleeShieldCooldownUntil = tickCounter + PVE_MELEE_SHIELD_COOLDOWN_TICKS;
            meleeShieldHoldTicks = 0;
        }
        boolean parryWindow = projectileImpactTicks >= 0.0
                && projectileImpactTicks <= CombatShield.PARRY_WINDOW_TICKS;
        boolean shieldUsable = shieldOperationalLocked();
        if (parryLatch && !shieldUsable) {
            parryLatch = false;
        }
        if (!parryLatch
                && !parryBlockedThisTick
                && shieldUsable
                && parryWindow
                && (shield.raise() || blocking)) {
            // Start holding the shield for this projectile. The latch survives
            // the 6-tick parry window so the five-tick warmup can finish and a
            // real block can land before the shield is released.
            parryLatch = true;
            parryLatchTicks = 0;
            parryBlockedHitsAtLatch = blockedHits;
        }
        if (parryLatch) {
            parryLatchTicks++;
            if (parryLatchTicks > PARRY_HOLD_MAX_TICKS) {
                // A miss/desync must not pin the shield forever.
                parryLatch = false;
            }
        }
        if (parryLatch) {
            boolean forceRaise = !blocking && !shield.raise();
            boolean holdRelease = blocking && shield.release();
            if (forceRaise || holdRelease || shield.attackAllowed()) {
                shield = new CombatShield.Decision(
                        forceRaise, false, shield.warmed(), false, false);
            }
        }
        rangedDrawBudgetBlocked = false;
        boolean rangedAction = executeRangedIfWantedLocked(
                player, projectileImpactTicks, shield, blocking, usingShield, parryLatch);
        if (!rangedAction) {
            // The axe slot is owned by updateStyleLocked/the axe hold policy;
            // the shield decision's legacy useAxe edge is intentionally not a
            // second, lock-bypassing weapon switch.
            applyShieldDecisionLocked(shield);
            boolean holdUse = !shield.release()
                    && (shield.raise() || usingShield || parryLatch);
            holdUseKeyLocked(CombatUseLock.Owner.SHIELD, holdUse);
        }

        // Final single decision. Everything that can veto the swing is folded
        // into the readiness flags above or into the defense/execution flags
        // here; LOS/reach/charge are intentionally not re-checked. aimReady is
        // a look suggestion only, never a server hit condition.
        String denial = null;
        if (!targetReady) {
            denial = "TARGET";
        } else if (!navReady) {
            denial = "NAV";
        } else if (!attackable) {
            denial = switch (swingable.reason()) {
                case "no_los" -> "LOS";
                case "height" -> "HEIGHT";
                case "target_moved" -> "MOVED";
                default -> "REACH";
            };
        } else if (shield.raise() && shieldRecentlyHitByUs
                && !realProjectileThreat && !shield.attackAllowed()) {
            denial = "POST_HIT_SHIELD";
        } else if (!charged) {
            denial = activeStyle == CombatPvpPolicy.Style.AXE ? "AXE" : "CHARGE";
        } else if (shield.raise() || !shield.attackAllowed()) {
            denial = "SHIELD";
        } else if (rangedAction) {
            denial = "RANGED";
        } else if (weaponSettleRequired) {
            denial = "SWITCH";
        } else if (duelProjectileActive) {
            denial = "SHIELD";
        }
        boolean canAttack = denial == null;
        attackGate = canAttack ? "allow" : denial;
        denyReason = denial;
        int attacksBeforeGate = attacks;
        boolean jumpRequested = false;
        if (!canAttack) {
            clearCritJumpLocked();
        }
        if (canAttack) {
            if (targetCreeper) {
                // Sprint knockback pushes the creeper away and breaks the fuse;
                // a jump crit would delay the hit and spend it on damage instead.
                clearCritJumpLocked();
                attackLocked(player, true);
            } else {
                CombatCrit.State crit = critDecisionState(player, target);
                boolean critJumpStalled = critJumpHoldActive(target)
                        && player.onGround()
                        && (critJumpRetried || tickCounter > critJumpStartedTick + 1);
                if (critJumpStalled) {
                    clearCritJumpLocked();
                }
                if (critJumpHoldActive(target) && CombatCrit.canCrit(crit)) {
                    clearCritJumpLocked();
                    if (!attackLocked(player, false)) {
                        clearCritJumpLocked();
                    }
                } else if (critJumpHoldActive(target)
                        && CombatCrit.shouldWaitForCrit(
                                crit, tickCounter - critJumpStartedTick)) {
                    // Rising: keep the charged swing for the falling window.
                } else {
                    boolean wasLatched = critJumpHoldActive(target);
                    clearCritJumpLocked();
                    if (CombatCrit.canCrit(crit)) {
                        attackLocked(player, false);
                    } else if (CombatCrit.shouldJump(crit)
                            && !critJumpStalled
                            && !legacyCritJumpStalled()
                            && (!combatExecutionEnabled
                                    || canStartDuelCritJumpLocked(
                                            player,
                                            target,
                                            creeper.retreat() || creeper.sprintRetreat(),
                                            otherCreeperDanger))) {
                        jumpRequested = true;
                        startCritJumpLocked(target, wasLatched);
                    } else {
                        // Non-crit attacks are sprint attacks so the target is
                        // knocked back. The movement output is applied again after
                        // the attack, so the player does not keep sprinting inside
                        // the hold band.
                        attackLocked(player, true);
                    }
                }
            }
        }
        if (canAttack && attacks == attacksBeforeGate) {
            // No swing was counted. A held crit window is the expected CRIT
            // deny; a C1B rejection already set its own token in attackLocked.
            if (!"C1B".equals(attackGate)) {
                attackGate = jumpRequested || critJumpHoldActive(target) ? "CRIT" : "TARGET";
                denyReason = attackGate;
            }
        } else if (canAttack) {
            attackGate = "allow";
            denyReason = null;
        }
        publishAttackGateTelemetryLocked();
        // No-shield parry: turn away first, then the movement hazard probe looks
        // along the actual escape direction. Shield parry keeps facing the
        // creeper and backs off instead.
        if (creeper.sprintRetreat()) {
            try {
                body.lookToward(-relX, -relY, -relZ);
            } catch (Throwable ignored) {
                // Cosmetic/best-effort; the sprint input still runs away.
            }
        }
        // Secondary threats drive the side-step only when the creeper policy
        // itself is not retreating; critical creeper sprint has priority.
        if (!creeper.retreat()
                && !otherCreeperDanger
                && positioning.strafeDirection() != 0) {
            int requested = positioning.strafeDirection();
            strafeDirection = combatStrafeEligibleLocked(
                            target, activeStyle, null, false, false, false)
                    ? combatStrafe.update(
                            true,
                            target.entityId(),
                            requested,
                            evadeSpaceSafe(),
                            tickCounter)
                    : requested;
        }
        // The line policy owns the skeleton+zombie spacing: in a legal order
        // the secondary is already where it should be, and the two-target
        // pile back-off just walks the bot out of the ranged primary's attack
        // band. Keep back-off for the melee-only multi-target case.
        boolean meleePair = twoMeleeLinePair();
        boolean forceBackOff = positioning.backOff()
                && target.distance() <= CombatPositioning.BACKOFF_PRIMARY_DISTANCE
                && (!linePolicyActive
                        || (meleePair && formationDecision.legal()));
        int movementStrafe = strafeDirection;
        CombatMovement.Output output = CombatMovement.decide(new CombatMovement.Observation(
                target.distance(),
                spec.radius(),
                creeper.retreat(),
                movementStrafe,
                jumpRequested,
                player.onGround(),
                player.inWater(),
                player.inLava(),
                player.onClimbable(),
                hazardAheadSafe(),
                hazardBehindSafe(),
                otherCreeperDanger,
                creeper.sprintRetreat(),
                forceBackOff));
        if (creeperBlastEscape && blastCreeper != null) {
            // Blast escape owns movement for every creeper (primary or
            // secondary). Move away from that creeper, but project out the
            // component toward the current attack target so the bot never runs
            // through the zombie it was hitting. If the two directions are
            // exactly opposite, escape laterally out of the wedge, then turn
            // and sprint; a slow back-walk is not enough.
            double awayX = -blastCreeper.relativeX();
            double awayZ = -blastCreeper.relativeZ();
            double awayLength = Math.hypot(awayX, awayZ);
            if (awayLength > 1.0E-6) {
                awayX /= awayLength;
                awayZ /= awayLength;
                CombatTarget other = target != null
                                && target.entityId() != blastCreeper.entityId()
                                && target.alive()
                        ? target
                        : null;
                if (other != null) {
                    double ox = other.relativeX();
                    double oz = other.relativeZ();
                    double otherLength = Math.hypot(ox, oz);
                    if (otherLength > 1.0E-6) {
                        double towardOther = (awayX * ox + awayZ * oz) / otherLength;
                        if (towardOther > 0.05) {
                            awayX -= (ox / otherLength) * towardOther;
                            awayZ -= (oz / otherLength) * towardOther;
                            double length = Math.hypot(awayX, awayZ);
                            if (length < 0.1) {
                                // Creeper and zombie are opposite: go sideways,
                                // increasing creeper distance without moving
                                // toward the zombie.
                                double perpX = -oz / otherLength;
                                double perpZ = ox / otherLength;
                                double side = perpX * awayX + perpZ * awayZ >= 0.0
                                        ? 1.0
                                        : -1.0;
                                awayX = perpX * side;
                                awayZ = perpZ * side;
                            } else {
                                awayX /= length;
                                awayZ /= length;
                            }
                        }
                    }
                }
                try {
                    if (other == null) {
                        // Match the target-creeper sprint-retreat look exactly:
                        // tests and the client aim use the relative vector, not
                        // a normalized unit vector.
                        body.lookToward(
                                -blastCreeper.relativeX(),
                                -blastCreeper.relativeY(),
                                -blastCreeper.relativeZ());
                    } else {
                        body.lookToward(awayX, 0.0, awayZ);
                    }
                } catch (Throwable ignored) {
                    // The movement input still uses the escape direction.
                }
                boolean hazardAhead = hazardAheadSafe();
                if (hazardAhead) {
                    output = new CombatMovement.Output(
                            0.0F,
                            strafeDirection * (float) CombatMovement.STRAFE_IMPULSE,
                            false,
                            false,
                            false);
                } else {
                    output = new CombatMovement.Output(1.0F, 0.0F, false, true, false);
                }
            }
        }
        // PvE always applies the ranged spacing once RANGED is committed; the
        // old hazard-only gate meant the equip/start tick used the melee
        // approach and could sprint the target into a non-drawable distance.
        boolean applyRangedMovement = hazardAheadSafe() || !spec.isDuel();
        if (activeStyle == CombatPvpPolicy.Style.RANGED
                && !creeper.retreat()
                && !creeper.sprintRetreat()
                && !otherCreeperDanger
                && applyRangedMovement
                && !output.leashExceeded()) {
            output = rangedMovementOutput(
                    output,
                    target.distance(),
                    rangedDrawInProgress || rangedDrawStartedThisTick);
        }
        CombatFormation.Output appliedFormation = formation;
        if (formation.blocked() && !formation.kite()) {
            // A blocker between us and the primary must not pin us in place
            // while a distant skeleton keeps a late-draw shield up. The
            // side-step is normalized together with the forward input, so a
            // 0.35 floor leaves only ~0.07 blocks/tick of real approach and a
            // retreating skeleton (0.12) is never caught. Preserve a full
            // approach while outside the hold band and only detour gently
            // once the primary is already attackable.
            float approach = target.distance() > CombatMovement.HOLD_MAX ? 1.0F : 0.35F;
            appliedFormation = new CombatFormation.Output(
                    Math.max(approach, formation.forward()),
                    formation.left(),
                    formation.backOff(),
                    formation.kite(),
                    formation.blocked(),
                    formation.desiredX(),
                    formation.desiredZ());
        }
        boolean formationActive = appliedFormation != CombatFormation.Output.NONE
                && formationSecondary != null
                && !creeper.retreat()
                && !creeper.sprintRetreat()
                && !otherCreeperDanger
                && !output.leashExceeded()
                && !forceBackOff
                && (appliedFormation.forward() <= 0.0F || !hazardAheadSafe())
                && (appliedFormation.forward() >= 0.0F || !hazardBehindSafe());
        if (formationActive) {
            output = new CombatMovement.Output(
                    appliedFormation.forward(),
                    appliedFormation.left(),
                    false,
                    false,
                    false);
        }
        boolean lineMoveActive = linePolicyActive
                && lineMovement != CombatFormation.Output.NONE
                && !forceBackOff
                && !creeper.retreat()
                && !creeper.sprintRetreat()
                && !creeperBlastEscape;
        if (lineMoveActive) {
            float lineForward = lineMovement.forward();
            float lineLeft = lineMovement.left();
            boolean hazardAhead = hazardAheadSafe();
            boolean hazardBehind = hazardBehindSafe();
            boolean hazardBlocked = (lineForward > 0.0F && hazardAhead)
                    || (lineForward < 0.0F && hazardBehind);
            if (hazardBlocked) {
                lineForward = 0.0F;
                lineLeft = lineLeft >= 0.0F
                        ? (float) CombatMovement.STRAFE_IMPULSE
                        : (float) -CombatMovement.STRAFE_IMPULSE;
            }
            boolean lineSprint = lineMovement.sprint()
                    && !hazardBlocked
                    && !hazardAhead
                    && lineForward > 0.0F
                    && !player.inWater()
                    && !player.inLava()
                    && !player.onClimbable();
            output = new CombatMovement.Output(
                    lineForward, lineLeft, false, lineSprint, false);
        }
        CombatTarget containmentMovement = containmentCreeperLocked();
        if (!linePolicyActive && containmentMovement != null && !creeperBlastEscape) {
            // Even when the line policy is suspended/out of range, never walk
            // toward the zombie through an intruding creeper. One containment
            // attack may have just pushed it; this tick sidesteps outward.
            double cx = containmentMovement.relativeX();
            double cz = containmentMovement.relativeZ();
            double length = Math.hypot(cx, cz);
            if (length > 1.0E-6) {
                double awayX = -cx / length;
                double awayZ = -cz / length;
                double perpX = -awayZ;
                double perpZ = awayX;
                double cross = cx * target.relativeZ() - cz * target.relativeX();
                double side = cross >= 0.0 ? -1.0 : 1.0;
                awayX = awayX * 0.8 + perpX * side * 0.4;
                awayZ = awayZ * 0.8 + perpZ * side * 0.4;
                double orbitLength = Math.hypot(awayX, awayZ);
                awayX /= orbitLength;
                awayZ /= orbitLength;
                double yawRadians = Math.toRadians(player.yaw());
                double forward = -Math.sin(yawRadians) * awayX
                        + Math.cos(yawRadians) * awayZ;
                double left = -Math.cos(yawRadians) * awayX
                        - Math.sin(yawRadians) * awayZ;
                if ((forward > 0.0 && hazardAheadSafe())
                        || (forward < 0.0 && hazardBehindSafe())) {
                    forward = 0.0;
                    left = left >= 0.0
                            ? (float) CombatMovement.STRAFE_IMPULSE
                            : (float) -CombatMovement.STRAFE_IMPULSE;
                }
                output = new CombatMovement.Output(
                        (float) forward, (float) left, false, false, false);
            }
        }
        if (selfDefenceKite && output.forward() >= 0.0F
                && target.distance() < CombatMovement.HOLD_MAX) {
            output = new CombatMovement.Output(-1.0F, 0.0F, false, false, false);
        }
        // A crit setup jump is a movement-independent decision: formation,
        // forced back-off and hazard branches replace forward/left and used to
        // drop the jump bit, so the next tick was still grounded, shouldJump
        // fired again, and the bot never left the 2.2..3.0 attack band. Carry
        // the gated jump through every override.
        boolean critJump = jumpRequested
                && player.onGround()
                && !player.inWater()
                && !player.inLava()
                && !player.onClimbable();
        if (critJump && !output.jump()) {
            output = new CombatMovement.Output(
                    output.forward(), output.left(), true, output.sprint(), output.leashExceeded());
        }
        if (critJumpHoldActive(target)) {
            // One-shot jump: later ascending ticks must not re-jump. Sprinting
            // would cancel the crit, so it is suppressed until the fall window.
            boolean jumpNow = tickCounter == critJumpStartedTick;
            output = new CombatMovement.Output(
                    output.forward(),
                    output.left(),
                    jumpNow,
                    false,
                    output.leashExceeded());
        }
        if (safeWindow && !formation.kite() && output.forward() > 0.0F) {
            // The post-shot window is the approach/ combo window: keep the
            // sprint approach explicit even if the spacing policy changes.
            // Shield commitment (real projectile, late draw, parry latch) wins
            // over the sprint request; creeper safety is never overridden.
            boolean drawingGuard = target.drawingRanged()
                    && target.rangedDrawTicks() >= CombatShield.LATE_DRAW_TICKS
                    && target.distance() <= CombatShield.DRAW_GUARD_DISTANCE
                    && CombatShield.blocksFrom(bearing);
            boolean shieldCommitment = parryLatch || parryWindow || drawingGuard;
            if (!shieldCommitment
                    && target.distance() > CombatMovement.SPRINT_DISTANCE
                    && !output.sprint()
                    && !output.leashExceeded()) {
                output = new CombatMovement.Output(
                        output.forward(), output.left(), output.jump(), true, false);
            }
        }
        if (holdMovementForShot) {
            output = new CombatMovement.Output(
                    0.0F, 0.0F, false, false, output.leashExceeded());
            holdMovementForShot = false;
        }
        if (simplePve.dangerous()) {
            CombatTarget dangerous = simpleDangerCreeperLocked();
            if (dangerous != null) {
                if (simplePve.backpedal()) {
                    try {
                        body.lookToward(
                                dangerous.relativeX(),
                                dangerous.relativeY(),
                                dangerous.relativeZ());
                    } catch (Throwable ignored) {
                        // The backward movement still uses the current facing.
                    }
                    if (hazardBehindSafe()) {
                        output = new CombatMovement.Output(
                                0.0F,
                                strafeDirection >= 0
                                        ? (float) CombatMovement.STRAFE_IMPULSE
                                        : (float) -CombatMovement.STRAFE_IMPULSE,
                                false,
                                false,
                                output.leashExceeded());
                    } else {
                        output = new CombatMovement.Output(
                                -1.0F, 0.0F, true, false, output.leashExceeded());
                    }
                } else if (simplePve.sprint()) {
                    double awayX = -dangerous.relativeX();
                    double awayZ = -dangerous.relativeZ();
                    double length = Math.hypot(awayX, awayZ);
                    if (length > 1.0E-6) {
                        awayX /= length;
                        awayZ /= length;
                        if (simplePve.lateral()) {
                            double perpX = -awayZ;
                            double perpZ = awayX;
                            double side = strafeDirection >= 0 ? 1.0 : -1.0;
                            awayX = awayX * 0.75 + perpX * side * 0.65;
                            awayZ = awayZ * 0.75 + perpZ * side * 0.65;
                            double diagonal = Math.hypot(awayX, awayZ);
                            awayX /= diagonal;
                            awayZ /= diagonal;
                        }
                        try {
                            if (targetCreeper
                                    && target != null
                                    && target.entityId() == dangerous.entityId()) {
                                // Keep the target-creeper relative look vector;
                                // this is also the exact parry-retreat fact used
                                // by the existing creeper tests.
                                body.lookToward(
                                        -dangerous.relativeX(),
                                        -dangerous.relativeY(),
                                        -dangerous.relativeZ());
                            } else {
                                body.lookToward(awayX, 0.0, awayZ);
                            }
                        } catch (Throwable ignored) {
                            // Movement still uses the away vector.
                        }
                        if (hazardAheadSafe()) {
                            output = new CombatMovement.Output(
                                    0.0F,
                                    strafeDirection >= 0
                                            ? (float) CombatMovement.STRAFE_IMPULSE
                                            : (float) -CombatMovement.STRAFE_IMPULSE,
                                    false,
                                    false,
                                    output.leashExceeded());
                        } else {
                            output = new CombatMovement.Output(
                                    1.0F, 0.0F, false, true, output.leashExceeded());
                        }
                    } else {
                        output = new CombatMovement.Output(
                                0.0F, 0.0F, false, false, output.leashExceeded());
                    }
                } else {
                    output = new CombatMovement.Output(
                            0.0F, 0.0F, false, false, output.leashExceeded());
                }
            }
        }
        if (!spec.isDuel() && !simplePve.dangerous() && !creeperBlastEscape) {
            CombatTarget kiteCreeper = kiteCreeperLocked();
            if (kiteCreeper != null && target != null && target.alive()) {
                double creeperLength = Math.hypot(
                        kiteCreeper.relativeX(), kiteCreeper.relativeZ());
                double targetLength = Math.hypot(target.relativeX(), target.relativeZ());
                if (creeperLength > 1.0E-6 && targetLength > 1.0E-6) {
                    double awayX = -kiteCreeper.relativeX() / creeperLength;
                    double awayZ = -kiteCreeper.relativeZ() / creeperLength;
                    double towardX = target.relativeX() / targetLength;
                    double towardZ = target.relativeZ() / targetLength;
                    boolean inSpacingReach = target.distance() <= CombatReach.attackReach(target);
                    double desiredX;
                    double desiredZ;
                    if (inSpacingReach) {
                        // Attack is decided independently below; this only
                        // chooses movement. Back/side-step while the in-reach
                        // target is hit, without changing target or style.
                        desiredX = awayX;
                        desiredZ = awayZ;
                        double towardAway = desiredX * towardX + desiredZ * towardZ;
                        if (towardAway > 0.35) {
                            desiredX -= towardX * towardAway;
                            desiredZ -= towardZ * towardAway;
                        }
                    } else {
                        // Do not idle/freeze at zero attacks: approach the
                        // nearest target while staying outside the blast. The
                        // creeper constraint bends the path away only when it
                        // is actually close or directly between us and target.
                        desiredX = towardX;
                        desiredZ = towardZ;
                        double safe = CombatCreeperPolicy.blastRadius(kiteCreeper.creeperPowered())
                                + SimplePvePolicy.CLOSE_MARGIN
                                + 0.5;
                        double towardCreeper = towardX * (-awayX) + towardZ * (-awayZ);
                        boolean creeperBetween = towardCreeper > 0.35
                                && kiteCreeper.distance() < target.distance() + 1.0;
                        if (creeperBetween || creeperLength < safe) {
                            double perpX = -awayZ;
                            double perpZ = awayX;
                            double side = strafeDirection >= 0 ? 1.0 : -1.0;
                            desiredX = towardX * 0.35 + perpX * side * 0.9;
                            desiredZ = towardZ * 0.35 + perpZ * side * 0.9;
                        }
                    }
                    double desiredLength = Math.hypot(desiredX, desiredZ);
                    if (desiredLength > 1.0E-6) {
                        desiredX /= desiredLength;
                        desiredZ /= desiredLength;
                        double yawRadians = Math.toRadians(player.yaw());
                        double forward = -Math.sin(yawRadians) * desiredX
                                + Math.cos(yawRadians) * desiredZ;
                        double left = -Math.cos(yawRadians) * desiredX
                                - Math.sin(yawRadians) * desiredZ;
                        boolean hazardAhead = hazardAheadSafe();
                        boolean hazardBehind = hazardBehindSafe();
                        if ((forward > 0.0 && hazardAhead)
                                || (forward < 0.0 && hazardBehind)) {
                            forward = 0.0;
                            left = left >= 0.0
                                    ? CombatMovement.STRAFE_IMPULSE
                                    : -CombatMovement.STRAFE_IMPULSE;
                        }
                        output = new CombatMovement.Output(
                                (float) forward, (float) left, output.jump(), false,
                                output.leashExceeded());
                    }
                }
            }
        }
        if (!spec.isDuel()
                && rangedDrawBudgetBlocked
                && !simplePve.dangerous()
                && target != null
                && target.alive()) {
            // PvE-only distance-creation retreat. A duel that just latched
            // melee after a blocked draw must close the gap, not keep backing
            // away from the opponent.
            double awayX = -target.relativeX();
            double awayZ = -target.relativeZ();
            double length = Math.hypot(awayX, awayZ);
            if (length > 1.0E-6) {
                awayX /= length;
                awayZ /= length;
                CombatTarget retreatCreeper = null;
                for (CombatTarget candidate : scannedHostiles) {
                    if (candidate == null
                            || !candidate.alive()
                            || !candidate.creeper()
                            || candidate.swelling()
                            || candidate.creeperFuseTicks() >= 0
                            || candidate.distance() > 8.0) {
                        continue;
                    }
                    if (retreatCreeper == null
                            || candidate.distance() < retreatCreeper.distance()) {
                        retreatCreeper = candidate;
                    }
                }
                if (retreatCreeper != null) {
                    double cx = retreatCreeper.relativeX();
                    double cz = retreatCreeper.relativeZ();
                    double cl = Math.hypot(cx, cz);
                    if (cl > 1.0E-6) {
                        double towardCreeper = awayX * (cx / cl) + awayZ * (cz / cl);
                        if (towardCreeper > 0.2) {
                            // Do not retreat through the secondary creeper;
                            // use the perpendicular escape side.
                            double px = -cz / cl;
                            double pz = cx / cl;
                            double side = px * awayX + pz * awayZ >= 0.0 ? 1.0 : -1.0;
                            awayX = px * side;
                            awayZ = pz * side;
                        }
                    }
                }
                CombatTarget otherThreat = null;
                for (CombatTarget candidate : scannedHostiles) {
                    if (candidate == null
                            || !candidate.alive()
                            || candidate.creeper()
                            || candidate.entityId() == target.entityId()
                            || !(candidate.monster() || candidate.player())
                            || candidate.distance() > 5.0) {
                        continue;
                    }
                    if (otherThreat == null || candidate.distance() < otherThreat.distance()) {
                        otherThreat = candidate;
                    }
                }
                if (otherThreat != null) {
                    double ox = otherThreat.relativeX();
                    double oz = otherThreat.relativeZ();
                    double ol = Math.hypot(ox, oz);
                    if (ol > 1.0E-6) {
                        double towardOther = awayX * (ox / ol) + awayZ * (oz / ol);
                        if (towardOther > 0.2) {
                            double px = -oz / ol;
                            double pz = ox / ol;
                            double side = px * awayX + pz * awayZ >= 0.0 ? 1.0 : -1.0;
                            awayX = px * side;
                            awayZ = pz * side;
                        }
                    }
                }
                double desiredYaw = Math.toDegrees(Math.atan2(-awayX, awayZ));
                double yawError = Math.abs(PlayerAim.wrapDegrees(desiredYaw - player.yaw()));
                try {
                    // faceToward writes the actual player yaw; lookToward is
                    // the smooth first-person aim path and does not change the
                    // movement frame in the fake/arena bodies.
                    body.faceToward(awayX, 0.0, awayZ);
                } catch (Throwable ignored) {
                    // Movement still uses the away vector.
                }
                boolean hazardAhead = hazardAheadSafe();
                boolean facingAway = yawError <= 35.0;
                double forward = 0.0;
                double left = 0.0;
                boolean sprint = false;
                if (facingAway
                        && target.distance() < RANGED_KITE_MAX_DISTANCE
                        && !hazardAhead) {
                    forward = 1.0;
                    sprint = true;
                } else if (facingAway && hazardAhead) {
                    left = strafeDirection >= 0
                            ? CombatMovement.STRAFE_IMPULSE
                            : -CombatMovement.STRAFE_IMPULSE;
                }
                // While the yaw is still turning we deliberately emit no
                // forward input; the next tick can sprint in the new frame.
                output = new CombatMovement.Output(
                        (float) forward, (float) left, output.jump(),
                        sprint, output.leashExceeded());
            }
        }
        if (!creeperBlastEscape && duelProjectileActive) {
            // C1a owns the local movement frame for one tick: lateral/back
            // evade, or a stationary shield brace facing the projectile
            // source. The body probe already folded water/cliff/choke into
            // EvadeSpace; keep only a last-tick hazard clamp.
            float forward = duelProjectile.movement().forward();
            float left = duelProjectile.movement().left();
            boolean jump = duelProjectile.movement().jump();
            if (duelProjectile.evading()) {
                if ((forward > 0.0F && hazardAheadSafe())
                        || (forward < 0.0F && hazardBehindSafe())) {
                    forward = 0.0F;
                    left = left >= 0.0F
                            ? (float) CombatMovement.STRAFE_IMPULSE
                            : (float) -CombatMovement.STRAFE_IMPULSE;
                    jump = false;
                }
            } else {
                // Shield hold: stop walking so the facing write is not
                // immediately undone by a target-approach turn.
                forward = 0.0F;
                left = 0.0F;
                jump = false;
            }
            output = new CombatMovement.Output(
                    forward, left, jump, false, output.leashExceeded());
        }
        if (creeperBlastEscape || duelProjectileActive) {
            // Local safety (blast escape / C1a projectile evade) owns this
            // tick. Cancel any stale route so it cannot resume after the
            // emergency instead of replanning from the new position.
            if (combatNav != null) {
                combatNav.cancelIfActive();
            }
        } else {
            CombatNavService.Move duelNavMove = combatNavDuelMoveLocked(player);
            if (duelNavMove != null && !duelNavMove.hold()) {
                // The navigator owns horizontal movement for this tick. Attack,
                // aim, shield and ranged edges ran above and are never touched
                // here.
                output = new CombatMovement.Output(
                        duelNavMove.forward(),
                        duelNavMove.left(),
                        duelNavMove.jump() || output.jump(),
                        duelNavMove.sprint(),
                        output.leashExceeded());
            } else if (duelNavMove != null) {
                // HOLD: keep the local CombatMovement spacing below; nav has
                // no route to contribute. This restores the 2.6-3.0 strafe /
                // backoff instead of zeroing it at the attack-band boundary.
            } else if (player.health() > 0.0F
                    && player.health() <= DUEL_NAV_RETREAT_HEALTH) {
                // No route to the retreat ring (capture edge/no_path). The
                // duel has no RETREATING state, so the local fallback must
                // still back away instead of sprinting toward the opponent.
                output = CombatMovement.decide(new CombatMovement.Observation(
                        target.distance(),
                        spec.radius(),
                        true,
                        strafeDirection,
                        false,
                        player.onGround(),
                        player.inWater(),
                        player.inLava(),
                        player.onClimbable(),
                        hazardAheadSafe(),
                        hazardBehindSafe(),
                        false,
                        false,
                        false));
            } else if (!critJumpHoldActive(target)
                    && CombatStepUp.shouldJump(
                            player.onGround(),
                            player.inWater(),
                            player.inLava(),
                            player.onClimbable(),
                            output.forward(),
                            stepUpAheadSafe(),
                            CombatStepUp.targetVisibleOrAbove(
                                    target.hasLos(), target.relativeY()))) {
                // No navigator route (flag off, no path, or unsafe fallback):
                // the local policy must still step up a one-block obstacle
                // instead of pressing forward into it forever.
                output = new CombatMovement.Output(
                        output.forward(),
                        output.left(),
                        true,
                        output.sprint(),
                        output.leashExceeded());
            }
        }
        if (critJumpHoldActive(target)) {
            // Final guard: later spacing/formation overrides must not re-sprint
            // or re-jump after the crit jump has started.
            output = new CombatMovement.Output(
                    output.forward(),
                    output.left(),
                    tickCounter == critJumpStartedTick,
                    false,
                    output.leashExceeded());
        }
        if (spec.isDuel() && (duelSprintResetEnabled || duelWTapEnabled)) {
            // C2 input-only melee tech: one tick after a successful vanilla
            // attack, release sprint and (optionally) forward. No packet is
            // forged and no hit is added; the flags off leave output untouched.
            CombatMovementTech.Output tech = CombatMovementTech.decide(
                    new CombatMovementTech.Observation(
                            duelSprintResetEnabled,
                            duelWTapEnabled,
                            true,
                            attackedCurrentTarget && tickCounter - lastAttackTick == 1,
                            blocking || usingShield,
                            player.usingItem(),
                            creeper.retreat() || creeper.sprintRetreat(),
                            output.sprint()));
            if (tech.active()) {
                c2ActionReason = tech.reason();
                output = new CombatMovement.Output(
                        tech.dropForward() ? 0.0F : output.forward(),
                        output.left(),
                        output.jump(),
                        false,
                        output.leashExceeded());
            }
        }
        movement = output;
        lastTickFacts = new TickFacts(
                tickCounter,
                state,
                target.distance(),
                target.inReach(),
                target.hasLos(),
                charged,
                aimReady,
                attackWindow,
                canAttack,
                jumpRequested,
                switchedWeapon,
                blocking,
                usingShield,
                shieldReady,
                playerPaused,
                otherCreeperDanger,
                creeper,
                output,
                formation,
                positioning,
                creeperState,
                lineOrder,
                formationDecision,
                targetType,
                targetEntityId,
                activeStyle,
                weaponSlot,
                player.selectedSlot(),
                player.usingItem(),
                player.useItemId(),
                nearestHostileType == null ? Double.POSITIVE_INFINITY : nearestHostileDistance,
                nearestHostileType,
                attacks,
                null,
                player.attackStrength(),
                axeEligibleThisTick,
                axeProjectedStrength,
                axeHoldTicks,
                lastAttackSlot,
                styleSwitchReason,
                axeExitReason,
                attackGate,
                denyReason,
                measuredTps,
                tickGapMs);
        try {
            body.applyInput(output.forward(), output.left(), output.jump(), output.sprint());
        } catch (Throwable ignored) {
            // The movement-input event applies the same output again.
        }
    }

    // ------------------------------------------------------------------
    // PvE: shared policy kernel (facts -> engine -> plan -> apply)
    // ------------------------------------------------------------------

    /**
     * The whole PvE tick. Facts are built from the scan/body data already
     * sampled this tick, the pure {@link CombatPolicyEngine} decides once, and
     * this method applies that single plan. No legacy PvE style, shield,
     * ranged, attack or movement branch runs afterwards.
     */
    private void pveFightingTickLocked(
            CombatBody.PlayerState player, double projectileImpactTicks) {
        pveWeaponChangedThisTick = false;
        pveAttackedThisTick = false;
        pveJumpApplied = false;
        pveEvading = false;
        if (target == null) {
            finishDoneLocked("no_targets");
            return;
        }
        // C1a: bounded prediction of every incoming projectile. With the flag
        // off this is empty and the legacy linear parry value is used exactly
        // as before.
        List<ProjectilePredictor.Prediction> incoming = scanIncomingProjectilesLocked(player);
        double effectiveImpactTicks = incoming.isEmpty()
                ? projectileImpactTicks
                : ProjectilePredictor.nearestImpactTicks(incoming);
        boolean drawLive = activeStyle == CombatPvpPolicy.Style.RANGED
                && rangedDrawInProgress;
        boolean crossbowQuickShotPending = activeStyle == CombatPvpPolicy.Style.RANGED
                && loadout.crossbowCharged()
                && loadout.rangedChoice() == CombatLoadout.RangedChoice.CROSSBOW;
        if (!drawLive && !crossbowQuickShotPending) {
            // Face the current target before planning so the policy's local
            // forward/left frame is aligned. A live draw deliberately does not
            // track the target every tick; only the last-tick aim edge does.
            boolean facingWritten = false;
            try {
                body.lookToward(target.relativeX(), target.relativeY(), target.relativeZ());
                facingWritten = true;
            } catch (Throwable ignored) {
                // Best-effort facing; keep the sampled state.
            }
            if (facingWritten) {
                try {
                    player = body.playerState();
                } catch (Throwable ignored) {
                    // Keep the tick-start sample.
                }
            }
        }
        // LOS is cosmetic: no decision below reads it.
        if (rangedCooldownTicks > 0) {
            rangedCooldownTicks--;
        }
        boolean usingRangedItem = player.usingItem() && isRangedUseItem(player.useItemId());
        rangedDrawInProgress = usingRangedItem && rangedDrawTargetId == target.entityId();
        rangedDrawStartedThisTick = false;
        if (!usingRangedItem) {
            rangedDrawTargetId = -1;
        }
        if (player.blocking() || usingShieldSafe()) {
            shieldUseTicks++;
        } else {
            shieldUseTicks = 0;
        }
        double aimError = Double.POSITIVE_INFINITY;
        int ballisticHitTick = -1;
        if (usingRangedItem && rangedDrawInProgress) {
            CombatBallistics.Look look = ballisticLookLocked();
            aimError = Math.max(
                    Math.abs(PlayerAim.wrapDegrees(look.yaw() - player.yaw())),
                    Math.abs(look.pitch() - player.pitch()));
            ballisticHitTick = look.flightTicks();
        }
        CombatFacts facts = buildPveFacts(
                player,
                effectiveImpactTicks,
                aimError,
                ballisticHitTick,
                usingRangedItem,
                incoming);
        pveLastFacts = facts;
        CombatPolicyState state = pvePolicyState();
        CombatPlan plan = CombatPolicyEngine.decide(pvePolicy, facts, state);
        pveLastPlan = plan;
        applyPvePlanLocked(player, facts, plan, effectiveImpactTicks, usingRangedItem);
        if (!active) {
            // A terminal plan (low_health distance/timeout, retreat_blocked)
            // clears the target inside apply; do not record a tick against it.
            return;
        }
        updatePveStateLocked(plan);
        recordPveTickFactsLocked(player, facts, plan);
    }

    private CombatFacts buildPveFacts(
            CombatBody.PlayerState player,
            double projectileImpactTicks,
            double aimError,
            int ballisticHitTick,
            boolean usingRangedItem,
            List<ProjectilePredictor.Prediction> incoming) {
        List<CombatTarget> candidates = CombatTargetPlanner.legalCandidates(
                scannedHostiles,
                spec.opponent(),
                allowlist,
                spec.radius() * CombatTargetPlanner.LEASH_MULTIPLIER,
                spec.targetProfile());
        int chargeTicks = loadout.rangedChoice() == CombatLoadout.RangedChoice.CROSSBOW ? 25 : 20;
        ProjectilePredictor.Prediction nearestProjectile =
                ProjectilePredictor.nearest(incoming);
        UUID projectileOwner = nearestProjectile == null
                ? projectileOwnerSafe()
                : nearestProjectile.ownerUuid();
        return new CombatFacts(
                tickCounter,
                player,
                loadout,
                activeStyle,
                candidates,
                scannedHostiles,
                target,
                pveLastAttackTicks,
                projectileImpactTicks,
                projectileOwner,
                shieldOperationalLocked(),
                shieldUseTicks,
                usingRangedItem ? player.useTicks() : 0,
                rangedDrawTargetId,
                chargeTicks,
                aimError,
                ballisticHitTick,
                pveWeaponChangedThisTick,
                playerPaused || thirdPartyNearby,
                tickCounter <= rangedSafeUntilTick,
                spec.radius() * CombatTargetPlanner.LEASH_MULTIPLIER,
                hazardAheadSafe(),
                hazardBehindSafe(),
                spec.resolvedOutputMode().stance(),
                spec.resolvedOutputMode().shieldPolicy(),
                incoming,
                // C1b reuses the same local probe for the terrain-safe orbit
                // direction and the crit-jump headroom; C1a needs it for the
                // projectile evade. With both features off no probe is made.
                projectileDefenseEnabled || combatExecutionEnabled
                        ? evadeSpaceSafe()
                        : ProjectileDefense.EvadeSpace.UNSAFE,
                spec.retreatHealth());
    }

    private CombatPolicyState pvePolicyState() {
        int noProgress = Math.max(0, tickCounter - lastProgressTick);
        return new CombatPolicyState(
                spec.mode(),
                targetEntityId,
                activeStyle,
                pveLastAction,
                styleTicks,
                pveTicksInTarget,
                noProgress,
                pveRangedNoProgressTicks,
                pveRangedGiveUpUntilTick,
                pveCommitUntilTick,
                pveLastAttackTicks);
    }

    private void applyPvePlanLocked(
            CombatBody.PlayerState player,
            CombatFacts facts,
            CombatPlan plan,
            double projectileImpactTicks,
            boolean usingRangedItem) {
        boolean lowHealthPlan = plan.action() == CombatPlan.Action.RETREAT
                && plan.reason() != null
                && plan.reason().contains("low_health");
        boolean enteredRetreatThisTick = false;
        if (lowHealthPlan) {
            if (!CombatStatus.RETREATING.equals(state)) {
                beginPveRetreatLocked(player);
                enteredRetreatThisTick = true;
            }
        } else if (CombatStatus.RETREATING.equals(state)) {
            state = CombatStatus.FIGHTING;
        }
        if (plan.targetEntityId() > 0 && plan.targetEntityId() != targetEntityId) {
            CombatTarget next = findById(scannedHostiles, plan.targetEntityId());
            if (next != null) {
                updateTargetLocked(next);
                pveTicksInTarget = 0;
                // The policy may switch targets between scans. Refresh the
                // world-feet snapshot here, otherwise the next movement tick
                // sees an entity-id mismatch and cancels the navigator route.
                recordCombatNavTargetLocked(player);
            }
        }
        if (target == null) {
            finishDoneLocked("no_targets");
            return;
        }
        if (plan.style() != activeStyle) {
            setStyleLocked(plan.style(), pveStyleReason(plan));
        }
        boolean switchedWeapon = false;
        if (plan.style() == CombatPvpPolicy.Style.RANGED) {
            int rangedSlot = loadout.rangedSlot();
            if (rangedSlot >= 0 && player.selectedSlot() != rangedSlot) {
                try {
                    body.selectHotbar(rangedSlot);
                    weaponSlot = rangedSlot;
                    weapon = loadout.rangedId();
                    switchedWeapon = true;
                } catch (Throwable ignored) {
                    // A later tick retries the equip; melee remains available.
                }
            }
        } else {
            boolean plannedMelee = weaponSlot >= 0
                    && weaponSlot != loadout.bowSlot()
                    && weaponSlot != loadout.crossbowSlot();
            if (plannedMelee) {
                // The start-up loadout already chose the requested weapon
                // (axe preference, explicit item, sword fallback). Only correct
                // a hotbar that moved; never overwrite that choice with the
                // generic sword-first helper.
                if (player.selectedSlot() != weaponSlot) {
                    try {
                        body.selectHotbar(weaponSlot);
                        weapon = idAt(hotbar, weaponSlot);
                        switchedWeapon = true;
                    } catch (Throwable ignored) {
                        // A later tick retries.
                    }
                }
            } else {
                switchedWeapon = switchToMeleeWeaponLocked(pveStyleReason(plan));
            }
        }
        if (switchedWeapon) {
            pveWeaponChangedThisTick = true;
        }
        // M3c cadence observation happens every tick (not only on a swing) so
        // entering/leaving the melee range and the diagnostics stay current.
        updateAttackScheduleLocked(player);
        boolean drawing = usingRangedItem && rangedDrawTargetId == target.entityId();
        boolean cancelledRangedForShield = false;
        if (plan.cancelDraw() && usingRangedItem) {
            boolean parryRaise = plan.shield().raise();
            cancelRangedUseLocked(player, pveStyleReason(plan));
            drawing = false;
            rangedDrawTargetId = -1;
            cancelledRangedForShield = parryRaise;
        }
        if (cancelledRangedForShield) {
            // The bow is released this tick; the shield use is acquired on the
            // next tick instead of issuing two right-click operations in one
            // tick. This is the explicit release-then-reacquire contract.
            pvePendingShieldRaise = true;
        }
        // Shield edges. The shared use lock is the single right-click owner:
        // a shield release can never release a live bow, and a fresh bow draw
        // only starts after any shield use has been explicitly released.
        CombatPlan.ShieldPlan shield = plan.shield();
        boolean projectileShieldPlan = ProjectileDefense.reasonIsShield(plan.reason())
                && facts.incomingProjectile()
                && (shield.raise() || shield.hold());
        if (projectileShieldPlan) {
            // Face before the use edge so the first blocking tick already has
            // the projectile-source bearing (legacy owner-facing ran after).
            faceProjectileSourceLocked(facts, player);
        }
        boolean releasedShieldThisTick = false;
        if (shield.release()) {
            if (releaseShieldLocked()) {
                shieldUseTicks = 0;
                releasedShieldThisTick = true;
                if (attackSchedulingEnabled()) {
                    // M3c shield -> attack order: record the real deactivation
                    // so the next swing can wait ~100 ms.
                    attackScheduler.onShieldReleased(tickCounter);
                }
            }
        }
        if (!shield.raise()) {
            pvePendingShieldRaise = false;
        }
        // Mirror the reference deactivate -> attack -> reactivate order: do
        // not re-raise for a few ticks after a successful melee swing. A
        // creeper, an EVADE, a ranged guard, or an imminent projectile keeps
        // the local safety decision untouched.
        boolean schedulerShieldHold = shield.raise()
                && attackSchedulingEnabled()
                && plan.style() == CombatPvpPolicy.Style.MELEE
                && !target.creeper()
                && plan.action() != CombatPlan.Action.EVADE
                && facts.blastCreeper() == null
                && facts.swellingCreeperNearby() == null
                && projectileImpactTicks < 0.0
                && !attackScheduler.shieldRaiseAllowed(tickCounter);
        if (shield.raise() && !schedulerShieldHold) {
            if (!usingShieldSafe()) {
                if (useLock.holds(CombatUseLock.Owner.RANGED)) {
                    // Never silently cancel an own draw for a shield. The
                    // engine already requested cancelDraw for a real warmup
                    // parry (handled above); otherwise keep drawing and retry
                    // the shield after the draw ends.
                    if (facts.projectileInsideWarmup()) {
                        cancelRangedUseLocked(player, pveStyleReason(plan));
                        drawing = false;
                        rangedDrawTargetId = -1;
                        pvePendingShieldRaise = true;
                    }
                } else if (!pvePendingShieldRaise && useShieldLocked()) {
                    shieldUseTicks = 0;
                } else if (!cancelledRangedForShield
                        && pvePendingShieldRaise
                        && useShieldLocked()) {
                    // The bow release was owned by the previous tick.
                    shieldUseTicks = 0;
                    pvePendingShieldRaise = false;
                }
            } else {
                pvePendingShieldRaise = false;
            }
            if (projectileImpactTicks >= 0.0 && !projectileShieldPlan) {
                faceProjectileOwnerLocked(facts);
            }
        } else if (schedulerShieldHold) {
            // A pending post-draw raise waits with the normal raise; it must
            // not fire on the next tick behind the scheduler's back.
            pvePendingShieldRaise = false;
        }
        if (useLock.holds(CombatUseLock.Owner.SHIELD)) {
            holdUseKeyLocked(
                    CombatUseLock.Owner.SHIELD,
                    shield.active() && !shield.release());
        }
        telemetryShieldRequested = shield.raise() || shield.hold();
        telemetryCreeperDanger = facts.blastCreeper() != null;
        // Ranged edges: release, start, aim. The release edge is checked
        // first so no start/aim/shield branch can suppress a charged shot.
        if (plan.style() == CombatPvpPolicy.Style.RANGED
                && plan.releaseDraw()
                && drawing) {
            if (useLock.holds(CombatUseLock.Owner.RANGED)) {
                // Aiming is best-effort here; a charged release edge must not
                // be suppressed by a one-tick alignment miss.
                aimBallisticallyLocked(player);
                releasePveArrowLocked(player);
            }
        } else if (plan.style() == CombatPvpPolicy.Style.RANGED && plan.startDraw()) {
            if (useLock.holds(CombatUseLock.Owner.SHIELD) || releasedShieldThisTick) {
                // The plan wants a draw while a shield use is still live.
                // Release/keep the shield first; the draw starts on a later
                // tick instead of issuing shield release + bow use together.
                if (useLock.holds(CombatUseLock.Owner.SHIELD)) {
                    if (releaseShieldLocked()) {
                        shieldUseTicks = 0;
                    }
                }
            } else if (loadout.crossbowCharged()
                    && loadout.rangedChoice() == CombatLoadout.RangedChoice.CROSSBOW) {
                // Aim on this edge even when the hotbar just moved, but never
                // fire until the crossbow is actually held: the equip tick only
                // selects the slot, the shot lands on the next tick.
                boolean held = !switchedWeapon
                        && weaponSlot == loadout.rangedSlot()
                        && player.selectedSlot() == loadout.rangedSlot();
                if (held) {
                    boolean aligned = aimBallisticallyLocked(player);
                    if (!aligned) {
                        rangedQuickShotAimTicks++;
                    }
                    if (aligned
                            || rangedQuickShotAimTicks
                                    >= RANGED_QUICK_SHOT_AIM_GRACE_TICKS) {
                        fireChargedCrossbowLocked(player);
                        rangedQuickShotAimTicks = 0;
                    }
                }
            } else if (!usingRangedItem
                    && loadout.rangedSlot() >= 0
                    && player.selectedSlot() == loadout.rangedSlot()
                    && useRangedLocked()) {
                rangedDrawTargetId = target.entityId();
                rangedDrawStartedThisTick = true;
                rangedDrawInProgress = true;
                holdUseKeyLocked(CombatUseLock.Owner.RANGED, true);
                if (plan.aim()) {
                    aimBallisticallyLocked(player);
                }
            }
        } else if (plan.style() == CombatPvpPolicy.Style.RANGED
                && plan.aim()
                && drawing) {
            if (useLock.holds(CombatUseLock.Owner.RANGED)) {
                aimBallisticallyLocked(player);
            }
        }
        if (rangedDrawTargetId < 0) {
            rangedDrawInProgress = false;
        } else {
            rangedDrawInProgress = rangedDrawTargetId == target.entityId();
        }
        // Attack is orthogonal to movement; the engine already applied the
        // shield/blast/reach/i-frame gates. M3c adds only a cadence gate and a
        // fresh target guard; crit/multi-target/creeper decisions are unchanged.
        boolean attacked = false;
        boolean jumpRequested = false;
        if (!plan.attack() || pveWeaponChangedThisTick) {
            // A latch only survives while the policy still wants a swing; a
            // shield/blast/retreat, reach gate or hotbar change cancels the
            // delayed crit.
            clearCritJumpLocked();
        }
        if (plan.attack() && !pveWeaponChangedThisTick) {
            CombatTarget attackTarget = facts.targetById(plan.targetEntityId());
            boolean scheduleReady = true;
            if (attackTarget != null) {
                if (attackSchedulingEnabled() && !attackTarget.creeper()) {
                    AttackScheduler.Window window = attackScheduler.window(
                            tickCounter,
                            currentWeaponId(player),
                            player.attackStrength(),
                            attackTarget.distance()
                                    <= CombatReach.attackReach(attackTarget));
                    attackScheduleState = window.state();
                    scheduleReady = window.canAttack();
                } else if (attackSchedulingEnabled()) {
                    attackScheduleState = AttackScheduler.STATE_CREEPER_BYPASS;
                }
                if (attackSchedulingEnabled()) {
                    CombatTargetGuard.Verdict verdict =
                            validateAttackTargetLocked(attackTarget);
                    targetGuardState = guardStateToken(verdict.result());
                    if (!verdict.ok()) {
                        scheduleReady = false;
                        if (combatExecutionEnabled) {
                            hitValidationReason = switch (verdict.result()) {
                                case TARGET_LOST, TARGET_CHANGED -> "target_moved";
                                case OUT_OF_REACH -> verdict.reason();
                                default -> "target_moved";
                            };
                        }
                    }
                }
            }
            if (attackTarget != null
                    && scheduleReady
                    && !player.blocking()
                    && !usingShieldSafe()
                    && attackWeaponReadyLocked(player)) {
                if (attackTarget.creeper()) {
                    clearCritJumpLocked();
                    attacked = attackLocked(player, attackTarget, true);
                } else {
                    CombatCrit.State crit = critDecisionState(player, attackTarget);
                    // A jump that never leaves the ground (blocked input/plugin)
                    // must not loop forever: after one retry tick, drop the
                    // latch and use the legal grounded swing.
                    boolean critJumpStalled = critJumpHoldActive(attackTarget)
                            && player.onGround()
                            && (critJumpRetried || tickCounter > critJumpStartedTick + 1);
                    if (critJumpStalled) {
                        clearCritJumpLocked();
                    }
                    if (critJumpHoldActive(attackTarget) && CombatCrit.canCrit(crit)) {
                        // The jump reached its falling window: spend the
                        // charged swing as the real crit.
                        clearCritJumpLocked();
                        attacked = attackLocked(player, attackTarget, false);
                        if (!attacked) {
                            clearCritJumpLocked();
                        }
                    } else if (critJumpHoldActive(attackTarget)
                            && CombatCrit.shouldWaitForCrit(
                                    crit, tickCounter - critJumpStartedTick)) {
                        // Still rising: hold the charged hit instead of
                        // spending it on an ascending, non-crit swing.
                    } else {
                        // No live latch, or the target/state invalidated it.
                        boolean wasLatched = critJumpHoldActive(attackTarget);
                        clearCritJumpLocked();
                        if (CombatCrit.canCrit(crit)) {
                            attacked = attackLocked(player, attackTarget, false);
                        } else if (CombatCrit.shouldJump(crit)
                                && !critJumpStalled
                                && !legacyCritJumpStalled()
                                && (!combatExecutionEnabled
                                        || canStartPveCritJumpLocked(
                                                player, facts, plan, attackTarget))) {
                            jumpRequested = true;
                            startCritJumpLocked(attackTarget, wasLatched);
                        } else {
                            attacked = attackLocked(player, attackTarget, true);
                        }
                    }
                }
                if (attacked
                        && attackSchedulingEnabled()
                        && !attackTarget.creeper()) {
                    attackScheduler.onAttack(tickCounter, currentWeaponId(player));
                    attackScheduleState = AttackScheduler.STATE_COOLDOWN;
                }
            }
        }
        pveAttackedThisTick = attacked;
        // Movement.
        float forward = plan.movement().forward();
        float left = plan.movement().left();
        boolean sprint = plan.movement().sprint();
        boolean jump = plan.movement().jump() || jumpRequested;
        boolean projectileEvade = plan.action() == CombatPlan.Action.EVADE
                && ProjectileDefense.reasonIsProjectileDefense(plan.reason())
                && facts.blastCreeper() == null
                && facts.swellingCreeperNearby() == null;
        if (plan.action() == CombatPlan.Action.EVADE) {
            pveEvading = true;
            if (projectileEvade) {
                // The pure defense already chose the local direction from the
                // terrain-safe side; the creeper rewrite must not flatten it.
                // Keep a last-tick hazard clamp in case the sampled hazard
                // facts changed after the probe.
                forward = plan.movement().forward();
                left = plan.movement().left();
                sprint = plan.movement().sprint();
                jump = plan.movement().jump();
                if ((forward > 0.0F && hazardAheadSafe())
                        || (forward < 0.0F && hazardBehindSafe())) {
                    forward = 0.0F;
                    left = left >= 0.0F
                            ? (float) CombatMovement.STRAFE_IMPULSE
                            : (float) -CombatMovement.STRAFE_IMPULSE;
                    sprint = false;
                    jump = false;
                }
            } else {
                CombatTarget creeper = facts.blastCreeper();
                if (creeper == null) {
                    // A swelling (not yet final-fuse) creeper owns the SimplePve
                    // evade too; face away from that body, not from the target.
                    creeper = facts.swellingCreeperNearby();
                }
                boolean backpedal = plan.movement().forward() < 0.0F;
                boolean sprintAway = plan.movement().forward() > 0.0F;
                if (creeper != null) {
                    try {
                        if (sprintAway) {
                            // Turn immediately so forward+1 is a real retreat on
                            // this tick; a stepped turn would spend the short fuse
                            // running sideways/toward the creeper.
                            body.faceToward(
                                    -creeper.relativeX(),
                                    -creeper.relativeY(),
                                    -creeper.relativeZ());
                        } else {
                            // Backpedal keeps the creeper in front; a shield parry
                            // is bearing-gated, so face it immediately too.
                            body.faceToward(
                                    creeper.relativeX(),
                                    creeper.relativeY(),
                                    creeper.relativeZ());
                        }
                    } catch (Throwable ignored) {
                        // The movement input still runs along the old facing.
                    }
                }
                if (backpedal) {
                    forward = -1.0F;
                    left = plan.movement().left();
                    sprint = false;
                    jump = plan.movement().jump();
                    if (hazardBehindSafe()) {
                        forward = 0.0F;
                        left = left >= 0.0F
                                ? (float) CombatMovement.STRAFE_IMPULSE
                                : (float) -CombatMovement.STRAFE_IMPULSE;
                        jump = false;
                    }
                } else if (sprintAway) {
                    if (hazardAheadSafe()) {
                        forward = 0.0F;
                        left = strafeDirection >= 0
                                ? (float) CombatMovement.STRAFE_IMPULSE
                                : (float) -CombatMovement.STRAFE_IMPULSE;
                        sprint = false;
                    } else {
                        forward = 1.0F;
                        left = 0.0F;
                        sprint = true;
                    }
                } else {
                    // Last-resort shield fallback or already outside the blast:
                    // hold position and face the creeper.
                    forward = 0.0F;
                    left = 0.0F;
                    sprint = false;
                }
            }
        }
        CombatNavService.Move navMove = projectileEvade
                ? null
                : combatNavMove(player, facts, plan, lowHealthPlan);
        if (navMove != null && !navMove.hold()) {
            // The navigator owns only forward/left/jump/sprint for this tick.
            // Attack/aim/shield/ranged edges already ran above.
            forward = navMove.forward();
            left = navMove.left();
            jump = navMove.jump() || jump;
            sprint = navMove.sprint();
            pveEvading = false;
        } else if (navMove != null) {
            // HOLD means "the navigator has no route to add", not "stand
            // still". Keep the policy's local spacing (band hold/strafe,
            // backoff, repel) so the attack band does not become a no-move
            // stance. The nav route is already dormant for HOLD.
            pveEvading = false;
        } else if (!critJumpHoldActive(target)
                && !pveEvading
                && CombatStepUp.shouldJump(
                        player.onGround(),
                        player.inWater(),
                        player.inLava(),
                        player.onClimbable(),
                        forward,
                        stepUpAheadSafe(),
                        CombatStepUp.targetVisibleOrAbove(
                                target.hasLos(), target.relativeY()))) {
            // No navigator route: keep the local step-up fallback so a wall
            // or one-block ledge does not pin the bot in place.
            jump = true;
        } else if (jump && (!player.onGround()
                || player.inWater()
                || player.inLava()
                || player.onClimbable())) {
            jump = false;
        }
        boolean critHold = critJumpHoldActive(target);
        if (critHold) {
            // Vanilla crits require "not sprinting"; keep the charged hit for
            // the falling window instead of sprint-cancelling it. The jump bit
            // is one-shot: keep it on the start tick and drop it afterwards so
            // the ascent is not restarted.
            sprint = false;
            if (tickCounter != critJumpStartedTick) {
                jump = false;
            }
        }
        if (navMove == null || navMove.hold()) {
            left = combatStrafePveLeftLocked(facts, plan, forward, left);
        }
        pveJumpApplied = jump;
        movement = new CombatMovement.Output(forward, left, jump, sprint, false);
        try {
            body.applyInput(forward, left, jump, sprint);
        } catch (Throwable ignored) {
            // The movement-input event applies the same output again.
        }
        if (lowHealthPlan) {
            retreatTicks++;
            if (!enteredRetreatThisTick
                    && target != null
                    && target.distance() > RETREAT_DISTANCE) {
                finishDoneLocked("low_health");
                return;
            }
            if (retreatTicks >= RETREAT_MAX_TICKS) {
                finishDoneLocked("low_health");
                return;
            }
            double dx = player.x() - lastRetreatX;
            double dz = player.z() - lastRetreatZ;
            if (dx * dx + dz * dz < RETREAT_STUCK_DISTANCE * RETREAT_STUCK_DISTANCE) {
                retreatStuckTicks++;
                if (retreatStuckTicks >= RETREAT_STUCK_TICKS) {
                    finishDoneLocked("retreat_blocked");
                }
            } else {
                retreatStuckTicks = 0;
                lastRetreatX = player.x();
                lastRetreatZ = player.z();
            }
        }
    }

    /**
     * M3c mode selection and movement. Low-health retreat is RETREAT; ranged
     * and a creeper hit-and-run are KITE; a melee target outside the hold band
     * is CHASE and inside it is HOLD. The pure {@link CombatNavModeSelector}
     * owns the rules; this method only supplies the current facts and falls
     * back completely when no mode applies or the route target is unavailable.
     */
    private CombatNavService.Move combatNavMove(
            CombatBody.PlayerState player,
            CombatFacts facts,
            CombatPlan plan,
            boolean retreating) {
        if (combatNav == null || !combatNav.enabled()) {
            return null;
        }
        if (!combatNavTargetValid()) {
            return null;
        }
        boolean withinLeash = spec.radius() <= 0
                || target.distance() <= spec.radius() * CombatMovement.LEASH_MULTIPLIER;
        return combatNavMoveForLocked(player, new CombatNavModeSelector.Input(
                retreating,
                target.alive(),
                target.creeper(),
                facts != null && facts.blastCreeper() != null,
                facts != null && facts.swellingCreeperNearby() != null,
                plan == null ? null : plan.style(),
                plan == null ? null : plan.action(),
                target.distance(),
                combatNavAttackReachLocked(),
                CombatNavService.MAX_TARGET_DISTANCE,
                withinLeash,
                target.hasLos(),
                CombatAttackability.swing(target, 0).ok()));
    }

    /**
     * C3 duel/PvP mode selection. The same shared
     * {@link CombatNavModeSelector} rules apply, but the PvE creeper/hit-and-run
     * special cases are deliberately not injected: a duel target is an
     * opponent body, not a creeper sub-policy. Low health retreats, RANGED
     * with LOS kites, a visible in-reach melee target holds, and everything
     * else (no LOS, too far, behind a wall) chases a target-visible stand
     * cell. Arena/leash/allowlist stay owned by this controller; only the
     * validated {@link #target} reaches the navigator.
     */
    private CombatNavService.Move combatNavDuelMoveLocked(CombatBody.PlayerState player) {
        if (combatNav == null || !combatNav.enabled()) {
            return null;
        }
        if (!combatNavTargetValid()) {
            return null;
        }
        boolean withinLeash = spec.radius() <= 0
                || target.distance() <= spec.radius() * CombatMovement.LEASH_MULTIPLIER;
        boolean retreating = player.health() > 0.0F
                && player.health() <= DUEL_NAV_RETREAT_HEALTH;
        CombatPlan.Action action = activeStyle == CombatPvpPolicy.Style.RANGED
                ? CombatPlan.Action.RANGED
                : CombatPlan.Action.MELEE;
        return combatNavMoveForLocked(player, new CombatNavModeSelector.Input(
                retreating,
                true,
                false,
                false,
                false,
                activeStyle,
                action,
                target.distance(),
                combatNavAttackReachLocked(),
                CombatNavService.MAX_TARGET_DISTANCE,
                withinLeash,
                target.hasLos(),
                CombatAttackability.swing(target, 0).ok()));
    }

    /**
     * Shared HOLD boundary for combat navigation. This is exactly the centre
     * budget used by the melee attack gate; there is no second 2.95 cutoff.
     * HOLD therefore stops only where the final C1b AABB check can still
     * produce a legal swing, and anything farther away CHASEs (or the local
     * forward/step-up fallback closes the gap).
     */
    private double combatNavAttackReachLocked() {
        return CombatReach.attackReach(target);
    }

    /** Shared target validity/route-cancel gate for both PvE and duel nav. */
    private boolean combatNavTargetValid() {
        if (target == null || !target.alive() || target.health() <= 0.0F) {
            if (combatNav != null) {
                combatNav.cancelIfActive();
            }
            return false;
        }
        return true;
    }

    /** Shared mode -> navigator tick for both PvE and duel. */
    private CombatNavService.Move combatNavMoveForLocked(
            CombatBody.PlayerState player, CombatNavModeSelector.Input input) {
        CombatNavModeSelector.Mode selected = CombatNavModeSelector.select(input);
        CombatNavMode mode = switch (selected) {
            case CHASE -> CombatNavMode.CHASE;
            case HOLD -> CombatNavMode.HOLD;
            case KITE -> CombatNavMode.KITE;
            case RETREAT -> CombatNavMode.RETREAT;
            case NONE -> null;
        };
        if (mode == null) {
            combatNav.cancelIfActive();
            return null;
        }
        CombatNavTarget navTarget = combatNavTarget();
        if (navTarget == null) {
            combatNav.cancelIfActive();
            return null;
        }
        return combatNav.tick(navTarget, player.yaw(), mode, combatNavThreats());
    }

    /**
     * Secondary hostile snapshots from the same scan as the primary target.
     * Players, pets/passives, allowlisted/protected entities, dead bodies and
     * the primary target itself are filtered out by
     * {@link CombatNavThreatCapture}; this method only supplies the scan-time
     * player pose and the configured collection radius.
     */
    private List<CombatNavThreat> combatNavThreats() {
        if (combatNav == null
                || target == null
                || !combatNavTargetPositionValid) {
            return List.of();
        }
        return CombatNavThreatCapture.fromScan(
                scannedHostiles,
                combatNavScanPlayerX,
                combatNavScanPlayerY,
                combatNavScanPlayerZ,
                combatNavScanEyeHeight,
                target.entityId(),
                combatNav.secondaryThreatRadius());
    }

    /**
     * Per-tick M3c cadence observation. This runs whether or not the policy
     * asked for an attack, because the range-entry latch must not depend on the
     * plan flag. A creeper keeps its local hit-and-run timing and is marked as
     * a scheduler bypass rather than being delayed here.
     */
    private void updateAttackScheduleLocked(CombatBody.PlayerState player) {
        if (!attackSchedulingEnabled()) {
            attackScheduleState = AttackScheduler.STATE_DISABLED;
            targetGuardState = AttackScheduler.STATE_DISABLED;
            return;
        }
        if (target == null) {
            attackScheduleState = AttackScheduler.STATE_IDLE;
            targetGuardState = AttackScheduler.STATE_IDLE;
            return;
        }
        boolean inRange = target.distance() <= CombatReach.attackReach(target);
        if (target.creeper()) {
            attackScheduler.observeRange(inRange, tickCounter);
            attackScheduleState = AttackScheduler.STATE_CREEPER_BYPASS;
            return;
        }
        attackScheduleState = attackScheduler
                .window(
                        tickCounter,
                        currentWeaponId(player),
                        player.attackStrength(),
                        inRange)
                .state();
    }

    /**
     * C1b swing-time validation. It runs inside {@link #attackLocked} for both
     * PvE and duel, so every attack path passes the same fresh AABB/LOS/latency
     * check. Unlike the M3c guard this does not cancel the navigation route: a
     * legal hit may simply need another tick to close/re-aim, and the route
     * remains useful. A vanished target is resolved by the next scan.
     */
    private CombatHitValidation.Verdict validateSwingHitLocked(
            CombatTarget attackTarget) {
        double maxDistance = spec != null && spec.radius() > 0
                ? Math.min(CombatTargetGuard.MAX_TARGET_DISTANCE, spec.radius())
                : CombatTargetGuard.MAX_TARGET_DISTANCE;
        CombatTarget fresh = null;
        try {
            fresh = body.combatTargetById(attackTarget.entityId(), maxDistance);
        } catch (Throwable ignored) {
            fresh = null;
        }
        int latencyTicks;
        try {
            latencyTicks = body.serverPositionLagTicks();
        } catch (Throwable ignored) {
            latencyTicks = 0;
        }
        CombatHitValidation.Verdict verdict =
                CombatHitValidation.validate(attackTarget, fresh, latencyTicks);
        hitValidationReason = verdict.reason();
        return verdict;
    }

    /**
     * M3c fresh attack guard. Reads the live entity by id immediately before
     * the swing (the look already ran earlier in this PvE tick). A gone,
     * changed or beyond-cap target cancels the combat navigation route; a
     * same-target out-of-reach result keeps the route so CHASE can close.
     */
    private CombatTargetGuard.Verdict validateAttackTargetLocked(
            CombatTarget attackTarget) {
        double maxDistance = spec.radius() > 0
                ? Math.min(CombatTargetGuard.MAX_TARGET_DISTANCE, spec.radius())
                : CombatTargetGuard.MAX_TARGET_DISTANCE;
        CombatTarget fresh = null;
        try {
            fresh = body.combatTargetById(attackTarget.entityId(), maxDistance);
        } catch (Throwable ignored) {
            // Unreadable/vanished entity: fail closed as target_lost.
            fresh = null;
        }
        CombatTargetGuard.Verdict verdict = CombatTargetGuard.validate(
                attackTarget, fresh, maxDistance);
        targetGuardDetail = verdict.reason();
        targetGuardRouteCleared = false;
        if (verdict.result() == CombatTargetGuard.Result.TARGET_LOST
                || verdict.result() == CombatTargetGuard.Result.TARGET_CHANGED) {
            targetGuardRouteCleared = true;
            if (combatNav != null) {
                combatNav.cancelIfActive();
            }
        }
        return verdict;
    }

    private static String guardStateToken(CombatTargetGuard.Result result) {
        return switch (result) {
            case OK -> "ok";
            case TARGET_LOST -> "target_lost";
            case TARGET_CHANGED -> "target_changed";
            case OUT_OF_REACH -> "out_of_reach";
        };
    }

    /** Current melee item id for the cadence table; may be the main-hand fact. */
    private String currentWeaponId(CombatBody.PlayerState player) {
        if (weaponSlot >= 0) {
            String planned = idAt(hotbar, weaponSlot);
            if (planned != null) {
                return planned;
            }
        }
        return player == null ? null : player.mainHandItem();
    }

    /**
     * Converts the scan-time eye-relative target snapshot into real world feet.
     * The relative offsets must be combined with the player position from the
     * same scan, not the current tick: the player moves while the scan snapshot
     * is reused for up to {@link #SCAN_INTERVAL_TICKS} ticks.
     */
    private void recordCombatNavTargetLocked(CombatBody.PlayerState player) {
        CombatTarget current = target;
        if (current == null || !current.alive() || current.health() <= 0.0F) {
            combatNavTargetPositionValid = false;
            combatNavTargetPositionEntityId = -1;
            return;
        }
        double eyeHeight = CombatBody.DEFAULT_EYE_HEIGHT;
        try {
            double sampled = body.eyeHeight();
            if (Double.isFinite(sampled) && sampled > 0.0) {
                eyeHeight = sampled;
            }
        } catch (Throwable ignored) {
            // Keep the standing default.
        }
        double centreY = player.y() + eyeHeight + current.relativeY();
        combatNavTargetFeetX = player.x() + current.relativeX();
        combatNavTargetFeetY = centreY - current.height() / 2.0;
        combatNavTargetFeetZ = player.z() + current.relativeZ();
        combatNavTargetPositionEntityId = current.entityId();
        combatNavTargetPositionValid = true;
        combatNavScanPlayerX = player.x();
        combatNavScanPlayerY = player.y();
        combatNavScanPlayerZ = player.z();
        combatNavScanEyeHeight = eyeHeight;
    }

    /** World-feet nav target for the current target, or {@code null} if not scanned. */
    private CombatNavTarget combatNavTarget() {
        CombatTarget current = target;
        if (current == null
                || !combatNavTargetPositionValid
                || combatNavTargetPositionEntityId != current.entityId()) {
            return null;
        }
        return new CombatNavTarget(
                combatNavTargetFeetX,
                combatNavTargetFeetY,
                combatNavTargetFeetZ,
                current.velocityX(),
                current.velocityY(),
                current.velocityZ(),
                current.health(),
                current.alive(),
                current.type());
    }

    private void fireChargedCrossbowLocked(CombatBody.PlayerState player) {
        int rangedSlot = loadout.rangedSlot();
        if (!useRangedLocked()) {
            return;
        }
        try {
            rangedShots++;
            rangedCooldownTicks = 10;
            loadout = loadout.withCrossbowSpent();
        } catch (Throwable throwable) {
            releaseRangedLocked();
            return;
        }
        releaseRangedLocked();
        try {
            int next = loadout.rangedSlot();
            if (next >= 0 && next != rangedSlot) {
                body.selectHotbar(next);
                weaponSlot = next;
                weapon = loadout.rangedId();
                pveWeaponChangedThisTick = true;
            }
        } catch (Throwable ignored) {
            // The next tick's equip edge retries.
        }
    }

    private void releasePveArrowLocked(CombatBody.PlayerState player) {
        if (!releaseRangedLocked()) {
            return;
        }
        rangedDrawTargetId = -1;
        rangedDrawStartedThisTick = false;
        rangedDrawInProgress = false;
        rangedShots++;
        arrowsUsed++;
        rangedCooldownTicks = 10;
    }

    private void faceProjectileOwnerLocked(CombatFacts facts) {
        CombatTarget owner = facts.targetByUuid(facts.projectileOwnerUuid());
        if (owner == null && target != null && target.rangedWeapon()) {
            owner = target;
        }
        if (owner == null) {
            return;
        }
        try {
            body.faceToward(owner.relativeX(), owner.relativeY(), owner.relativeZ());
        } catch (Throwable ignored) {
            // Best-effort; the next projectile tick retries.
        }
    }

    private void updatePveStateLocked(CombatPlan plan) {
        pveLastAction = plan.action();
        if (plan.targetEntityId() != pveTicksTargetId) {
            pveTicksTargetId = plan.targetEntityId();
            pveTicksInTarget = 0;
        }
        pveTicksInTarget++;
        // Effective progress only: a bow that looses arrows without dealing
        // damage must still hit the hard latch. Counting releases would let a
        // non-damaging kite loop forever (the arena models shots as events but
        // not as damage, exactly like a stream of misses).
        boolean rangedProgress = damageDealt > pveLastDamageDealt || kills > pveLastKills;
        if (rangedProgress) {
            pveRangedNoProgressTicks = 0;
        } else if (activeStyle == CombatPvpPolicy.Style.RANGED) {
            pveRangedNoProgressTicks++;
        } else {
            pveRangedNoProgressTicks = 0;
        }
        pveLastDamageDealt = damageDealt;
        pveLastKills = kills;
        if (pveRangedNoProgressTicks >= PveCombatPolicy.RANGED_NO_PROGRESS_LATCH_TICKS) {
            // Hard latch: a bow commit that produced no damage/shot for too
            // long plays melee for the cooldown.
            pveRangedGiveUpUntilTick = tickCounter + PveCombatPolicy.RANGED_GIVE_UP_TICKS;
            pveRangedNoProgressTicks = 0;
        }
        pveCommitUntilTick = plan.commitUntilTick();
    }

    private void recordPveTickFactsLocked(
            CombatBody.PlayerState player, CombatFacts facts, CombatPlan plan) {
        CombatTarget nearestHostile = null;
        for (CombatTarget candidate : scannedHostiles) {
            if (candidate == null
                    || !candidate.alive()
                    || !(candidate.monster() || candidate.player())) {
                continue;
            }
            if (nearestHostile == null || candidate.distance() < nearestHostile.distance()) {
                nearestHostile = candidate;
            }
        }
        CombatTarget creeperTarget = plan.targetEntityId() == targetEntityId ? target : null;
        PveCombatPolicy.CreeperIntent creeperIntent =
                PveCombatPolicy.creeperIntent(facts, pvePolicyState(), creeperTarget);
        CombatCreeperPolicy.Decision creeper = switch (creeperIntent.mode()) {
            case EVADE -> new CombatCreeperPolicy.Decision(
                    CombatCreeperPolicy.Action.CRITICAL, false, true, true, false, true);
            case KITE -> new CombatCreeperPolicy.Decision(
                    CombatCreeperPolicy.Action.KITE, false, true, false, false, false);
            case ATTACK -> new CombatCreeperPolicy.Decision(
                    CombatCreeperPolicy.Action.ATTACK, true, false, false, false, false);
            case APPROACH -> new CombatCreeperPolicy.Decision(
                    CombatCreeperPolicy.Action.APPROACH, false, false, false, false, false);
            default -> CombatCreeperPolicy.Decision.inactive();
        };
        boolean charged = player.attackStrength() + 1.0E-6F >= CombatCrit.MIN_CHARGE;
        boolean blocking = player.blocking() || usingShieldSafe();
        publishPveThreatsLocked(facts, plan);
        lastTickFacts = new TickFacts(
                tickCounter,
                state,
                target.distance(),
                target.inReach(),
                target.hasLos(),
                charged,
                facts.aimErrorDegrees() <= PveCombatPolicy.AIM_TOLERANCE_DEGREES,
                plan.attack(),
                pveAttackedThisTick,
                pveJumpApplied,
                pveWeaponChangedThisTick,
                blocking,
                usingShieldSafe(),
                shieldReady,
                playerPaused,
                facts.blastCreeper() != null,
                creeper,
                movement,
                CombatFormation.Output.NONE,
                CombatPositioning.Output.NONE,
                creeperState,
                CombatFormation.Order.FREE,
                CombatFormation.Decision.NONE,
                targetType,
                targetEntityId,
                activeStyle,
                weaponSlot,
                player.selectedSlot(),
                player.usingItem(),
                player.useItemId(),
                nearestHostile == null ? Double.POSITIVE_INFINITY : nearestHostile.distance(),
                nearestHostile == null ? null : nearestHostile.type(),
                attacks,
                plan,
                player.attackStrength(),
                axeEligibleThisTick,
                axeProjectedStrength,
                axeHoldTicks,
                lastAttackSlot,
                styleSwitchReason,
                axeExitReason,
                attackGate,
                denyReason,
                measuredTps,
                tickGapMs);
    }

    /**
     * Keeps the phase-1 threat diagnostic seam alive on the PvE branch. It is
     * telemetry only: the plan has already been applied and nothing here can
     * change a decision.
     */
    private void publishPveThreatsLocked(CombatFacts facts, CombatPlan plan) {
        List<CombatThreat> threats = new ArrayList<>();
        CombatTarget current = target;
        CombatTarget blast = facts.blastCreeper();
        if (blast != null) {
            threats.add(new CombatThreat(
                    CombatThreat.Kind.EXPLOSION,
                    blast.creeperFuseTicks(),
                    true,
                    true,
                    blast.type()));
        }
        if (facts.projectileImpactTicks() >= 0.0) {
            threats.add(new CombatThreat(
                    CombatThreat.Kind.PROJECTILE,
                    (int) Math.ceil(facts.projectileImpactTicks()),
                    true,
                    facts.projectileImpactTicks() <= CombatShield.WARMUP_TICKS,
                    current == null ? "" : current.type()));
        }
        if (current != null) {
            double bearing = CombatAim.bearingDegrees(
                    facts.player().yaw(), current.relativeX(), current.relativeZ());
            boolean frontal = CombatShield.blocksFrom(bearing);
            if (current.swinging()
                    && current.distance() <= CombatShield.SHIELD_DISTANCE
                    && frontal) {
                threats.add(new CombatThreat(
                        CombatThreat.Kind.MELEE, -1, true, false, current.type()));
            }
            if (current.drawingRanged()
                    && current.rangedDrawTicks() >= CombatShield.LATE_DRAW_TICKS
                    && current.distance() <= CombatShield.DRAW_GUARD_DISTANCE
                    && frontal) {
                threats.add(new CombatThreat(
                        CombatThreat.Kind.RANGED_DRAW,
                        Math.max(0, RANGED_DRAW_FULL_TICKS - current.rangedDrawTicks()),
                        true,
                        false,
                        current.type()));
            }
            if (current.rangedWeapon()
                    && current.distance() <= RANGED_WEAPON_THREAT_DISTANCE
                    && frontal) {
                threats.add(new CombatThreat(
                        CombatThreat.Kind.RANGED_WEAPON, -1, true, false, current.type()));
            }
        }
        lastThreats = List.copyOf(threats);
        lastIntents = CombatThreatArbiter.rank(threats);
    }

    private CombatStyleTelemetry.Reason pveStyleReason(CombatPlan plan) {
        String reason = plan.reason() == null ? "" : plan.reason();
        if (pveEvading
                || reason.contains("blast")
                || reason.contains("creeper")
                || reason.contains("armed")) {
            return CombatStyleTelemetry.Reason.CREEPER_DANGER;
        }
        if (reason.contains("no_progress") || reason.contains("infeasible")) {
            return CombatStyleTelemetry.Reason.BUDGET;
        }
        if (reason.contains("target") && reason.contains("switch")) {
            return CombatStyleTelemetry.Reason.TARGET_SWITCH;
        }
        if (reason.contains("shield")) {
            return CombatStyleTelemetry.Reason.SHIELD;
        }
        if (reason.contains("no_ranged") || reason.contains("draw_infeasible")) {
            return CombatStyleTelemetry.Reason.NO_RANGED;
        }
        return CombatStyleTelemetry.Reason.REQUESTED;
    }

    private UUID projectileOwnerSafe() {
        try {
            CombatBody.ProjectileThreat threat = body.projectileThreat();
            return threat == null ? null : threat.ownerUuid();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private CombatMovement.Output rangedMovementOutput(
            CombatMovement.Output current, double distance, boolean drawing) {
        float left = current.left();
        if (!spec.isDuel() && !drawing && distance >= 6.0) {
            // The PvE style gate above only leaves RANGED without a draw when
            // a draw is feasible, so hold the ring while the bow/crossbow is
            // equipped or startUse runs. Sprinting forward here would consume
            // the reserved distance and make the draw impossible before it
            // even starts. An infeasible range is already MELEE.
            return new CombatMovement.Output(0.0F, left, false, false, false);
        }
        if (distance < 6.0) {
            if (hazardBehindSafe()) {
                return new CombatMovement.Output(0.0F, left, false, false, false);
            }
            return new CombatMovement.Output(-1.0F, left, false, false, false);
        }
        if (distance > 12.0) {
            return new CombatMovement.Output(1.0F, left, false, true, false);
        }
        return new CombatMovement.Output(0.0F, left, false, false, false);
    }

    /** The target is inside our swing reach plus a small late-fallback margin. */
    private boolean duelDrawFallbackMeleeReachLocked() {
        return spec.isDuel()
                && target != null
                && target.alive()
                && target.distance() <= CombatReach.attackReach(target)
                        + DRAW_BLOCKED_MELEE_MARGIN;
    }

    /**
     * Counts consecutive blocked draw attempts. A real draw start or an
     * explicit fallback resets the count, so two isolated budget misses an
     * entire fight apart never trigger the melee latch.
     */
    private void registerDuelDrawBlockedLocked() {
        if (drawBlockedCount == 0
                || tickCounter - lastDrawBlockedTick > DRAW_BLOCKED_CONSECUTIVE_WINDOW_TICKS) {
            drawBlockedCount = 1;
        } else {
            drawBlockedCount++;
        }
        lastDrawBlockedTick = tickCounter;
    }

    private void fallbackDuelDrawLocked(CombatBody.PlayerState player, String reason) {
        CombatPvpPolicy.Style oldStyle = activeStyle;
        String oldWeapon = weapon;
        drawBlockedFallbackUntil = tickCounter + DRAW_BLOCKED_FALLBACK_COOLDOWN_TICKS;
        drawFallbackReason = reason;
        cancelRangedUseLocked(player, CombatStyleTelemetry.Reason.BUDGET);
        switchToMeleeWeaponLocked(CombatStyleTelemetry.Reason.BUDGET);
        setStyleLocked(CombatPvpPolicy.Style.MELEE, CombatStyleTelemetry.Reason.BUDGET);
        recordStyleTelemetry(
                "draw_fallback",
                CombatStyleTelemetry.Reason.BUDGET,
                oldStyle,
                oldWeapon);
    }

    private boolean executeRangedIfWantedLocked(
            CombatBody.PlayerState player,
            double projectileImpactTicks,
            CombatShield.Decision shield,
            boolean blocking,
            boolean usingShield,
            boolean parryLatch) {
        boolean shieldRequested = shield.raise() || parryLatch;
        telemetryShieldRequested = shieldRequested;
        if (mostDangerousBlastCreeperLocked() != null) {
            // A bow draw at any creeper blast threat must be canceled before
            // the melee escape path runs.
            cancelRangedUseLocked(player, CombatStyleTelemetry.Reason.CREEPER_DANGER);
            switchToMeleeWeaponLocked(CombatStyleTelemetry.Reason.CREEPER_DANGER);
            setStyleLocked(CombatPvpPolicy.Style.MELEE, CombatStyleTelemetry.Reason.CREEPER_DANGER);
            return false;
        }
        if (closeGuardForcesMeleeLocked()) {
            // A close hostile normally cancels a stale draw. An active bow
            // kite against the current target is the exception: if it is just
            // at six blocks, has ammo and can still retreat, finish the draw.
            cancelRangedUseLocked(player, CombatStyleTelemetry.Reason.CLOSE_GUARD);
            switchToMeleeWeaponLocked(CombatStyleTelemetry.Reason.CLOSE_GUARD);
            setStyleLocked(CombatPvpPolicy.Style.MELEE, CombatStyleTelemetry.Reason.CLOSE_GUARD);
            // Not a ranged action: let the normal melee canAttack path run in
            // this same tick. Returning true here starved every melee swing.
            return false;
        }
        // Both duel and PvE can range; the PvE policy has already limited
        // RANGED to the distance band with a clear line of sight.
        boolean wanted = activeStyle == CombatPvpPolicy.Style.RANGED
                && !shieldRequested
                && !blocking
                && !usingShield;
        if (!wanted) {
            CombatStyleTelemetry.Reason reason = shieldRequested || blocking || usingShield
                    ? CombatStyleTelemetry.Reason.SHIELD
                    : CombatStyleTelemetry.Reason.NO_RANGED;
            cancelRangedUseLocked(player, reason);
            return false;
        }
        boolean targetBlocking = spec.isDuel() && target.player() && target.blocking();
        boolean drawForThisTarget = rangedDrawInProgress;
        if (!spec.isDuel() && !drawForThisTarget) {
            boolean closeEnoughToMelee = target.distance() <= CombatReach.attackReach(target)
                    && CombatReach.meleeBand(target).exists();
            if (closeEnoughToMelee || !rangedDistanceFeasibleLocked()) {
                // P0: an impossible ranged tick must hand the same tick back to
                // melee instead of standing at a fake draw distance. No
                // "ranged action handled" true may starve the melee attack.
                CombatStyleTelemetry.Reason reason = closeEnoughToMelee
                        ? CombatStyleTelemetry.Reason.CLOSE_GUARD
                        : CombatStyleTelemetry.Reason.BUDGET;
                cancelRangedUseLocked(player, reason);
                switchToMeleeWeaponLocked(reason);
                setStyleLocked(CombatPvpPolicy.Style.MELEE, reason);
                return false;
            }
        }
        boolean liveBowKite =
                rangedKiteCanHoldLocked() || rangedKiteEligibleLocked();
        boolean rangedReady = loadout.hasRanged()
                && ammoRemaining() > 0
                && (drawForThisTarget
                        || rangedDistanceCreationActive
                        || liveBowKite
                        || target.distance() >= CombatPvpPolicy.RANGED_ENTER)
                && !targetBlocking;
        if (!rangedReady) {
            CombatStyleTelemetry.Reason reason;
            if (!loadout.hasRanged()) {
                reason = CombatStyleTelemetry.Reason.NO_RANGED;
            } else if (ammoRemaining() <= 0) {
                reason = CombatStyleTelemetry.Reason.NO_AMMO;
            } else if (targetBlocking) {
                reason = CombatStyleTelemetry.Reason.SHIELD;
            } else if (rangedDistanceCreationActive || liveBowKite) {
                reason = CombatStyleTelemetry.Reason.BUDGET;
            } else {
                reason = CombatStyleTelemetry.Reason.OTHER;
            }
            cancelRangedUseLocked(player, reason);
            if (rangedDistanceCreationActive && !spec.isDuel()) {
                if (target.distance() <= CombatReach.attackReach(target)) {
                    switchToMeleeWeaponLocked(reason);
                    setStyleLocked(CombatPvpPolicy.Style.MELEE, reason);
                    return false;
                }
                // No draw yet, but do not abandon the bow: retreat and retry.
                recordStyleTelemetry("draw_blocked", reason, activeStyle, weapon);
                rangedDrawBudgetBlocked = true;
                return true;
            }
            // Never keep retrying an impossible ranged mode: cancel any draw,
            // put the ranged item away (or select an empty hand) and let the
            // normal melee path run. PvE returns false so the same tick can
            // attack; duels keep the historical handled=true.
            switchToMeleeWeaponLocked(reason);
            setStyleLocked(CombatPvpPolicy.Style.MELEE, reason);
            return spec.isDuel();
        }
        int rangedSlot = loadout.rangedSlot();
        String rangedId = loadout.rangedId();
        CombatLoadout.RangedChoice rangedChoice = loadout.rangedChoice();
        boolean crossbowCharged = loadout.crossbowCharged();
        CombatRanged.Decision decision = CombatRanged.decide(
                new CombatRanged.Observation(
                        true,
                        true,
                        loadout.hasRanged(),
                        ammoRemaining(),
                        rangedSlot,
                        player.selectedSlot(),
                        player.usingItem(),
                        player.useItemId(),
                        player.useTicks(),
                        rangedChoice == CombatLoadout.RangedChoice.CROSSBOW ? 25 : 20,
                        (rangedDistanceCreationActive || liveBowKite)
                                ? Math.max(CombatPvpPolicy.RANGED_ENTER, target.distance())
                                : target.distance(),
                        targetBlocking,
                        projectileImpactTicks,
                        shieldRequested,
                        rangedCooldownTicks,
                        rangedChoice,
                        crossbowCharged));
        if (decision.switchToRanged() && rangedSlot >= 0) {
            try {
                body.selectHotbar(rangedSlot);
                weaponSlot = rangedSlot;
                weapon = rangedId;
            } catch (Throwable ignored) {
                // A later tick retries; melee remains available meanwhile.
            }
            return true;
        }
        if (decision.quickShot()) {
            // A charged crossbow fires on the use edge without entering the
            // using state. Aim is best-effort: a charged quick shot must not
            // hold forever on a one-tick alignment miss.
            aimBallisticallyLocked(player);
            if (!useRangedLocked()) {
                return true;
            }
            rangedShots++;
            drawBlockedCount = 0;
            lastDrawBlockedTick = -10_000;
            rangedCooldownTicks = 10;
            loadout = loadout.withCrossbowSpent();
            releaseRangedLocked();
            try {
                int next = loadout.rangedSlot();
                if (next >= 0 && next != rangedSlot) {
                    body.selectHotbar(next);
                    weaponSlot = next;
                    weapon = loadout.rangedId();
                }
            } catch (Throwable ignored) {
                // The next tick's EQUIP edge retries the bow selection.
            }
            return true;
        }
        if (decision.startUse() && !rangedDrawBudgetAllowsLocked(player)) {
            // Not enough distance/fuse budget to finish the full draw: do not
            // start. Once started, the full-draw budget is already reserved;
            // rechecking the full 20/25-tick budget every hold tick would
            // cancel the draw as soon as the target closes one step.
            cancelRangedUseLocked(player, CombatStyleTelemetry.Reason.BUDGET);
            if (!spec.isDuel() && target.distance() <= CombatReach.attackReach(target)) {
                // In reach: the blocked draw must not suppress this tick's
                // melee swing.
                switchToMeleeWeaponLocked(CombatStyleTelemetry.Reason.BUDGET);
                setStyleLocked(CombatPvpPolicy.Style.MELEE, CombatStyleTelemetry.Reason.BUDGET);
                return false;
            }
            if (spec.isDuel()) {
                boolean inMelee = duelDrawFallbackMeleeReachLocked();
                registerDuelDrawBlockedLocked();
                if (inMelee || drawBlockedCount >= DRAW_BLOCKED_FALLBACK_ATTEMPTS) {
                    // The live duel retried 12 impossible draws while the
                    // target walked from 10.4 to 8.2 blocks. Hand the same tick
                    // back to melee and latch it; never flip style per retry.
                    fallbackDuelDrawLocked(player, inMelee
                            ? "draw_blocked_melee_reach"
                            : "draw_blocked_repeated");
                    return false;
                }
                recordStyleTelemetry(
                        "draw_blocked",
                        CombatStyleTelemetry.Reason.BUDGET,
                        activeStyle,
                        weapon);
                rangedDrawBudgetBlocked = true;
                return true;
            }
            recordStyleTelemetry(
                    "draw_blocked",
                    CombatStyleTelemetry.Reason.BUDGET,
                    activeStyle,
                    weapon);
            rangedDrawBudgetBlocked = true;
            return true;
        }
        if (decision.startUse()) {
            if (useRangedLocked()) {
                rangedDrawTargetId = target == null ? -1 : target.entityId();
                rangedDrawStartedThisTick = true;
                drawBlockedCount = 0;
                lastDrawBlockedTick = -10_000;
                holdUseKeyLocked(CombatUseLock.Owner.RANGED, true);
                aimBallisticLocked();
            }
            return true;
        }
        if (decision.holdUse()) {
            holdUseKeyLocked(CombatUseLock.Owner.RANGED, true);
            aimBallisticLocked();
            return true;
        }
        if (decision.switchToMelee()) {
            // A melee decision while drawing is a cancel, not a shot: the
            // Decision marks "release" only to drop a stale use state. Handle
            // it before the release branch or a close-range cancel would be
            // counted as a fired arrow (and could loose a fully charged one).
            cancelRangedUseLocked(player, CombatStyleTelemetry.Reason.CLOSE_GUARD);
            switchToMeleeWeaponLocked(CombatStyleTelemetry.Reason.CLOSE_GUARD);
            setStyleLocked(CombatPvpPolicy.Style.MELEE, CombatStyleTelemetry.Reason.CLOSE_GUARD);
            return spec.isDuel();
        }
        if (decision.release()) {
            // LOS no longer holds a shot. Release is decided by the draw and
            // the ballistics solution; hasLos stays a cosmetic aiming hint.
            // Moving server positions lag the client, and arrows inherit the
            // shooter's known movement. Stop the movement input for up to two
            // ticks before releasing so the authoritative spawn catches up and
            // the residual velocity is small; the solver still models both
            // effects if a shot must be taken while moving.
            CombatBody.PlayerMotion motion = body.playerMotion();
            boolean moving = Math.hypot(motion.x(), motion.z()) > 0.03;
            if (moving && rangedReleaseStopTicks < 2) {
                rangedReleaseStopTicks++;
                holdMovementForShot = true;
                return true;
            }
            // Aim is best-effort: once the draw is charged the release edge
            // must fire exactly once instead of holding for a perfect tick.
            aimBallisticallyLocked(player);
            if (releaseRangedLocked()) {
                rangedDrawTargetId = -1;
                rangedDrawStartedThisTick = false;
                rangedShots++;
                arrowsUsed++;
                drawBlockedCount = 0;
                lastDrawBlockedTick = -10_000;
                rangedCooldownTicks = 10;
                rangedReleaseStopTicks = 0;
            }
            return true;
        }
        return true;
    }

    /**
     * Conservative pre-draw budget. The draw must finish outside the safe
     * melee band even if the target keeps approaching: expected distance is
     * current + (actual player retreat speed - target speed) * draw ticks. Any
     * lit/fuse creeper that could explode during the draw also vetoes it.
     */
    private double targetClosingSpeedLocked() {
        if (target == null) {
            return 0.0;
        }
        double length = Math.hypot(target.relativeX(), target.relativeZ());
        if (length <= 1.0E-6) {
            return 0.0;
        }
        double dirX = target.relativeX() / length;
        double dirZ = target.relativeZ() / length;
        return Math.max(0.0, -(target.velocityX() * dirX + target.velocityZ() * dirZ));
    }

    /**
     * P0 ranged feasibility: a full draw may only be entered when the expected
     * release distance stays outside the enemy threat reach. PvE-only; duels
     * keep the existing band + budget policy.
     */
    private boolean rangedDistanceFeasibleLocked() {
        if (spec == null || spec.isDuel() || target == null || !target.alive()) {
            return false;
        }
        if (!loadout.hasRanged() || ammoRemaining() <= 0) {
            return false;
        }
        CombatLoadout.RangedChoice choice = loadout.rangedChoice();
        int drawTicks = choice == CombatLoadout.RangedChoice.CROSSBOW ? 25 : 20;
        return CombatRangedBudget.expectedDistanceAllows(
                target, drawTicks, targetClosingSpeedLocked(), choice);
    }

    /**
     * Hard give-up latch: stop trying to create bow distance, put the bow away
     * and play melee for a cooldown. Either the draw budget stayed blocked with
     * no real distance gain or the target became unreachable for a full draw.
     */
    private void giveUpRangedDistanceCreationLocked(CombatBody.PlayerState player) {
        CombatPvpPolicy.Style oldStyle = activeStyle;
        String oldWeapon = weapon;
        rangedDistanceGiveUpUntil = tickCounter + RANGED_DISTANCE_CREATE_COOLDOWN;
        rangedDistanceCreateTicks = 0;
        rangedDistanceCreateBestDistance = target == null ? 0.0 : target.distance();
        rangedDistanceCreationActive = false;
        cancelRangedUseLocked(player, CombatStyleTelemetry.Reason.BUDGET);
        switchToMeleeWeaponLocked(CombatStyleTelemetry.Reason.BUDGET);
        setStyleLocked(CombatPvpPolicy.Style.MELEE, CombatStyleTelemetry.Reason.BUDGET);
        recordStyleTelemetry(
                "ranged_give_up",
                CombatStyleTelemetry.Reason.BUDGET,
                oldStyle,
                oldWeapon);
    }

    private boolean rangedDrawBudgetAllowsLocked(CombatBody.PlayerState player) {
        if (target == null || !target.alive()) {
            return false;
        }
        CombatLoadout.RangedChoice choice = loadout.rangedChoice();
        int drawTicks = choice == CombatLoadout.RangedChoice.CROSSBOW ? 25 : 20;
        double closing = targetClosingSpeedLocked();
        double enemySpeed = closing > 1.0E-6
                ? closing
                : Math.max(0.0, target.movementSpeed());
        // Conservative: assume the bot stops to aim, so only current distance
        // minus the target's approach matters. The pre-draw retreat has to
        // create the missing distance.
        double expectedDistance = target.distance() - enemySpeed * drawTicks;
        boolean distanceAllowed = spec.isDuel()
                ? CombatRangedBudget.legacyExpectedDistanceAllows(expectedDistance, target)
                : CombatRangedBudget.expectedDistanceAllows(expectedDistance, target, choice);
        if (!distanceAllowed) {
            return false;
        }
        List<CombatTarget> creepers = new ArrayList<>(scannedHostiles);
        if (target.creeper()) {
            creepers.add(target);
        }
        for (CombatTarget creeper : creepers) {
            if (creeper == null || !creeper.alive() || !creeper.creeper()) {
                continue;
            }
            int fuse = creeper.creeperFuseTicks();
            if (creeper.swelling() || (fuse >= 0 && fuse <= drawTicks + 2)) {
                return false;
            }
        }
        return true;
    }

    private void cancelRangedUseLocked(CombatBody.PlayerState player) {
        cancelRangedUseLocked(player, CombatStyleTelemetry.Reason.OTHER);
    }

    private void cancelRangedUseLocked(
            CombatBody.PlayerState player, CombatStyleTelemetry.Reason reason) {
        boolean wasDrawing = player != null
                && player.usingItem()
                && isRangedUseItem(player.useItemId());
        rangedReleaseStopTicks = 0;
        holdMovementForShot = false;
        rangedDrawTargetId = -1;
        rangedDrawStartedThisTick = false;
        if (!wasDrawing) {
            return;
        }
        if (!useLock.holds(CombatUseLock.Owner.RANGED)
                && !useLock.acquire(
                        CombatUseLock.Owner.RANGED, tickCounter, "cancel_ranged_draw")) {
            // Another owner (shield/eat) must never be released by a ranged
            // cancel. A stale free lock is acquired only for this bow use.
            return;
        }
        if (!releaseRangedLocked()) {
            return;
        }
        drawCancelReason = reason == null
                ? "other"
                : reason.name().toLowerCase(java.util.Locale.ROOT);
        recordStyleTelemetry("draw_cancel", reason, activeStyle, weapon);
    }

    /**
     * Any creeper can own the next tick: the selected target, the nearest
     * other, or a distant creeper that is already lit. Lit creepers rank
     * first, then short fuses, then merely-close dormant creepers.
     */
    /**
     * Nearest merely-close unlit creeper used by the movement-only kite. It
     * never suppresses attackWindow, style selection, or target selection.
     */
    private CombatTarget kiteCreeperLocked() {
        CombatTarget best = null;
        List<CombatTarget> candidates = new ArrayList<>(scannedHostiles);
        if (target != null && target.creeper()) {
            candidates.add(target);
        }
        for (CombatTarget candidate : candidates) {
            if (candidate == null
                    || !candidate.alive()
                    || !candidate.creeper()
                    || candidate.swelling()
                    || candidate.creeperFuseTicks() >= 0
                    || candidate.distance() > 6.0) {
                continue;
            }
            if (best == null || candidate.distance() < best.distance()) {
                best = candidate;
            }
        }
        return best;
    }

    private boolean creeperPresentLocked() {
        for (CombatTarget candidate : scannedHostiles) {
            if (candidate != null && candidate.alive() && candidate.creeper()) {
                return true;
            }
        }
        return target != null && target.alive() && target.creeper();
    }

    private CombatTarget simpleDangerCreeperLocked() {
        CombatTarget best = null;
        List<CombatTarget> candidates = new ArrayList<>(scannedHostiles);
        if (target != null && target.creeper()) {
            candidates.add(target);
        }
        for (CombatTarget candidate : candidates) {
            if (candidate == null
                    || !candidate.alive()
                    || !candidate.creeper()
                    || !(candidate.swelling()
                            || (candidate.creeperFuseTicks() >= 0
                                    && candidate.creeperFuseTicks()
                                            <= SimplePvePolicy.QUICK_FUSE_TICKS))) {
                continue;
            }
            if (best == null || candidate.distance() < best.distance()) {
                best = candidate;
            }
        }
        return best;
    }

    private CombatTarget mostDangerousBlastCreeperLocked() {
        if (spec != null && spec.isDuel()) {
            // A duel is not a PvE creeper encounter. Reusing the PvE escape
            // here let any third-party lit creeper cancel a duel attack, drop
            // the shield or abort a draw. Duel threat handling stays owned by
            // the duel's own target/shield policy.
            return null;
        }
        CombatTarget best = null;
        int bestRank = Integer.MAX_VALUE;
        int bestFuse = Integer.MAX_VALUE;
        double bestDistance = Double.POSITIVE_INFINITY;
        List<CombatTarget> candidates = new ArrayList<>(scannedHostiles);
        if (target != null && target.creeper()) {
            candidates.add(target);
        }
        for (CombatTarget candidate : candidates) {
            if (candidate == null || !candidate.alive() || !candidate.creeper()) {
                continue;
            }
            boolean lit = candidate.swelling() || candidate.creeperSwell() > 0.0F;
            int fuse = candidate.creeperFuseTicks();
            boolean fuseDanger = fuse >= 0
                    && fuse <= CombatCreeperPolicy.PARRY_WINDOW_TICKS;
            if (!lit && !fuseDanger) {
                // An unlit creeper must not permanently suppress the nearest
                // attack. Actual lit/fuse danger owns the tick; close-only
                // dormant creepers are handled by containment/orbit, not by a
                // perpetual blast escape.
                continue;
            }
            int rank = lit ? 0 : (fuseDanger ? 1 : 2);
            if (best == null
                    || rank < bestRank
                    || (rank == bestRank && fuseDanger && fuse < bestFuse)
                    || (rank == bestRank && candidate.distance() < bestDistance)) {
                best = candidate;
                bestRank = rank;
                bestFuse = fuse;
                bestDistance = candidate.distance();
            }
        }
        return best;
    }

    /**
     * Nearest visible hostile among every candidate, not just the selected
     * primary. Used for the close-range bow hard rule and fake telemetry.
     */
    private CombatTarget nearestHostileLocked(double radius) {
        CombatTarget best = null;
        for (CombatTarget candidate : scannedHostiles) {
                if (candidate == null
                        || !candidate.alive()
                        || !(candidate.monster() || candidate.player())
                        || !candidate.hasLos()
                        || candidate.distance() > radius) {
                    continue;
                }
                if (best == null || candidate.distance() < best.distance()) {
                    best = candidate;
                }
        }
        if (target != null
                && target.alive()
                && (target.monster() || target.player())
                && target.distance() <= radius
                && (best == null || target.distance() < best.distance())) {
            best = target;
        }
        return best;
    }

    /**
     * A close non-creeper hostile (normally a zombie) is the safety case that
     * cancels a bow draw. A merely-close creeper is handled by the kite and
     * by the swelling/lit danger policy, so it must not force the bow away
     * from a farther current target.
     */
    /**
     * A close non-creeper hostile normally forces melee. It must not cancel an
     * active bow kite/draw against the current target when the target is only
     * at the fallback band, ammo remains and the bot can still retreat. True
     * melee range, no ammo/bow, a blocked retreat, or a different close hostile
     * still cancels.
     */
    /**
     * Initial bow entry: in PvE with a creeper present, a living target above
     * true melee reach, ammo and a safe retreat should start RANGED even when
     * the target is already inside the six-block fallback band. This is the
     * missing initial create-distance state; it is not a creeper focus.
     */
    /**
     * A live bow kite: already RANGED, bow/ammo present, target below the kite
     * cap, safe retreat, and no creeper danger. While this holds no path may
     * switch to MELEE or cancel the draw just because the target is close.
     * Give-up cooldown ends it so a genuinely stuck kite can fall back.
     */
    private boolean rangedKiteCanHoldLocked() {
        if (spec.isDuel()
                || tickCounter < rangedDistanceGiveUpUntil
                || activeStyle != CombatPvpPolicy.Style.RANGED
                || !loadout.hasRanged()
                || ammoRemaining() <= 0
                || target == null
                || !target.alive()
                || target.distance() >= RANGED_KITE_MAX_DISTANCE
                || hazardBehindSafe()) {
            return false;
        }
        if (mostDangerousBlastCreeperLocked() != null
                || simpleDangerCreeperLocked() != null) {
            return false;
        }
        // A live draw keeps its reserved budget; otherwise the bow may only be
        // held at a distance where a full draw can actually finish.
        return rangedDrawInProgress || rangedDistanceFeasibleLocked();
    }

    private boolean rangedKiteEligibleLocked() {
        if (spec.isDuel()
                || tickCounter < rangedDistanceGiveUpUntil
                || !loadout.hasRanged()
                || ammoRemaining() <= 0
                || target == null
                || !target.alive()
                || !creeperPresentLocked()) {
            return false;
        }
        if (target.distance() >= RANGED_KITE_MAX_DISTANCE) {
            return false;
        }
        if (hazardBehindSafe()) {
            return false;
        }
        if (mostDangerousBlastCreeperLocked() != null
                || simpleDangerCreeperLocked() != null) {
            return false;
        }
        // Initial entry is subject to the same feasibility gate: at four
        // blocks against a closing zombie the draw can never finish, so the
        // bot must start in melee instead of committing to the bow.
        return rangedDistanceFeasibleLocked();
    }

    private boolean closeGuardForcesMeleeLocked() {
        if (spec.isDuel()) {
            return false;
        }
        CombatTarget close = nearestNonCreeperHostileLocked(
                CombatRanged.CLOSE_FALLBACK_DISTANCE);
        if (close == null) {
            return false;
        }
        if (mostDangerousBlastCreeperLocked() != null
                || simpleDangerCreeperLocked() != null) {
            // Creeper danger owns the tick; close guard must not preempt it.
            return false;
        }
        if (rangedKiteCanHoldLocked() || rangedKiteEligibleLocked()) {
            return false;
        }
        return true;
    }

    private CombatTarget nearestNonCreeperHostileLocked(double radius) {
        CombatTarget best = null;
        for (CombatTarget candidate : scannedHostiles) {
            if (candidate == null
                    || !candidate.alive()
                    || candidate.creeper()
                    || !(candidate.monster() || candidate.player())
                    || candidate.distance() > radius) {
                continue;
            }
            if (best == null || candidate.distance() < best.distance()) {
                best = candidate;
            }
        }
        if (target != null
                && target.alive()
                && !target.creeper()
                && (target.monster() || target.player())
                && target.distance() <= radius
                && (best == null || target.distance() < best.distance())) {
            best = target;
        }
        return best;
    }

    private CombatBallistics.Look ballisticLookLocked() {
        double speed = "minecraft:crossbow".equals(loadout.rangedId())
                ? CombatBallistics.CROSSBOW_SPEED
                : CombatBallistics.BOW_SPEED;
        CombatBody.PlayerMotion motion = body.playerMotion();
        return CombatBallistics.solve(
                target.relativeX(),
                target.relativeY(),
                target.relativeZ(),
                target.velocityX(),
                target.velocityY(),
                target.velocityZ(),
                speed,
                target.width(),
                target.height(),
                motion.x(),
                motion.y(),
                motion.z(),
                body.serverPositionLagTicks());
    }

    private void aimBallisticLocked() {
        aimBallisticLookLocked(ballisticLookLocked());
    }

    private void aimBallisticLookLocked(CombatBallistics.Look look) {
        double yaw = Math.toRadians(look.yaw());
        double pitch = Math.toRadians(look.pitch());
        double length = 16.0;
        double dx = -Math.sin(yaw) * Math.cos(pitch) * length;
        double dy = -Math.sin(pitch) * length;
        double dz = Math.cos(yaw) * Math.cos(pitch) * length;
        try {
            body.lookTowardPrecise(dx, dy, dz);
        } catch (Throwable ignored) {
            // Cosmetic/aim write is best-effort.
        }
    }

    private boolean aimBallisticallyLocked(CombatBody.PlayerState player) {
        CombatBallistics.Look look = ballisticLookLocked();
        double error = Math.max(
                Math.abs(PlayerAim.wrapDegrees(look.yaw() - player.yaw())),
                Math.abs(look.pitch() - player.pitch()));
        aimBallisticLookLocked(look);
        return look.flightTicks() > 0 && error <= RANGED_AIM_TOLERANCE_DEGREES;
    }

    private static boolean isRangedUseItem(String itemId) {
        return "minecraft:bow".equals(itemId) || "minecraft:crossbow".equals(itemId);
    }

    private void updateAxeShieldBreakLocked() {
        if (!axeShieldBreakPending) {
            return;
        }
        if (target != null && !target.blocking()) {
            shieldBreaks++;
            axeShieldBreakPending = false;
            axeShieldBreakDeadline = -1;
        } else if (tickCounter > axeShieldBreakDeadline) {
            axeShieldBreakPending = false;
            axeShieldBreakDeadline = -1;
        }
    }

    /**
     * Duel axe entry decision. LiquidBounce AutoWeapon only forces an axe when
     * the target is about to block the hit ({@code wouldBlockHit}); this port
     * requires a visible blocking/shield fact and a projected axe charge that
     * fits the hold window. High armor alone is intentionally not a reason.
     * A charged sword that can land right now is a hard veto, so the sword hit
     * is never sacrificed for a one-tick "deferral".
     */
    private CombatAxeHold.Entry axeEntryDecisionLocked(CombatBody.PlayerState player) {
        boolean heldAxe = player != null && player.selectedSlot() == axeSlot;
        boolean heldSwordCharged = player != null
                && isSwordItem(player.mainHandItem())
                && player.attackStrength() + 1.0E-6F >= CombatCrit.MIN_CHARGE;
        boolean swordReadyToHit = heldSwordCharged
                && target != null
                && target.alive()
                && target.hasLos()
                && !target.blocking()
                && target.distance() <= CombatReach.attackReach(target);
        return CombatAxeHold.entry(new CombatAxeHold.EntryObservation(
                spec.isDuel(),
                axeSlot >= 0,
                target != null && target.alive(),
                axeInReachLocked(),
                target == null ? Double.POSITIVE_INFINITY : target.distance(),
                target != null && target.blocking(),
                target != null && target.shieldHeld(),
                // Legacy C2 fact kept in the observation shape; P0 ignores it
                // so high armor alone can never select or hold the axe.
                false,
                tickCounter < axeGiveUpUntil,
                drawBlockedFallbackLatchLocked(),
                heldAxe,
                heldSwordCharged,
                swordReadyToHit,
                player == null ? 0.0F : player.attackStrength(),
                player == null ? null : player.mainHandItem(),
                idAt(hotbar, axeSlot)));
    }

    /**
     * The one axe/sword reach budget. It is the same centre-distance gate as
     * the melee swing; the C1b fresh AABB check remains the final authority.
     */
    private boolean axeInReachLocked() {
        return target != null
                && target.alive()
                && target.distance() <= CombatReach.attackReach(target);
    }

    private static boolean isSwordItem(String itemId) {
        if (itemId == null) {
            return false;
        }
        String path = itemId.trim().toLowerCase(java.util.Locale.ROOT);
        int colon = path.indexOf(':');
        if (colon >= 0) {
            path = path.substring(colon + 1);
        }
        return "sword".equals(path) || path.endsWith("_sword");
    }

    /**
     * Current AXE hold decision. The live report showed the old gate exiting on
     * every undercharged tick, so this is the only path allowed to leave AXE
     * before the 40-tick style lock expires. It is an explicit true-condition
     * transition (target lost / shield broken / no reason / no benefit /
     * timeout), not the old per-tick eligibility bypass.
     */
    private CombatAxeHold.Hold axeHoldDecisionLocked() {
        boolean relevant = target != null
                && target.alive()
                && target.distance() <= CombatReach.attackReach(target)
                && (target.blocking() || target.shieldHeld());
        if (relevant) {
            axeNoReasonTicks = 0;
        } else {
            axeNoReasonTicks++;
        }
        // The break counter advances in updateAxeShieldBreakLocked after the
        // style pass; the pending edge still lets the hold leave on the same
        // tick the target visibly stops blocking.
        boolean breakEpisode = shieldBreaks > axeEntryBreaks || axeShieldBreakPending;
        if (breakEpisode && target != null && !target.blocking()) {
            axeShieldBreakTicks++;
        } else {
            axeShieldBreakTicks = 0;
        }
        boolean shieldBroken;
        if (target != null && !target.shieldHeld()) {
            // The shield is gone: a break or a release, either way AXE is done.
            shieldBroken = breakEpisode && !target.blocking();
        } else {
            // The target still holds the (possibly disabled) shield. A real
            // disable lasts 100 ticks; a two-tick isBlocking pulse must not be
            // mistaken for one (the live shield-flicker P0 case).
            shieldBroken = axeShieldBreakTicks
                    >= CombatAxeHold.SHIELD_BREAK_GRACE_TICKS;
        }
        int hits = Math.max(0, axeHits - axeEntryHits);
        boolean benefit = shieldBroken || damageDealt > axeEntryDamage + 1.0E-6;
        return CombatAxeHold.hold(new CombatAxeHold.HoldObservation(
                tickCounter,
                axeEnteredTick,
                axeFirstSwingHoldTicks,
                target != null && target.alive(),
                axeInReachLocked(),
                target == null ? Double.POSITIVE_INFINITY : target.distance(),
                axeNoReasonTicks,
                shieldBroken,
                hits,
                tickCounter - lastAxeHitTick,
                benefit));
    }

    private boolean drawBlockedFallbackLatchLocked() {
        return spec != null && spec.isDuel() && tickCounter < drawBlockedFallbackUntil;
    }

    /**
     * Converts an explicit AXE hold exit into controller state. A reach exit
     * has no latch: the sword is restored on the same tick. Return-on-
     * investment failures keep the 60-tick melee latch; a shield break while
     * the target still holds the now-disabled shield latches the full vanilla
     * 5-second disable so the axe cannot re-enter a dead fact.
     */
    private void onAxeExitLocked(
            String reason,
            CombatPvpPolicy.Style oldStyle,
            String oldWeapon) {
        axeExitReason = reason;
        styleSwitchReason = reason;
        axeFirstSwingHoldTicks = 0;
        if ("axe_out_of_reach".equals(reason)) {
            // P0: no latch. Restoring the sword happens before this tick's
            // attack decision, so a sword hit that is still legal lands now;
            // otherwise CHASE/step-up closes the gap. Re-entry only happens
            // when the target is genuinely back in reach and blocking.
            axeLatchReason = "out_of_reach";
            axeFallbackReason = reason;
            recordStyleTelemetry(
                    "axe_exit",
                    CombatStyleTelemetry.Reason.BUDGET,
                    oldStyle,
                    oldWeapon);
            return;
        }
        boolean fallback = "axe_no_hit".equals(reason)
                || "axe_no_benefit".equals(reason)
                || "axe_timeout".equals(reason);
        if (fallback) {
            axeFallbackReason = reason;
            axeLatchReason = reason;
            axeGiveUpUntil = tickCounter + AXE_GIVE_UP_TICKS;
            recordStyleTelemetry(
                    "axe_fallback",
                    CombatStyleTelemetry.Reason.BUDGET,
                    oldStyle,
                    oldWeapon);
            return;
        }
        if ("axe_shield_break".equals(reason)
                && target != null
                && target.shieldHeld()) {
            axeGiveUpUntil = tickCounter + CombatAxeHold.SHIELD_DISABLE_TICKS;
        }
    }

    private void updateStyleLocked(CombatBody.PlayerState player, double projectileImpactTicks) {
        // PvE uses the same distance-band policy as a duel. Only player duels
        // may use the axe shield-break and the opponent-blocking fact.
        boolean duel = spec.isDuel();
        boolean axeHeld = duel && activeStyle == CombatPvpPolicy.Style.AXE;
        boolean targetBlocking = duel && target.player() && target.blocking();
        boolean firstTarget = styleLockTargetId < 0;
        boolean newTarget = target.entityId() != styleLockTargetId;
        if (newTarget) {
            styleLockTargetId = target.entityId();
            drawBlockedCount = 0;
            lastDrawBlockedTick = -10_000;
            axeNoReasonTicks = 0;
            axeShieldBreakTicks = 0;
            axeFirstSwingHoldTicks = 0;
            if (axeHeld) {
                // A new opponent starts a new ROI window; the hold policy then
                // decides whether AXE is still relevant for that target.
                axeEnteredTick = tickCounter;
                axeEntryHits = axeHits;
                axeEntryBreaks = shieldBreaks;
                axeEntryDamage = damageDealt;
            }
        }
        CombatPvpPolicy.Style requested = requestedStyle();
        if (requested == CombatPvpPolicy.Style.RANGED
                && (!loadout.hasRanged()
                        || ammoRemaining() <= 0
                        || targetBlocking
                        || (!rangedDistanceCreationActive
                                && target.distance() < CombatPvpPolicy.RANGED_ENTER))) {
            requested = CombatPvpPolicy.Style.MELEE;
        }
        CombatPvpPolicy.Decision decision = CombatPvpPolicy.decide(
                new CombatPvpPolicy.Observation(
                        true,
                        duel,
                        requested,
                        activeStyle,
                        styleTicks,
                        target.distance(),
                        targetBlocking,
                        target.drawingRanged(),
                        loadout.hasRanged(),
                        ammoRemaining(),
                        loadout.hasAxe(),
                        projectileImpactTicks >= 0.0,
                        player.health() <= 8.0F,
                        // C3: the real sampled visibility fact, not a guess.
                        // A wall now removes RANGED instead of making the bot
                        // draw into it.
                        target.hasLos()));
        // Hard close-range rule: ANY visible hostile inside the band forbids
        // the bow, not just the selected primary. A far skeleton primary must
        // not keep the draw while a secondary zombie is already at 5.5.
        boolean closeHostile = closeGuardForcesMeleeLocked();
        boolean drawBlockedLatch = duel && tickCounter < drawBlockedFallbackUntil;
        // One AXE state machine owns entry, the hold window and every exit. The
        // old per-tick sword-charge gate made the axe exit on the first tick
        // after selection; that gate is gone and only the explicit hold exit
        // can leave AXE.
        CombatAxeHold.Entry axeEntry = duel && !axeHeld
                ? axeEntryDecisionLocked(player)
                : null;
        boolean axeEligible = axeEntry != null && axeEntry.eligible();
        CombatAxeHold.Hold axeHold = axeHeld ? axeHoldDecisionLocked() : null;
        boolean axeExitWanted = axeHold != null && axeHold.exitWanted();
        axeEligibleThisTick = axeHeld ? !axeExitWanted : axeEligible;
        if (axeEntry != null) {
            axeProjectedStrength = axeEntry.charge().projectedStrength();
            axeTicksUntilReady = axeEntry.charge().ticksUntilReady();
            if (axeEligible) {
                // The no-hit ROI window starts at the first swingable tick;
                // the switch itself always costs one tick.
                axeFirstSwingHoldTicks = Math.max(1, axeTicksUntilReady);
            }
        } else if (axeHeld && player != null) {
            CombatAxeHold.Charge charge = CombatAxeHold.charge(
                    player.attackStrength(),
                    player.mainHandItem(),
                    idAt(hotbar, axeSlot));
            axeProjectedStrength = charge.projectedStrength();
            axeTicksUntilReady = charge.ticksUntilReady();
        }
        axeHoldTicks = axeHold != null ? axeHold.holdTicks() : 0;
        CombatPvpPolicy.Style desired = closeHostile
                ? CombatPvpPolicy.Style.MELEE
                : decision.style();
        if (drawBlockedLatch) {
            // A repeated/impossible draw already handed this fight back to
            // melee. Do not re-enter RANGED (or AXE) until the latch expires.
            desired = CombatPvpPolicy.Style.MELEE;
        }
        if (duel && tickCounter < axeGiveUpUntil) {
            desired = CombatPvpPolicy.Style.MELEE;
        }
        if (duel && axeHeld) {
            // Undercharge, a flickering isBlocking pulse or an entry-gate
            // change never exits. Only the hold policy's true triggers do.
            desired = axeExitWanted
                    ? CombatPvpPolicy.Style.MELEE
                    : CombatPvpPolicy.Style.AXE;
        } else if (duel && axeEligible) {
            // A held shield (even between vanilla isBlocking pulses) or high
            // armor makes the axe the deliberate close-range tool. Distance,
            // projected axe charge, the hold window and the latches are folded
            // into the pure entry decision.
            desired = CombatPvpPolicy.Style.AXE;
        }
        if (desired == CombatPvpPolicy.Style.AXE && !axeHeld && !axeEligible) {
            // The generic decision also proposes AXE for a blocking opponent;
            // never select it when the axe entry gate is closed (give-up,
            // blocked draw, unreachable, or an axe window that cannot land).
            desired = CombatPvpPolicy.Style.MELEE;
        }
        if (!spec.isDuel()
                && desired == CombatPvpPolicy.Style.RANGED
                && activeStyle == CombatPvpPolicy.Style.MELEE
                && target.distance() < STYLE_LOCK_RANGE_ENTER) {
            // PvE hysteresis: sixish blocks is not a clear ranged band. Only
            // go back to the bow once the target is clearly outside it; this
            // is the main anti-flap rule for a target oscillating around 6.
            desired = CombatPvpPolicy.Style.MELEE;
        }
        if (desired == CombatPvpPolicy.Style.RANGED
                && activeStyle == CombatPvpPolicy.Style.MELEE
                && styleSwitches > 0
                && styleTicks < STYLE_MIN_HOLD_TICKS
                && target.distance() < CombatPvpPolicy.RANGED_ENTER + 0.7) {
            // After at least one switch, a single tick over the ranged band
            // must not flip the weapon. The initial auto pick and a target
            // clearly beyond the band still switch immediately. Safety MELEE
            // (close hostile) is never held back.
            desired = CombatPvpPolicy.Style.MELEE;
        }
        boolean axeSwitchWanted = duel
                && !axeHeld
                && desired == CombatPvpPolicy.Style.AXE
                && axeEligible
                && tickCounter >= axeGiveUpUntil
                && !drawBlockedLatch;
        // Deliberately no axe-exit bypass here: the old one let an
        // undercharged axe exit and re-enter on every tick. Normal style
        // decisions stay behind the 40-tick lock; the explicit hold exit is
        // applied after all generic overrides below as a true-condition
        // state transition.
        if (!firstTarget
                && tickCounter < styleLockUntilTick
                && !axeSwitchWanted
                && !drawBlockedLatch) {
            boolean safetyMelee = desired == CombatPvpPolicy.Style.MELEE
                    && activeStyle == CombatPvpPolicy.Style.RANGED
                    && (closeHostile
                            || target.distance() <= STYLE_LOCK_RANGE_EXIT);
            boolean clearlyOutOfBand = (desired == CombatPvpPolicy.Style.RANGED
                            && activeStyle == CombatPvpPolicy.Style.MELEE
                            && target.distance() >= STYLE_LOCK_RANGE_ENTER)
                    || (desired == CombatPvpPolicy.Style.MELEE
                            && activeStyle == CombatPvpPolicy.Style.RANGED
                            && target.distance() <= STYLE_LOCK_RANGE_EXIT);
            if (!safetyMelee && !clearlyOutOfBand) {
                desired = activeStyle;
            }
        }
        if (drawBlockedLatch) {
            // Hard latch after the lock check: an impossible draw must hand
            // the bow back even when the lock would normally keep RANGED.
            desired = CombatPvpPolicy.Style.MELEE;
        }
        if (rangedDistanceCreationActive
                && loadout.hasRanged()
                && ammoRemaining() > 0) {
            // A bow is available: keep the bow style while actively creating
            // draw distance instead of giving up to melee at close range.
            desired = CombatPvpPolicy.Style.RANGED;
        }
        boolean rangedCommitKeepsStyle =
                rangedKiteCanHoldLocked() || rangedKiteEligibleLocked();
        if (rangedCommitKeepsStyle) {
            // Once a bow kite/draw is committed, a target reaching the six
            // block fallback band must not flip style. Only true melee range,
            // no ammo/bow, blocked retreat or creeper danger ends the commit.
            desired = CombatPvpPolicy.Style.RANGED;
        }
        if (!spec.isDuel()
                && !rangedDrawInProgress
                && !rangedDistanceFeasibleLocked()) {
            // P0 entry gate: with no draw already charging, a range where the
            // full draw cannot finish must not select or hold RANGED.
            desired = CombatPvpPolicy.Style.MELEE;
        }
        if (!spec.isDuel() && tickCounter < rangedDistanceGiveUpUntil) {
            // Hard no-progress latch: play melee for the cooldown even if the
            // distance band would otherwise prefer the bow.
            desired = CombatPvpPolicy.Style.MELEE;
        }
        if (duel && axeHeld) {
            // Final authority for the hold: no generic/ranged override may
            // steal the axe between entry and an explicit hold exit.
            desired = axeExitWanted
                    ? CombatPvpPolicy.Style.MELEE
                    : CombatPvpPolicy.Style.AXE;
        }
        CombatStyleTelemetry.Reason styleReason = CombatStyleTelemetry.Reason.REQUESTED;
        if (axeExitWanted) {
            // A true hold exit is a budget/ROI decision, not a target request.
            styleReason = CombatStyleTelemetry.Reason.BUDGET;
        } else if (closeHostile) {
            styleReason = CombatStyleTelemetry.Reason.CLOSE_GUARD;
        } else if (drawBlockedLatch) {
            styleReason = CombatStyleTelemetry.Reason.BUDGET;
        } else if (!loadout.hasRanged()) {
            styleReason = CombatStyleTelemetry.Reason.NO_RANGED;
        } else if (ammoRemaining() <= 0) {
            styleReason = CombatStyleTelemetry.Reason.NO_AMMO;
        } else if (newTarget) {
            styleReason = CombatStyleTelemetry.Reason.TARGET_SWITCH;
        } else if (!spec.isDuel() && tickCounter < rangedDistanceGiveUpUntil) {
            styleReason = CombatStyleTelemetry.Reason.BUDGET;
        }
        CombatPvpPolicy.Style beforeStyle = activeStyle;
        String beforeWeapon = weapon;
        setStyleLocked(desired, styleReason);
        if (firstTarget || activeStyle != beforeStyle) {
            styleLockUntilTick = tickCounter + STYLE_LOCK_TICKS;
        }
        if (axeExitWanted
                && beforeStyle == CombatPvpPolicy.Style.AXE
                && activeStyle != CombatPvpPolicy.Style.AXE
                && axeHold != null) {
            onAxeExitLocked(axeHold.reason(), beforeStyle, beforeWeapon);
        }
    }

    private CombatPvpPolicy.Style requestedStyle() {
        if (spec == null || spec.style() == null) {
            return CombatPvpPolicy.Style.AUTO;
        }
        return switch (spec.style()) {
            case CombatSpec.STYLE_MELEE -> CombatPvpPolicy.Style.MELEE;
            case CombatSpec.STYLE_RANGED -> CombatPvpPolicy.Style.RANGED;
            default -> CombatPvpPolicy.Style.AUTO;
        };
    }

    private void setStyleLocked(CombatPvpPolicy.Style next) {
        setStyleLocked(next, CombatStyleTelemetry.Reason.OTHER);
    }

    private void setStyleLocked(
            CombatPvpPolicy.Style next, CombatStyleTelemetry.Reason reason) {
        CombatPvpPolicy.Style oldStyle = activeStyle;
        String oldWeapon = weapon;
        if (next == null) {
            next = CombatPvpPolicy.Style.MELEE;
        }
        if (next == CombatPvpPolicy.Style.RANGED
                && (!loadout.hasRanged() || ammoRemaining() <= 0)) {
            // Defense in depth: no code path may hold RANGED without a usable
            // bow/crossbow and at least one arrow. This is the "no ranged,
            // immediately MELEE" guarantee.
            reason = loadout.hasRanged()
                    ? CombatStyleTelemetry.Reason.NO_AMMO
                    : CombatStyleTelemetry.Reason.NO_RANGED;
            next = CombatPvpPolicy.Style.MELEE;
        }
        if (next != activeStyle) {
            activeStyle = next;
            styleTicks = 0;
            styleSwitches++;
            styleLockUntilTick = tickCounter + STYLE_LOCK_TICKS;
            if (next == CombatPvpPolicy.Style.AXE) {
                // Snapshot the ROI window at entry; the hold guard compares
                // only post-entry hits/breaks/damage.
                axeEnteredTick = tickCounter;
                axeEntryHits = axeHits;
                axeEntryBreaks = shieldBreaks;
                axeEntryDamage = damageDealt;
                axeShieldBreakTicks = 0;
                axeExitReason = null;
                axeLatchReason = null;
                styleSwitchReason = "axe_entry";
            } else {
                if (oldStyle == CombatPvpPolicy.Style.AXE) {
                    axeEnteredTick = -1;
                }
                styleSwitchReason = reason.name().toLowerCase(java.util.Locale.ROOT);
            }
            recordStyleTelemetry("style_switch", reason, oldStyle, oldWeapon);
        } else {
            styleTicks++;
        }
        statusStyle = next.name().toLowerCase(java.util.Locale.ROOT);
    }

    private double playerRetreatSpeedLocked() {
        if (target == null) {
            return 0.0;
        }
        double length = Math.hypot(target.relativeX(), target.relativeZ());
        if (length <= 1.0E-6) {
            return 0.0;
        }
        double awayX = -target.relativeX() / length;
        double awayZ = -target.relativeZ() / length;
        try {
            CombatBody.PlayerMotion motion = body.playerMotion();
            return Math.max(0.0, motion.x() * awayX + motion.z() * awayZ);
        } catch (Throwable ignored) {
            return 0.0;
        }
    }

    /**
     * Emits one event per attack-gate transition instead of 20 events/s. The
     * token carries the first deny reason, so a live log shows whether a lost
     * window was REACH, CHARGE, SHIELD, POST_HIT_SHIELD, AXE, SWITCH, CRIT or
     * C1B without adding fields to the frozen status contract.
     */
    private void publishAttackGateTelemetryLocked() {
        if (java.util.Objects.equals(lastTelemetryAttackGate, attackGate)) {
            return;
        }
        lastTelemetryAttackGate = attackGate;
        recordStyleTelemetry(
                "attack_gate",
                CombatStyleTelemetry.Reason.OTHER,
                activeStyle,
                weapon);
    }

    private void recordStyleTelemetry(
            String kind,
            CombatStyleTelemetry.Reason reason,
            CombatPvpPolicy.Style oldStyle,
            String oldWeapon) {
        try {
            String targetType = target == null ? null : target.type();
            int distance = target == null ? -1 : (int) Math.round(target.distance());
            boolean using = currentPlayer != null && currentPlayer.usingItem();
            boolean danger = telemetryCreeperDanger
                    || mostDangerousBlastCreeperLocked() != null;
            styleTelemetry.record(new CombatStyleTelemetry.Event(
                    kind,
                    reason == null ? CombatStyleTelemetry.Reason.OTHER : reason,
                    tickCounter,
                    oldStyle == null ? null : oldStyle.name().toLowerCase(java.util.Locale.ROOT),
                    activeStyle == null
                            ? null
                            : activeStyle.name().toLowerCase(java.util.Locale.ROOT),
                    oldWeapon,
                    weapon,
                    targetType,
                    distance,
                    target == null ? 0.0 : target.movementSpeed(),
                    ammoRemaining(),
                    target == null ? 0.0 : target.distance(),
                    targetClosingSpeedLocked(),
                    loadout.rangedChoice() == CombatLoadout.RangedChoice.CROSSBOW ? 25 : 20,
                    loadout.rangedChoice() == null ? "none" : loadout.rangedChoice().name(),
                    playerRetreatSpeedLocked(),
                    loadout.hasRanged(),
                    using,
                    telemetryShieldRequested,
                    danger,
                    drawBlockedCount,
                    drawFallbackReason,
                    telemetryAimReady,
                    attackGate,
                    denyReason,
                    styleSwitchReason,
                    drawCancelReason,
                    measuredTps,
                    tickGapMs));
        } catch (Throwable ignored) {
            // Telemetry must never affect combat.
        }
    }

    private int ammoRemaining() {
        if (loadout.arrowCount <= 0) {
            return 0;
        }
        return loadout.infiniteAmmo
                ? loadout.arrowCount
                : Math.max(0, loadout.arrowCount - arrowsUsed);
    }

    /**
     * Selects sword -> axe -> empty hand, updating the tracked weapon slot and
     * status id. Returns true only when the hotbar selection actually moved.
     * A negative slot (no empty hotbar slot) is a no-op; the caller can still
     * attack with whatever is held.
     */
    private boolean switchToMeleeWeaponLocked() {
        return switchToMeleeWeaponLocked(CombatStyleTelemetry.Reason.OTHER);
    }

    private boolean switchToMeleeWeaponLocked(CombatStyleTelemetry.Reason reason) {
        CombatLoadout.Weapon melee = loadout.meleeWeapon();
        int slot = melee.slot() >= 0 ? melee.slot() : loadout.emptySlot;
        if (slot < 0 || slot == weaponSlot) {
            return false;
        }
        String oldWeapon = weapon;
        CombatPvpPolicy.Style oldStyle = activeStyle;
        try {
            body.selectHotbar(slot);
            weaponSlot = slot;
            weapon = melee.id();
            if (!java.util.Objects.equals(oldWeapon, weapon)) {
                weaponSettleRequired = weaponSwitchNeedsSettle(oldWeapon, weapon);
                recordStyleTelemetry("weapon_switch", reason, oldStyle, oldWeapon);
            }
            return true;
        } catch (Throwable ignored) {
            // Keep the current slot; a later tick may retry.
            return false;
        }
    }


    /**
     * A hotbar switch to a slower weapon leaves the sampled attack strength
     * normalized for the old, faster item. Vanilla re-normalizes on the next
     * tick, so that switch costs the swing. A switch to an equal/faster weapon
     * (axe -> sword) is safe to use immediately; this is what lets an AXE
     * out-of-reach exit land a legal sword hit on the same tick.
     */
    private static boolean weaponSwitchNeedsSettle(String oldWeapon, String newWeapon) {
        if (newWeapon == null || newWeapon.isBlank() || "minecraft:air".equals(newWeapon)) {
            return false;
        }
        if (oldWeapon == null || oldWeapon.isBlank() || "minecraft:air".equals(oldWeapon)) {
            return true;
        }
        return CombatAxeHold.attackDelay(newWeapon) > CombatAxeHold.attackDelay(oldWeapon) + 1.0E-6;
    }

    private boolean attackWeaponReadyLocked(CombatBody.PlayerState player) {
        if (weaponSlot >= 0) {
            if (player.selectedSlot() == weaponSlot) {
                return true;
            }
            try {
                body.selectHotbar(weaponSlot);
                weapon = idAt(hotbar, weaponSlot);
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }
        // No planned melee/empty slot. Only an empty hand may swing; a food
        // stack must never be used as a weapon.
        String held = player.mainHandItem();
        return held == null || held.isBlank() || "minecraft:air".equals(held);
    }

    private boolean attackLocked(CombatBody.PlayerState player, boolean knockback) {
        return attackLocked(player, target, knockback);
    }

    private boolean attackLocked(
            CombatBody.PlayerState player, CombatTarget attackTarget, boolean knockback) {
        if (attackTarget == null || !attackWeaponReadyLocked(player)) {
            return false;
        }
        if (combatExecutionEnabled && !validateSwingHitLocked(attackTarget).ok()) {
            // No swing, no knockback input and no attack counter: a stale,
            // walled, high/low or latency-escaped target is not a legal hit.
            attackGate = "C1B";
            denyReason = "C1B";
            return false;
        }
        if (knockback) {
            try {
                body.applyInput(0.0F, 0.0F, false, true);
            } catch (Throwable ignored) {
                // Knockback is best-effort; the attack still proceeds.
            }
        }
        try {
            body.attack(attackTarget);
            attackGate = "allow";
            denyReason = null;
            lastAttackTick = tickCounter;
            attackedCurrentTarget = attackTarget == target;
            attacks++;
            lastAttackSlot = weaponSlot >= 0 ? weaponSlot : player.selectedSlot();
            pveLastAttackTicks.put(attackTarget.entityId(), tickCounter);
            recordStyleTelemetry(
                    "swing",
                    CombatStyleTelemetry.Reason.OTHER,
                    activeStyle,
                    weapon);
            if (axeSlot >= 0 && weaponSlot == axeSlot) {
                axeHits++;
                lastAxeHitTick = tickCounter;
                // Axe shield-break is a player-duel mechanic only. PvE mobs
                // do not use shields and must not inflate shield_breaks.
                if (spec.isDuel() && attackTarget.blocking()) {
                    axeShieldBreakPending = true;
                    axeShieldBreakDeadline = tickCounter + 10;
                }
            }
            return true;
        } catch (ClientException ignored) {
            // A vanished target is resolved by the next scan.
            return false;
        } catch (Throwable ignored) {
            // Attacks are best-effort; never throw from the client tick.
            return false;
        }
    }

    private void applyShieldDecisionLocked(CombatShield.Decision shield) {
        if (shield.release()) {
            // Only the SHIELD owner is released here; a live bow draw is never
            // cancelled by a shield decision.
            if (releaseShieldLocked()) {
                shieldUseTicks = 0;
            }
        }
        if (shield.raise()) {
            // Keep the existing use animation alive through the five-tick
            // warmup. Calling useItem every tick restarts the use and resets
            // the warmup, so the shield would never start blocking.
            if (!usingShieldSafe()) {
                if (useShieldLocked()) {
                    shieldUseTicks = 0;
                }
            }
        }
    }

    /**
     * Initializes a PvE low-health retreat episode. The policy plan owns the
     * movement and exit conditions; this only resets the bounded progress
     * counters and transient combat/aim state when the plan first appears.
     */
    private void beginPveRetreatLocked(CombatBody.PlayerState player) {
        state = CombatStatus.RETREATING;
        retreatTicks = 0;
        retreatStuckTicks = 0;
        lastRetreatX = player.x();
        lastRetreatZ = player.z();
        movement = CombatMovement.Output.IDLE;
        positioning = CombatPositioning.Output.NONE;
        rangedSafeUntilTick = 0;
        previousTargetDrawing = false;
        previousTargetSwinging = false;
        clearCritJumpLocked();
        combatStrafe.reset();
        lastThreats = List.of();
        lastIntents = List.of();
        lastAggregatedThreats = List.of();
        lastSelection = CombatTargetSelector.Selection.empty();
    }

    /**
     * Safety snapshot for out-of-combat eating. It deliberately separates a
     * hostile with line of sight from one behind terrain and tracks a ranged
     * weapon/draw fact: a zombie 9 blocks away with clear LOS is still a melee
     * threat soon, while a skeleton holding a bow at 12 is already an attack
     * window even though it is outside the 8-block melee radius.
     */
    private void updateHostileSafetyLocked(List<CombatTarget> scanned) {
        nearestHostileDistance = Double.POSITIVE_INFINITY;
        nearestHostileLosDistance = Double.POSITIVE_INFINITY;
        nearestRangedThreatDistance = Double.POSITIVE_INFINITY;
        if (scanned == null) {
            return;
        }
        for (CombatTarget candidate : scanned) {
            if (candidate == null
                    || !candidate.alive()
                    || candidate.health() <= 0.0F
                    || !(candidate.monster() || candidate.creeper())) {
                continue;
            }
            nearestHostileDistance = Math.min(
                    nearestHostileDistance, candidate.distance());
            if (!candidate.hasLos()) {
                continue;
            }
            nearestHostileLosDistance = Math.min(
                    nearestHostileLosDistance, candidate.distance());
            if (candidate.rangedWeapon() || candidate.drawingRanged()) {
                nearestRangedThreatDistance = Math.min(
                        nearestRangedThreatDistance, candidate.distance());
            }
        }
    }

    /**
     * One bounded scan for the controller. PvE keeps the requested radius; a
     * duel scans a local threat shell and reads the active opponent directly,
     * so a far opponent is still tracked without building a CombatTarget and a
     * LOS raycast for every entity inside the full leash.
     */
    private List<CombatTarget> scanForSession() throws ClientException {
        int radius = spec.isDuel()
                ? Math.min(spec.radius(), DUEL_SCAN_RADIUS)
                : spec.radius();
        List<CombatTarget> scanned = new ArrayList<>(body.scanTargets(radius, allowlist));
        if (spec.isDuel() && spec.opponent() != null) {
            boolean present = false;
            for (CombatTarget target : scanned) {
                if (target != null && target.uuid() != null
                        && target.uuid().equals(spec.opponent())) {
                    present = true;
                    break;
                }
            }
            if (!present) {
                CombatTarget primary = body.playerTarget(spec.opponent());
                if (primary != null) {
                    scanned.add(primary);
                }
            }
        }
        return scanned;
    }

    private void scanLocked(CombatBody.PlayerState player) {
        lastScanTick = tickCounter;
        lastAggregatedThreats = List.of();
        lastSelection = CombatTargetSelector.Selection.empty();
        positioning = CombatPositioning.Output.NONE;
        List<CombatTarget> scanned;
        try {
            scanned = scanForSession();
        } catch (ClientException exception) {
            finishFailedLocked(exception.code(), exception.code());
            return;
        } catch (Throwable throwable) {
            finishFailedLocked("combat_failed", "combat_failed");
            return;
        }
        lastAggregatedThreats = CombatThreatAggregator.aggregate(
                scanned,
                projectileImpactTicksSafe(),
                targetEntityId,
                tickCounter,
                player.yaw());
        lastSelection = CombatTargetSelector.select(scanned, targetEntityId, tickCounter);
        CombatTarget previous = target;
        CombatTarget previousInScan = findById(scanned, targetEntityId);
        if (previous != null) {
            boolean died = previousInScan != null
                    && (!previousInScan.alive() || previousInScan.health() <= 0.0F);
            // A creeper may vanish from the scan instead of being returned as a
            // corpse. Treat that as a death only for creepers: the last fuse
            // fact decides explosion vs. kill, while an out-of-leash zombie is
            // never fabricating a kill. A non-creeper we just hit can also be
            // removed before its corpse is scanned; count that only inside a
            // narrow post-attack window and never for players (duel disconnect
            // must not become a kill).
            boolean vanishedCreeper = previousInScan == null && previous.creeper();
            boolean vanishedAfterAttack = previousInScan == null
                    && !previous.creeper()
                    && !previous.player()
                    && attackedCurrentTarget
                    && tickCounter - lastAttackTick <= KILL_VANISH_TICKS;
            if (died) {
                registerTargetDeathLocked(previousInScan);
                if (spec.isDuel()) {
                    finishDoneLocked("opponent_dead");
                    return;
                }
                clearTargetLocked();
            } else if (vanishedCreeper || vanishedAfterAttack) {
                registerTargetDeathLocked(previous);
                clearTargetLocked();
            }
        }
        updateHostileSafetyLocked(scanned);
        scannedHostiles = List.copyOf(scanned);
        CombatTargetPlanner.Plan plan = planTargets(scanned);
        targets = plan.candidates();
        playerPaused = plan.attackPaused();
        thirdPartyNearby = plan.thirdPartyNearby();
        nearestCreeperDistance = plan.nearestCreeperDistance();
        creeperSwelling = plan.creeperSwelling();
        updateCreeperTrackerLocked(scanned, plan.target());
        if (plan.mustStop()) {
            // A non-target player within three blocks is a hard PvE safety
            // stop (L1 classifies player_nearby; the frozen stop_reason list
            // predates this additive reason).
            finishDoneLocked("player_nearby");
            return;
        }
        if (plan.target() == null) {
            if (!spec.isDuel() && pendingExplosionTicks > 0) {
                // A creeper explosion can remove the only target before the
                // damage/source update reaches the client. Keep the session
                // alive for a short grace period so the hit is not lost.
                return;
            }
            if (spec.isDuel()) {
                boolean previousDead = previous != null
                        && (!previous.alive() || previous.health() <= 0.0F);
                if (!previousDead) {
                    if (duelTargetLostTick < 0) {
                        duelTargetLostTick = tickCounter;
                        clearTargetLocked();
                    }
                    if (tickCounter - duelTargetLostTick
                            < DUEL_TARGET_LOST_GRACE_TICKS) {
                        return;
                    }
                }
                finishDoneLocked(previousDead ? "opponent_dead" : "opponent_lost");
            } else if (plan.creeperPresent()) {
                finishDoneLocked("creeper_ignored");
            } else {
                finishDoneLocked("no_targets");
            }
            return;
        }
        CombatTarget selected = plan.target();
        // PvE target selection is owned by PveCombatPolicy (nearest legal plus
        // commitment). The old PvE creeper sandwich and ranged-distance target
        // hold are deliberately gone: they were PvE-only overrides that fought
        // the policy and the "no creeper focus" rule.
        if (target == null || target.entityId() != selected.entityId()) {
            attackedCurrentTarget = false;
            creeperState = CombatCreeperPolicy.State.initial();
            targetAcquiredAtMs = clock.getAsLong();
        }
        updateTargetLocked(selected);
        updatePositioningLocked(scanned, selected);
        recordCombatNavTargetLocked(player);
    }

    private void updateFormationLocked(CombatBody.PlayerState player) {
        if (!spec.isDuel()) {
            // Simple PvE deliberately has no FLANK/SCREEN/line formation.
            formation = CombatFormation.Output.NONE;
            formationSecondary = null;
            formationMode = CombatFormation.Mode.NONE;
            formationDecision = CombatFormation.Decision.NONE;
            linePolicyActive = false;
            lineMovement = CombatFormation.Output.NONE;
            return;
        }
        if (target == null
                || formationSecondary == null
                || activeStyle == CombatPvpPolicy.Style.AXE
                || linePolicyBaseApplies()) {
            formation = CombatFormation.Output.NONE;
            return;
        }
        boolean secondaryClose =
                formationSecondary.distance() <= CombatFormation.SECONDARY_RANGE;
        boolean ranged = activeStyle == CombatPvpPolicy.Style.RANGED;
        if (!secondaryClose) {
            formation = CombatFormation.Output.NONE;
            return;
        }
        formation = CombatFormation.decide(
                target.relativeX(),
                target.relativeZ(),
                formationSecondary.relativeX(),
                formationSecondary.relativeZ(),
                player.yaw(),
                ranged
                        ? CombatFormation.RANGED_DESIRED_DISTANCE
                        : CombatFormation.MELEE_DESIRED_DISTANCE,
                ranged);
    }

    /**
     * True when the explicit three-point formation owns this tick. It is
     * restricted to a melee player facing a ranged-weapon primary (skeleton)
     * with a close non-creeper secondary (zombie). Ranged player style keeps
     * the legacy kiting formation; two melee targets and creepers keep the
     * existing spacing/positioning policies.
     */
    private boolean twoMeleeLinePair() {
        if (target == null || formationSecondary == null) {
            return false;
        }
        boolean targetRanged = target.rangedWeapon() || target.drawingRanged();
        boolean secondaryRanged =
                formationSecondary.rangedWeapon() || formationSecondary.drawingRanged();
        return !targetRanged
                && !secondaryRanged
                && target.monster()
                && formationSecondary.monster()
                && !target.creeper()
                && !formationSecondary.creeper()
                && !target.player()
                && !formationSecondary.player();
    }

    /**
     * A non-critical creeper that has intruded into the zombie sandwich:
     * between the player and zombie, close to the zombie, or sitting on the
     * player->zombie path. Swelling/lit/fuse-critical creepers are excluded:
     * those must be blast-escaped, never hit.
     */
    private CombatTarget containmentCreeperLocked() {
        if (!spec.isDuel()) {
            return null;
        }
        if (target == null
                || target.creeper()
                || target.player()) {
            return null;
        }
        CombatTarget best = null;
        List<CombatTarget> candidates = new ArrayList<>(scannedHostiles);
        for (CombatTarget creeper : candidates) {
            if (creeper == null
                    || !creeper.alive()
                    || !creeper.creeper()
                    || creeper.swelling()
                    || (creeper.creeperFuseTicks() >= 0
                            && creeper.creeperFuseTicks()
                                    <= CombatCreeperPolicy.PARRY_WINDOW_TICKS)
                    || creeper.distance() > CombatFormation.SECONDARY_RANGE) {
                continue;
            }
            double cx = creeper.relativeX();
            double cz = creeper.relativeZ();
            double zx = target.relativeX();
            double zz = target.relativeZ();
            boolean between = CombatFormation.between(0.0, 0.0, cx, cz, zx, zz);
            double toZombie = Math.hypot(cx - zx, cz - zz);
            double path = pointSegmentDistance(0.0, 0.0, zx, zz, cx, cz);
            if (between || toZombie <= CONTAINMENT_ZOMBIE_RADIUS
                    || path <= CONTAINMENT_PATH_CLEARANCE) {
                if (best == null || creeper.distance() < best.distance()) {
                    best = creeper;
                }
            }
        }
        return best;
    }

    private static double pointSegmentDistance(
            double ax, double az, double bx, double bz, double px, double pz) {
        double dx = bx - ax;
        double dz = bz - az;
        double lengthSquared = dx * dx + dz * dz;
        if (lengthSquared < 1.0E-9) {
            return Math.hypot(px - ax, pz - az);
        }
        double t = ((px - ax) * dx + (pz - az) * dz) / lengthSquared;
        t = Math.max(0.0, Math.min(1.0, t));
        return Math.hypot(px - (ax + dx * t), pz - (az + dz * t));
    }

    private boolean creeperLinePair() {
        if (target == null || formationSecondary == null) {
            return false;
        }
        boolean targetCreeper = target.creeper();
        boolean secondaryCreeper = formationSecondary.creeper();
        if (targetCreeper == secondaryCreeper) {
            return false;
        }
        CombatTarget other = targetCreeper ? formationSecondary : target;
        return other.monster()
                && !other.player()
                && !other.creeper()
                && !other.rangedWeapon()
                && !other.drawingRanged();
    }

    private boolean linePolicyBaseApplies() {
        if (target == null
                || formationSecondary == null
                || activeStyle != CombatPvpPolicy.Style.MELEE
                || target.player()
                || formationSecondary.player()) {
            return false;
        }
        if (target.creeper() || formationSecondary.creeper()) {
            if (creeperLineSuspended) {
                return false;
            }
            CombatTarget lineCreeper = target.creeper() ? target : formationSecondary;
            if (lineCreeper.swelling()
                    || lineCreeper.distance()
                            <= CombatCreeperPolicy.blastRadius(lineCreeper.creeperPowered())
                                    ) {
                // Swelling / inside the blast: creeper policy owns the tick. No line
                // movement, attack or shield commitment while escaping.
                return false;
            }
            if (!creeperLinePair()
                    || target.distance() > CombatFormation.SECONDARY_RANGE
                    || formationSecondary.distance() > CombatFormation.SECONDARY_RANGE) {
                return false;
            }
            // The requested line is creeper -> zombie -> player. If the
            // creeper is already much nearer than the zombie, forming that
            // line would first require crossing the creeper's blast, which is
            // the dangerous reverse case. Fall back to the legacy reverse
            // spacing there; the safe zombie-between cases still force SCREEN.
            if (!target.creeper()) {
                // Target is the zombie: the creeper is the outer body. Even if
                // it has pushed into the middle, keep the explicit recovery
                // tick so the bot steps back out instead of chasing it.
                return true;
            }
            CombatTarget creeper = target.creeper() ? target : formationSecondary;
            CombatTarget other = target.creeper() ? formationSecondary : target;
            return creeper.distance() >= other.distance() - 0.6;
        }
        boolean targetRanged = target.rangedWeapon() || target.drawingRanged();
        boolean secondaryRanged =
                formationSecondary.rangedWeapon() || formationSecondary.drawingRanged();
        if (targetRanged && !secondaryRanged) {
            // Skeleton primary, zombie-like melee secondary: flank or screen,
            // whichever legal line is nearest/held. A far secondary only owns
            // the tick while the player is wedged between the two threats;
            // that escape must still run even when the zombie is outside the
            // formation gate.
            return formationSecondary.distance() <= CombatFormation.SECONDARY_RANGE
                    || linePincered
                    || CombatFormation.geometry(
                                    target.relativeX(),
                                    target.relativeZ(),
                                    formationSecondary.relativeX(),
                                    formationSecondary.relativeZ())
                            .pincered();
        }
        if (!targetRanged && secondaryRanged) {
            // Self-defence target is the zombie while the skeleton is the
            // outer ranged threat. Keep the skeleton-zombie-player screen.
            return target.distance() <= CombatFormation.SECONDARY_RANGE;
        }
        // Two melee hostiles (the live two-zombie case). Both
        // zombie-primary-between (FLANK) and zombie-secondary-between (SCREEN)
        // are legal; the explicit mode keeps the line under knockback instead
        // of falling back to the implicit spacing formation.
        return target.monster()
                && formationSecondary.monster()
                && target.distance() <= CombatFormation.SECONDARY_RANGE
                && formationSecondary.distance() <= CombatFormation.SECONDARY_RANGE;
    }

    private void updateLinePolicyLocked(
            CombatBody.PlayerState player, boolean otherCreeperDanger) {
        if (!spec.isDuel()) {
            linePolicyActive = false;
            lineOrder = CombatFormation.Order.FREE;
            lineMovement = CombatFormation.Output.NONE;
            formationMode = CombatFormation.Mode.NONE;
            formationDecision = CombatFormation.Decision.NONE;
            return;
        }
        CombatFormation.Mode previousMode = formationMode;
        if (!creeperLinePair()) {
            creeperLineStartTick = -1;
            creeperLineSuspended = false;
        }
        linePolicyActive = false;
        lineOrder = CombatFormation.Order.FREE;
        lineMovement = CombatFormation.Output.NONE;
        formationMode = CombatFormation.Mode.NONE;
        formationDecision = CombatFormation.Decision.NONE;
        if (!linePolicyBaseApplies() || otherCreeperDanger) {
            return;
        }
        double pincherPrimary = Math.hypot(target.relativeX(), target.relativeZ());
        double pincherSecondary =
                Math.hypot(formationSecondary.relativeX(), formationSecondary.relativeZ());
        double pincherCosine = pincherPrimary < 1.0E-6 || pincherSecondary < 1.0E-6
                ? 1.0
                : (target.relativeX() * formationSecondary.relativeX()
                                + target.relativeZ() * formationSecondary.relativeZ())
                        / (pincherPrimary * pincherSecondary);
        if (!linePincered && pincherCosine < -0.10) {
            linePincered = true;
        } else if (linePincered && pincherCosine > 0.05) {
            linePincered = false;
        }
        boolean targetRanged = target.rangedWeapon() || target.drawingRanged();
        boolean secondaryRanged =
                formationSecondary.rangedWeapon() || formationSecondary.drawingRanged();
        boolean creeperPair = creeperLinePair();
        CombatTarget formationPrimary;
        CombatTarget formationSecondaryTarget;
        if (creeperPair) {
            // Force creeper -> zombie -> player: creeper farthest, zombie in
            // the middle, player nearest. The creeper stays the formation
            // primary even if target selection momentarily swaps to the zombie.
            formationPrimary = target.creeper() ? target : formationSecondary;
            formationSecondaryTarget = target.creeper() ? formationSecondary : target;
        } else if (!targetRanged && !secondaryRanged) {
            // Two melee hostiles keep the selected primary as formation
            // primary and the other melee threat as secondary.
            formationPrimary = target;
            formationSecondaryTarget = formationSecondary;
        } else {
            // Ranged skeleton primary / self-defence role swap.
            formationPrimary = targetRanged ? target : formationSecondary;
            formationSecondaryTarget = targetRanged ? formationSecondary : target;
        }
        double sx = formationPrimary.relativeX();
        double sz = formationPrimary.relativeZ();
        double zx = formationSecondaryTarget.relativeX();
        double zz = formationSecondaryTarget.relativeZ();
        boolean pushPrimary = formationPrimary.hasLos()
                && formationPrimary.distance() > CombatMovement.SPRINT_DISTANCE;
        // While a visible, far skeleton is being pushed, a self-defence swap
        // to the zombie keeps the flank rather than pivoting to a screen hold
        // that walks backward into it. Otherwise the zombie becomes the cover
        // line and is attacked in place. The creeper pair is always screen.
        boolean screenOnly = creeperPair
                || (!targetRanged
                        && secondaryRanged
                        && !(previousMode == CombatFormation.Mode.FLANK && pushPrimary));
        boolean hazardAhead = hazardAheadSafe();
        boolean hazardBehind = hazardBehindSafe();
        double flankClearance = !targetRanged && !secondaryRanged
                ? CombatFormation.SIDE_CLEARANCE
                : CombatFormation.FLANK_CLEARANCE;
        boolean meleePair = twoMeleeLinePair();
        formationDecision = CombatFormation.select(
                previousMode,
                sx,
                sz,
                zx,
                zz,
                player.yaw(),
                CombatFormation.MELEE_DESIRED_DISTANCE,
                pushPrimary,
                !hazardAhead,
                !hazardBehind,
                screenOnly,
                flankClearance,
                meleePair);
        formationMode = formationDecision.mode();
        lineOrder = formationDecision.order();
        lineMovement = formationDecision.output();
        linePolicyActive = formationMode != CombatFormation.Mode.NONE;
        CombatTarget containment = containmentCreeperLocked();
        if (containment != null && linePolicyActive) {
            // The creeper has intruded into the sandwich (between the player
            // and zombie, hugging the zombie, or sitting on the approach
            // path). Never continue toward the zombie: step away and orbit
            // laterally until the creeper is back outside the line. One
            // containment attack may already have pushed it back.
            double creepX = containment.relativeX();
            double creepZ = containment.relativeZ();
            double awayLength = Math.hypot(creepX, creepZ);
            if (awayLength > 1.0E-6) {
                double awayX = -creepX / awayLength;
                double awayZ = -creepZ / awayLength;
                double perpX = -awayZ;
                double perpZ = awayX;
                double cross = creepX * containment.relativeZ()
                        - creepZ * containment.relativeX();
                double side = cross >= 0.0 ? -1.0 : 1.0;
                awayX = awayX * 0.8 + perpX * side * 0.4;
                awayZ = awayZ * 0.8 + perpZ * side * 0.4;
                double orbitLength = Math.hypot(awayX, awayZ);
                awayX /= orbitLength;
                awayZ /= orbitLength;
                double yawRadians = Math.toRadians(player.yaw());
                double forward = -Math.sin(yawRadians) * awayX
                        + Math.cos(yawRadians) * awayZ;
                double left = -Math.cos(yawRadians) * awayX
                        - Math.sin(yawRadians) * awayZ;
                boolean recoveryHazardAhead = hazardAheadSafe();
                if (forward > 0.0 && recoveryHazardAhead) {
                    forward = 0.0;
                    left = strafeDirection >= 0
                            ? CombatFormation.SIDE_CLEARANCE
                            : -CombatFormation.SIDE_CLEARANCE;
                }
                lineMovement = new CombatFormation.Output(
                        (float) forward,
                        (float) left,
                        false,
                        false,
                        false,
                        formationDecision.output().desiredX(),
                        formationDecision.output().desiredZ());
            }
        }
        if (creeperLinePair() && linePolicyActive) {
            if (creeperLineStartTick < 0) {
                creeperLineStartTick = tickCounter;
            } else if (tickCounter - creeperLineStartTick >= CREEPER_LINE_PATIENCE_TICKS
                    && lastAttackTick < creeperLineStartTick) {
                // Evidence: the forced creeper->zombie->player line is safe
                // cover but can park the creeper target out of reach for many
                // ticks (zero attacks). Fall back to normal creeper spacing
                // until the target changes; the line is not worth a 0-attack
                // stalemate.
                creeperLineSuspended = true;
                linePolicyActive = false;
                lineMovement = CombatFormation.Output.NONE;
                formationMode = CombatFormation.Mode.NONE;
                formationDecision = CombatFormation.Decision.NONE;
                lineOrder = CombatFormation.Order.FREE;
                return;
            }
        }
        if (formationDecision.pincered() || linePincered) {
            // Keep the historical pincer escape verbatim: pick a sticky target
            // order and a sticky lateral side, then side-step out before the
            // new flank/screen correction takes over on the next tick.
            if (lineTargetOrder == null) {
                lineTargetOrder = chooseLineTargetOrder(sx, sz, zx, zz, player.yaw());
            }
            if (creeperPair) {
                lineTargetOrder = CombatFormation.Order.SKELETON_ZOMBIE_PLAYER;
            }
            formationMode = lineTargetOrder == CombatFormation.Order.SKELETON_ZOMBIE_PLAYER
                    ? CombatFormation.Mode.SCREEN
                    : CombatFormation.Mode.FLANK;
            lineOrder = CombatFormation.Order.PLAYER_BETWEEN;
            if (lineEscapeSide == 0) {
                lineEscapeSide = chooseLineEscapeSide(
                        sx, sz, zx, zz, player.yaw(), lineTargetOrder);
            }
            lineMovement = lateralLineEscape(
                    player.yaw(), sx, sz, zx, zz, lineEscapeSide);
        } else {
            lineEscapeSide = 0;
            if (formationDecision.legal()) {
                lineTargetOrder = lineOrder;
                lineLastLegalOrder = lineOrder;
            }
        }
    }

    private CombatFormation.Order chooseLineTargetOrder(
            double sx, double sz, double zx, double zz, float yaw) {
        double distanceA = Math.hypot(
                CombatFormation.decide(
                                sx, sz, zx, zz, yaw, CombatFormation.MELEE_DESIRED_DISTANCE, false)
                        .desiredX(),
                CombatFormation.decide(
                                sx, sz, zx, zz, yaw, CombatFormation.MELEE_DESIRED_DISTANCE, false)
                        .desiredZ());
        double distanceB = Math.hypot(
                CombatFormation.decide(
                                zx, zz, sx, sz, yaw, CombatFormation.MELEE_DESIRED_DISTANCE, false)
                        .desiredX(),
                CombatFormation.decide(
                                zx, zz, sx, sz, yaw, CombatFormation.MELEE_DESIRED_DISTANCE, false)
                        .desiredZ());
        // A legal order already held is sticky. Otherwise prefer the
        // primary-between line (kill the ranged primary from the far side with
        // the secondary shielded behind it); legal B (secondary between) is
        // only kept when it was already the established order and not much
        // farther. Picking B merely because the zombie is nearer made the bot
        // loop around the zombie instead of pressuring the skeleton.
        if (lineLastLegalOrder == CombatFormation.Order.SKELETON_ZOMBIE_PLAYER
                && distanceB <= distanceA + 6.0) {
            return CombatFormation.Order.SKELETON_ZOMBIE_PLAYER;
        }
        return CombatFormation.Order.ZOMBIE_SKELETON_PLAYER;
    }

    private int chooseLineEscapeSide(
            double sx,
            double sz,
            double zx,
            double zz,
            float yaw,
            CombatFormation.Order targetOrder) {
        double lineX = zx - sx;
        double lineZ = zz - sz;
        double length = Math.hypot(lineX, lineZ);
        if (length < 1.0E-6) {
            return strafeDirection == 0 ? 1 : strafeDirection;
        }
        double nx = -lineZ / length;
        double nz = lineX / length;
        CombatFormation.Output output = targetOrder
                        == CombatFormation.Order.SKELETON_ZOMBIE_PLAYER
                ? CombatFormation.decide(
                        zx, zz, sx, sz, yaw, CombatFormation.MELEE_DESIRED_DISTANCE, false)
                : CombatFormation.decide(
                        sx, sz, zx, zz, yaw, CombatFormation.MELEE_DESIRED_DISTANCE, false);
        double towardPositive = Math.hypot(
                output.desiredX() - nx * 0.6, output.desiredZ() - nz * 0.6);
        double towardNegative = Math.hypot(
                output.desiredX() + nx * 0.6, output.desiredZ() + nz * 0.6);
        if (Math.abs(towardPositive - towardNegative) < 1.0E-6) {
            return strafeDirection == 0 ? 1 : strafeDirection;
        }
        return towardPositive < towardNegative ? 1 : -1;
    }

    private CombatFormation.Output lateralLineEscape(
            float yaw, double sx, double sz, double zx, double zz, int side) {
        double lineX = zx - sx;
        double lineZ = zz - sz;
        double length = Math.hypot(lineX, lineZ);
        if (length < 1.0E-6) {
            return CombatFormation.Output.NONE;
        }
        double moveX = -lineZ / length * side;
        double moveZ = lineX / length * side;
        double forward = -Math.sin(Math.toRadians(yaw)) * moveX
                + Math.cos(Math.toRadians(yaw)) * moveZ;
        double left = Math.cos(Math.toRadians(yaw)) * moveX
                + Math.sin(Math.toRadians(yaw)) * moveZ;
        if ((forward > 0.0 && hazardAheadSafe()) || (forward < 0.0 && hazardBehindSafe())) {
            forward = 0.0;
            left = left >= 0.0
                    ? CombatMovement.STRAFE_IMPULSE
                    : -CombatMovement.STRAFE_IMPULSE;
        }
        return new CombatFormation.Output(
                (float) forward, (float) left, false, false, false, moveX, moveZ);
    }

    /**
     * Recomputes the secondary-threat spacing snapshot from the selected
     * primary and other alive hostiles inside {@link #POSITIONING_OTHER_DISTANCE}.
     */
    private void updatePositioningLocked(
            List<CombatTarget> scanned, CombatTarget primary) {
        if (!spec.isDuel()) {
            // Simple PvE does not use secondary-threat formation/positioning.
            positioning = CombatPositioning.Output.NONE;
            formationSecondary = null;
            otherCreeperTarget = null;
            formation = CombatFormation.Output.NONE;
            lineMovement = CombatFormation.Output.NONE;
            lineOrder = CombatFormation.Order.FREE;
            formationMode = CombatFormation.Mode.NONE;
            formationDecision = CombatFormation.Decision.NONE;
            linePolicyActive = false;
            linePincered = false;
            lineTargetOrder = null;
            return;
        }
        if (primary == null) {
            positioning = CombatPositioning.Output.NONE;
            formationSecondary = null;
            otherCreeperTarget = null;
            lineMovement = CombatFormation.Output.NONE;
            lineOrder = CombatFormation.Order.FREE;
            formationMode = CombatFormation.Mode.NONE;
            formationDecision = CombatFormation.Decision.NONE;
            linePolicyActive = false;
            linePincered = false;
            lineTargetOrder = null;
            lineLastLegalOrder = null;
            lineEscapeSide = 0;
            return;
        }
        List<CombatPositioning.Other> others = new ArrayList<>();
        CombatTarget nearestSecondary = null;
        CombatTarget nearestOtherCreeper = null;
        CombatTarget nearestFormationSecondary = null;
        CombatTarget nearestRangedFormationSecondary = null;
        for (CombatTarget target : scanned) {
            if (target == null
                    || !target.alive()
                    || target.entityId() == primary.entityId()
                    || !(target.monster() || target.creeper())) {
                continue;
            }
            if (nearestFormationSecondary == null
                    || target.distance() < nearestFormationSecondary.distance()) {
                nearestFormationSecondary = target;
            }
            if ((target.rangedWeapon() || target.drawingRanged())
                    && (nearestRangedFormationSecondary == null
                            || target.distance()
                                    < nearestRangedFormationSecondary.distance())) {
                nearestRangedFormationSecondary = target;
            }
            if (target.distance() > POSITIONING_OTHER_DISTANCE) {
                continue;
            }
            others.add(new CombatPositioning.Other(
                    target.relativeX(), target.relativeZ(), target.distance()));
            if (nearestSecondary == null
                    || target.distance() < nearestSecondary.distance()) {
                nearestSecondary = target;
            }
            if (target.creeper()
                    && (nearestOtherCreeper == null
                            || target.distance() < nearestOtherCreeper.distance())) {
                nearestOtherCreeper = target;
            }
        }
        boolean meleePrimary = !primary.player()
                && !primary.creeper()
                && !primary.rangedWeapon()
                && !primary.drawingRanged();
        formationSecondary = meleePrimary && nearestRangedFormationSecondary != null
                ? nearestRangedFormationSecondary
                : nearestFormationSecondary;
        otherCreeperTarget = nearestOtherCreeper;
        positioning = CombatPositioning.decide(new CombatPositioning.Observation(
                primary.relativeX(),
                primary.relativeZ(),
                strafeDirection,
                tickCounter,
                others));
    }

    /**
     * Tracks every alive creeper in the scan, including creepers that the
     * profile/selector ignores. The current target is deliberately kept out
     * of the map: its death is counted by
     * {@link #registerTargetDeathLocked(CombatTarget)}. When a secondary
     * creeper disappears, its last snapshot decides explosion/hit telemetry.
     */
    private void updateCreeperTrackerLocked(
            List<CombatTarget> scanned, CombatTarget selected) {
        int selectedId = selected == null ? -1 : selected.entityId();
        Set<Integer> aliveIds = new HashSet<>();
        List<CombatTarget> aliveCreepers = new ArrayList<>();
        for (CombatTarget target : scanned) {
            if (target != null && target.alive() && target.creeper()) {
                aliveIds.add(target.entityId());
                if (target.entityId() != selectedId) {
                    aliveCreepers.add(target);
                }
            }
        }
        for (Map.Entry<Integer, CreeperSnapshot> entry
                : new ArrayList<>(creeperSnapshots.entrySet())) {
            if (entry.getKey() == selectedId) {
                continue;
            }
            if (!aliveIds.contains(entry.getKey())) {
                registerSecondaryCreeperExplosionLocked(entry.getValue());
                creeperSnapshots.remove(entry.getKey());
            }
        }
        if (selectedId >= 0) {
            creeperSnapshots.remove(selectedId);
        }
        for (CombatTarget target : aliveCreepers) {
            creeperSnapshots.put(
                    target.entityId(),
                    new CreeperSnapshot(
                            target.distance(),
                            target.creeperSwell(),
                            target.creeperPowered(),
                            tickCounter));
        }
    }

    private void registerSecondaryCreeperExplosionLocked(CreeperSnapshot snapshot) {
        if (snapshot == null || snapshot.swell() < CREEPER_EXPLOSION_SWELL) {
            return;
        }
        beginExplosionTelemetryLocked();
    }

    private CombatTargetPlanner.Plan planTargets(List<CombatTarget> scanned) {
        return CombatTargetPlanner.plan(
                spec.mode(),
                scanned,
                targetEntityId,
                spec.opponent(),
                allowlist,
                spec.radius(),
                spec.targetProfile(),
                tickCounter);
    }

    /**
     * Applies one scan/plan target snapshot and counts incoming attack attempts.
     * A drawing -> not-drawing edge on the same entity means the target released
     * a shot (a cancelled draw looks identical to the client) and opens the
     * post-shot safe window; a swinging false -> true edge means a melee swing.
     * Each edge counts exactly once. Target switch or target loss resets the
     * previous facts so edges are never attributed across entities.
     */
    private void updateTargetLocked(CombatTarget next) {
        if (next != null) {
            duelTargetLostTick = -1;
        }
        boolean sameTarget = target != null && next != null && target.sameEntity(next);
        // The skeleton and the zombie it is paired with can swap primary and
        // self-defence roles between scans. That is the same formation pair:
        // resetting the mode there made flank/screen flip on every swap.
        boolean sameFormationPair = next != null
                && formationSecondary != null
                && next.entityId() == formationSecondary.entityId();
        if (next == null || !sameTarget) {
            creeperLineStartTick = -1;
            if (!sameFormationPair) {
                formationMode = CombatFormation.Mode.NONE;
                formationDecision = CombatFormation.Decision.NONE;
                linePolicyActive = false;
                linePincered = false;
                lineTargetOrder = null;
                lineLastLegalOrder = null;
                lineEscapeSide = 0;
            }
            meleeShieldHoldTicks = 0;
            meleeShieldCooldownUntil = 0;
            previousTargetDrawing = false;
            previousTargetSwinging = false;
            rangedSafeUntilTick = 0;
            clearCritJumpLocked();
            combatStrafe.reset();
            hitValidationReason = null;
            // A new/synthetic target gets a fresh attack window and guard
            // state; cooldowns never carry across entity switches.
            attackScheduler.reset();
            targetGuardDetail = null;
            targetGuardRouteCleared = false;
            targetGuardState = attackSchedulingEnabled()
                    ? AttackScheduler.STATE_IDLE
                    : AttackScheduler.STATE_DISABLED;
            attackScheduleState = attackSchedulingEnabled()
                    ? AttackScheduler.STATE_IDLE
                    : AttackScheduler.STATE_DISABLED;
        } else {
            boolean shieldCovering = playerBlocking || usingShieldSafe();
            if (previousTargetDrawing && !next.drawingRanged()) {
                rangedSafeUntilTick = tickCounter + RANGED_SAFE_TICKS;
                attacksReceived++;
                if (shieldCovering) {
                    shieldGuards++;
                }
            }
            if (!previousTargetSwinging && next.swinging()) {
                attacksReceived++;
                if (shieldCovering) {
                    shieldGuards++;
                }
            }
        }
        previousTargetDrawing = next != null && next.drawingRanged();
        previousTargetSwinging = next != null && next.swinging();
        trackDamageLocked(next);
        target = next;
        targetEntityId = next == null ? -1 : next.entityId();
        if (next != null) {
            targetType = next.type();
        }
    }

    private void trackDamageLocked(CombatTarget next) {
        if (next == null) {
            damageTargetId = -1;
            previousTargetHealth = 0.0F;
            return;
        }
        float now = Math.max(0.0F, next.health());
        if (next.entityId() != damageTargetId) {
            damageTargetId = next.entityId();
            previousTargetHealth = now;
            damageDealt = 0.0;
            return;
        }
        if (previousTargetHealth > now) {
            damageDealt += previousTargetHealth - now;
        }
        previousTargetHealth = now;
    }

    /** Drops the target, incoming-edge facts and any ranged safe window. */
    private void clearTargetLocked() {
        target = null;
        targetEntityId = -1;
        combatNavTargetPositionValid = false;
        combatNavTargetPositionEntityId = -1;
        if (combatNav != null) {
            // Target lost/cleared: a route to the old body is never reusable.
            combatNav.cancelIfActive();
        }
        previousTargetDrawing = false;
        previousTargetSwinging = false;
        rangedSafeUntilTick = 0;
        positioning = CombatPositioning.Output.NONE;
        formationSecondary = null;
        otherCreeperTarget = null;
        formation = CombatFormation.Output.NONE;
        lineMovement = CombatFormation.Output.NONE;
        lineOrder = CombatFormation.Order.FREE;
        formationMode = CombatFormation.Mode.NONE;
        formationDecision = CombatFormation.Decision.NONE;
        linePolicyActive = false;
        linePincered = false;
        lineTargetOrder = null;
        lineLastLegalOrder = null;
        lineEscapeSide = 0;
        lastThreats = List.of();
        lastIntents = List.of();
        clearCritJumpLocked();
        combatStrafe.reset();
        hitValidationReason = null;
        attackScheduler.reset();
        targetGuardDetail = null;
        targetGuardRouteCleared = false;
        boolean scheduling = attackSchedulingEnabled();
        targetGuardState = scheduling
                ? AttackScheduler.STATE_IDLE
                : AttackScheduler.STATE_DISABLED;
        attackScheduleState = scheduling
                ? AttackScheduler.STATE_IDLE
                : AttackScheduler.STATE_DISABLED;
    }

    /**
     * Registers the loss of the current target. A target creeper whose last
     * known fuse is at least 0.5 exploded: it is counted in the explosion
     * counters (and the same-tick shield counter), never as a kill. Every other
     * lost target is a normal kill, including a creeper that died with a low
     * fuse or was killed by the sword.
     */
    /**
     * Best-effort blast telemetry for the fatal tick. The normal scan runs
     * after the dead check, so an explosion that both removes the creeper and
     * kills the player used to report creeper_explosions=0 / explosion_hits=0.
     */
    private void registerFatalCreeperExplosionsLocked() {
        List<CombatTarget> scanned = null;
        try {
            scanned = body.scanTargets(spec.radius(), allowlist);
        } catch (Throwable ignored) {
            // The level may already be unavailable; use the last snapshots.
        }
        Set<Integer> aliveIds = new HashSet<>();
        if (scanned != null) {
            for (CombatTarget candidate : scanned) {
                if (candidate != null && candidate.alive() && candidate.creeper()) {
                    aliveIds.add(candidate.entityId());
                }
            }
        }
        boolean targetExploded = target != null
                && target.creeper()
                && target.creeperSwell() >= CREEPER_EXPLOSION_SWELL
                && (scanned == null || !aliveIds.contains(target.entityId()));
        if (targetExploded) {
            beginExplosionTelemetryLocked();
            if (!pendingExplosionHitCounted) {
                // A fatal creeper explosion is a hit even when the local health
                // update has not arrived before the session ends.
                explosionHits++;
                pendingExplosionHitCounted = true;
            }
            targetAcquiredAtMs = -1;
        }
        for (Map.Entry<Integer, CreeperSnapshot> entry
                : new ArrayList<>(creeperSnapshots.entrySet())) {
            if (entry.getKey() == (target == null ? -1 : target.entityId())) {
                continue;
            }
            if (scanned != null && aliveIds.contains(entry.getKey())) {
                continue;
            }
            boolean countedBefore = pendingExplosionHitCounted;
            registerSecondaryCreeperExplosionLocked(entry.getValue());
            if (!countedBefore && !pendingExplosionHitCounted && playerDead()) {
                explosionHits++;
                pendingExplosionHitCounted = true;
            }
            creeperSnapshots.remove(entry.getKey());
        }
    }

    private boolean playerDead() {
        try {
            CombatBody.PlayerState player = body.playerState();
            return player != null && player.dead();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Starts one explosion's telemetry. Damage is counted from the player's
     * most recent damage source and/or a health drop, not from the creeper's
     * last geometric distance (the live hit was at ~3.8 while the old margin
     * only covered 3.75). If the damage update is delayed, a short pending
     * grace period keeps sampling it.
     */
    private void beginExplosionTelemetryLocked() {
        creeperExplosions++;
        pendingExplosionTicks = 4;
        pendingExplosionHitCounted = false;
        pendingExplosionHealth = health;
        boolean healthDropped = healthAtTickStart < healthBeforeTick;
        if (lastDamageWasExplosionSafe() || healthDropped) {
            explosionHits++;
            pendingExplosionHitCounted = true;
        }
        if (playerBlocking) {
            explosionsWithShield++;
        }
    }

    private void samplePendingExplosionDamageLocked(CombatBody.PlayerState player) {
        if (pendingExplosionHitCounted || player == null) {
            return;
        }
        boolean source = lastDamageWasExplosionSafe();
        boolean healthDropped = player.health() < pendingExplosionHealth;
        if (source || healthDropped) {
            explosionHits++;
            pendingExplosionHitCounted = true;
        }
    }

    private boolean lastDamageWasExplosionSafe() {
        try {
            return body.lastDamageWasExplosion();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void registerTargetDeathLocked(CombatTarget dead) {
        if (dead == null || spec == null) {
            return;
        }
        boolean creeperExplosion = dead.creeper()
                && spec.targetProfile().allowsCreeper()
                && dead.creeperSwell() >= CREEPER_EXPLOSION_SWELL;
        if (creeperExplosion) {
            beginExplosionTelemetryLocked();
            targetAcquiredAtMs = -1;
            return;
        }
        registerKillLocked(dead.type(), dead.uuid());
    }

    private void registerKillLocked(String type, UUID uuid) {
        if (uuid != null) {
            lastKilledUuid = uuid;
        }
        if (uuid != null && uuid.equals(revengeTargetUuid)) {
            revengeTargetUuid = null;
        }
        kills++;
        if (targetAcquiredAtMs >= 0) {
            lastKillMs = Math.max(0L, clock.getAsLong() - targetAcquiredAtMs);
        }
        targetAcquiredAtMs = -1;
        String normalized = CombatTargetPlanner.normalizeType(type);
        if (normalized.isEmpty()) {
            return;
        }
        Integer existing = killsByType.get(normalized);
        if (existing != null) {
            killsByType.put(normalized, existing + 1);
        } else if (killsByType.size() < CombatStats.MAX_KILL_TYPES) {
            killsByType.put(normalized, 1);
        }
    }

    /**
     * C1b: replace the periodic blind flip with the sticky terrain-aware side
     * while C1b owns melee movement. Creeper hit-and-run keeps the legacy flip
     * (its blast movement is not an orbit), and ranged/lost/retreat ticks force
     * the side to zero so no stale lateral input can leak into them.
     */
    private void updateCombatStrafeLocked() {
        if (!combatExecutionEnabled) {
            maybeFlipStrafeLocked();
            return;
        }
        boolean eligible = combatStrafeEligibleLocked(
                target, activeStyle, pveLastAction, false, false, false);
        if (!eligible) {
            combatStrafe.reset();
            strafeDirection = 0;
            if (target != null && target.creeper()) {
                // Dormant/retreat creeper movement still uses the legacy side
                // as a hazard fallback (blast escape is not a circle).
                maybeFlipStrafeLocked();
            }
            return;
        }
        int requested = strafeDirection != 0 ? strafeDirection : 1;
        int next = combatStrafe.update(
                true,
                target.entityId(),
                requested,
                evadeSpaceSafe(),
                tickCounter);
        strafeDirection = next;
    }

    private boolean combatStrafeEligibleLocked(
            CombatTarget strafeTarget,
            CombatPvpPolicy.Style style,
            CombatPlan.Action action,
            boolean retreating,
            boolean evading,
            boolean navigatorOwnsMovement) {
        return CombatStrafe.eligible(
                combatExecutionEnabled,
                strafeTarget,
                style,
                action,
                retreating,
                evading,
                navigatorOwnsMovement);
    }

    /**
     * A crit-jump latch is active only for the same entity. It suppresses the
     * otherwise legal non-crit swing while the jump is still rising so the
     * charged hit is spent inside the falling window instead of on the ascent.
     */
    private boolean critJumpHoldActive(CombatTarget attackTarget) {
        return combatExecutionEnabled
                && critJumpStartedTick >= 0
                && attackTarget != null
                && attackTarget.entityId() == critJumpTargetId;
    }

    private void startCritJumpLocked(CombatTarget attackTarget, boolean retry) {
        // A second request while the previous latch was still live means the
        // body did not actually leave the ground (blocked input/plugin).
        critJumpRetried = retry;
        critJumpStartedTick = tickCounter;
        critJumpTargetId = attackTarget == null ? -1 : attackTarget.entityId();
        lastCritJumpRequestTick = tickCounter;
    }

    /**
     * Pre-C1b grounded-jump guard: one request is a hop attempt, not a loop.
     * With the execution flag on, {@link #critJumpHoldActive} owns the retry
     * accounting instead.
     */
    private boolean legacyCritJumpStalled() {
        return !combatExecutionEnabled && lastCritJumpRequestTick == tickCounter - 1;
    }

    private void clearCritJumpLocked() {
        critJumpStartedTick = -1;
        critJumpTargetId = -1;
        critJumpRetried = false;
    }

    /** The navigator's KITE/RETREAT owns the tick; never delay it for a crit. */
    private boolean combatNavKitingOrRetreating() {
        CombatNavMode mode = combatNav == null ? null : combatNav.mode();
        return mode == CombatNavMode.KITE || mode == CombatNavMode.RETREAT;
    }

    /**
     * C3 crit decision state. Vanilla crits require the attacker not to be
     * sprinting at the hit, but the jump itself may start while sprinting as
     * long as the sprint input is released before the falling swing. The live
     * duel report had {@code sprinting=true}, which made
     * {@link CombatCrit#shouldJump} permanently false, so no jump and no crit
     * ever happened. When a jump would otherwise be legal, this method plans
     * the same-tick sprint release and evaluates the jump as non-sprinting;
     * the movement owner later suppresses sprint for every crit-latch tick.
     * Real sprint/fall/charge facts are still required for {@code canCrit}.
     */
    private CombatCrit.State critDecisionState(
            CombatBody.PlayerState player, CombatTarget attackTarget) {
        CombatCrit.State raw = new CombatCrit.State(
                player.attackStrength(),
                player.fallDistance(),
                player.onGround(),
                player.sprinting(),
                player.inWater(),
                player.inLava(),
                player.onClimbable(),
                player.blind(),
                player.passenger(),
                attackTarget.distance());
        if (!combatExecutionEnabled || !CombatCrit.shouldStopSprintForJump(raw)) {
            // Without the C1b execution latch a jump cannot be held/retried, so
            // do not trade the sprint for a hop the old path cannot manage.
            return raw;
        }
        return new CombatCrit.State(
                raw.attackStrength(),
                raw.fallDistance(),
                raw.onGround(),
                false,
                raw.inWater(),
                raw.inLava(),
                raw.onClimbable(),
                raw.blind(),
                raw.passenger(),
                raw.distance());
    }

    /**
     * C1b crit-jump start gate. The pure {@link CombatCrit#shouldJump} already
     * covers charge, grounded state, fluids/climbing/blindness and the 2.2-3.0
     * fall band; this adds the execution facts: real jump headroom (the body's
     * {@link ProjectileDefense.EvadeSpace#jump()}), a visible and legally
     * reachable target, no shield/right-click owner, no blast/evade tick and no
     * navigator-owned kite/retreat. A jump that could not land a legal crit is
     * therefore never requested.
     */
    private boolean canStartPveCritJumpLocked(
            CombatBody.PlayerState player,
            CombatFacts facts,
            CombatPlan plan,
            CombatTarget attackTarget) {
        if (!combatExecutionEnabled
                || player == null
                || facts == null
                || plan == null
                || attackTarget == null
                || attackTarget.creeper()
                || plan.action() != CombatPlan.Action.MELEE
                || plan.style() == CombatPvpPolicy.Style.RANGED
                || facts.blastCreeper() != null
                || facts.swellingCreeperNearby() != null
                || combatNavKitingOrRetreating()
                || player.blocking()
                || usingShieldSafe()
                || !attackTarget.hasLos()
                || !attackTarget.alive()
                || attackTarget.health() <= 0.0F) {
            return false;
        }
        ProjectileDefense.EvadeSpace space = facts.evadeSpace();
        return space != null
                && space.jump()
                && CombatHitValidation.inAttackVolume(attackTarget);
    }

    /** Duel-path crit-jump start gate (no {@link CombatFacts} snapshot). */
    private boolean canStartDuelCritJumpLocked(
            CombatBody.PlayerState player,
            CombatTarget attackTarget,
            boolean creeperEscape,
            boolean otherCreeperDanger) {
        if (!combatExecutionEnabled
                || player == null
                || attackTarget == null
                || attackTarget.creeper()
                || creeperEscape
                || otherCreeperDanger
                || playerPaused
                || thirdPartyNearby
                || player.blocking()
                || usingShieldSafe()
                || !attackTarget.hasLos()
                || !attackTarget.alive()
                || attackTarget.health() <= 0.0F) {
            return false;
        }
        ProjectileDefense.EvadeSpace space = evadeSpaceSafe();
        return space != null
                && space.jump()
                && CombatHitValidation.inAttackVolume(attackTarget);
    }

    /**
     * Applies the C1b sticky side to a pure melee lateral movement (hold band
     * orbit, trade strafe). Approach/backpedal diagonals keep their forward
     * vector; only the lateral component is re-signed so a hazard switch cannot
     * silently become an approach. Called only when no navigator move owns the
     * tick.
     */
    private float combatStrafePveLeftLocked(
            CombatFacts facts, CombatPlan plan, float forward, float left) {
        if (!combatExecutionEnabled
                || facts == null
                || plan == null
                || Math.abs(left) < 0.05F
                || Math.abs(forward) > 0.25F) {
            return left;
        }
        CombatTarget strafeTarget = target;
        boolean eligible = combatStrafeEligibleLocked(
                strafeTarget, plan.style(), plan.action(), false, false, false);
        if (!eligible || strafeTarget.entityId() != plan.targetEntityId()) {
            return left;
        }
        int requested = left > 0.0F ? 1 : -1;
        int direction = combatStrafe.update(
                true,
                strafeTarget.entityId(),
                requested,
                facts.evadeSpace(),
                tickCounter);
        strafeDirection = direction;
        if (direction == 0) {
            return 0.0F;
        }
        float magnitude = Math.max(Math.abs(left), (float) CombatMovement.STRAFE_IMPULSE);
        return direction * magnitude;
    }

    private void maybeFlipStrafeLocked() {
        if (tickCounter < nextStrafeFlipTick) {
            return;
        }
        strafeDirection = -strafeDirection;
        int span = STRAFE_MAX_TICKS - STRAFE_MIN_TICKS + 1;
        nextStrafeFlipTick = tickCounter + STRAFE_MIN_TICKS + Math.floorMod(tickCounter * 13, span);
    }

    private void observeHealthLocked(float current) {
        if (current < health) {
            damageTaken += health - current;
        }
        health = Math.max(0.0F, current);
    }

    private boolean offhandShieldSafe() {
        try {
            return body.offhandShield();
        } catch (Throwable throwable) {
            return false;
        }
    }

    private boolean cursorEmptySafe() {
        try {
            return body.cursorEmpty();
        } catch (Throwable throwable) {
            return false;
        }
    }

    private double projectileImpactTicksSafe() {
        try {
            return body.projectileImpactTicks();
        } catch (Throwable throwable) {
            return -1.0;
        }
    }

    /**
     * Duel/FIGHTING adapter for the C1a pure defense. It deliberately reuses
     * {@link ProjectileDefense#decide} and the same {@link CombatShield}
     * warmup/parry constants as PvE; only the fact source differs (duel target
     * and the legacy attack-window gate). Empty predictions return NONE so the
     * legacy linear parry path stays untouched when the flag is off.
     */
    private ProjectileDefense.Decision duelProjectileDecisionLocked(
            CombatBody.PlayerState player,
            List<ProjectilePredictor.Prediction> incoming,
            boolean blocking,
            int shieldUseTicks,
            boolean attackWindow) {
        if (incoming.isEmpty() || player == null || target == null) {
            return ProjectileDefense.Decision.NONE;
        }
        return ProjectileDefense.decide(new ProjectileDefense.Observation(
                incoming,
                player.x(),
                player.y(),
                player.z(),
                player.yaw(),
                player.health(),
                player.onGround(),
                player.inWater(),
                player.inLava(),
                player.onClimbable(),
                shieldOperationalLocked(),
                spec.shield(),
                blocking,
                shieldUseTicks,
                attackWindow,
                PveCombatPolicy.criticalAttackWindow(player, target),
                evadeSpaceSafe()));
    }

    /**
     * C1a bounded projectile scan + pure prediction. Called once per PvE tick;
     * returns an immutable nearest-first list (empty when the feature flag is
     * off or the body cannot expose projectile facts).
     */
    private List<ProjectilePredictor.Prediction> scanIncomingProjectilesLocked(
            CombatBody.PlayerState player) {
        if (!projectileDefenseEnabled || player == null) {
            return List.of();
        }
        try {
            List<CombatBody.ProjectileSnapshot> snapshots =
                    body.scanProjectiles(ProjectilePredictor.SCAN_RANGE);
            if (snapshots == null || snapshots.isEmpty()) {
                return List.of();
            }
            List<ProjectilePredictor.Snapshot> facts = new ArrayList<>(snapshots.size());
            for (CombatBody.ProjectileSnapshot snapshot : snapshots) {
                if (snapshot == null) {
                    continue;
                }
                facts.add(new ProjectilePredictor.Snapshot(
                        snapshot.type(),
                        snapshot.x(),
                        snapshot.y(),
                        snapshot.z(),
                        snapshot.vx(),
                        snapshot.vy(),
                        snapshot.vz(),
                        snapshot.ownerUuid(),
                        snapshot.inGround()));
            }
            ProjectilePredictor.Box box = ProjectilePredictor.Box.player(
                    player.x(), player.y(), player.z());
            return ProjectilePredictor.predictAll(facts, box, projectileLatencyTicks);
        } catch (Throwable throwable) {
            // A failed scan is a missing fact, never a reason to stop fighting
            // or to predict from invented data.
            return List.of();
        }
    }

    private ProjectileDefense.EvadeSpace evadeSpaceSafe() {
        try {
            ProjectileDefense.EvadeSpace space = body.evadeSpace();
            return space == null ? ProjectileDefense.EvadeSpace.UNSAFE : space;
        } catch (Throwable throwable) {
            return ProjectileDefense.EvadeSpace.UNSAFE;
        }
    }

    private double eyeHeightSafe() {
        try {
            double eyeHeight = body.eyeHeight();
            return Double.isFinite(eyeHeight) && eyeHeight > 0.0
                    ? eyeHeight
                    : CombatBody.DEFAULT_EYE_HEIGHT;
        } catch (Throwable throwable) {
            return CombatBody.DEFAULT_EYE_HEIGHT;
        }
    }

    /**
     * Turns an instant look at the projectile source so a raised shield covers
     * the incoming bearing. This deliberately uses the projectile's current
     * position instead of the owner entity: a dead/moved archer or an
     * owner-less arrow must still be faced correctly.
     */
    private void faceProjectileSourceLocked(
            CombatFacts facts, CombatBody.PlayerState player) {
        if (facts == null || player == null) {
            return;
        }
        ProjectilePredictor.Prediction threat = facts.urgentProjectile();
        if (threat == null) {
            threat = facts.nearestProjectile();
        }
        if (threat == null) {
            faceProjectileOwnerLocked(facts);
            return;
        }
        faceProjectileSourceLocked(threat, player);
    }

    /** Shared by PvE facts and the duel C1a decision path. */
    private void faceProjectileSourceLocked(
            ProjectilePredictor.Prediction threat, CombatBody.PlayerState player) {
        if (threat == null || player == null) {
            return;
        }
        try {
            double eyeY = player.y() + eyeHeightSafe();
            body.faceToward(
                    threat.sourceX() - player.x(),
                    threat.sourceY() - eyeY,
                    threat.sourceZ() - player.z());
        } catch (Throwable ignored) {
            // Best-effort; the next projectile tick retries.
        }
    }

    /**
     * Reconciles the shared use lock with the sampled body. The body is the
     * source of truth, so a use that ended outside the lock cannot leave a
     * stale owner behind. Only an unknown main-hand use needs an inventory
     * read to distinguish food (EAT) from some other use (OTHER).
     */
    private void reconcileUseLockLocked(CombatBody.PlayerState player) {
        boolean shieldActive = player.blocking();
        try {
            shieldActive = shieldActive || body.usingShield();
        } catch (Throwable ignored) {
            // Keep the sampled blocking fact; the generic using flag still applies.
        }
        boolean food = false;
        if (!shieldActive
                && player.usingItem()
                && !"minecraft:shield".equals(player.useItemId())
                && !CombatUseLock.isRangedUseItem(player.useItemId())) {
            food = edibleUseItemLocked(player);
        }
        CombatUseLock.Owner observed =
                CombatUseLock.classify(player, shieldActive, food);
        if (observed == CombatUseLock.Owner.OTHER
                && useLock.owner() == CombatUseLock.Owner.EAT) {
            // Keep the food owner through an unreadable inventory scan; the
            // eat start acquired EAT for exactly this use.
            observed = CombatUseLock.Owner.EAT;
        } else if (observed == CombatUseLock.Owner.EAT
                && useLock.owner() == CombatUseLock.Owner.OTHER
                && player.usingItem()) {
            // A golden-apple use started through the shared UseItemController
            // owns OTHER; the generic body classifier would call the same use
            // edible (EAT). Keep the controller's actual owner so its
            // release/reconcile path stays correct.
            observed = CombatUseLock.Owner.OTHER;
        } else if (observed == CombatUseLock.Owner.NONE
                && useLock.owner() == CombatUseLock.Owner.OTHER
                && combatConsumable.isActive()) {
            // Keep the C2 item-use primitive's owner for the tick in which the
            // body use ended: its own onClientTick must be the one to release
            // OTHER and clear the synthetic use key.
            observed = CombatUseLock.Owner.OTHER;
        }
        useLock.reconcile(observed, tickCounter, "body");
    }

    private boolean edibleUseItemLocked(CombatBody.PlayerState player) {
        try {
            InventorySnapshot inventory = body.inventory();
            if (inventory == null) {
                return false;
            }
            String useItem = player.useItemId();
            InventorySlot selected = inventory.slot(player.selectedSlot());
            if (matchesEdible(selected, useItem)) {
                return true;
            }
            for (InventorySlot slot : inventory.inventory()) {
                if (matchesEdible(slot, useItem)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
            // Unknown use stays OTHER and still blocks a second owner.
        }
        return false;
    }

    private static boolean matchesEdible(InventorySlot slot, String useItem) {
        return slot != null
                && !slot.isEmpty()
                && slot.edible()
                && (useItem == null || useItem.equals(slot.id()));
    }

    /** Acquires SHIELD and starts the offhand use; false keeps the current owner. */
    private boolean useShieldLocked() {
        if (!useLock.acquire(CombatUseLock.Owner.SHIELD, tickCounter, "shield_use")) {
            return false;
        }
        try {
            body.useItem(CombatBody.Hand.OFF_HAND);
            return true;
        } catch (Throwable throwable) {
            useLock.release(CombatUseLock.Owner.SHIELD, tickCounter, "shield_use_failed");
            return false;
        }
    }

    /** Acquires RANGED and starts the main-hand bow/crossbow use. */
    private boolean useRangedLocked() {
        if (!useLock.acquire(CombatUseLock.Owner.RANGED, tickCounter, "ranged_use")) {
            return false;
        }
        try {
            body.useItem(CombatBody.Hand.MAIN_HAND);
            return true;
        } catch (Throwable throwable) {
            useLock.release(CombatUseLock.Owner.RANGED, tickCounter, "ranged_use_failed");
            return false;
        }
    }

    /** Releases only a SHIELD-owned use; a live bow is never touched. */
    private boolean releaseShieldLocked() {
        if (!useLock.release(CombatUseLock.Owner.SHIELD, tickCounter, "shield_release")) {
            return false;
        }
        try {
            body.releaseUsingItem();
            body.holdUseKey(false);
        } catch (Throwable ignored) {
            // Best effort; the next reconcile reflects the body.
        }
        return true;
    }

    /** Releases only a RANGED-owned use; a live shield is never touched. */
    private boolean releaseRangedLocked() {
        if (!useLock.release(CombatUseLock.Owner.RANGED, tickCounter, "ranged_release")) {
            return false;
        }
        try {
            body.releaseUsingItem();
            body.holdUseKey(false);
        } catch (Throwable ignored) {
            // Best effort; the next reconcile reflects the body.
        }
        return true;
    }

    private void holdUseKeyLocked(CombatUseLock.Owner owner, boolean hold) {
        if (!useLock.holds(owner)) {
            return;
        }
        try {
            body.holdUseKey(hold);
        } catch (Throwable ignored) {
            // Key state is best-effort.
        }
    }

    private boolean usingShieldSafe() {
        try {
            return body.usingShield();
        } catch (Throwable throwable) {
            return false;
        }
    }

    /** Shield is planned, present in the offhand and not on the axe-disable cooldown. */
    private boolean shieldOperationalLocked() {
        // shield_smart off keeps the pre-C2 behavior exactly: a disabled shield
        // is still attempted by the legacy path.
        return spec != null
                && spec.shield()
                && shieldReady
                && !(shieldSmartEnabled && shieldDisabled);
    }

    private int serverLagTicksSafe() {
        try {
            return CombatLatency.clampTicks(body.serverPositionLagTicks());
        } catch (Throwable throwable) {
            return 0;
        }
    }

    /** Remaining offhand shield durability; 1.0 when unreadable/non-damageable. */
    private double shieldDurabilityRatioLocked() {
        if (!shieldSmartEnabled || spec == null || !spec.shield()) {
            return 1.0;
        }
        try {
            InventorySnapshot inventory = body.inventory();
            InventorySlot shield = inventory.slot(InventoryMenuSlots.PLAYER_OFFHAND);
            return shield != null && shield.hasDurability() ? shield.durabilityRatio() : 1.0;
        } catch (Throwable throwable) {
            return 1.0;
        }
    }

    private java.util.Set<Integer> beneficialPotionSlotsSafe() {
        try {
            return body.beneficialPotionSlots();
        } catch (Throwable throwable) {
            return java.util.Set.of();
        }
    }

    /**
     * Conservative estimate of the next incoming hit for auto-totem: the C1a
     * predicted arrow/trident damage plus a coarse melee swing estimate for a
     * live target inside the axe guard distance. Unknown stays 0 (health
     * threshold still applies); it never predicts reach or movement.
     */
    private double incomingDamageEstimateLocked() {
        double estimate = 0.0;
        for (ProjectilePredictor.Prediction prediction : lastDuelProjectiles) {
            if (prediction != null && prediction.arrowLike()) {
                estimate = Math.max(estimate, ProjectileDefense.estimatedArrowDamage(prediction));
            }
        }
        CombatFacts pveFacts = pveLastFacts;
        if (pveFacts != null) {
            for (ProjectilePredictor.Prediction prediction : pveFacts.incomingProjectiles()) {
                if (prediction != null && prediction.arrowLike()) {
                    estimate = Math.max(
                            estimate, ProjectileDefense.estimatedArrowDamage(prediction));
                }
            }
        }
        if (target != null
                && target.alive()
                && target.distance() <= CombatShield.AXE_GUARD_DISTANCE
                && (target.swinging() || target.axeWeapon())) {
            estimate = Math.max(estimate, target.player() ? 7.0 : 4.0);
        }
        return estimate;
    }

    /**
     * C2 upkeep. Runs after the state machine so a started consumable never
     * steals the shield/attack tick, and only ever acts on the shared use lock
     * and the current inventory snapshot:
     *
     * <ol>
     *   <li>progress one in-flight C2 inventory click (two-tick spacing);</li>
     *   <li>auto-totem swap (health/lethal, not while using a shield/item);</li>
     *   <li>auto-armour equip/replace in a safe gap;</li>
     *   <li>auto-gapple/potion through the E1 item-use primitive.</li>
     * </ol>
     *
     * Every branch is flag-gated; with all C2 flags off no inventory read or
     * click happens here.
     */
    private void combatUpkeepLocked(CombatBody.PlayerState player) {
        if (combatConsumable.isActive()) {
            combatConsumable.onClientTick();
            if (!combatConsumable.isActive()) {
                c2ConsumableCooldownUntil =
                        tickCounter + CONSUMABLE_POST_USE_COOLDOWN_TICKS;
            } else if (!safeToEat()) {
                combatConsumable.cancel("attack_started");
            }
        }
        if (!c2Clicks.isEmpty()) {
            if ("armor".equals(c2Action) && !safeToEat()) {
                // Armor is a gap action; a threat that appears mid-plan aborts
                // the remaining click instead of swapping armor in a fight.
                c2Clicks = List.of();
                c2ClickIndex = 0;
                c2ActionError = "interrupted";
                return;
            }
            if (tickCounter - c2LastClickTick < SHIELD_CLICK_INTERVAL_TICKS) {
                return;
            }
            try {
                body.clickMenuSlot(c2Clicks.get(c2ClickIndex));
                c2ClicksExecuted++;
                c2LastClickTick = tickCounter;
                c2ClickIndex++;
                c2ActionError = null;
                if (c2ClickIndex >= c2Clicks.size()) {
                    c2Clicks = List.of();
                    c2ClickIndex = 0;
                }
            } catch (ClientException exception) {
                c2ActionError = exception.code();
                c2Clicks = List.of();
                c2ClickIndex = 0;
            } catch (Throwable throwable) {
                c2ActionError = "click_failed";
                c2Clicks = List.of();
                c2ClickIndex = 0;
            }
            return;
        }
        if (!autoTotemEnabled
                && !autoArmorEnabled
                && !autoGappleEnabled
                && !autoPotionEnabled) {
            return;
        }
        if (player == null || player.dead() || player.spectator()) {
            return;
        }
        boolean starting = CombatStatus.STARTING.equals(state);
        if (starting && !shieldPlanDone) {
            // Do not interleave the offhand shield-swap plan with a C2 plan.
            return;
        }
        InventorySnapshot inventory;
        try {
            inventory = body.inventory();
        } catch (Throwable throwable) {
            c2ActionError = "inventory_unavailable";
            return;
        }
        if (inventory == null) {
            return;
        }
        if (autoTotemEnabled) {
            boolean canSwap = !player.usingItem()
                    && !player.blocking()
                    && useLock.owner() == CombatUseLock.Owner.NONE
                    && cursorEmptySafe()
                    && !combatConsumable.isActive();
            CombatAutoTotem.Decision decision = CombatAutoTotem.decide(
                    autoTotemEnabled,
                    player.health(),
                    autoTotemHealth,
                    inventory,
                    canSwap,
                    incomingDamageEstimateLocked(),
                    tickCounter - c2LastTotemPlanTick);
            if (decision.swap()) {
                boolean offhandOccupied =
                        !inventory.slot(InventoryMenuSlots.PLAYER_OFFHAND).isEmpty();
                CombatItemSwapPlanner.Plan plan = CombatItemSwapPlanner.plan(
                        inventory,
                        decision.sourceSlot(),
                        InventoryMenuSlots.MENU_OFFHAND,
                        offhandOccupied);
                if (plan.success()) {
                    c2Clicks = plan.clicks();
                    c2ClickIndex = 0;
                    c2Action = "totem";
                    c2ActionReason = decision.reason();
                    c2ActionError = null;
                    c2LastTotemPlanTick = tickCounter;
                    return;
                }
                c2ActionError = plan.error();
            }
        }
        if (autoArmorEnabled
                && safeToEat()
                && useLock.owner() == CombatUseLock.Owner.NONE
                && !player.usingItem()
                && cursorEmptySafe()
                && tickCounter - c2LastArmorPlanTick >= 20) {
            CombatAutoArmor.Move move = CombatAutoArmor.choose(inventory, autoArmorMinDurability);
            if (move != null) {
                boolean occupied = !inventory.slot(move.targetSlot()).isEmpty();
                CombatItemSwapPlanner.Plan plan = CombatItemSwapPlanner.plan(
                        inventory, move.sourceSlot(), move.targetMenuSlot(), occupied);
                if (plan.success()) {
                    c2Clicks = plan.clicks();
                    c2ClickIndex = 0;
                    c2Action = "armor";
                    c2ActionReason = move.reason();
                    c2ActionError = null;
                    c2LastArmorPlanTick = tickCounter;
                    return;
                }
                c2ActionError = plan.error();
            }
        }
        if ((autoGappleEnabled || autoPotionEnabled)
                && tickCounter >= c2ConsumableCooldownUntil
                && useLock.owner() == CombatUseLock.Owner.NONE
                && !player.usingItem()
                && !player.blocking()
                && safeToEat()
                && target != null
                && target.alive()
                && tickCounter - lastAttackTick > 2) {
            CombatConsumablePlanner.Choice choice = CombatConsumablePlanner.plan(
                    autoGappleEnabled,
                    autoPotionEnabled,
                    inventory,
                    autoPotionEnabled ? beneficialPotionSlotsSafe() : java.util.Set.of(),
                    player.health(),
                    autoGappleHealth,
                    autoPotionHealth,
                    true,
                    true);
            if (choice != null) {
                try {
                    ItemUseStatus status = combatConsumable.start(choice.slot(), choice.itemId());
                    c2Action = "consumable";
                    c2ActionReason = choice.reason();
                    c2ActionError = status != null && ItemUseStatus.NO_ITEM.equals(status.state())
                            ? "no_item"
                            : null;
                    if (!combatConsumable.isActive()) {
                        // The body did not enter a use (instant food/refused);
                        // retry only after a short gap instead of every tick.
                        c2ConsumableCooldownUntil =
                                tickCounter + CombatAutoTotem.MIN_SWAP_INTERVAL_TICKS;
                    }
                } catch (ClientException exception) {
                    c2ActionError = exception.code();
                    c2ConsumableCooldownUntil =
                            tickCounter + CombatAutoTotem.MIN_SWAP_INTERVAL_TICKS;
                } catch (Throwable throwable) {
                    c2ActionError = "item_use_failed";
                    c2ConsumableCooldownUntil =
                            tickCounter + CombatAutoTotem.MIN_SWAP_INTERVAL_TICKS;
                }
            }
        }
    }

    /** Package-private C2 diagnostics; not part of the RPC/status contract. */
    String c2Action() {
        synchronized (lock) {
            return c2Action;
        }
    }

    String c2ActionReason() {
        synchronized (lock) {
            return c2ActionReason;
        }
    }

    String c2ActionError() {
        synchronized (lock) {
            return c2ActionError;
        }
    }

    int c2ClicksExecuted() {
        synchronized (lock) {
            return c2ClicksExecuted;
        }
    }

    boolean shieldDisabled() {
        synchronized (lock) {
            return shieldDisabled;
        }
    }

    int ownShieldBreaks() {
        synchronized (lock) {
            return ownShieldBreaks;
        }
    }

    private boolean hazardAheadSafe() {
        try {
            return body.hazardAhead();
        } catch (Throwable throwable) {
            return false;
        }
    }

    private boolean hazardBehindSafe() {
        try {
            return body.hazardBehind();
        } catch (Throwable throwable) {
            return false;
        }
    }

    /** C3 body probe: a one-block step ahead with air above it. */
    private boolean stepUpAheadSafe() {
        try {
            return body.stepUpAhead();
        } catch (Throwable throwable) {
            return false;
        }
    }

    private CombatTarget findById(List<CombatTarget> scanned, int entityId) {
        if (scanned == null || entityId < 0) {
            return null;
        }
        for (CombatTarget candidate : scanned) {
            if (candidate != null && candidate.entityId() == entityId) {
                return candidate;
            }
        }
        return null;
    }

    private String sanitizeCancellation(String cancellation) {
        if (cancellation == null || cancellation.isBlank()) {
            return "owner_input";
        }
        if (CONTRACT_CANCELLATIONS.contains(cancellation)) {
            return cancellation;
        }
        return "owner_input";
    }

    private void finishDoneLocked(String reason) {
        state = CombatStatus.DONE;
        stopReason = reason;
        error = null;
        targets = 0;
        active = false;
        clearInputAndShieldLocked();
    }

    private void finishFailedLocked(String failure, String reason) {
        state = CombatStatus.FAILED;
        error = failure;
        stopReason = reason == null ? failure : reason;
        targets = 0;
        active = false;
        clearInputAndShieldLocked();
    }

    private void cancelLocked(String reason) {
        state = CombatStatus.CANCELLED;
        stopReason = reason == null ? "owner_stop" : reason;
        error = null;
        targets = 0;
        active = false;
        clearInputAndShieldLocked();
    }

    private void clearInputAndShieldLocked() {
        combatConsumable.cancel("stop_requested");
        c2Clicks = List.of();
        c2ClickIndex = 0;
        c2Action = "none";
        if (combatNav != null) {
            combatNav.stop();
        }
        clearTargetLocked();
        rangedDrawInProgress = false;
        rangedDrawStartedThisTick = false;
        rangedDrawTargetId = -1;
        rangedDistanceCreationActive = false;
        rangedDistanceCreateTicks = 0;
        rangedDrawBudgetBlocked = false;
        movement = CombatMovement.Output.IDLE;
        // Refresh the owner from the body before releasing: a use that ended
        // outside a tick must not leave a stale lock, and a use another
        // subsystem still owns must not be released here.
        try {
            reconcileUseLockLocked(body.playerState());
        } catch (Throwable ignored) {
            // Keep the last known owner; the release below is still owner-gated.
        }
        // Session cleanup releases only a use this controller owns. A live
        // shield/bow handed to another owner (or an eat use) is left alone.
        if (useLock.holds(CombatUseLock.Owner.SHIELD)) {
            releaseShieldLocked();
        } else if (useLock.holds(CombatUseLock.Owner.RANGED)) {
            releaseRangedLocked();
        }
        // No owner means the use belongs to another subsystem (or none); this
        // controller must not release it on stop.
        try {
            body.applyInput(0.0F, 0.0F, false, false);
        } catch (Throwable ignored) {
            // Best effort.
        }
    }

    private void recordRejectedLocked(CombatSpec request, String failure, String reason) {
        this.spec = request;
        this.state = CombatStatus.FAILED;
        this.error = failure;
        this.stopReason = reason == null ? failure : reason;
        this.targets = 0;
        this.target = null;
        this.targetEntityId = -1;
        this.targetType = null;
        this.kills = 0;
        this.damageTaken = 0.0;
        this.shieldReady = false;
        this.weapon = null;
        this.attacks = 0;
        this.attacksReceived = 0;
        this.hitsTaken = 0;
        this.blockedHits = 0;
        this.safeWindowTicks = 0;
        this.previousTargetDrawing = false;
        this.previousTargetSwinging = false;
        this.rangedSafeUntilTick = 0;
        this.shieldTicks = 0;
        this.shieldGuards = 0;
        this.creeperExplosions = 0;
        this.explosionHits = 0;
        this.explosionsWithShield = 0;
        this.creeperSnapshots.clear();
        this.killsByType.clear();
        this.lastKillMs = null;
        this.targetAcquiredAtMs = -1;
        this.active = false;
        this.status = new CombatStatus(
                CombatStatus.FAILED,
                request == null ? null : request.mode(),
                null,
                0,
                0,
                0.0,
                health,
                false,
                null,
                stopReason,
                error,
                request == null ? null : request.targetProfile().id(),
                CombatStats.empty(),
                request == null ? null : request.style(),
                request == null
                        ? CombatOutputMode.AUTO_ID
                        : request.resolvedOutputMode().id(),
                attached,
                duelSource);
        notifyDiagnosticsLocked();
    }

    private void updateStatusLocked(boolean notify) {
        status = new CombatStatus(
                state,
                spec == null ? null : spec.mode(),
                targetType,
                Math.max(0, targets),
                kills,
                damageTaken,
                health,
                shieldReady,
                weapon,
                stopReason,
                error,
                spec == null ? null : spec.targetProfile().id(),
                new CombatStats(
                        killsByType,
                        attacks,
                        attacksReceived,
                        hitsTaken,
                        blockedHits,
                        shieldTicks,
                        shieldGuards,
                        safeWindowTicks,
                        creeperExplosions,
                        explosionHits,
                        explosionsWithShield,
                        lastKillMs,
                        rangedShots,
                        arrowsUsed,
                        damageDealt,
                        axeHits,
                        shieldBreaks,
                        styleSwitches),
                statusStyle,
                spec == null
                        ? CombatOutputMode.AUTO_ID
                        : spec.resolvedOutputMode().id(),
                attached,
                duelSource);
        if (notify) {
            notifyDiagnosticsLocked();
        }
    }

    private void notifyDiagnosticsLocked() {
        try {
            diagnostics.record(correlationId, status);
        } catch (Throwable ignored) {
            // Diagnostics must never affect combat.
        }
    }

    private static int swordRank(String itemId) {
        return itemId == null ? -1 : rankFor(SWORDS, itemId);
    }

    private static int axeRank(String itemId) {
        return itemId == null ? -1 : rankFor(AXES, itemId);
    }

    private static int rankFor(List<String> weapons, String itemId) {
        int index = weapons.indexOf(itemId);
        return index < 0 ? -1 : WEAPON_RANK.get(index);
    }

    private static boolean fitsPreference(String itemId, String preference) {
        if (itemId == null) {
            return false;
        }
        if ("sword".equals(preference)) {
            return swordRank(itemId) >= 0;
        }
        if ("axe".equals(preference)) {
            return axeRank(itemId) >= 0;
        }
        return swordRank(itemId) >= 0 || axeRank(itemId) >= 0;
    }

    /**
     * True when the active test loadout permits this exact hotbar item. Null
     * means the empty hand; callers decide separately whether an empty
     * selection is acceptable.
     */
    private static boolean loadoutAllowsItem(String loadout, String itemId) {
        if (itemId == null) {
            return true;
        }
        return switch (loadout == null ? CombatSpec.LOADOUT_AUTO : loadout) {
            case CombatSpec.LOADOUT_SWORD -> swordRank(itemId) >= 0;
            case CombatSpec.LOADOUT_AXE -> axeRank(itemId) >= 0;
            case CombatSpec.LOADOUT_BOW -> "minecraft:bow".equals(itemId);
            case CombatSpec.LOADOUT_CROSSBOW -> "minecraft:crossbow".equals(itemId);
            case CombatSpec.LOADOUT_MELEE -> swordRank(itemId) >= 0 || axeRank(itemId) >= 0;
            case CombatSpec.LOADOUT_RANGED ->
                "minecraft:bow".equals(itemId) || "minecraft:crossbow".equals(itemId);
            case CombatSpec.LOADOUT_EMPTY -> false;
            default -> true;
        };
    }

    private static boolean currentAllowedByLoadout(
            String loadout, String currentId, String preference) {
        if (currentId == null) {
            // Staying empty is only the intended initial state for explicit
            // empty; other modes try to select their allowed category.
            return CombatSpec.LOADOUT_EMPTY.equals(loadout);
        }
        if (CombatSpec.LOADOUT_EMPTY.equals(loadout)) {
            return false;
        }
        if (CombatSpec.LOADOUT_BOW.equals(loadout)
                || CombatSpec.LOADOUT_CROSSBOW.equals(loadout)
                || CombatSpec.LOADOUT_RANGED.equals(loadout)) {
            return loadoutAllowsItem(loadout, currentId);
        }
        return loadoutAllowsItem(loadout, currentId)
                && fitsPreference(currentId, preference);
    }

    private static String selectionPreference(String loadout, String weaponPreference) {
        String preference = weaponPreference == null ? "auto" : weaponPreference;
        return switch (loadout == null ? CombatSpec.LOADOUT_AUTO : loadout) {
            case CombatSpec.LOADOUT_SWORD -> "sword";
            case CombatSpec.LOADOUT_AXE -> "axe";
            // AUTO and MELEE both keep the request's weapon preference. Ranged
            // modes ignore it because selectSlotForLoadout picks their slot.
            default -> preference;
        };
    }

    /**
     * Chooses the initial hotbar slot for a loadout mode. Ranged modes select
     * their own bow/crossbow slot, melee modes use the weapon preference, and
     * a missing item falls through to the first empty slot instead of another
     * category.
     */
    private int selectSlotForLoadout(
            String mode, String preference, List<HotbarWeapon> weapons) {
        if (CombatSpec.LOADOUT_BOW.equals(mode)
                || CombatSpec.LOADOUT_CROSSBOW.equals(mode)
                || CombatSpec.LOADOUT_RANGED.equals(mode)) {
            int ranged = loadout.rangedSlot();
            return ranged >= 0 ? ranged : loadout.emptySlot;
        }
        if (CombatSpec.LOADOUT_EMPTY.equals(mode)) {
            return loadout.emptySlot;
        }
        int selected = bestSlotForPreference(weapons, preference);
        if (selected < 0) {
            selected = loadout.meleeWeapon().slot();
        }
        return selected >= 0 ? selected : loadout.emptySlot;
    }

    private static int bestSlotForPreference(List<HotbarWeapon> weapons, String preference) {
        HotbarWeapon best = null;
        for (HotbarWeapon weapon : weapons) {
            if ("sword".equals(preference) && weapon.axe()) {
                continue;
            }
            if ("axe".equals(preference) && !weapon.axe()) {
                continue;
            }
            if (best == null
                    || weapon.rank() > best.rank()
                    || (weapon.rank() == best.rank() && !weapon.axe() && best.axe())) {
                best = weapon;
            }
        }
        return best == null ? -1 : best.slot();
    }

    private static int bestWeaponSlot(List<HotbarWeapon> weapons, boolean axe, String preference) {
        HotbarWeapon best = null;
        for (HotbarWeapon weapon : weapons) {
            if (weapon.axe() != axe) {
                continue;
            }
            if ("sword".equals(preference) && axe) {
                continue;
            }
            if ("axe".equals(preference) && !axe) {
                continue;
            }
            if (best == null || weapon.rank() > best.rank()) {
                best = weapon;
            }
        }
        return best == null ? -1 : best.slot();
    }

    private static String idAt(List<HotbarWeapon> weapons, int slot) {
        for (HotbarWeapon weapon : weapons) {
            if (weapon.slot() == slot) {
                return weapon.id();
            }
        }
        return null;
    }

    /** First hotbar slot (0-8) holding exactly the requested item id, or -1. */
    static int hotbarSlot(InventorySnapshot inventory, String itemId) {
        if (inventory == null || itemId == null) {
            return -1;
        }
        for (InventorySlot slot : inventory.inventory()) {
            if (slot == null
                    || slot.isEmpty()
                    || slot.slot() < 0
                    || slot.slot() > 8
                    || !itemId.equals(slot.id())) {
                continue;
            }
            return slot.slot();
        }
        return -1;
    }

    private record CreeperSnapshot(
            double distance, float swell, boolean powered, int lastSeenTick) {}

    private record HotbarWeapon(int slot, String id, int rank, boolean axe) {}
}
