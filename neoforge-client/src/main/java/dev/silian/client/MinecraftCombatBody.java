package dev.silian.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.AreaEffectCloud;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * Minecraft-backed {@link CombatBody}. All methods are client-thread only.
 * The entity scan is bounded (radius, 64 targets) and deliberately excludes
 * spectators; a dead player is still returned as a snapshot so a duel can
 * distinguish {@code opponent_dead} from {@code opponent_lost}.
 */
final class MinecraftCombatBody implements CombatBody {
    static final int MAX_SCAN_TARGETS = 64;
    static final double ATTACK_REACH_CAP = 3.0;
    static final double PROJECTILE_SCAN_RANGE = 32.0;
    static final double PROJECTILE_HITBOX_INFLATE = 0.3;
    static final double MIN_PROJECTILE_SPEED = 1.0E-4;
    static final double AIM_DOT_THRESHOLD = 0.95;
    /** Hard cap for the C1a projectile fact list. */
    static final int MAX_PROJECTILES = 16;

    private final Minecraft minecraft;
    private final MinecraftInventoryBody inventoryBody;
    private boolean syntheticUseKey;

    MinecraftCombatBody(Minecraft minecraft) {
        this.minecraft = minecraft;
        this.inventoryBody = new MinecraftInventoryBody(minecraft);
    }

    @Override
    public PlayerState playerState() throws ClientException {
        LocalPlayer player = requirePlayer();
        var lastHurtBy = player.getLastHurtByMob();
        String lastHurtByPlayerUuid =
                lastHurtBy instanceof Player attacker ? attacker.getUUID().toString() : null;
        return new PlayerState(
                player.getUUID(),
                player.getHealth(),
                player.getX(),
                player.getY(),
                player.getZ(),
                player.getYRot(),
                player.getXRot(),
                player.onGround(),
                player.isSprinting(),
                player.isInWater(),
                player.isInLava(),
                player.onClimbable(),
                player.fallDistance,
                player.isPassenger(),
                player.hasEffect(MobEffects.BLINDNESS),
                player.isBlocking(),
                player.isDeadOrDying(),
                player.isCreative(),
                player.isSpectator(),
                player.getAttackStrengthScale(0.5F),
                mainHandItem(player),
                player.tickCount,
                player.hurtTime,
                lastHurtByPlayerUuid,
                player.getLastHurtByMobTimestamp(),
                player.getGameProfile().getName(),
                player.getInventory().selected,
                player.isUsingItem(),
                itemId(player.getUseItem()),
                player.getTicksUsingItem(),
                itemId(player.getOffhandItem()),
                player.getFoodData().getFoodLevel(),
                player.getFoodData().getSaturationLevel(),
                isPlayerDamageSource(player.getLastDamageSource()),
                isPlayerProjectileDamageSource(player.getLastDamageSource()));
    }

    @Override
    public double eyeHeight() {
        LocalPlayer player = minecraft.player;
        return player == null ? CombatBody.DEFAULT_EYE_HEIGHT : player.getEyeHeight();
    }

    @Override
    public PlayerMotion playerMotion() {
        try {
            LocalPlayer player = requirePlayer();
            Vec3 movement = player.getDeltaMovement();
            return new PlayerMotion(movement.x, movement.y, movement.z);
        } catch (Throwable ignored) {
            return PlayerMotion.ZERO;
        }
    }

    @Override
    public int serverPositionLagTicks() {
        try {
            LocalPlayer player = requirePlayer();
            if (minecraft.getConnection() == null) {
                return 0;
            }
            var info = minecraft.getConnection().getPlayerInfo(player.getUUID());
            if (info == null) {
                return 0;
            }
            // One-way latency in ticks (50ms/tick); the server position is
            // approximately RTT/2 behind. Clamp to a bounded prediction.
            long oneWayTicks = Math.round(Math.max(0, info.getLatency()) / 100.0);
            return (int) Math.max(0, Math.min(3, oneWayTicks));
        } catch (Throwable ignored) {
            return 0;
        }
    }

    @Override
    public UUID lastProjectileOwner() {
        LocalPlayer player = minecraft.player;
        if (player == null) {
            return null;
        }
        DamageSource source = player.getLastDamageSource();
        if (source == null) {
            return null;
        }
        Entity direct = source.getDirectEntity();
        if (!(direct instanceof Projectile projectile)) {
            return null;
        }
        Entity owner = projectile.getOwner();
        return owner == null ? null : owner.getUUID();
    }

    @Override
    public boolean lastDamageWasExplosion() {
        try {
            LocalPlayer player = requirePlayer();
            var source = player.getLastDamageSource();
            return source != null
                    && (source.is(net.minecraft.world.damagesource.DamageTypes.EXPLOSION)
                            || source.is(net.minecraft.world.damagesource.DamageTypes.PLAYER_EXPLOSION));
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public List<CombatTarget> scanTargets(int radius, Set<UUID> allowlist) throws ClientException {
        LocalPlayer player = requirePlayer();
        if (minecraft.level == null) {
            throw new ClientException(409, "player_not_ready", "The world is not loaded");
        }
        Vec3 eye = player.getEyePosition();
        AABB area = player.getBoundingBox().inflate(Math.max(1, radius));
        Set<UUID> allowed = allowlist == null ? Set.of() : allowlist;
        // Dead-but-not-removed LivingEntities are deliberately included so the
        // controller can see the corpse on the next scan and register a kill.
        // Filtering by isAlive() here made short-lived corpses disappear before
        // scanLocked could observe them (one-hit cow benchmark lost kills).
        // The actual target planner still rejects !alive targets, and the loop
        // below skips removed entities, the local player and spectators.
        List<Entity> entities = minecraft.level.getEntities(
                player, area, entity -> entity instanceof LivingEntity);
        List<CombatTarget> targets = new ArrayList<>(entities.size());
        for (Entity entity : entities) {
            if (entity == null || entity == player || entity.isRemoved() || entity.isSpectator()) {
                continue;
            }
            CombatTarget target = targetOf(entity, eye, allowed, radius);
            if (target != null) {
                targets.add(target);
            }
        }
        targets.sort(Comparator.comparingDouble(CombatTarget::distance)
                .thenComparingInt(CombatTarget::entityId));
        if (targets.size() > MAX_SCAN_TARGETS) {
            return List.copyOf(targets.subList(0, MAX_SCAN_TARGETS));
        }
        return List.copyOf(targets);
    }

    /**
     * Player-only scan for idle auto-defense. {@code level.players()} is a
     * small tracked-player list, so this avoids the 64-radius all-LivingEntity
     * scan and the per-entity LOS raycasts that only get filtered to players
     * afterwards. Line of sight and reach are still real live facts.
     */
    @Override
    public List<CombatTarget> scanPlayers(int radius) throws ClientException {
        LocalPlayer player = requirePlayer();
        if (minecraft.level == null) {
            throw new ClientException(409, "player_not_ready", "The world is not loaded");
        }
        Vec3 eye = player.getEyePosition();
        List<CombatTarget> targets = new ArrayList<>();
        for (AbstractClientPlayer other : minecraft.level.players()) {
            if (other == null || other == player || other.isRemoved() || other.isSpectator()) {
                continue;
            }
            CombatTarget target = targetOf(other, eye, Set.of(), radius);
            if (target != null) {
                targets.add(target);
            }
        }
        targets.sort(Comparator.comparingDouble(CombatTarget::distance)
                .thenComparingInt(CombatTarget::entityId));
        return List.copyOf(targets);
    }

    /**
     * Fresh targeted lookup for the M3c attack guard. This deliberately reads
     * the live entity by id instead of reusing the bounded scan snapshot; no
     * NBT/container data is read and no world state is mutated. Dead entities
     * are returned as snapshots so the guard can report {@code target_dead};
     * removed/unloaded entities return {@code null}.
     */
    @Override
    public CombatTarget combatTargetById(int entityId, double maxDistance)
            throws ClientException {
        LocalPlayer player = requirePlayer();
        if (minecraft.level == null || entityId <= 0) {
            return null;
        }
        Entity entity = minecraft.level.getEntity(entityId);
        if (entity == null || entity == player || entity.isRemoved() || entity.isSpectator()) {
            return null;
        }
        return targetOf(
                entity,
                player.getEyePosition(),
                Set.of(),
                Math.max(0.0, maxDistance));
    }

    @Override
    public CombatTarget playerTarget(UUID uuid) throws ClientException {
        LocalPlayer player = requirePlayer();
        if (minecraft.level == null || uuid == null) {
            return null;
        }
        Vec3 eye = player.getEyePosition();
        for (var candidate : minecraft.level.players()) {
            if (candidate == null || candidate == player || !uuid.equals(candidate.getUUID())) {
                continue;
            }
            if (candidate.isRemoved()) {
                return null;
            }
            return targetOf(candidate, eye, Set.of(uuid), Double.POSITIVE_INFINITY);
        }
        return null;
    }

    @Override
    public String playerName(UUID uuid) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || uuid == null) {
            return null;
        }
        var remote = minecraft.level.getPlayerByUUID(uuid);
        return remote == null ? null : remote.getGameProfile().getName();
    }

    @Override
    public CombatTarget playerTargetByName(String name) throws ClientException {
        LocalPlayer player = requirePlayer();
        if (minecraft.level == null || name == null) {
            return null;
        }
        Vec3 eye = player.getEyePosition();
        for (var candidate : minecraft.level.players()) {
            if (candidate == null
                    || candidate == player
                    || candidate.isRemoved()
                    || !name.equalsIgnoreCase(candidate.getGameProfile().getName())) {
                continue;
            }
            return targetOf(candidate, eye, Set.of(candidate.getUUID()), Double.POSITIVE_INFINITY);
        }
        return null;
    }

    private CombatTarget targetOf(Entity entity, Vec3 eye, Set<UUID> allowlist, double maxDistance) {
        AABB box = entity.getBoundingBox();
        Vec3 centre = box.getCenter();
        double distance = eye.distanceTo(centre);
        if (distance > maxDistance + 0.01) {
            return null;
        }
        Vec3 relative = centre.subtract(eye);
        boolean playerEntity = entity instanceof Player;
        // PvE "monster" means vanilla hostile (Enemy), which also covers the
        // explicitly allowed slime/magma cube/hoglin families that do not extend
        // the Monster class.
        boolean monster = entity instanceof Enemy;
        Creeper creeperEntity = entity instanceof Creeper creeperCandidate ? creeperCandidate : null;
        boolean creeper = creeperEntity != null;
        float creeperSwell = creeperEntity == null ? 0.0F : creeperEntity.getSwelling(0.0F);
        boolean creeperSwelling = creeperEntity != null && creeperEntity.getSwellDir() > 0;
        int creeperFuseTicks = creeperFuseTicks(creeperSwelling, creeperSwell);
        boolean creeperPowered = creeperEntity != null && creeperEntity.isPowered();
        UUID uuid = entity.getUUID();
        float health = entity instanceof LivingEntity living ? living.getHealth() : 0.0F;
        boolean alive = entity.isAlive();
        LivingEntity rangedEntity = entity instanceof LivingEntity living ? living : null;
        boolean drawingRanged = rangedEntity != null && isDrawingRanged(rangedEntity);
        int rangedDrawTicks = drawingRanged ? rangedEntity.getTicksUsingItem() : 0;
        boolean rangedWeapon = rangedEntity != null && holdsRangedWeapon(rangedEntity);
        double movementSpeed = rangedEntity == null
                ? 0.0
                : rangedEntity.getAttributeValue(Attributes.MOVEMENT_SPEED);
        LocalPlayer observer = minecraft.player;
        Vec3 targetView = entity.getViewVector(1.0F);
        Vec3 toPlayer = observer == null
                ? Vec3.ZERO
                : observer.getEyePosition().subtract(entity.getEyePosition());
        boolean aimingAtPlayer = !toPlayer.equals(Vec3.ZERO)
                && targetView.normalize().dot(toPlayer.normalize()) >= AIM_DOT_THRESHOLD;
        boolean crossbowWeapon = rangedEntity != null
                && rangedEntity.getMainHandItem().is(Items.CROSSBOW);
        boolean crossbowCharged = crossbowWeapon
                && CrossbowItem.isCharged(rangedEntity.getMainHandItem());
        // Duel axe facts: an offhand/main-hand shield stays a shield-break
        // reason between the vanilla isBlocking() pulses, and armor points let
        // the controller gate the axe without re-deriving equipment.
        boolean shieldHeld = rangedEntity != null
                && (rangedEntity.getOffhandItem().is(Items.SHIELD)
                        || rangedEntity.getMainHandItem().is(Items.SHIELD));
        float armor = rangedEntity == null ? 0.0F : rangedEntity.getArmorValue();
        boolean axeWeapon = rangedEntity != null
                && rangedEntity.getMainHandItem().getItem() instanceof AxeItem;
        // Vanilla shield blocking only covers the front half: a target whose
        // look is not toward us cannot have its shield between us and the hit.
        boolean shieldFacingUs = !shieldHeld
                || (!toPlayer.equals(Vec3.ZERO)
                        && targetView.normalize().dot(toPlayer.normalize()) >= 0.0);
        double interactionRange = Math.min(ATTACK_REACH_CAP, playerInteractionRange());
        return new CombatTarget(
                entity.getId(),
                BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString(),
                uuid,
                relative.x,
                relative.y,
                relative.z,
                distance,
                health,
                alive,
                distance <= interactionRange,
                hasLineOfSight(entity),
                playerEntity,
                monster,
                creeper,
                playerEntity && uuid != null && allowlist.contains(uuid),
                entity instanceof LivingEntity living && living.swinging,
                entity instanceof LivingEntity living && living.isBlocking(),
                creeperSwelling,
                entity instanceof Player creativePlayer && creativePlayer.isCreative(),
                entity instanceof Player spectatorPlayer && spectatorPlayer.isSpectator(),
                drawingRanged,
                rangedDrawTicks,
                rangedWeapon,
                creeperSwell,
                creeperFuseTicks,
                creeperPowered,
                movementSpeed,
                entity.getDeltaMovement().x,
                entity.getDeltaMovement().y,
                entity.getDeltaMovement().z,
                aimingAtPlayer,
                crossbowWeapon,
                entity.getBbWidth(),
                entity.getBbHeight(),
                crossbowCharged,
                shieldHeld,
                armor,
                axeWeapon,
                shieldFacingUs);
    }

    /**
     * Estimate the remaining fuse ticks from the vanilla swell progress.
     * {@code getSwelling(0)} divides the internal swell counter by
     * {@code maxSwell - 2 = 28}, while the explosion happens at
     * {@code swell >= 30}; hence {@code 30 - round(progress * 28)}. Returns -1
     * when the fuse direction is not lit or the sampled progress is unusable.
     */
    static int creeperFuseTicks(boolean swelling, float swell) {
        if (!swelling || !Float.isFinite(swell) || swell < 0.0F) {
            return -1;
        }
        int consumed = Math.round(swell * 28.0F);
        return Math.max(0, Math.min(30, 30 - consumed));
    }

    private static boolean isDrawingRanged(LivingEntity entity) {
        return entity.isUsingItem() && holdsRangedWeapon(entity);
    }

    private static boolean holdsRangedWeapon(LivingEntity entity) {
        ItemStack stack = entity.getMainHandItem();
        return stack.is(Items.BOW) || stack.is(Items.CROSSBOW) || stack.is(Items.TRIDENT);
    }

    private boolean hasLineOfSight(Entity entity) {
        LocalPlayer player = minecraft.player;
        return player != null && player.hasLineOfSight(entity);
    }

    private double playerInteractionRange() {
        LocalPlayer player = minecraft.player;
        return player == null ? ATTACK_REACH_CAP : player.entityInteractionRange();
    }

    @Override
    public InventorySnapshot inventory() throws ClientException {
        return inventoryBody.snapshot();
    }

    @Override
    public void selectHotbar(int slot) throws ClientException {
        inventoryBody.selectHotbar(slot);
    }

    @Override
    public void clickMenuSlot(int menuSlot) throws ClientException {
        inventoryBody.clickSlot(menuSlot);
    }

    @Override
    public boolean offhandShield() throws ClientException {
        LocalPlayer player = requirePlayer();
        return player.getOffhandItem().is(Items.SHIELD);
    }

    @Override
    public boolean usingShield() {
        LocalPlayer player = minecraft.player;
        return player != null
                && player.isUsingItem()
                && player.getUseItem().is(Items.SHIELD);
    }

    @Override
    public boolean shieldDisabled() {
        LocalPlayer player = minecraft.player;
        return player != null && player.getCooldowns().isOnCooldown(Items.SHIELD);
    }

    @Override
    public java.util.Set<Integer> beneficialPotionSlots() {
        LocalPlayer player = minecraft.player;
        if (player == null) {
            return java.util.Set.of();
        }
        java.util.Set<Integer> slots = new java.util.HashSet<>();
        for (int index = 0; index < player.getInventory().items.size(); index++) {
            ItemStack stack = player.getInventory().items.get(index);
            if (stack.isEmpty() || !stack.is(Items.POTION)) {
                continue;
            }
            PotionContents contents = stack.get(DataComponents.POTION_CONTENTS);
            if (contents == null) {
                continue;
            }
            boolean any = false;
            boolean allBeneficial = true;
            for (MobEffectInstance effect : contents.getAllEffects()) {
                if (effect == null) {
                    allBeneficial = false;
                    break;
                }
                any = true;
                if (effect.getEffect().value().getCategory() != MobEffectCategory.BENEFICIAL) {
                    allBeneficial = false;
                    break;
                }
            }
            if (any && allBeneficial) {
                slots.add(index);
            }
        }
        return java.util.Set.copyOf(slots);
    }

    @Override
    public void holdUseKey(boolean hold) {
        if (minecraft.options != null) {
            this.syntheticUseKey = hold;
            minecraft.options.keyUse.setDown(hold);
        }
    }

    @Override
    public boolean cursorEmpty() {
        try {
            return inventoryBody.cursorEmpty();
        } catch (ClientException exception) {
            // Conservatively treat an unreadable cursor as occupied so the
            // controller never reports shield_ready on incomplete facts.
            return false;
        }
    }

    /**
     * Bounded "when would something hit me" check. Every {@link Projectile}
     * (arrow, fireball, snowball, thrown trident, ...) whose linear trajectory
     * intersects the player's inflated body box is considered; the owner check
     * keeps our own shots from raising the shield. The result is the smallest
     * estimated tick count, or -1 when nothing is on a collision course inside
     * {@link #PROJECTILE_SCAN_RANGE}. This deliberately ignores gravity,
     * occlusion and hit prediction.
     */
    @Override
    public double projectileImpactTicks() {
        return projectileThreat().impactTicks();
    }

    @Override
    public ProjectileThreat projectileThreat() {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return new ProjectileThreat(-1.0, null);
        }
        AABB hitbox = player.getBoundingBox().inflate(PROJECTILE_HITBOX_INFLATE);
        AABB area = player.getBoundingBox().inflate(PROJECTILE_SCAN_RANGE);
        List<Entity> projectiles = minecraft.level.getEntities(
                player,
                area,
                entity -> entity instanceof Projectile && entity.isAlive() && !entity.isRemoved());
        double best = -1.0;
        UUID ownerUuid = null;
        for (Entity entity : projectiles) {
            Projectile projectile = (Projectile) entity;
            // Compare owner UUIDs, not references: the client can expose a
            // different Entity instance for the same owner (entity re-sync /
            // owner resolved from the level). Reference equality can either
            // miss our own arrow or misclassify it as hostile.
            Entity owner = projectile.getOwner();
            if (owner != null && player.getUUID().equals(owner.getUUID())) {
                continue;
            }
            double ticks = impactTicks(projectile.position(), projectile.getDeltaMovement(), hitbox);
            if (ticks >= 0.0 && (best < 0.0 || ticks < best)) {
                best = ticks;
                ownerUuid = owner == null ? null : owner.getUUID();
            }
        }
        return new ProjectileThreat(best, ownerUuid);
    }

    /**
     * C1a bounded projectile fact scan. Every live non-owned projectile inside
     * {@link #PROJECTILE_SCAN_RANGE} (or the caller's smaller radius) is
     * returned with its raw server velocity, type id, owner and in-ground
     * flag; {@link ProjectilePredictor} owns the trajectory. The list is
     * nearest-first and capped at {@link #MAX_PROJECTILES}.
     */
    @Override
    public List<ProjectileSnapshot> scanProjectiles(int radius) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return List.of();
        }
        double range = Math.max(4.0, Math.min(PROJECTILE_SCAN_RANGE, radius));
        AABB area = player.getBoundingBox().inflate(range);
        List<Entity> entities = minecraft.level.getEntities(
                player,
                area,
                entity -> entity instanceof Projectile && entity.isAlive() && !entity.isRemoved());
        List<ProjectileSnapshot> snapshots = new ArrayList<>(entities.size());
        for (Entity entity : entities) {
            Projectile projectile = (Projectile) entity;
            Entity owner = projectile.getOwner();
            if (owner != null && player.getUUID().equals(owner.getUUID())) {
                continue;
            }
            Vec3 motion = projectile.getDeltaMovement();
            // 1.21.1 has no public in-ground getter on AbstractArrow; an
            // in-ground arrow is exactly the non-pickable one (Meteor uses a
            // mixin accessor for the same field). Non-arrow projectiles are
            // never reported as in-ground.
            boolean inGround = projectile instanceof AbstractArrow arrow && !arrow.isPickable();
            snapshots.add(new ProjectileSnapshot(
                    BuiltInRegistries.ENTITY_TYPE.getKey(projectile.getType()).toString(),
                    projectile.getX(),
                    projectile.getY(),
                    projectile.getZ(),
                    motion.x,
                    motion.y,
                    motion.z,
                    owner == null ? null : owner.getUUID(),
                    inGround));
        }
        double playerX = player.getX();
        double playerY = player.getY();
        double playerZ = player.getZ();
        snapshots.sort(Comparator.comparingDouble(snapshot -> {
            double dx = snapshot.x() - playerX;
            double dy = snapshot.y() - playerY;
            double dz = snapshot.z() - playerZ;
            return dx * dx + dy * dy + dz * dz;
        }));
        if (snapshots.size() > MAX_PROJECTILES) {
            snapshots = snapshots.subList(0, MAX_PROJECTILES);
        }
        return List.copyOf(snapshots);
    }

    /**
     * Local dodge-space probe for C1a. The six checks are the small, bounded
     * combat-safe subset of terrain knowledge (no pathfinding): feet/head
     * passability (choke/dead end), water at the destination (deep-water
     * escape is unsafe), hazards (lava/fire/cactus/powder snow/magma), and a
     * floor within one block (cliff). Jump is only reported with two blocks of
     * clearance and a grounded, non-fluid, non-climbable player.
     */
    @Override
    public ProjectileDefense.EvadeSpace evadeSpace() {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return ProjectileDefense.EvadeSpace.UNSAFE;
        }
        Direction facing = player.getDirection();
        int stepX = facing.getStepX();
        int stepZ = facing.getStepZ();
        boolean left = safeDodgeStep(player, stepZ, -stepX);
        boolean right = safeDodgeStep(player, -stepZ, stepX);
        boolean back = safeDodgeStep(player, -stepX, -stepZ);
        boolean jump = player.onGround()
                && !player.isInWater()
                && !player.isInLava()
                && !player.onClimbable()
                && passable(player.blockPosition().above(1))
                && passable(player.blockPosition().above(2));
        return new ProjectileDefense.EvadeSpace(left, right, back, jump);
    }

    /** One-cell lateral/back dodge cell: standable, dry, non-hazard, not a cliff. */
    private boolean safeDodgeStep(LocalPlayer player, int dx, int dz) {
        BlockPos destination = player.blockPosition().offset(dx, 0, dz);
        if (!minecraft.level.isLoaded(destination)) {
            return false;
        }
        if (!passable(destination) || !passable(destination.above())) {
            // Feet or head blocked: no strafe lane (choke/crawl-only gap).
            return false;
        }
        if (isHazard(destination) || isHazard(destination.above())) {
            return false;
        }
        BlockState feet = minecraft.level.getBlockState(destination);
        if (feet.getFluidState().is(FluidTags.WATER)
                || minecraft.level.getBlockState(destination.above()).getFluidState().is(FluidTags.WATER)) {
            // Water at the destination needs a swim and a jump cannot leave
            // it; treat any water column as unsafe rather than guessing depth.
            return false;
        }
        BlockPos below = destination.below();
        if (!solid(below)) {
            BlockPos below2 = below.below();
            // A one-block drop is acceptable; deeper is a cliff, and landing
            // in water/hazard is never a dodge.
            if (!solid(below2)
                    || minecraft.level.getBlockState(below2).getFluidState().is(FluidTags.WATER)
                    || isHazard(below2)) {
                return false;
            }
        }
        return true;
    }

    private boolean passable(BlockPos pos) {
        return minecraft.level.isLoaded(pos)
                && minecraft.level.getBlockState(pos).getCollisionShape(minecraft.level, pos).isEmpty();
    }

    private boolean solid(BlockPos pos) {
        return minecraft.level.isLoaded(pos)
                && !minecraft.level.getBlockState(pos).getCollisionShape(minecraft.level, pos).isEmpty();
    }

    @Override
    public void respawn() throws ClientException {
        LocalPlayer player = requirePlayer();
        if (player.connection == null) {
            throw new ClientException(409, "player_not_ready", "The connection is not ready");
        }
        player.connection.send(new ServerboundClientCommandPacket(
                ServerboundClientCommandPacket.Action.PERFORM_RESPAWN));
    }

    /**
     * Linear time-to-impact estimate in ticks. The direction is normalised so
     * the slab distance is in blocks and is divided by the projectile speed
     * (blocks per tick); a stationary or receding projectile returns -1.
     */
    static double impactTicks(Vec3 position, Vec3 motion, AABB box) {
        if (position == null || motion == null || box == null) {
            return -1.0;
        }
        double speed = motion.length();
        if (speed < MIN_PROJECTILE_SPEED) {
            return -1.0;
        }
        double distance = rayBoxDistance(position, motion.scale(1.0 / speed), box);
        return distance < 0.0 ? -1.0 : distance / speed;
    }

    /** Slab ray/AABB intersection; returns distance in blocks or -1 on a miss. */
    static double rayBoxDistance(Vec3 origin, Vec3 direction, AABB box) {
        double enter = 0.0;
        double exit = Double.POSITIVE_INFINITY;
        double[] originAxes = {origin.x, origin.y, origin.z};
        double[] directionAxes = {direction.x, direction.y, direction.z};
        double[] minAxes = {box.minX, box.minY, box.minZ};
        double[] maxAxes = {box.maxX, box.maxY, box.maxZ};
        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(directionAxes[axis]) < 1.0E-9) {
                if (originAxes[axis] < minAxes[axis] || originAxes[axis] > maxAxes[axis]) {
                    return -1.0;
                }
                continue;
            }
            double inverse = 1.0 / directionAxes[axis];
            double near = (minAxes[axis] - originAxes[axis]) * inverse;
            double far = (maxAxes[axis] - originAxes[axis]) * inverse;
            if (near > far) {
                double swap = near;
                near = far;
                far = swap;
            }
            enter = Math.max(enter, near);
            exit = Math.min(exit, far);
            if (enter > exit) {
                return -1.0;
            }
        }
        return enter >= 0.0 ? enter : -1.0;
    }

    @Override
    public void applyInput(float forward, float left, boolean jump, boolean sprint) {
        LocalPlayer player = minecraft.player;
        if (player == null || player.input == null) {
            return;
        }
        Input input = player.input;
        input.up = forward > 0.0F;
        input.down = forward < 0.0F;
        input.left = left > 0.0F;
        input.right = left < 0.0F;
        input.forwardImpulse = clamp(forward);
        input.leftImpulse = clamp(left);
        input.jumping = jump;
        input.shiftKeyDown = false;
        player.xxa = input.leftImpulse;
        player.zza = input.forwardImpulse;
        player.setJumping(jump);
        player.setSprinting(sprint);
        player.setShiftKeyDown(false);
    }

    @Override
    public void lookToward(double relativeX, double relativeY, double relativeZ) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.getConnection() == null) {
            return;
        }
        if (minecraft.screen != null) {
            return;
        }
        CombatAim.Look look = CombatAim.step(
                player.getYRot(),
                player.getXRot(),
                relativeX,
                relativeY,
                relativeZ,
                player.tickCount);
        if (look.yaw() == player.getYRot() && look.pitch() == player.getXRot()) {
            return;
        }
        player.absRotateTo(look.yaw(), look.pitch());
        player.setYHeadRot(look.yaw());
        player.setYBodyRot(look.yaw());
        player.connection.send(
                new ServerboundMovePlayerPacket.Rot(look.yaw(), look.pitch(), player.onGround()));
    }

    @Override
    public void faceToward(double relativeX, double relativeY, double relativeZ) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.getConnection() == null) {
            return;
        }
        if (minecraft.screen != null) {
            return;
        }
        float yaw = (float) PlayerAim.wrapDegrees(
                PlayerAim.yawTo(0.0, 0.0, 0.0, relativeX, relativeY, relativeZ));
        float pitch = (float) PlayerAim.pitchTo(
                0.0, 0.0, 0.0, relativeX, relativeY, relativeZ);
        pitch = Math.max(-90.0F, Math.min(90.0F, pitch));
        player.setYRot(yaw);
        player.setXRot(pitch);
        player.setYHeadRot(yaw);
        player.setYBodyRot(yaw);
        player.connection.send(
                new ServerboundMovePlayerPacket.Rot(yaw, pitch, player.onGround()));
    }

    @Override
    public void lookTowardPrecise(double relativeX, double relativeY, double relativeZ) {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.getConnection() == null) {
            return;
        }
        if (minecraft.screen != null) {
            return;
        }
        CombatAim.Look look = CombatAim.stepExact(
                player.getYRot(), player.getXRot(), relativeX, relativeY, relativeZ);
        if (look.yaw() == player.getYRot() && look.pitch() == player.getXRot()) {
            return;
        }
        player.absRotateTo(look.yaw(), look.pitch());
        player.setYHeadRot(look.yaw());
        player.setYBodyRot(look.yaw());
        player.connection.send(
                new ServerboundMovePlayerPacket.Rot(look.yaw(), look.pitch(), player.onGround()));
    }

    @Override
    public void attack(CombatTarget target) throws ClientException {
        LocalPlayer player = requirePlayer();
        if (target == null || minecraft.level == null || minecraft.gameMode == null) {
            throw new ClientException(409, "player_not_ready", "The client is not ready to attack");
        }
        Entity entity = minecraft.level.getEntity(target.entityId());
        if (entity == null || entity.isRemoved() || !(entity instanceof LivingEntity)) {
            throw new ClientException(409, "target_lost", "The target is no longer present");
        }
        minecraft.gameMode.attack(player, entity);
        player.swing(InteractionHand.MAIN_HAND);
    }

    @Override
    public void useItem(Hand hand) throws ClientException {
        LocalPlayer player = requirePlayer();
        if (minecraft.gameMode == null) {
            throw new ClientException(409, "player_not_ready", "The client game mode is not ready");
        }
        minecraft.gameMode.useItem(
                player,
                hand == Hand.OFF_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND);
    }

    @Override
    public String useItemOnce(Hand hand) throws ClientException {
        LocalPlayer player = requirePlayer();
        if (minecraft.gameMode == null) {
            throw new ClientException(409, "player_not_ready", "The client game mode is not ready");
        }
        InteractionResult result = minecraft.gameMode.useItem(player, interactionHand(hand));
        return interactionResultName(result);
    }

    /**
     * Mirrors vanilla {@code Minecraft.startUseItem}: only the current
     * crosshair block hit is used, never an invented target. A non-block hit
     * returns null, and a PASS result falls through to {@link #useItemOnce};
     * only FAIL is terminal in the controller.
     */
    @Override
    public String useItemOnTarget(Hand hand) throws ClientException {
        LocalPlayer player = requirePlayer();
        if (minecraft.gameMode == null) {
            throw new ClientException(409, "player_not_ready", "The client game mode is not ready");
        }
        if (!(minecraft.hitResult instanceof BlockHitResult blockHit)) {
            return null;
        }
        InteractionResult result = minecraft.gameMode.useItemOn(player, interactionHand(hand), blockHit);
        return interactionResultName(result);
    }

    private static InteractionHand interactionHand(Hand hand) {
        return hand == Hand.OFF_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
    }

    private static String interactionResultName(InteractionResult result) {
        if (result == null || result == InteractionResult.FAIL) {
            return USE_RESULT_FAIL;
        }
        return result.consumesAction() ? USE_RESULT_SUCCESS : USE_RESULT_PASS;
    }

    @Override
    public void releaseUsingItem() {
        LocalPlayer player = minecraft.player;
        if (player != null && minecraft.gameMode != null) {
            minecraft.gameMode.releaseUsingItem(player);
        }
    }

    @Override
    public String cancellationReason() {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.getConnection() == null) {
            return "disconnected";
        }
        if (minecraft.screen != null) {
            return "screen_open";
        }
        if (minecraft.isPaused()) {
            return "paused";
        }
        if (player.isDeadOrDying()) {
            return "dead";
        }
        if (player.isSpectator()) {
            // The frozen stop_reason vocabulary has no spectator reason; a
            // mid-session gamemode change invalidates the session like a world
            // change and is reported as world_changed.
            return "world_changed";
        }
        if (minecraft.options.keyUp.isDown()
                || minecraft.options.keyDown.isDown()
                || minecraft.options.keyLeft.isDown()
                || minecraft.options.keyRight.isDown()
                || minecraft.options.keyJump.isDown()
                || minecraft.options.keySprint.isDown()
                || minecraft.options.keyShift.isDown()
                || minecraft.options.keyAttack.isDown()
                || (minecraft.options.keyUse.isDown() && !syntheticUseKey)) {
            return "owner_input";
        }
        return null;
    }

    @Override
    public String worldId() {
        return minecraft.level == null
                ? null
                : minecraft.level.dimension().location().toString();
    }

    /**
     * Test-only send path. The config file is re-read on every call, and the
     * three environment gates live in {@link TestCommandPolicy}. The command is
     * fire-and-forget: the server may still reject it, and that is only visible
     * in game chat, never in this method's success result.
     */
    @Override
    public void testCommand(String command) throws ClientException {
        TestCommandConfig config = TestCommandConfig.loadFromGameDirectory(minecraft.gameDirectory.toPath());
        boolean singleplayer = minecraft.hasSingleplayerServer();
        boolean allowCommands = false;
        if (singleplayer) {
            var server = minecraft.getSingleplayerServer();
            allowCommands = server != null && server.getWorldData().isAllowCommands();
        }
        String accepted = TestCommandPolicy.accept(config, singleplayer, allowCommands, command);
        LocalPlayer player = requirePlayer();
        // 1.21.1 ClientPacketListener adds the leading slash itself; the command
        // argument must not contain it.
        player.connection.sendCommand(accepted);
    }

    @Override
    public boolean hazardAhead() {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return false;
        }
        Direction facing = Direction.fromYRot(player.getYRot());
        BlockPos ahead = player.blockPosition().relative(facing);
        return isHazard(ahead)
                || isHazard(ahead.above())
                || isHazard(ahead.below());
    }

    @Override
    public boolean hazardBehind() {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null) {
            return false;
        }
        // Retreat movement faces the target, so "behind" is the opposite of the
        // current yaw. Check the same three vertical cells as hazardAhead.
        Direction facing = Direction.fromYRot(player.getYRot());
        BlockPos behind = player.blockPosition().relative(facing.getOpposite());
        return isHazard(behind)
                || isHazard(behind.above())
                || isHazard(behind.below());
    }

    /**
     * C3 local step-up probe. The live report was a one-block stone step
     * directly ahead with air overhead and no navigator route: local movement
     * only pressed forward. A normal jump can land on the step when the
     * landing foot/head cells and the player's own headroom are clear. The
     * probe refuses water, hazards and any two-block obstruction; multi-block
     * terrain stays with the M3c navigator.
     */
    @Override
    public boolean stepUpAhead() {
        LocalPlayer player = minecraft.player;
        if (player == null
                || minecraft.level == null
                || !player.onGround()
                || player.isInWater()
                || player.isInLava()
                || player.onClimbable()) {
            return false;
        }
        Direction facing = Direction.fromYRot(player.getYRot());
        BlockPos feet = player.blockPosition();
        BlockPos ahead = feet.relative(facing);
        if (!minecraft.level.isLoaded(ahead)
                || !minecraft.level.isLoaded(ahead.above())
                || !minecraft.level.isLoaded(ahead.above(2))
                || !minecraft.level.isLoaded(feet.above(2))) {
            return false;
        }
        // The foot cell must actually block movement; a passable cell is just
        // walking, not stepping.
        if (passable(ahead)) {
            return false;
        }
        // Landing (ahead + 1) and standing head (ahead + 2) must be clear, and
        // the jump must not hit the current ceiling.
        if (!passable(ahead.above())
                || !passable(ahead.above(2))
                || !passable(feet.above(2))) {
            return false;
        }
        return !isHazard(ahead)
                && !isHazard(ahead.above())
                && !isHazard(feet.above());
    }

    private boolean isHazard(BlockPos pos) {
        if (!minecraft.level.isLoaded(pos)) {
            return false;
        }
        BlockState state = minecraft.level.getBlockState(pos);
        return state.getFluidState().is(FluidTags.LAVA)
                || state.is(BlockTags.FIRE)
                || state.is(Blocks.CACTUS)
                || state.is(Blocks.POWDER_SNOW)
                || state.is(Blocks.MAGMA_BLOCK);
    }

    private LocalPlayer requirePlayer() throws ClientException {
        LocalPlayer player = minecraft.player;
        if (player == null || minecraft.level == null || minecraft.getConnection() == null) {
            throw new ClientException(
                    409, "player_not_ready", "Connect and wait for the real LocalPlayer to spawn first");
        }
        return player;
    }

    private static String mainHandItem(LocalPlayer player) {
        return itemId(player.getMainHandItem());
    }

    static boolean isPlayerProjectileDamageSource(DamageSource source) {
        if (source == null) {
            return false;
        }
        Entity direct = source.getDirectEntity();
        return direct instanceof Projectile projectile
                && projectile.getOwner() instanceof Player;
    }

    static boolean isPlayerDamageSource(DamageSource source) {
        if (source == null) {
            return false;
        }
        Entity sourceEntity = source.getEntity();
        Entity direct = source.getDirectEntity();
        return CombatDamageSource.isPlayer(
                sourceEntity instanceof Player,
                direct instanceof Projectile,
                direct instanceof Projectile projectile
                        && projectile.getOwner() instanceof Player,
                sourceEntity instanceof PrimedTnt,
                sourceEntity instanceof PrimedTnt tnt
                        && tnt.getOwner() instanceof Player,
                sourceEntity instanceof AreaEffectCloud,
                sourceEntity instanceof AreaEffectCloud cloud
                        && cloud.getOwner() instanceof Player);
    }

    private static String itemId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    private static float clamp(float value) {
        if (value > 1.0F) {
            return 1.0F;
        }
        if (value < -1.0F) {
            return -1.0F;
        }
        return value;
    }
}
