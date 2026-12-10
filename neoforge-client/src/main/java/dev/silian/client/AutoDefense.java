package dev.silian.client;

import java.util.List;
import java.util.UUID;

/** Pure idle-attacker selection for auto-retaliation/defense. */
final class AutoDefense {
    static final int SCAN_RADIUS = 64;
    static final double MELEE_RANGE = 4.5;
    static final double RANGED_RANGE = 64.0;

    static final double HURT_MELEE_RANGE = 4.5;
    static final double HURT_RANGED_MIN = 16.0;

    private AutoDefense() {}

    /**
     * Hurt-edge fallback when the game did not report a player attacker:
     * incoming projectile -> nearest visible player in 16..64; otherwise the
     * nearest player within melee range. Environmental damage with no player
     * returns null.
     */
    static CombatTarget selectHurtFallback(
            List<CombatTarget> targets, boolean incomingProjectile, UUID selfUuid) {
        if (targets == null) {
            return null;
        }
        CombatTarget best = null;
        for (CombatTarget target : targets) {
            if (target == null
                    || !target.player()
                    || !target.alive()
                    || target.uuid() == null
                    || target.uuid().equals(selfUuid)) {
                continue;
            }
            double distance = target.distance();
            if (incomingProjectile) {
                if (distance < HURT_RANGED_MIN
                        || distance > RANGED_RANGE
                        || !target.hasLos()) {
                    continue;
                }
            } else if (distance > HURT_MELEE_RANGE) {
                continue;
            }
            if (best == null || distance < best.distance()) {
                best = target;
            }
        }
        return best;
    }

    /**
     * A projectile owner wins even when it is not currently swinging/drawing
     * and no damage was taken. Otherwise the nearest visible player melee
     * swing (<=4.5) or bow/crossbow draw (<=64) is selected.
     */
    /** Nearest alive player aiming a bow/crossbow at us; no melee swing. */
    static CombatTarget selectRangedAimer(List<CombatTarget> targets, UUID selfUuid) {
        if (targets == null || targets.isEmpty()) {
            return null;
        }
        CombatTarget best = null;
        for (CombatTarget target : targets) {
            if (target == null
                    || !target.player()
                    || !target.alive()
                    || target.uuid() == null
                    || target.uuid().equals(selfUuid)
                    || target.distance() > RANGED_RANGE
                    || !(target.drawingRanged()
                            || (target.crossbowWeapon() && target.crossbowCharged()))
                    || !target.aimingAtPlayer()
                    || !target.hasLos()) {
                continue;
            }
            if (best == null || target.distance() < best.distance()) {
                best = target;
            }
        }
        return best;
    }

    static CombatTarget selectAttacker(
            List<CombatTarget> targets,
            CombatBody.ProjectileThreat threat,
            UUID selfUuid) {
        if (targets == null || targets.isEmpty()) {
            return null;
        }
        if (threat != null
                && threat.impactTicks() >= 0.0
                && threat.ownerUuid() != null
                && !threat.ownerUuid().equals(selfUuid)) {
            for (CombatTarget target : targets) {
                if (target != null
                        && target.player()
                        && target.alive()
                        && target.uuid() != null
                        && target.uuid().equals(threat.ownerUuid())
                        && target.distance() <= RANGED_RANGE) {
                    return target;
                }
            }
        }
        CombatTarget best = null;
        for (CombatTarget target : targets) {
            if (target == null
                    || !target.player()
                    || !target.alive()
                    || target.distance() > RANGED_RANGE) {
                continue;
            }
            boolean melee = target.swinging()
                    && target.aimingAtPlayer()
                    && target.hasLos()
                    && target.distance() <= MELEE_RANGE;
            boolean ranged = (target.drawingRanged() || target.crossbowWeapon())
                    && target.aimingAtPlayer()
                    && target.hasLos()
                    && target.distance() <= RANGED_RANGE;
            if (!melee && !ranged) {
                continue;
            }
            if (best == null || target.distance() < best.distance()) {
                best = target;
            }
        }
        return best;
    }
}
