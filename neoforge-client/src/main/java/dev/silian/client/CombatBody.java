package dev.silian.client;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Client-thread operations used by {@link CombatController}. Implementations
 * are Minecraft-backed; tests inject a fake. Keeping the interface free of
 * Minecraft types lets the controller stay a pure, deterministic tick state
 * machine.
 */
interface CombatBody {
    record PlayerState(
            UUID uuid,
            float health,
            double x,
            double y,
            double z,
            float yaw,
            float pitch,
            boolean onGround,
            boolean sprinting,
            boolean inWater,
            boolean inLava,
            boolean onClimbable,
            double fallDistance,
            boolean passenger,
            boolean blind,
            boolean blocking,
            boolean dead,
            boolean creative,
            boolean spectator,
            float attackStrength,
            String mainHandItem,
            int tickCount,
            int hurtTime,
            String lastHurtByPlayerUuid,
            int lastHurtByTimestamp,
            String playerName,
            int selectedSlot,
            boolean usingItem,
            String useItemId,
            int useTicks,
            String offhandItem,
            int food,
            float saturation,
            boolean lastDamageFromPlayer,
            boolean lastDamageWasProjectile) {
        /** Shape before the projectile damage fact was added. */
        PlayerState(
                UUID uuid,
                float health,
                double x,
                double y,
                double z,
                float yaw,
                float pitch,
                boolean onGround,
                boolean sprinting,
                boolean inWater,
                boolean inLava,
                boolean onClimbable,
                double fallDistance,
                boolean passenger,
                boolean blind,
                boolean blocking,
                boolean dead,
                boolean creative,
                boolean spectator,
                float attackStrength,
                String mainHandItem,
                int tickCount,
                int hurtTime,
                String lastHurtByPlayerUuid,
                int lastHurtByTimestamp,
                String playerName,
                int selectedSlot,
                boolean usingItem,
                String useItemId,
                int useTicks,
                String offhandItem,
                int food,
                float saturation,
                boolean lastDamageFromPlayer) {
            this(
                    uuid,
                    health,
                    x,
                    y,
                    z,
                    yaw,
                    pitch,
                    onGround,
                    sprinting,
                    inWater,
                    inLava,
                    onClimbable,
                    fallDistance,
                    passenger,
                    blind,
                    blocking,
                    dead,
                    creative,
                    spectator,
                    attackStrength,
                    mainHandItem,
                    tickCount,
                    hurtTime,
                    lastHurtByPlayerUuid,
                    lastHurtByTimestamp,
                    playerName,
                    selectedSlot,
                    usingItem,
                    useItemId,
                    useTicks,
                    offhandItem,
                    food,
                    saturation,
                    lastDamageFromPlayer,
                    false);
        }

        /** Shape before damage-source facts were added. */
        PlayerState(
                UUID uuid,
                float health,
                double x,
                double y,
                double z,
                float yaw,
                float pitch,
                boolean onGround,
                boolean sprinting,
                boolean inWater,
                boolean inLava,
                boolean onClimbable,
                double fallDistance,
                boolean passenger,
                boolean blind,
                boolean blocking,
                boolean dead,
                boolean creative,
                boolean spectator,
                float attackStrength,
                String mainHandItem,
                int tickCount,
                int hurtTime,
                String lastHurtByPlayerUuid,
                int lastHurtByTimestamp,
                String playerName,
                int selectedSlot,
                boolean usingItem,
                String useItemId,
                int useTicks,
                String offhandItem,
                int food,
                float saturation) {
            this(
                    uuid,
                    health,
                    x,
                    y,
                    z,
                    yaw,
                    pitch,
                    onGround,
                    sprinting,
                    inWater,
                    inLava,
                    onClimbable,
                    fallDistance,
                    passenger,
                    blind,
                    blocking,
                    dead,
                    creative,
                    spectator,
                    attackStrength,
                    mainHandItem,
                    tickCount,
                    hurtTime,
                    lastHurtByPlayerUuid,
                    lastHurtByTimestamp,
                    playerName,
                    selectedSlot,
                    usingItem,
                    useItemId,
                    useTicks,
                    offhandItem,
                    food,
                    saturation,
                    false,
                    false);
        }

        /** Shape before food facts were added. */
        PlayerState(
                UUID uuid,
                float health,
                double x,
                double y,
                double z,
                float yaw,
                float pitch,
                boolean onGround,
                boolean sprinting,
                boolean inWater,
                boolean inLava,
                boolean onClimbable,
                double fallDistance,
                boolean passenger,
                boolean blind,
                boolean blocking,
                boolean dead,
                boolean creative,
                boolean spectator,
                float attackStrength,
                String mainHandItem,
                int tickCount,
                int hurtTime,
                String lastHurtByPlayerUuid,
                int lastHurtByTimestamp,
                String playerName,
                int selectedSlot,
                boolean usingItem,
                String useItemId,
                int useTicks,
                String offhandItem) {
            this(
                    uuid,
                    health,
                    x,
                    y,
                    z,
                    yaw,
                    pitch,
                    onGround,
                    sprinting,
                    inWater,
                    inLava,
                    onClimbable,
                    fallDistance,
                    passenger,
                    blind,
                    blocking,
                    dead,
                    creative,
                    spectator,
                    attackStrength,
                    mainHandItem,
                    tickCount,
                    hurtTime,
                    lastHurtByPlayerUuid,
                    lastHurtByTimestamp,
                    playerName,
                    selectedSlot,
                    usingItem,
                    useItemId,
                    useTicks,
                    offhandItem,
                    20,
                    5.0F);
        }

        /** Shape before selected-slot/use-item facts were added. */
        PlayerState(
                UUID uuid,
                float health,
                double x,
                double y,
                double z,
                float yaw,
                float pitch,
                boolean onGround,
                boolean sprinting,
                boolean inWater,
                boolean inLava,
                boolean onClimbable,
                double fallDistance,
                boolean passenger,
                boolean blind,
                boolean blocking,
                boolean dead,
                boolean creative,
                boolean spectator,
                float attackStrength,
                String mainHandItem,
                int tickCount,
                int hurtTime,
                String lastHurtByPlayerUuid,
                int lastHurtByTimestamp,
                String playerName) {
            this(
                    uuid,
                    health,
                    x,
                    y,
                    z,
                    yaw,
                    pitch,
                    onGround,
                    sprinting,
                    inWater,
                    inLava,
                    onClimbable,
                    fallDistance,
                    passenger,
                    blind,
                    blocking,
                    dead,
                    creative,
                    spectator,
                    attackStrength,
                    mainHandItem,
                    tickCount,
                    hurtTime,
                    lastHurtByPlayerUuid,
                    lastHurtByTimestamp,
                    playerName,
                    -1,
                    false,
                    null,
                    0,
                    null,
                    20,
                    5.0F,
                    false);
        }

        /** Checkpoint shape before the local player name was captured. */
        PlayerState(
                UUID uuid,
                float health,
                double x,
                double y,
                double z,
                float yaw,
                float pitch,
                boolean onGround,
                boolean sprinting,
                boolean inWater,
                boolean inLava,
                boolean onClimbable,
                double fallDistance,
                boolean passenger,
                boolean blind,
                boolean blocking,
                boolean dead,
                boolean creative,
                boolean spectator,
                float attackStrength,
                String mainHandItem,
                int tickCount,
                int hurtTime,
                String lastHurtByPlayerUuid,
                int lastHurtByTimestamp) {
            this(
                    uuid,
                    health,
                    x,
                    y,
                    z,
                    yaw,
                    pitch,
                    onGround,
                    sprinting,
                    inWater,
                    inLava,
                    onClimbable,
                    fallDistance,
                    passenger,
                    blind,
                    blocking,
                    dead,
                    creative,
                    spectator,
                    attackStrength,
                    mainHandItem,
                    tickCount,
                    hurtTime,
                    lastHurtByPlayerUuid,
                    lastHurtByTimestamp,
                    null,
                    -1,
                    false,
                    null,
                    0,
                    null,
                    20,
                    5.0F,
                    false);
        }

        /** Historical shape; no hurt animation or attacker history. */
        PlayerState(
                UUID uuid,
                float health,
                double x,
                double y,
                double z,
                float yaw,
                float pitch,
                boolean onGround,
                boolean sprinting,
                boolean inWater,
                boolean inLava,
                boolean onClimbable,
                double fallDistance,
                boolean passenger,
                boolean blind,
                boolean blocking,
                boolean dead,
                boolean creative,
                boolean spectator,
                float attackStrength,
                String mainHandItem,
                int tickCount) {
            this(
                    uuid,
                    health,
                    x,
                    y,
                    z,
                    yaw,
                    pitch,
                    onGround,
                    sprinting,
                    inWater,
                    inLava,
                    onClimbable,
                    fallDistance,
                    passenger,
                    blind,
                    blocking,
                    dead,
                    creative,
                    spectator,
                    attackStrength,
                    mainHandItem,
                    tickCount,
                    0,
                    null,
                    0,
                    null,
                    -1,
                    false,
                    null,
                    0,
                    null,
                    20,
                    5.0F,
                    false);
        }
    }

    /** Nearest incoming projectile and its owner; owner may be null. */
    record ProjectileThreat(double impactTicks, UUID ownerUuid) {}

    /**
     * One client-observed projectile snapshot used by the C1a predictor. The
     * implementation must read only the live client entity; this record is a
     * pure, bounded fact and never leaves the client thread.
     */
    record ProjectileSnapshot(
            String type,
            double x,
            double y,
            double z,
            double vx,
            double vy,
            double vz,
            UUID ownerUuid,
            boolean inGround) {}

    enum Hand {
        MAIN_HAND,
        OFF_HAND
    }

    /** Client-thread player snapshot; throws 409 player_not_ready while loading. */
    PlayerState playerState() throws ClientException;

    /** Default standing player eye height in blocks. */
    double DEFAULT_EYE_HEIGHT = 1.62;

    /**
     * Current player eye height above the feet. Used by the M3b combat
     * navigator to convert a target snapshot's eye-relative centre into real
     * world feet; the default is the standing height, and the live body
     * overrides it for crouching/swimming poses.
     */
    default double eyeHeight() {
        return DEFAULT_EYE_HEIGHT;
    }

    /**
     * Bounded entity scan around the player. Implementations cap the number of
     * entities and pre-compute reach, line of sight, allowlist and danger flags.
     */
    List<CombatTarget> scanTargets(int radius, Set<UUID> allowlist) throws ClientException;

    /**
     * Bounded player-only scan used by auto-defense/idle threat detection. The
     * generic {@link #scanTargets(int, Set)} has to build a CombatTarget and a
     * line-of-sight fact for every living entity before it can filter players;
     * auto-defense only needs players. The default keeps fake/legacy bodies
     * working by filtering the generic scan; the live body overrides it with a
     * {@code level.players()} walk so nearby animals/mobs do not multiply the
     * cost.
     */
    default List<CombatTarget> scanPlayers(int radius) throws ClientException {
        List<CombatTarget> players = new java.util.ArrayList<>();
        for (CombatTarget target : scanTargets(radius, Set.of())) {
            if (target != null && target.player()) {
                players.add(target);
            }
        }
        return List.copyOf(players);
    }

    /**
     * Fresh targeted lookup used by the M3c attack guard immediately before a
     * swing. Implementations must read the live entity by id and return
     * {@code null} when it is gone/removed; they must not mutate the world. The
     * default is {@code null} so fakes and callers without a live entity index
     * fail closed (the guard then treats the target as lost). This is a
     * package-private L2 seam, not an RPC/status contract.
     *
     * @param entityId entity id of the planned target
     * @param maxDistance eye-to-centre distance cap
     */
    default CombatTarget combatTargetById(int entityId, double maxDistance)
            throws ClientException {
        return null;
    }

    /** Finds a player by UUID in the current world, even outside the scan radius. */
    CombatTarget playerTarget(UUID uuid) throws ClientException;

    /** Finds a player by exact GameProfile name in the current world. */
    CombatTarget playerTargetByName(String name) throws ClientException;

    InventorySnapshot inventory() throws ClientException;

    void selectHotbar(int slot) throws ClientException;

    /** One normal InventoryMenu PICKUP click, used by the offhand shield plan. */
    void clickMenuSlot(int menuSlot) throws ClientException;

    boolean offhandShield() throws ClientException;

    /**
     * True while the offhand shield is in its use animation. This covers the
     * five-tick warmup too, unlike {@code isBlocking()}, which only becomes true
     * after the warmup has completed.
     */
    default boolean usingShield() {
        return false;
    }

    /**
     * True while the vanilla shield item is on the axe-disable cooldown. C2
     * uses this to suppress a raise that cannot block and to release a stale
     * use. The default false keeps fakes on the legacy behaviour.
     */
    default boolean shieldDisabled() {
        return false;
    }

    /**
     * Hotbar/main inventory slots whose {@code minecraft:potion} stack is
     * drinkable and whose every effect category is beneficial. C2 auto-potion
     * only ever uses a slot listed here; an empty set (the default) disables
     * automatic potion use, so unknown/modded or harmful contents are never
     * consumed.
     */
    default java.util.Set<Integer> beneficialPotionSlots() {
        return java.util.Set.of();
    }

    /** Current player motion in blocks/tick; used by the moving-shot solver. */
    record PlayerMotion(double x, double y, double z) {
        static final PlayerMotion ZERO = new PlayerMotion(0.0, 0.0, 0.0);
    }

    default PlayerMotion playerMotion() {
        return PlayerMotion.ZERO;
    }

    /**
     * Estimated ticks between the server's authoritative player position and
     * the client's current eye position. The server spawns arrows at its own
     * position, which lags a moving client; the solver uses this to shift the
     * origin backwards instead of adding a fixed pitch.
     */
    default int serverPositionLagTicks() {
        return 0;
    }

    /** True when the player's most recent damage source was an explosion. */
    default boolean lastDamageWasExplosion() {
        return false;
    }

    /** Holds/releases the vanilla use key so handleKeybinds does not cancel a shield use. */
    default void holdUseKey(boolean hold) {}

    /** True when the InventoryMenu cursor carries no stack. */
    default boolean cursorEmpty() {
        return true;
    }

    /**
     * Estimated ticks until a non-owned projectile's linear trajectory would
     * hit the player's inflated body box, or a negative value when no such
     * projectile is inside the bounded scan. Best-effort only: no gravity,
     * occlusion or damage prediction; implementations must stay bounded.
     */
    /**
     * Owner UUID of the projectile that caused the most recent player damage.
     * Vanilla's {@code lastHurtByPlayer} is not set for arrows/crossbow bolts
     * (the direct damage entity is the projectile), so auto-retaliation needs
     * this separate fact to identify a ranged attacker on the hit edge.
     */
    default UUID lastProjectileOwner() {
        return null;
    }

    default double projectileImpactTicks() {
        return -1.0;
    }

    /** Owner-aware form used by idle auto-defense; defaults to no owner. */
    default ProjectileThreat projectileThreat() {
        double ticks = projectileImpactTicks();
        return new ProjectileThreat(ticks, null);
    }

    /**
     * Bounded projectile scan for the C1a predictor: at most a small number of
     * live, non-owned projectiles inside {@code radius}, nearest first. The
     * default is empty so fakes and implementations without a live entity
     * index fail closed to "no prediction" instead of inventing velocities.
     */
    default List<ProjectileSnapshot> scanProjectiles(int radius) {
        return List.of();
    }

    /**
     * Local dodge space in the player's current facing frame. Implementations
     * fold deep water, cliffs and choke cells into the booleans; the default
     * is all-unsafe so a body without terrain knowledge falls back to shield.
     */
    default ProjectileDefense.EvadeSpace evadeSpace() {
        return ProjectileDefense.EvadeSpace.UNSAFE;
    }

    /** Requests a normal client-side respawn; no-op/fail closed by fakes. */
    default void respawn() throws ClientException {
        throw new ClientException(409, "player_not_ready", "Respawn is unavailable");
    }

    /** Combat movement overwrites the whole owned input, including sprint. */
    void applyInput(float forward, float left, boolean jump, boolean sprint);

    /** Relative offsets are measured from the player's eye. */
    void lookToward(double relativeX, double relativeY, double relativeZ);

    /** Same turn limit as lookToward but without cosmetic jitter. */
    default void lookTowardPrecise(double relativeX, double relativeY, double relativeZ) {
        lookToward(relativeX, relativeY, relativeZ);
    }

    /**
     * Shield/retaliation aim: rotate directly to the target so a frontal shield
     * can face a side/back archer before the next projectile tick. This is
     * deliberately separate from normal stepped look steering.
     */
    default void faceToward(double relativeX, double relativeY, double relativeZ) {
        lookToward(relativeX, relativeY, relativeZ);
    }

    /**
     * Best-effort display name for one remote player UUID. It is only used by
     * the auto-retaliate journal event; the default null keeps fakes and
     * non-player callers source-compatible.
     */
    default String playerName(UUID uuid) {
        return null;
    }

    /** Normal MultiPlayerGameMode.attack plus LocalPlayer.swing(MAIN_HAND). */
    void attack(CombatTarget target) throws ClientException;

    void useItem(Hand hand) throws ClientException;

    /**
     * One vanilla {@code MultiPlayerGameMode.useItem} call. The returned value
     * is one of {@link #USE_RESULT_SUCCESS}, {@link #USE_RESULT_PASS} or
     * {@link #USE_RESULT_FAIL}; it is only the client-side interaction result,
     * not a server acknowledgement.
     */
    default String useItemOnce(Hand hand) throws ClientException {
        useItem(hand);
        return USE_RESULT_SUCCESS;
    }

    /**
     * One vanilla {@code MultiPlayerGameMode.useItemOn} call when the current
     * crosshair has a block hit; null when there is no block target. Returning
     * null lets the controller fall back to {@link #useItemOnce(Hand)} exactly
     * like vanilla {@code Minecraft.startUseItem}; a PASS result also falls
     * through to {@code useItem}, while FAIL is terminal.
     */
    default String useItemOnTarget(Hand hand) throws ClientException {
        return null;
    }

    /** Client-side {@code InteractionResult.consumesAction()} success. */
    String USE_RESULT_SUCCESS = "success";

    /** Client-side non-consuming result; the explicit use reports not_usable. */
    String USE_RESULT_PASS = "pass";

    /** Client-side failed result; the explicit use reports not_usable. */
    String USE_RESULT_FAIL = "fail";

    void releaseUsingItem();

    /** Null when combat may continue, otherwise a stable contract stop reason. */
    String cancellationReason();

    /**
     * Owner-authorized, test-only command. Implementations must be client-thread
     * only and fail closed unless this is an integrated singleplayer server with
     * cheats enabled. The default refuses so fakes and future bodies never gain
     * command access accidentally.
     */
    default void testCommand(String command) throws ClientException {
        throw new ClientException(403, "test_commands_disabled", "Test commands are disabled");
    }

    /** Dimension id at the current tick, used to detect a world change. */
    String worldId();

    /** Block immediately ahead is lava/fire/cactus/powder snow. */
    default boolean hazardAhead() {
        return false;
    }

    /**
     * Block immediately behind the player is lava/fire/cactus/powder snow.
     * Combat retreats face the target, so a hazard check along the facing
     * direction is not enough to know whether backing off is safe.
     */
    default boolean hazardBehind() {
        return false;
    }

    /**
     * C3 local step-up fact: the foot-level block straight ahead blocks the
     * body, while the one-block-up landing/head cells and the player's own
     * headroom are clear, so a normal jump can step onto it. This is a body
     * probe only; the controller still decides whether the target makes the
     * step worth taking. Implementations that cannot prove the clearance must
     * return {@code false} (the default).
     */
    default boolean stepUpAhead() {
        return false;
    }
}
