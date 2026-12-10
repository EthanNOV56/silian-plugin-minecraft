package dev.silian.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Deterministic fake-world arena for combat diagnosis. It is deliberately
 * test-only: the controller runs unmodified against a {@link CombatBody} whose
 * player and mobs move every tick, so a starvation loop can be observed as a
 * tick sequence instead of inferred from aggregate benchmark counters.
 *
 * <p>Superflat assumptions: no terrain, no hazards, full line of sight. The
 * motion model is intentionally simple but monotone with vanilla facts:
 * player walk 0.216 blocks/tick (sprint 0.28), zombie chase 0.15, creeper
 * chase 0.12, skeleton holds 6..12 blocks and draws for 20 ticks. The player
 * jump uses vanilla first-tick velocity 0.42 and gravity 0.08 so
 * {@link CombatCrit} sees a real airborne/falling window.
 */
final class CombatArena {
    static final String ZOMBIE = "minecraft:zombie";
    static final String SKELETON = "minecraft:skeleton";
    static final String CREEPER = "minecraft:creeper";

    static final double PLAYER_EYE = 1.62;
    static final double PLAYER_WALK = 0.216;
    static final double PLAYER_SPRINT = 0.28;
    static final double PLAYER_ATTACK_REACH = 3.0;
    static final double MOB_MELEE_REACH = 2.6;
    static final double PLAYER_SHOT_SPEED = 2.5;

    enum Kind {
        ZOMBIE,
        SKELETON,
        CREEPER
    }

    record MobSpec(
            Kind kind,
            double x,
            double z,
            float health,
            float damage,
            int fuse,
            double width,
            double speed) {
        MobSpec(Kind kind, double x, double z, float health, float damage, int fuse, double width) {
            this(kind, x, z, health, damage, fuse, width, 0.12);
        }

        MobSpec(Kind kind, double x, double z, float health, float damage, int fuse) {
            this(kind, x, z, health, damage, fuse, 0.6, 0.12);
        }

        static MobSpec zombie(double x, double z) {
            return new MobSpec(Kind.ZOMBIE, x, z, 20.0F, 3.0F, 0);
        }

        static MobSpec zombie(double x, double z, float damage) {
            return new MobSpec(Kind.ZOMBIE, x, z, 20.0F, damage, 0);
        }

        /** Wide hitbox variant for both-side reach and empty-band scenarios. */
        static MobSpec wideZombie(double x, double z, double width) {
            return new MobSpec(Kind.ZOMBIE, x, z, 20.0F, 3.0F, 0, width);
        }

        static MobSpec skeleton(double x, double z) {
            return new MobSpec(Kind.SKELETON, x, z, 20.0F, 0.0F, 0);
        }

        static MobSpec creeper(double x, double z) {
            return new MobSpec(Kind.CREEPER, x, z, 20.0F, 0.0F, 0);
        }

        static MobSpec creeper(double x, double z, int fuse) {
            return new MobSpec(Kind.CREEPER, x, z, 20.0F, 0.0F, fuse);
        }

        /** A live-attribute creeper (vanilla movement speed is ~0.25). */
        static MobSpec creeper(double x, double z, int fuse, double speed) {
            return new MobSpec(Kind.CREEPER, x, z, 20.0F, 0.0F, fuse, 0.6, speed);
        }
    }

    record Run(
            String name,
            Path log,
            CombatStatus status,
            int attacks,
            int attacksReceived,
            int hitsTaken,
            int shieldTicks,
            int kills,
            int arrowsBlocked,
            double damageDealt,
            List<CombatController.TickFacts> facts,
            List<Snapshot> frames,
            List<String> attackItems,
            List<String> attackTargets,
            List<Boolean> attackBlockedByZombie,
            String lastAttackTargetType,
            double lastAttackTargetDistance,
            int rangedShots,
            int useItems,
            int mainHandUseItems,
            int selectedSlot,
            boolean usingItem,
            int simultaneousUses) {}

    record MobFrame(String type, int id, double relativeX, double relativeZ, double distance) {}

    record Snapshot(int tick, double x, double z, List<MobFrame> mobs) {}

    final class Mob {
        final int id;
        final Kind kind;
        final String type;
        double x;
        double z;
        double width;
        double speed;
        float health = 20.0F;
        final float damage;
        boolean alive = true;
        int corpseTicks;
        int hurtTime;
        int swingTicks;
        int attackCooldown;
        int xpTicks;
        boolean drawing;
        int drawTicks;
        int shotCooldown;
        int fuse;
        boolean lit;

        Mob(int id, MobSpec spec) {
            this.id = id;
            this.kind = spec.kind();
            this.type = switch (spec.kind()) {
                case ZOMBIE -> ZOMBIE;
                case SKELETON -> SKELETON;
                case CREEPER -> CREEPER;
            };
            this.x = spec.x();
            this.z = spec.z();
            this.width = spec.width() > 0.0 ? spec.width() : 0.6;
            this.speed = spec.speed() > 0.0 ? spec.speed() : 0.12;
            this.health = spec.health();
            this.damage = spec.damage();
            this.fuse = Math.max(0, spec.fuse());
            this.lit = this.fuse > 0;
        }

        double relativeX() {
            return x - CombatArena.this.x;
        }

        double relativeZ() {
            return z - CombatArena.this.z;
        }

        double horizontal() {
            return Math.hypot(relativeX(), relativeZ());
        }

        double centerY() {
            return switch (kind) {
                case ZOMBIE -> 0.975;
                case SKELETON -> 0.995;
                case CREEPER -> 0.85;
            };
        }

        double distance() {
            double dy = centerY() - (CombatArena.this.y + PLAYER_EYE);
            return Math.hypot(horizontal(), dy);
        }

        boolean creeper() {
            return kind == Kind.CREEPER;
        }
    }

    final List<Mob> mobs = new ArrayList<>();
    final List<CombatController.TickFacts> facts = new ArrayList<>();
    final List<Snapshot> frames = new ArrayList<>();
    final List<String> attackItems = new ArrayList<>();
    final List<String> attackTargets = new ArrayList<>();
    final List<Boolean> attackBlockedByZombie = new ArrayList<>();
    final List<String> log = new ArrayList<>();
    final AtomicLong clock = new AtomicLong();

    double x;
    double z;
    double y;
    double vy;
    boolean onGround = true;
    double fallDistance;
    float yaw;
    float pitch;
    float health = 20.0F;
    int hurtTime;
    float attackStrength = 1.0F;
    boolean usingItem;
    boolean lastDamageWasExplosion;
    String useItemId;
    int useTicks;
    boolean usingShield;
    int shieldUseTicks;
    boolean blocking;
    boolean dead;
    boolean shieldAvailable = true;
    /**
     * Model main-hand bow/crossbow use (use ticks advance and the controller
     * sees the real using-item state). Off by default because most legacy
     * diagnosis scenarios predate the bow and only assert movement/melee.
     */
    boolean modelRangedUse;
    InventorySnapshot loadoutInventory;
    String mainHandItem = "minecraft:wooden_sword";
    int food = 20;
    float saturation = 5.0F;
    String lastAttackItem;
    String lastAttackTargetType;
    double lastAttackTargetDistance;
    int selectedSlot;
    int useItems;
    int mainHandUseItems;
    int tickCount = 1;
    boolean sprinting;
    float inputForward;
    float inputLeft;
    boolean inputJump;
    boolean inputSprint;
    int attacks;
    int arrowsFired;
    int arrowsBlocked;
    int explosions;
    /** Ticks where a bow/crossbow and a shield use were both live. */
    int simultaneousUses;
    int nextEntityId = 10;
    Arrow arrow;
    String controllerState = CombatStatus.STARTING;

    private final Body body = new Body();

    record Arrow(double impactTicks, double fromX, double fromZ) {}

    final class Body implements CombatBody {
        @Override
        public PlayerState playerState() {
            return new PlayerState(
                    CombatFixtures.PLAYER_UUID,
                    health,
                    x,
                    y,
                    z,
                    yaw,
                    pitch,
                    onGround,
                    sprinting,
                    false,
                    false,
                    false,
                    fallDistance,
                    false,
                    false,
                    blocking,
                    dead,
                    false,
                    false,
                    attackStrength,
                    mainHandItem,
                    tickCount,
                    hurtTime,
                    null,
                    0,
                    "Player",
                    selectedSlot,
                    usingItem,
                    useItemId,
                    useTicks,
                    shieldAvailable ? "minecraft:shield" : null,
                    food,
                    saturation,
                    false);
        }

        @Override
        public List<CombatTarget> scanTargets(int radius, Set<UUID> allowlist) {
            List<CombatTarget> result = new ArrayList<>();
            for (Mob mob : mobs) {
                if (mob.corpseTicks > 0 || !mob.alive) {
                    continue;
                }
                result.add(targetOf(mob));
            }
            result.sort((left, right) -> Double.compare(left.distance(), right.distance()));
            return List.copyOf(result);
        }

        @Override
        public CombatTarget playerTarget(UUID uuid) {
            return null;
        }

        @Override
        public CombatTarget playerTargetByName(String name) {
            return null;
        }

        @Override
        public boolean lastDamageWasExplosion() {
            return lastDamageWasExplosion;
        }

        public InventorySnapshot inventory() {
            if (loadoutInventory != null) {
                return loadoutInventory;
            }
            return CombatFixtures.inventory(
                    0,
                    Map.of(0, "minecraft:wooden_sword", 1, "minecraft:shield"),
                    "minecraft:shield");
        }

        @Override
        public void selectHotbar(int slot) {
            selectedSlot = slot;
            if (loadoutInventory != null) {
                InventorySlot selected = loadoutInventory.slot(slot);
                mainHandItem = selected == null || selected.isEmpty()
                        ? "minecraft:air"
                        : selected.id();
            } else if (slot == 0) {
                mainHandItem = "minecraft:wooden_sword";
            }
        }

        @Override
        public void clickMenuSlot(int menuSlot) {
            // The offhand already holds the shield; the plan never clicks.
        }

        @Override
        public boolean offhandShield() {
            return shieldAvailable;
        }

        @Override
        public boolean usingShield() {
            return usingShield;
        }

        @Override
        public void holdUseKey(boolean hold) {
            // The use animation is driven by useItem/releaseUsingItem.
        }

        @Override
        public boolean cursorEmpty() {
            return true;
        }

        @Override
        public double projectileImpactTicks() {
            return arrow == null ? -1.0 : arrow.impactTicks();
        }

        @Override
        public void applyInput(float forward, float left, boolean jump, boolean sprint) {
            inputForward = forward;
            inputLeft = left;
            inputJump = jump;
            inputSprint = sprint;
        }

        @Override
        public void lookToward(double relativeX, double relativeY, double relativeZ) {
            CombatAim.Look look = CombatAim.step(
                    yaw, pitch, relativeX, relativeY, relativeZ, tickCount);
            yaw = look.yaw();
            pitch = look.pitch();
        }

        @Override
        public void lookTowardPrecise(double relativeX, double relativeY, double relativeZ) {
            CombatAim.Look look = CombatAim.stepExact(yaw, pitch, relativeX, relativeY, relativeZ);
            yaw = look.yaw();
            pitch = look.pitch();
        }

        @Override
        public void faceToward(double relativeX, double relativeY, double relativeZ) {
            yaw = (float) PlayerAim.wrapDegrees(
                    PlayerAim.yawTo(0.0, 0.0, 0.0, relativeX, relativeY, relativeZ));
            pitch = (float) PlayerAim.pitchTo(
                    0.0, 0.0, 0.0, relativeX, relativeY, relativeZ);
        }

        @Override
        public void attack(CombatTarget target) throws ClientException {
            Mob mob = find(target.entityId());
            if (mob == null || !mob.alive) {
                throw new ClientException(409, "target_lost", "the target vanished");
            }
            boolean crit = !onGround && fallDistance > 0.0;
            Mob skeleton = null;
            for (Mob candidate : mobs) {
                if (candidate.kind == Kind.SKELETON && candidate.alive) {
                    skeleton = candidate;
                    break;
                }
            }
            attackBlockedByZombie.add(
                    skeleton != null && blockedByOtherMob(skeleton));
            float damage = crit ? 6.0F : 4.0F;
            mob.health = Math.max(0.0F, mob.health - damage);
            mob.hurtTime = 10;
            double knockback = inputSprint ? 1.0 : 0.45;
            double length = Math.max(1.0E-6, mob.horizontal());
            mob.x += mob.relativeX() / length * knockback;
            mob.z += mob.relativeZ() / length * knockback;
            attacks++;
            lastAttackItem = mainHandItem;
            lastAttackTargetType = target.type();
            attackTargets.add(target.type());
            lastAttackTargetDistance = target.distance();
            attackItems.add(mainHandItem);
            attackStrength = 0.0F;
            if (mob.health <= 0.0F) {
                mob.alive = false;
                mob.corpseTicks = 2;
            }
        }

        @Override
        public void useItem(Hand hand) {
            useItems++;
            if (hand == Hand.MAIN_HAND) {
                mainHandUseItems++;
                if (usingShield) {
                    simultaneousUses++;
                }
            }
            if (hand == Hand.OFF_HAND) {
                if (usingItem
                        && useItemId != null
                        && !"minecraft:shield".equals(useItemId)) {
                    simultaneousUses++;
                }
                if (!usingShield) {
                    usingShield = true;
                    shieldUseTicks = 0;
                }
                usingItem = true;
                useItemId = "minecraft:shield";
                useTicks = 0;
            } else if (modelRangedUse) {
                usingItem = true;
                useItemId = mainHandItem;
                useTicks = 0;
            }
        }

        @Override
        public void releaseUsingItem() {
            usingShield = false;
            usingItem = false;
            useItemId = null;
            useTicks = 0;
            shieldUseTicks = 0;
            blocking = false;
        }

        @Override
        public String cancellationReason() {
            return null;
        }

        @Override
        public String worldId() {
            return "arena:superflat";
        }
    }

    private Mob find(int id) {
        for (Mob mob : mobs) {
            if (mob.id == id) {
                return mob;
            }
        }
        return null;
    }

    private CombatTarget targetOf(Mob mob) {
        double relativeY = mob.centerY() - (y + PLAYER_EYE);
        double distance = mob.distance();
        boolean creeperSwelling = mob.creeper() && mob.lit;
        float swell = creeperSwelling ? Math.min(1.0F, mob.fuse / 30.0F) : 0.0F;
        int fuseTicks = creeperSwelling ? Math.max(0, 30 - mob.fuse) : -1;
        return new CombatTarget(
                mob.id,
                mob.type,
                UUID.nameUUIDFromBytes(("arena-mob-" + mob.id).getBytes(StandardCharsets.UTF_8)),
                mob.relativeX(),
                relativeY,
                mob.relativeZ(),
                distance,
                mob.health,
                mob.alive,
                distance <= PLAYER_ATTACK_REACH,
                true,
                false,
                true,
                mob.creeper(),
                false,
                mob.swingTicks > 0,
                false,
                creeperSwelling,
                false,
                false,
                mob.drawing,
                mob.drawTicks,
                mob.kind == Kind.SKELETON,
                swell,
                fuseTicks,
                false,
                switch (mob.kind) {
                    case ZOMBIE -> 0.23;
                    case SKELETON, CREEPER -> 0.25;
                },
                0.0,
                0.0,
                0.0,
                mob.kind == Kind.SKELETON,
                false,
                mob.width,
                switch (mob.kind) {
                    case ZOMBIE -> 1.95;
                    case SKELETON -> 1.99;
                    case CREEPER -> 1.7;
                });
    }

    /** Applies one world tick after the controller has written its input. */
    void worldTick() {
        tickCount++;
        clock.addAndGet(50L);
        if (usingShield && usingItem && !"minecraft:shield".equals(useItemId)) {
            simultaneousUses++;
        }
        movePlayer();
        tickMobs();
        tickArrow();
        for (Mob mob : mobs) {
            if (mob.corpseTicks > 0) {
                mob.corpseTicks--;
            }
        }
        record();
    }

    private void movePlayer() {
        attackStrength = Math.min(1.0F, attackStrength + 0.0833F);
        if (hurtTime > 0) {
            hurtTime--;
        }
        if (usingShield) {
            shieldUseTicks++;
            usingItem = true;
            useTicks++;
            if (shieldUseTicks >= 5) {
                blocking = true;
            }
        } else {
            blocking = false;
            if (usingItem && modelRangedUse) {
                useTicks++;
            }
        }
        double forward = inputForward;
        double left = inputLeft;
        double magnitude = Math.hypot(forward, left);
        if (magnitude > 1.0) {
            forward /= magnitude;
            left /= magnitude;
        }
        boolean sprint = inputSprint && forward > 0.0;
        double speed = sprint ? PLAYER_SPRINT : PLAYER_WALK;
        double dx = -Math.sin(Math.toRadians(yaw)) * forward
                - Math.cos(Math.toRadians(yaw)) * left;
        double dz = Math.cos(Math.toRadians(yaw)) * forward
                - Math.sin(Math.toRadians(yaw)) * left;
        x += dx * speed;
        z += dz * speed;
        sprinting = sprint;
        if (inputJump && onGround) {
            onGround = false;
            vy = 0.42;
            fallDistance = 0.0;
        }
        if (!onGround) {
            y += vy;
            vy = (vy - 0.08) * 0.98;
            if (vy < 0.0) {
                fallDistance -= vy;
            }
            if (y <= 0.0) {
                y = 0.0;
                vy = 0.0;
                onGround = true;
                fallDistance = 0.0;
            }
        }
    }

    private void tickMobs() {
        for (Mob mob : mobs) {
            if (!mob.alive) {
                continue;
            }
            if (mob.hurtTime > 0) {
                mob.hurtTime--;
            }
            if (mob.swingTicks > 0) {
                mob.swingTicks--;
            }
            if (mob.attackCooldown > 0) {
                mob.attackCooldown--;
            }
            switch (mob.kind) {
                case ZOMBIE -> zombieTick(mob);
                case SKELETON -> skeletonTick(mob);
                case CREEPER -> creeperTick(mob);
            }
        }
    }

    private void zombieTick(Mob mob) {
        double distance = mob.horizontal();
        if (distance > MOB_MELEE_REACH - 0.2) {
            moveTowardPlayer(mob, 0.15);
        }
        if (mob.horizontal() <= MOB_MELEE_REACH && mob.attackCooldown <= 0) {
            mob.swingTicks = 6;
            mob.attackCooldown = 20;
            hurtPlayer(mob.damage, bearingTo(mob));
        }
    }

    private void skeletonTick(Mob mob) {
        double distance = mob.horizontal();
        if (distance < 6.0) {
            moveAwayFromPlayer(mob, 0.12);
        } else if (distance > 12.0) {
            moveTowardPlayer(mob, 0.12);
        }
        if (mob.shotCooldown > 0) {
            mob.shotCooldown--;
        }
        if (mob.drawing) {
            mob.drawTicks++;
            if (mob.drawTicks >= 20) {
                mob.drawing = false;
                mob.drawTicks = 0;
                mob.shotCooldown = 20;
                if (arrow == null) {
                    arrow = new Arrow(distance / PLAYER_SHOT_SPEED, mob.x, mob.z);
                    arrowsFired++;
                }
            }
        } else if (mob.shotCooldown <= 0) {
            mob.drawing = true;
            mob.drawTicks = 0;
        }
    }

    private void creeperTick(Mob mob) {
        double distance = mob.horizontal();
        if (distance > 2.8) {
            moveTowardPlayer(mob, mob.speed);
        }
        // Vanilla swell direction: grows inside three blocks, holds between
        // three and seven, decays beyond seven. The fuse can therefore be
        // cancelled by a real retreat, which is the escape the controller
        // expects; a creeper that follows at 3..7 keeps its fuse ticking.
        if (distance <= 3.0) {
            mob.fuse++;
        } else if (distance > 7.0 && mob.fuse > 0) {
            mob.fuse--;
        }
        mob.lit = mob.fuse > 0;
        if (mob.fuse >= 30) {
            explode(mob);
        }
    }

    private void explode(Mob mob) {
        explosions++;
        mob.alive = false;
        mob.corpseTicks = 0;
        // Vanilla explosion damage reaches beyond the block-break radius. Model
        // a slightly larger damage volume so the live case (damage at ~3.8) is
        // reproducible; the old geometric telemetry only considered <=3.75.
        if (mob.horizontal() <= CombatCreeperPolicy.NORMAL_BLAST_RADIUS + 1.0) {
            hurtPlayerExplosion(12.0F);
        }
    }

    private void hurtPlayerExplosion(float damage) {
        lastDamageWasExplosion = true;
        hurtTime = 10;
        health = Math.max(0.0F, health - damage);
        dead = health <= 0.0F;
    }

    private void tickArrow() {
        if (arrow == null) {
            return;
        }
        arrow = new Arrow(arrow.impactTicks() - 1.0, arrow.fromX(), arrow.fromZ());
        if (arrow.impactTicks() > 0.0) {
            return;
        }
        arrow = null;
        Mob shooter = null;
        for (Mob mob : mobs) {
            if (mob.kind == Kind.SKELETON && mob.alive) {
                shooter = mob;
                break;
            }
        }
        if (shooter != null && blockedByOtherMob(shooter)) {
            // A zombie body between the skeleton and the player intercepts the
            // arrow. Test-only model of the vanilla projectile ray; the real
            // server still owns the actual hit.
            arrowsBlocked++;
            return;
        }
        double bearing = shooter == null ? 0.0 : bearingTo(shooter);
        hurtPlayer(4.0F, bearing);
    }

    private void hurtPlayer(float damage, double bearing) {
        boolean covered = blocking && Math.abs(PlayerAim.wrapDegrees(bearing)) <= 90.0;
        lastDamageWasExplosion = false;
        hurtTime = 10;
        if (!covered) {
            health = Math.max(0.0F, health - damage);
            dead = health <= 0.0F;
        }
    }

    private void moveTowardPlayer(Mob mob, double speed) {
        double length = Math.max(1.0E-6, mob.horizontal());
        mob.x -= mob.relativeX() / length * speed;
        mob.z -= mob.relativeZ() / length * speed;
    }

    private void moveAwayFromPlayer(Mob mob, double speed) {
        double length = Math.max(1.0E-6, mob.horizontal());
        mob.x += mob.relativeX() / length * speed;
        mob.z += mob.relativeZ() / length * speed;
    }

    private double bearingTo(Mob mob) {
        return CombatAim.bearingDegrees(yaw, mob.relativeX(), mob.relativeZ());
    }

    /** True when another living mob is close to the shooter->player segment. */
    private boolean blockedByOtherMob(Mob shooter) {
        double sx = shooter.relativeX();
        double sz = shooter.relativeZ();
        double lengthSquared = sx * sx + sz * sz;
        if (lengthSquared < 1.0E-9) {
            return false;
        }
        for (Mob mob : mobs) {
            if (mob == shooter || !mob.alive || mob.kind == Kind.SKELETON) {
                continue;
            }
            double t = (mob.relativeX() * sx + mob.relativeZ() * sz) / lengthSquared;
            if (t <= 0.0 || t >= 0.95) {
                continue;
            }
            double closestX = sx * t;
            double closestZ = sz * t;
            if (Math.hypot(mob.relativeX() - closestX, mob.relativeZ() - closestZ) <= 0.9) {
                return true;
            }
        }
        return false;
    }

    private void record() {
        CombatController.TickFacts tick = facts.isEmpty() ? null : facts.get(facts.size() - 1);
        StringBuilder line = new StringBuilder();
        line.append(String.format(
                Locale.ROOT,
                "t=%03d state=%s pos=(%.2f,%.2f) yaw=%.0f hp=%.1f food=%d slot=%d hand=%s "
                        + "atk=%d shield=%s/%s",
                tickCount,
                controllerState,
                x,
                z,
                yaw,
                health,
                food,
                selectedSlot,
                mainHandItem,
                attacks,
                blocking ? "BLOCK" : (usingShield ? "use" : "-"),
                shieldAvailable ? "ready" : "none"));
        for (Mob mob : mobs) {
            if (!mob.alive) {
                continue;
            }
            line.append(String.format(
                    Locale.ROOT,
                    " | %s#%d d=(%.2f,%.2f) %.2f hp=%.0f%s",
                    mob.type.substring("minecraft:".length()),
                    mob.id,
                    mob.relativeX(),
                    mob.relativeZ(),
                    mob.distance(),
                    mob.health,
                    mob.swingTicks > 0 ? " swing" : ""));
        }
        if (tick != null) {
            line.append(String.format(
                    Locale.ROOT,
                    " | ctl: d=%.2f reach=%s charged=%s aim=%s win=%s attack=%s jump=%s "
                            + "switched=%s block=%s using=%s shieldReady=%s otherCreeperDanger=%s",
                    tick.distance(),
                    tick.inReach(),
                    tick.charged(),
                    tick.aimReady(),
                    tick.attackWindow(),
                    tick.canAttack(),
                    tick.jumpRequested(),
                    tick.switchedWeapon(),
                    tick.blocking(),
                    tick.usingShield(),
                    tick.shieldReady(),
                    tick.otherCreeperDanger()));
            line.append(String.format(
                    Locale.ROOT,
                    " | form: fwd=%.2f left=%.2f back=%s kite=%s blocked=%s desired=(%.2f,%.2f)",
                    tick.formation().forward(),
                    tick.formation().left(),
                    tick.formation().backOff(),
                    tick.formation().kite(),
                    tick.formation().blocked(),
                    tick.formation().desiredX(),
                    tick.formation().desiredZ()));
            line.append(String.format(
                    Locale.ROOT,
                    " | move: fwd=%.2f left=%.2f jump=%s sprint=%s",
                    tick.movement().forward(),
                    tick.movement().left(),
                    tick.movement().jump(),
                    tick.movement().sprint()));
            line.append(String.format(
                    Locale.ROOT,
                    " | pos: strafe=%d backOff=%s creeper=%s line=%s mode=%s legal=%s "
                            + "angle=%.0f target=%s",
                    tick.positioning().strafeDirection(),
                    tick.positioning().backOff(),
                    tick.creeper().action(),
                    tick.lineOrder(),
                    tick.formationDecision().mode(),
                    tick.formationDecision().legal(),
                    tick.formationDecision().angleDegrees(),
                    tick.targetType()));
        }
        log.add(line.toString());
    }

    /**
     * Runs one scenario to completion (terminal status) or {@code maxTicks}.
     * The per-tick log is written under {@code build/combat-diagnosis/} so the
     * evidence survives a green test run.
     */
    static Run run(String name, CombatSpec spec, List<MobSpec> mobs, int maxTicks) {
        return run(name, spec, mobs, maxTicks, 20.0F, null);
    }

    static Run run(
            String name, CombatSpec spec, List<MobSpec> mobs, int maxTicks, float initialHealth) {
        return run(name, spec, mobs, maxTicks, initialHealth, null);
    }

    static Run run(
            String name,
            CombatSpec spec,
            List<MobSpec> mobs,
            int maxTicks,
            float initialHealth,
            InventorySnapshot inventory) {
        return run(name, spec, mobs, maxTicks, initialHealth, inventory, false, false);
    }

    /**
     * Run with main-hand bow/crossbow use modeled: {@code useItem(MAIN_HAND)}
     * starts a real using-item state and use ticks advance each world tick, so
     * a draw can reach the controller's release edge.
     */
    static Run runWithRangedUse(
            String name,
            CombatSpec spec,
            List<MobSpec> mobs,
            int maxTicks,
            float initialHealth,
            InventorySnapshot inventory) {
        return run(name, spec, mobs, maxTicks, initialHealth, inventory, false, true);
    }

    static Run run(
            String name,
            CombatSpec spec,
            List<MobSpec> mobs,
            int maxTicks,
            float initialHealth,
            InventorySnapshot inventory,
            boolean initialBlocking) {
        return run(
                name,
                spec,
                mobs,
                maxTicks,
                initialHealth,
                inventory,
                initialBlocking,
                false);
    }

    private static Run run(
            String name,
            CombatSpec spec,
            List<MobSpec> mobs,
            int maxTicks,
            float initialHealth,
            InventorySnapshot inventory,
            boolean initialBlocking,
            boolean modelRangedUse) {
        CombatArena arena = new CombatArena();
        arena.health = initialHealth;
        arena.loadoutInventory = inventory;
        arena.blocking = initialBlocking;
        arena.usingItem = initialBlocking;
        arena.useItemId = initialBlocking ? "minecraft:shield" : null;
        arena.modelRangedUse = modelRangedUse;
        for (MobSpec mob : mobs) {
            arena.mobs.add(arena.new Mob(arena.nextEntityId++, mob));
        }
        CombatController controller = new CombatController(arena.body, arena.clock::get);
        try {
            controller.start(spec, new CombatConfig(true, List.of(), true));
        } catch (ClientException exception) {
            throw new IllegalStateException("arena start failed", exception);
        }
        for (int tick = 0; tick < maxTicks; tick++) {
            controller.onClientTick();
            arena.controllerState = controller.status().state();
            if (CombatStatus.FIGHTING.equals(arena.controllerState)
                    && controller.tickFacts() != null) {
                arena.facts.add(controller.tickFacts());
            }
            arena.worldTick();
            arena.frames.add(arena.snapshot());
            if (!controller.isActive()) {
                break;
            }
        }
        CombatStatus status = controller.status();
        Path logPath = writeLog(name, arena);
        return new Run(
                name,
                logPath,
                status,
                arena.attacks,
                status.stats().attacksReceived(),
                status.stats().hitsTaken(),
                status.stats().shieldTicks(),
                status.kills(),
                arena.arrowsBlocked,
                status.stats().damageDealt(),
                List.copyOf(arena.facts),
                List.copyOf(arena.frames),
                List.copyOf(arena.attackItems),
                List.copyOf(arena.attackTargets),
                List.copyOf(arena.attackBlockedByZombie),
                arena.lastAttackTargetType,
                arena.lastAttackTargetDistance,
                status.stats().rangedShots(),
                arena.useItems,
                arena.mainHandUseItems,
                arena.selectedSlot,
                arena.usingItem,
                arena.simultaneousUses);
    }

    private Snapshot snapshot() {
        List<MobFrame> positions = new ArrayList<>();
        for (Mob mob : mobs) {
            if (!mob.alive) {
                continue;
            }
            positions.add(new MobFrame(
                    mob.type, mob.id, mob.relativeX(), mob.relativeZ(), mob.distance()));
        }
        return new Snapshot(tickCount, x, z, List.copyOf(positions));
    }

    private static Path writeLog(String name, CombatArena arena) {
        Path directory = Path.of("build", "combat-diagnosis");
        Path file = directory.resolve(name + ".log");
        try {
            Files.createDirectories(directory);
            Files.write(file, arena.log, StandardCharsets.UTF_8);
        } catch (IOException exception) {
            throw new IllegalStateException("could not write diagnosis log", exception);
        }
        return file;
    }

    /** Compacts a run into one evidence line for the test report. */
    static String summary(Run run) {
        int attackTicks = 0;
        int windowTicks = 0;
        int jumpRequestedTicks = 0;
        int formationTicks = 0;
        int formationAwayTicks = 0;
        for (CombatController.TickFacts fact : run.facts()) {
            if (fact.canAttack()) {
                attackTicks++;
            }
            if (fact.attackWindow()) {
                windowTicks++;
            }
            if (fact.jumpRequested() && !fact.movement().jump()) {
                jumpRequestedTicks++;
            }
            if (fact.formation() != CombatFormation.Output.NONE) {
                formationTicks++;
                if (fact.formation().forward() < 0.0F) {
                    formationAwayTicks++;
                }
            }
        }
        return String.format(
                Locale.ROOT,
                "%s: ticks=%d state=%s stop=%s attacks=%d canAttackTicks=%d windowTicks=%d "
                        + "jumpDropped=%d formationTicks=%d formationAway=%d hitsTaken=%d "
                        + "kills=%d arrowsBlocked=%d damageDealt=%.1f shieldTicks=%d",
                run.name(),
                run.facts().size(),
                run.status().state(),
                run.status().stopReason(),
                run.attacks(),
                attackTicks,
                windowTicks,
                jumpRequestedTicks,
                formationTicks,
                formationAwayTicks,
                run.hitsTaken(),
                run.kills(),
                run.arrowsBlocked(),
                run.damageDealt(),
                run.shieldTicks());
    }
}
