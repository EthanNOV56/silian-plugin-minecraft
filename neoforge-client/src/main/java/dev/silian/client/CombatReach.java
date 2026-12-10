package dev.silian.client;

/**
 * Pure engagement-distance math built only from already-sampled
 * {@link CombatTarget} facts. It has no Minecraft access and no state; the
 * controller uses it for PvE ranged feasibility, and the duel spacing path can
 * consume the same bands later.
 *
 * <p>All distances are the eye-to-target-centre {@code CombatTarget.distance}
 * value. Vanilla player attack reach is 3.0 blocks plus the target half width;
 * a mob's melee envelope is approximated from its half width, the vanilla mob
 * attack-reach padding (0.83), the player half width and a conservative
 * sqrt(2) AABB envelope. A creeper's threat is its blast radius, and a target
 * holding/drawing a bow is at least {@link #ENEMY_RANGED_THREAT} away.
 *
 * <p>A {@link Band} is a safe interval. The melee band is {@code [enemy reach
 * + margin, attackReach]} — the outer edge is the actual swing gate, so a
 * non-empty band is always attackable. {@code exists == false} means there is
 * no distance where the exchange is both safe and attackable: a melee band can
 * be empty because the enemy out-reaches us (wide body, creeper blast, equal
 * player duel), in which case PvE uses ranged/retreat/trade instead of
 * standing in a band it cannot swing from. A ranged band can be empty when the
 * target is too wide to ever clear its reach inside the kite cap.
 */
final class CombatReach {
    /** Vanilla player entity attack reach. */
    static final double PLAYER_MELEE_REACH = 3.0;
    /** Vanilla mob melee attack-reach padding. */
    static final double MOB_MELEE_REACH = 0.83;
    static final double PLAYER_HALF_WIDTH = 0.3;
    static final double DEFAULT_TARGET_HALF_WIDTH = 0.3;
    /** Conservative diagonal AABB envelope. */
    static final double ENVELOPE = Math.sqrt(2.0);
    static final double ENVELOPE_MARGIN = 0.25;
    /** Extra clearance beyond the enemy threat for a melee band. */
    static final double MELEE_SAFE_MARGIN = 0.25;
    /**
     * Safety margin below our maximum melee reach. The shared melee band ends
     * exactly here so spacing and the attack gate can never disagree: a band
     * that exists is always attackable at its outer edge.
     */
    static final double ATTACK_MARGIN = 0.10;
    /** The full draw must finish this far beyond the enemy threat. */
    static final double DRAW_CLEARANCE = 0.75;
    /** Conservative ranged-threat reach for a bow/crossbow holder. */
    static final double ENEMY_RANGED_THREAT = 8.0;
    /** Outer kite cap for a bow. */
    static final double BOW_OUTER = 18.0;
    /** A crossbow keeps its draw-safe ring further out. */
    static final double CROSSBOW_OUTER = 24.0;

    record Band(double inner, double outer, boolean exists) {
        static final Band NONE = new Band(0.0, 0.0, false);
    }

    private CombatReach() {}

    /** Our melee centre reach against this target (vanilla reach + half width). */
    static double myMeleeReach(CombatTarget target) {
        return PLAYER_MELEE_REACH + halfWidth(target);
    }

    /**
     * The farthest distance at which we actually swing. This is the single
     * shared attack gate; {@link #meleeBand} ends here, so a non-empty band is
     * always attackable at its outer edge.
     */
    static double attackReach(CombatTarget target) {
        return myMeleeReach(target) - ATTACK_MARGIN;
    }

    /**
     * The enemy's melee centre reach. Players use the symmetric vanilla reach;
     * mobs add their half width, the vanilla attack-reach padding and the
     * player half width, then scale by the diagonal envelope and margin.
     */
    static double enemyMeleeReach(CombatTarget target) {
        if (target == null) {
            return PLAYER_MELEE_REACH + PLAYER_HALF_WIDTH;
        }
        if (target.player()) {
            return PLAYER_MELEE_REACH + PLAYER_HALF_WIDTH;
        }
        return (halfWidth(target) + MOB_MELEE_REACH + PLAYER_HALF_WIDTH) * ENVELOPE
                + ENVELOPE_MARGIN;
    }

    /** Ranged threat reach for a target that holds or draws a ranged weapon. */
    static double enemyRangedThreat(CombatTarget target) {
        if (target == null) {
            return 0.0;
        }
        return target.rangedWeapon() || target.drawingRanged()
                ? ENEMY_RANGED_THREAT
                : 0.0;
    }

    /**
     * The reach that actually threatens us: creeper blast, ranged weapon or
     * melee envelope, whichever is largest.
     */
    static double enemyThreatReach(CombatTarget target) {
        if (target == null) {
            return 0.0;
        }
        double threat = target.creeper()
                ? CombatCreeperPolicy.blastRadius(target.creeperPowered())
                        + SimplePvePolicy.CLOSE_MARGIN
                : enemyMeleeReach(target);
        return Math.max(threat, enemyRangedThreat(target));
    }

    /**
     * Safe melee band {@code [enemy threat + margin, attackReach]}; empty for
     * creepers, out-reaching bodies and equal-reach duels. The outer edge is the
     * attack gate, not the theoretical {@link #myMeleeReach}, so a body in the
     * band is always swingable.
     */
    static Band meleeBand(CombatTarget target) {
        double outer = attackReach(target);
        double inner = enemyThreatReach(target) + MELEE_SAFE_MARGIN;
        return new Band(inner, outer, inner < outer);
    }

    static Band bowBand(CombatTarget target) {
        return rangedBand(target, CombatLoadout.RangedChoice.BOW);
    }

    static Band crossbowBand(CombatTarget target) {
        return rangedBand(target, CombatLoadout.RangedChoice.CROSSBOW);
    }

    /**
     * Draw-safe ranged ring: the full draw has to finish beyond the enemy
     * threat plus {@link #DRAW_CLEARANCE}; the outer cap is the kite limit.
     */
    static Band rangedBand(CombatTarget target, CombatLoadout.RangedChoice choice) {
        double outer = choice == CombatLoadout.RangedChoice.CROSSBOW
                ? CROSSBOW_OUTER
                : BOW_OUTER;
        double inner = enemyThreatReach(target) + DRAW_CLEARANCE;
        return new Band(inner, outer, inner < outer);
    }

    static double halfWidth(CombatTarget target) {
        if (target == null || target.width() <= 0.0) {
            return DEFAULT_TARGET_HALF_WIDTH;
        }
        return target.width() / 2.0;
    }
}
