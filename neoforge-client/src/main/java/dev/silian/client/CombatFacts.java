package dev.silian.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Immutable, per-tick combat facts shared by every policy (PvE now, the duel
 * adapter later). It is built by {@link CombatController} from the existing
 * body scans, so constructing it never reads the world a second time; it holds
 * no Minecraft types and no mutable state.
 *
 * <p>{@code targets} are the legal candidates the active target profile and
 * leash allow (the same list {@link CombatTargetPlanner} ranks), {@code threats}
 * are every alive scanned target including ignored/profiled-out bodies, and
 * {@code currentTarget} is the target the controller is currently engaged
 * with. {@code lastAttackTicks} is the per-target attack fact (entity id ->
 * controller tick of our last swing at that body), which the range/attack gates
 * use for the per-target i-frame rule.
 *
 * <p>{@code drawTicks}, {@code drawTargetId}, {@code aimErrorDegrees} and
 * {@code ballisticHitTick} are filled only when a bow/crossbow draw is already
 * running: {@code aimErrorDegrees} is the maximum yaw/pitch error remaining to
 * the ballistic solution and {@code ballisticHitTick} is the solver's flight
 * tick (-1 when the arrow cannot hit). They stay at their neutral values while
 * no draw exists, so a policy cannot accidentally treat "not aiming" as a
 * solution.
 *
 * <p>{@code rangedSafeWindow} is the controller's existing
 * {@code RANGED_SAFE_TICKS} (38-tick) post-shot window opened by a target
 * drawing-to-not-drawing edge. It is a pure fact used to push output (sprint
 * and swing) and to suppress reactive late-draw shielding after the shot; it is
 * not a safety gate and never suppresses a real projectile or a blast escape.
 *
 * <p>{@code incomingProjectiles} is the bounded, per-tick output of the pure
 * {@link ProjectilePredictor} (empty when the C1a projectile-defense flag is
 * off) and {@code evadeSpace} is the local dodge probe. They are facts only:
 * {@link ProjectileDefense} and {@link PveCombatPolicy} own the decision.
 */
record CombatFacts(
        int tick,
        CombatBody.PlayerState player,
        CombatLoadout loadout,
        CombatPvpPolicy.Style style,
        List<CombatTarget> targets,
        List<CombatTarget> threats,
        CombatTarget currentTarget,
        Map<Integer, Integer> lastAttackTicks,
        double projectileImpactTicks,
        UUID projectileOwnerUuid,
        boolean shieldAvailable,
        int shieldUseTicks,
        int drawTicks,
        int drawTargetId,
        int chargeTicks,
        double aimErrorDegrees,
        int ballisticHitTick,
        boolean weaponChangedThisTick,
        boolean playerPaused,
        boolean rangedSafeWindow,
        double leashDistance,
        boolean hazardAhead,
        boolean hazardBehind,
        CombatStance stance,
        ShieldPolicy shieldPolicy,
        List<ProjectilePredictor.Prediction> incomingProjectiles,
        ProjectileDefense.EvadeSpace evadeSpace,
        Double retreatHealth) {

    CombatFacts {
        targets = targets == null ? List.of() : List.copyOf(targets);
        threats = threats == null ? List.of() : List.copyOf(threats);
        lastAttackTicks = lastAttackTicks == null ? Map.of() : Map.copyOf(lastAttackTicks);
        incomingProjectiles = incomingProjectiles == null
                ? List.of()
                : List.copyOf(incomingProjectiles);
        evadeSpace = evadeSpace == null ? ProjectileDefense.EvadeSpace.UNSAFE : evadeSpace;
        style = style == null ? CombatPvpPolicy.Style.MELEE : style;
        chargeTicks = Math.max(1, chargeTicks);
        drawTicks = Math.max(0, drawTicks);
        projectileImpactTicks = Double.isNaN(projectileImpactTicks)
                ? -1.0
                : projectileImpactTicks;
        aimErrorDegrees = Double.isNaN(aimErrorDegrees)
                ? Double.POSITIVE_INFINITY
                : aimErrorDegrees;
        leashDistance = leashDistance <= 0.0
                ? Double.POSITIVE_INFINITY
                : leashDistance;
        stance = stance == null ? CombatStance.MIXED : stance;
        shieldPolicy = shieldPolicy == null ? ShieldPolicy.ALLOWED : shieldPolicy;
    }

    /** Concrete mode implied by the two facts axes (never AUTO). */
    CombatOutputMode outputMode() {
        return CombatOutputMode.of(stance, shieldPolicy);
    }

    boolean shieldAllowed() {
        return shieldPolicy == ShieldPolicy.ALLOWED;
    }

    boolean proactiveMelee() {
        return stance.proactiveMelee();
    }

    boolean rangedWeapon() {
        return loadout != null && loadout.hasRanged();
    }

    boolean ammo() {
        return loadout != null && loadout.canShoot();
    }

    boolean drawing() {
        if (drawTicks > 0) {
            return true;
        }
        // Fake/short ticks may report useTicks 0 on the very tick a use edge
        // starts; the item id is the authoritative "ranged use in progress"
        // fact.
        return player != null
                && player.usingItem()
                && ("minecraft:bow".equals(player.useItemId())
                        || "minecraft:crossbow".equals(player.useItemId()));
    }

    boolean drawingForCurrent() {
        return drawing()
                && currentTarget != null
                && drawTargetId == currentTarget.entityId();
    }

    boolean projectileImminent() {
        return projectileImpactTicks >= 0.0
                && projectileImpactTicks <= CombatShield.PARRY_WINDOW_TICKS;
    }

    boolean projectileInsideWarmup() {
        return projectileImpactTicks >= 0.0
                && projectileImpactTicks <= CombatShield.WARMUP_TICKS;
    }

    /** Nearest predicted projectile hit, or null when none can hit. */
    ProjectilePredictor.Prediction nearestProjectile() {
        return ProjectilePredictor.nearest(incomingProjectiles);
    }

    /** True when at least one predicted projectile can still hit us. */
    boolean incomingProjectile() {
        return !incomingProjectiles.isEmpty();
    }

    /** Top-ranked incoming threat from the pure defense policy, or null. */
    ProjectilePredictor.Prediction urgentProjectile() {
        return ProjectileDefense.mostUrgent(incomingProjectiles, player == null ? 20.0F : player.health());
    }

    CombatTarget targetById(int entityId) {
        CombatTarget match = find(targets, entityId);
        if (match != null) {
            return match;
        }
        match = find(threats, entityId);
        if (match != null) {
            return match;
        }
        return currentTarget != null && currentTarget.entityId() == entityId
                ? currentTarget
                : null;
    }

    CombatTarget targetByUuid(UUID uuid) {
        if (uuid == null) {
            return null;
        }
        for (CombatTarget candidate : threats) {
            if (uuid.equals(candidate.uuid())) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * Any creeper whose fuse is readable and close enough to hurt the player
     * before a draw/shield could finish. A merely present dormant creeper is
     * not a blast veto.
     */
    CombatTarget blastCreeper() {
        CombatTarget best = null;
        for (CombatTarget candidate : threats) {
            if (candidate == null || !candidate.alive() || !candidate.creeper()) {
                continue;
            }
            if (PveCombatPolicy.criticalCreeper(candidate)) {
                if (best == null || candidate.distance() < best.distance()) {
                    best = candidate;
                }
            }
        }
        if (best == null && PveCombatPolicy.criticalCreeper(currentTarget)) {
            return currentTarget;
        }
        return best;
    }

    /**
     * Any swelling/lit creeper inside its blast envelope, regardless of how
     * much fuse is left. A secondary armed creeper vetoes melee attacks and
     * movement through the volume; the primary creeper's own hit-and-run is
     * handled by {@link PveCombatPolicy#creeperIntent} instead.
     */
    CombatTarget swellingCreeperNearby() {
        CombatTarget best = null;
        for (CombatTarget candidate : threats) {
            if (candidate == null
                    || !candidate.alive()
                    || !candidate.creeper()
                    || (!candidate.swelling() && candidate.creeperFuseTicks() < 0)) {
                continue;
            }
            double blast = CombatCreeperPolicy.blastRadius(candidate.creeperPowered());
            if (candidate.distance() > blast + SimplePvePolicy.CLOSE_MARGIN) {
                continue;
            }
            if (best == null || candidate.distance() < best.distance()) {
                best = candidate;
            }
        }
        return best;
    }

    List<CombatTarget> aliveThreats() {
        List<CombatTarget> alive = new ArrayList<>(threats.size());
        for (CombatTarget candidate : threats) {
            if (candidate != null && candidate.alive() && candidate.health() > 0.0F) {
                alive.add(candidate);
            }
        }
        return alive;
    }

    private static CombatTarget find(List<CombatTarget> candidates, int entityId) {
        for (CombatTarget candidate : candidates) {
            if (candidate != null && candidate.entityId() == entityId) {
                return candidate;
            }
        }
        return null;
    }

    static Builder builder(
            int tick, CombatBody.PlayerState player, CombatLoadout loadout) {
        return new Builder(tick, player, loadout);
    }

    /**
     * Test-friendly builder with neutral defaults. Production code builds the
     * record through the canonical constructor in the controller.
     */
    static final class Builder {
        private final int tick;
        private final CombatBody.PlayerState player;
        private final CombatLoadout loadout;
        private CombatPvpPolicy.Style style = CombatPvpPolicy.Style.MELEE;
        private List<CombatTarget> targets = List.of();
        private List<CombatTarget> threats = List.of();
        private CombatTarget currentTarget;
        private Map<Integer, Integer> lastAttackTicks = Map.of();
        private double projectileImpactTicks = -1.0;
        private UUID projectileOwnerUuid;
        private boolean shieldAvailable;
        private int shieldUseTicks;
        private int drawTicks;
        private int drawTargetId = -1;
        private int chargeTicks = 20;
        private double aimErrorDegrees = Double.POSITIVE_INFINITY;
        private int ballisticHitTick = -1;
        private boolean weaponChangedThisTick;
        private boolean playerPaused;
        private boolean rangedSafeWindow;
        private double leashDistance = 64.0;
        private boolean hazardAhead;
        private boolean hazardBehind;
        private CombatStance stance = CombatStance.MIXED;
        private ShieldPolicy shieldPolicy = ShieldPolicy.ALLOWED;
        private List<ProjectilePredictor.Prediction> incomingProjectiles = List.of();
        private ProjectileDefense.EvadeSpace evadeSpace = ProjectileDefense.EvadeSpace.UNSAFE;
        private Double retreatHealth;

        private Builder(int tick, CombatBody.PlayerState player, CombatLoadout loadout) {
            this.tick = tick;
            this.player = player;
            this.loadout = loadout;
        }

        Builder style(CombatPvpPolicy.Style style) {
            this.style = style;
            return this;
        }

        Builder targets(List<CombatTarget> targets) {
            this.targets = targets;
            return this;
        }

        Builder threats(List<CombatTarget> threats) {
            this.threats = threats;
            return this;
        }

        Builder current(CombatTarget currentTarget) {
            this.currentTarget = currentTarget;
            return this;
        }

        Builder lastAttackTicks(Map<Integer, Integer> facts) {
            this.lastAttackTicks = facts;
            return this;
        }

        Builder projectile(double impactTicks, UUID owner) {
            this.projectileImpactTicks = impactTicks;
            this.projectileOwnerUuid = owner;
            return this;
        }

        Builder shield(boolean available, int useTicks) {
            this.shieldAvailable = available;
            this.shieldUseTicks = useTicks;
            return this;
        }

        Builder draw(int ticks, int targetId, int charge, double aimError, int hitTick) {
            this.drawTicks = ticks;
            this.drawTargetId = targetId;
            this.chargeTicks = charge;
            this.aimErrorDegrees = aimError;
            this.ballisticHitTick = hitTick;
            return this;
        }

        Builder weaponChanged(boolean changed) {
            this.weaponChangedThisTick = changed;
            return this;
        }

        Builder paused(boolean paused) {
            this.playerPaused = paused;
            return this;
        }

        Builder safeWindow(boolean safeWindow) {
            this.rangedSafeWindow = safeWindow;
            return this;
        }

        Builder leash(double distance) {
            this.leashDistance = distance;
            return this;
        }

        Builder hazards(boolean ahead, boolean behind) {
            this.hazardAhead = ahead;
            this.hazardBehind = behind;
            return this;
        }

        Builder mode(CombatOutputMode mode) {
            if (mode != null && !mode.isAuto()) {
                this.stance = mode.stance();
                this.shieldPolicy = mode.shieldPolicy();
            }
            return this;
        }

        Builder stance(CombatStance stance) {
            this.stance = stance;
            return this;
        }

        Builder shieldPolicy(ShieldPolicy shieldPolicy) {
            this.shieldPolicy = shieldPolicy;
            return this;
        }

        /** Predicted incoming projectiles (C1a); empty keeps the legacy path. */
        Builder incoming(List<ProjectilePredictor.Prediction> predictions) {
            this.incomingProjectiles = predictions == null ? List.of() : predictions;
            return this;
        }

        /** Local dodge space; {@code UNSAFE} makes the defense fall back to shield. */
        Builder evadeSpace(ProjectileDefense.EvadeSpace space) {
            this.evadeSpace = space == null ? ProjectileDefense.EvadeSpace.UNSAFE : space;
            return this;
        }

        /** Configured low-health retreat threshold; null disables policy retreat. */
        Builder retreatHealth(Double retreatHealth) {
            this.retreatHealth = retreatHealth;
            return this;
        }

        CombatFacts build() {
            return new CombatFacts(
                    tick,
                    player,
                    loadout,
                    style,
                    targets,
                    threats,
                    currentTarget,
                    lastAttackTicks,
                    projectileImpactTicks,
                    projectileOwnerUuid,
                    shieldAvailable,
                    shieldUseTicks,
                    drawTicks,
                    drawTargetId,
                    chargeTicks,
                    aimErrorDegrees,
                    ballisticHitTick,
                    weaponChangedThisTick,
                    playerPaused,
                    rangedSafeWindow,
                    leashDistance,
                    hazardAhead,
                    hazardBehind,
                    stance,
                    shieldPolicy,
                    incomingProjectiles,
                    evadeSpace,
                    retreatHealth);
        }
    }
}
