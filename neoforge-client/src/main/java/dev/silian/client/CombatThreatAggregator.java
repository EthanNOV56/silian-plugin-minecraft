package dev.silian.client;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure multi-target threat aggregation for the combat refactor seam. It reads
 * only immutable target snapshots and returns one highest-class threat per live
 * target plus at most one global projectile threat, sorted by
 * {@link CombatThreatArbiter}. It never selects, attacks or mutates a target.
 *
 * <p>{@code currentEntityId} is used only to label a projectile threat with the
 * currently tracked target's entity type; {@code tick} is accepted for future
 * temporal arbitration and does not affect the current output. Overloads
 * without a player yaw assume yaw zero; the controller passes the current yaw,
 * and a NaN yaw keeps the historical {@code frontal=true} default.
 */
final class CombatThreatAggregator {
    private CombatThreatAggregator() {}

    static List<CombatThreat> aggregate(List<CombatTarget> targets) {
        return aggregate(targets, -1.0, -1, 0, 0.0);
    }

    static List<CombatThreat> aggregate(
            List<CombatTarget> targets, double projectileImpactTicks) {
        return aggregate(targets, projectileImpactTicks, -1, 0, 0.0);
    }

    static List<CombatThreat> aggregate(
            List<CombatTarget> targets,
            double projectileImpactTicks,
            int currentEntityId,
            int tick) {
        return aggregate(targets, projectileImpactTicks, currentEntityId, tick, 0.0);
    }

    static List<CombatThreat> aggregate(
            List<CombatTarget> targets,
            double projectileImpactTicks,
            int currentEntityId,
            int tick,
            double playerYaw) {
        List<CombatThreat> threats = new ArrayList<>();
        CombatTarget current = null;
        if (targets != null) {
            for (CombatTarget target : targets) {
                if (target == null || !target.alive()) {
                    continue;
                }
                if (target.entityId() == currentEntityId) {
                    current = target;
                }
                CombatThreat threat = highestThreatFor(target, playerYaw);
                if (threat != null) {
                    threats.add(threat);
                }
            }
        }
        if (projectileImpactTicks >= 0.0) {
            threats.add(new CombatThreat(
                    CombatThreat.Kind.PROJECTILE,
                    (int) Math.ceil(projectileImpactTicks),
                    true,
                    projectileImpactTicks <= CombatShield.WARMUP_TICKS,
                    current == null ? "" : current.type()));
        }
        return CombatThreatArbiter.order(threats);
    }

    private static CombatThreat highestThreatFor(CombatTarget target, double playerYaw) {
        if (target.creeper() && (target.swelling() || target.creeperFuseTicks() >= 0)) {
            return new CombatThreat(
                    CombatThreat.Kind.EXPLOSION,
                    target.creeperFuseTicks(),
                    true,
                    true,
                    target.type());
        }
        if (target.swinging()) {
            return new CombatThreat(
                    CombatThreat.Kind.MELEE,
                    -1,
                    isFrontal(target, playerYaw),
                    false,
                    target.type());
        }
        if (target.drawingRanged()
                && target.rangedDrawTicks() >= CombatShield.LATE_DRAW_TICKS) {
            return new CombatThreat(
                    CombatThreat.Kind.RANGED_DRAW,
                    Math.max(0, 20 - target.rangedDrawTicks()),
                    isFrontal(target, playerYaw),
                    false,
                    target.type());
        }
        if (target.rangedWeapon()) {
            return new CombatThreat(
                    CombatThreat.Kind.RANGED_WEAPON,
                    -1,
                    isFrontal(target, playerYaw),
                    false,
                    target.type());
        }
        return null;
    }

    private static boolean isFrontal(CombatTarget target, double playerYaw) {
        if (Double.isNaN(playerYaw)) {
            return true;
        }
        double bearing = CombatAim.bearingDegrees(
                (float) playerYaw, target.relativeX(), target.relativeZ());
        return CombatShield.blocksFrom(bearing);
    }
}
