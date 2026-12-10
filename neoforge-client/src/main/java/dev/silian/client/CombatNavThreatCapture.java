package dev.silian.client;

import dev.silian.client.nav.CombatNavThreat;
import java.util.ArrayList;
import java.util.List;

/**
 * Package-private M5 L2 adapter from the combat scan snapshots to the pure
 * {@link CombatNavThreat} records used by combat navigation.
 *
 * <p>The controller already scans nearby living entities for target selection.
 * This class reuses that bounded snapshot, converts the primary target's peers
 * from eye-relative offsets into world feet coordinates with the scan-time
 * player position (the same conversion as the primary
 * {@link dev.silian.client.nav.CombatNavTarget}), and keeps only hostile
 * secondaries:
 *
 * <ul>
 *   <li>alive with positive health;</li>
 *   <li>vanilla hostile ({@link CombatTarget#monster()}), never a player,
 *       pet/villager/passive entity or a protected/allowlisted entity;</li>
 *   <li>not the current primary target entity id;</li>
 *   <li>within the configured collection radius of the player.</li>
 * </ul>
 *
 * <p><b>Reference.</b> The filter shape mirrors Meteor {@code KillAura}'s
 * {@code entityCheck} (self/camera, dead/zero-health, range, tamed/passive,
 * named/protected, entity-type set) and its {@code maxTargets} bounded list,
 * plus LiquidBounce {@code KillAura}'s wider scan range versus its shorter
 * interaction range. Local difference: {@link CombatTarget} has no
 * owner/tamed/named fact, so pets are excluded by the vanilla
 * {@code monster}/{@code player} flags and "protected" is represented by the
 * existing allowlist flag; named hostile mobs cannot be excluded without a new
 * L2 scan fact. The adapter also keeps only hostiles instead of every
 * non-passable entity, because the task requires exactly the hostile-secondary
 * avoidance set.
 *
 * <p>No live {@code Entity} reference is retained. Avoidance radius is derived
 * from the already-captured facts: a swelling/lit creeper gets its blast radius
 * plus the creeper-policy margin, a ranged body gets the conservative ranged
 * envelope, and every other hostile gets melee reach. The primary target remains
 * policy-owned; secondary threats are only avoidance hints and are never
 * chased, attacked or selected here.
 */
final class CombatNavThreatCapture {

    /** Bounded secondary list, analogous to Meteor KillAura's maxTargets. */
    static final int MAX_THREATS = 16;

    private CombatNavThreatCapture() {}

    /**
     * Converts one scan snapshot into bounded secondary threats.
     *
     * @param scanned scanned targets, possibly {@code null}
     * @param playerX scan-time player feet X
     * @param playerY scan-time player feet Y
     * @param playerZ scan-time player feet Z
     * @param eyeHeight scan-time player eye height above the feet
     * @param primaryEntityId current primary target entity id, or a negative
     *     value when there is none
     * @param collectionRadius configured secondary collection radius in blocks
     * @return immutable threat list, never {@code null}
     */
    static List<CombatNavThreat> fromScan(
            List<CombatTarget> scanned,
            double playerX,
            double playerY,
            double playerZ,
            double eyeHeight,
            int primaryEntityId,
            double collectionRadius) {
        if (scanned == null
                || scanned.isEmpty()
                || !Double.isFinite(playerX)
                || !Double.isFinite(playerY)
                || !Double.isFinite(playerZ)
                || !Double.isFinite(eyeHeight)
                || eyeHeight <= 0.0
                || !Double.isFinite(collectionRadius)
                || collectionRadius <= 0.0) {
            return List.of();
        }
        List<CombatNavThreat> threats = new ArrayList<>();
        for (CombatTarget target : scanned) {
            if (target == null
                    || !target.alive()
                    || target.health() <= 0.0F
                    || target.entityId() == primaryEntityId
                    || target.player()
                    || !target.monster()
                    || target.allowlisted()
                    || target.spectator()) {
                continue;
            }
            double x = playerX + target.relativeX();
            double z = playerZ + target.relativeZ();
            double centreY = playerY + eyeHeight + target.relativeY();
            double feetY = centreY - target.height() / 2.0;
            double dx = x - playerX;
            double dy = feetY - playerY;
            double dz = z - playerZ;
            if (Math.sqrt(dx * dx + dy * dy + dz * dz) > collectionRadius) {
                continue;
            }
            threats.add(new CombatNavThreat(
                    x,
                    feetY,
                    z,
                    avoidanceRadius(target),
                    target.width(),
                    target.height(),
                    target.type()));
            if (threats.size() >= MAX_THREATS) {
                break;
            }
        }
        return List.copyOf(threats);
    }

    /**
     * Avoidance envelope from the already-scanned facts. A creeper already
     * swelling or with a readable fuse is treated as a blast, not as a melee
     * body; a ranged weapon/draw gets the conservative bow envelope.
     */
    static double avoidanceRadius(CombatTarget target) {
        if (target.creeper()
                && (target.swelling() || target.creeperFuseTicks() >= 0)) {
            return CombatCreeperPolicy.blastRadius(target.creeperPowered())
                    + CombatCreeperPolicy.CRITICAL_MARGIN;
        }
        if (target.drawingRanged() || target.rangedWeapon()) {
            return CombatNavThreat.RANGED_AVOIDANCE_RADIUS;
        }
        return CombatNavThreat.MELEE_AVOIDANCE_RADIUS;
    }
}
