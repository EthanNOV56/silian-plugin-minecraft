package dev.silian.client;

/**
 * Pure pre-draw distance budget for bow/crossbow commits. The enemy reach and
 * the draw-safe ring come from {@link CombatReach}; this class only turns a
 * current distance, a draw duration and a closing speed into a feasibility
 * decision.
 */
final class CombatRangedBudget {
    /** Legacy ordinary melee reach; duel budget must not change with CombatReach. */
    private static final double LEGACY_MELEE_REACH = 3.5;
    /** Legacy ranged-threat reach; duel budget must not change with CombatReach. */
    private static final double LEGACY_RANGED_REACH = 8.0;

    private CombatRangedBudget() {}

    /**
     * Duel-only reach snapshot kept identical to the pre-CombatReach policy.
     * PvP behaviour is intentionally frozen until the duel spacing path adopts
     * the shared bands.
     */
    static double legacyEnemyReach(CombatTarget target) {
        if (target == null) {
            return LEGACY_MELEE_REACH;
        }
        if (target.creeper()) {
            return CombatCreeperPolicy.blastRadius(target.creeperPowered())
                    + SimplePvePolicy.CLOSE_MARGIN;
        }
        if (target.rangedWeapon() || target.drawingRanged()) {
            return LEGACY_RANGED_REACH;
        }
        return LEGACY_MELEE_REACH;
    }

    /** Legacy duel draw budget: unchanged from the pre-CombatReach policy. */
    static boolean legacyExpectedDistanceAllows(double expectedDistance, CombatTarget target) {
        return expectedDistance > legacyEnemyReach(target) + CombatReach.DRAW_CLEARANCE;
    }

    /**
     * Reach that matters for a target: creeper uses its blast radius, a ranged
     * attacker uses its shooting threat, everything else uses the conservative
     * melee envelope from {@link CombatReach}.
     */
    static double enemyReach(CombatTarget target) {
        return CombatReach.enemyThreatReach(target);
    }

    /** The full draw must finish beyond the bow band's inner edge. */
    static boolean expectedDistanceAllows(double expectedDistance, CombatTarget target) {
        return expectedDistanceAllows(
                expectedDistance, target, CombatLoadout.RangedChoice.BOW);
    }

    static boolean expectedDistanceAllows(
            double expectedDistance,
            CombatTarget target,
            CombatLoadout.RangedChoice choice) {
        CombatReach.Band band = CombatReach.rangedBand(target, choice);
        return band.exists() && expectedDistance > band.inner();
    }

    /**
     * Pure feasibility for entering a draw from already-sampled facts. The
     * target closes at {@code closingSpeed} when that is observable, otherwise
     * its movement-speed attribute is used; the player is assumed to stand
     * still while aiming (conservative).
     */
    static boolean expectedDistanceAllows(
            CombatTarget target, int drawTicks, double closingSpeed) {
        return expectedDistanceAllows(
                target, drawTicks, closingSpeed, CombatLoadout.RangedChoice.BOW);
    }

    static boolean expectedDistanceAllows(
            CombatTarget target,
            int drawTicks,
            double closingSpeed,
            CombatLoadout.RangedChoice choice) {
        if (target == null) {
            return false;
        }
        double enemySpeed = closingSpeed > 1.0E-6
                ? closingSpeed
                : Math.max(0.0, target.movementSpeed());
        double expectedDistance = target.distance() - enemySpeed * Math.max(0, drawTicks);
        return expectedDistanceAllows(expectedDistance, target, choice);
    }
}
