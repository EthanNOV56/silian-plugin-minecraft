package dev.silian.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Pure multi-target primary selector. It ranks scan candidates by target
 * class, then within melee-ish classes prioritizes a clearly faster target,
 * then distance, health and entity id. It applies a 1.5-block same-type
 * hysteresis: the current target is kept unless another same-type candidate is
 * at least 1.5 blocks closer, or another candidate is at least 0.05 faster and
 * not more than three blocks farther. A different type that is simply nearer
 * can still replace the current target.
 *
 * <p>The target class order is deliberately different from the defensive
 * {@link CombatThreatArbiter}: late ranged draw 1, held ranged weapon 2,
 * fast melee 3, melee swing 4, normal 5. A skeleton holding or drawing a bow
 * therefore outranks any fast or swinging melee mob. Creeper target selection
 * has no special class: it competes by movement speed, swing state and
 * distance like any other target. {@code tick} is accepted for future temporal
 * policy and does not affect the current result.
 */
final class CombatTargetSelector {
    static final int PRIORITY_RANGED_DRAW = 1;
    static final int PRIORITY_RANGED_WEAPON = 2;
    static final int PRIORITY_FAST_MELEE = 3;
    static final int PRIORITY_MELEE = 4;
    static final int PRIORITY_NORMAL = 5;
    static final double HYSTERESIS_DISTANCE = 1.5;
    static final double FAST_MELEE_SPEED = 0.30;
    static final double SPEED_SWITCH_DELTA = 0.05;
    static final double SPEED_SWITCH_DISTANCE_MARGIN = 3.0;
    /**
     * A melee hostile this close (eye to centre, inside sword reach) may get
     * temporary self-defence priority, but only while no ranged primary can
     * still see the player.
     */
    static final double SELF_DEFENCE_RADIUS = 6.0;
    /** A swinging melee hostile is also an immediate threat in this radius. */
    static final double SELF_DEFENCE_SWING_RADIUS = 6.0;
    /** Keep the melee engagement while the threat is still inside this band. */
    static final double SELF_DEFENCE_RELEASE_RADIUS = 6.5;
    /** Only outrank a ranged primary that is still outside attack reach. */
    static final double SELF_DEFENCE_PRIMARY_DISTANCE = 3.0;

    record Selection(
            CombatTarget primary,
            List<CombatTarget> secondary,
            boolean retained,
            String reason) {
        Selection {
            secondary = secondary == null ? List.of() : List.copyOf(secondary);
            reason = reason == null ? "" : reason;
        }

        static Selection empty() {
            return new Selection(null, List.of(), false, "no_candidates");
        }
    }

    private static final Comparator<CombatTarget> ORDER =
            Comparator.comparingInt(CombatTargetSelector::priority)
                    .thenComparingDouble(CombatTarget::distance)
                    .thenComparingDouble(CombatTarget::health)
                    .thenComparingInt(CombatTarget::entityId);

    private CombatTargetSelector() {}

    static Selection select(List<CombatTarget> candidates, int currentEntityId, int tick) {
        List<CombatTarget> live = new ArrayList<>();
        if (candidates != null) {
            for (CombatTarget target : candidates) {
                if (target != null && target.alive() && target.health() > 0.0F) {
                    live.add(target);
                }
            }
        }
        if (live.isEmpty()) {
            return new Selection(
                    null, List.of(), false, candidates == null ? "no_candidates" : "no_live_targets");
        }
        live.sort(ORDER);
        CombatTarget best = live.get(0);
        // Self-defence seam: a melee hostile that is actually touching or
        // swinging at the player may be attacked while it is the immediate
        // threat, but only when the ranged primary cannot see the player (no
        // LOS) or its shot is body-blocked by that same melee hostile. A
        // visible, distant skeleton stays the primary: standing on the zombie
        // and trading hits while the skeleton shoots is exactly the reported
        // regression. Once the zombie dies/leaves the skeleton returns as the
        // normal class leader; while the zombie still blocks its shot the
        // zombie remains a legal self-defence target.
        CombatTarget immediate = immediateThreat(live);
        if (immediate != null
                && priority(best) <= PRIORITY_RANGED_WEAPON
                && best.distance() > SELF_DEFENCE_PRIMARY_DISTANCE) {
            // The nearby melee body is the actual threat now. Do not let a
            // distant bow's line of sight keep the bot drawing at 20 blocks
            // while the zombie is already inside 4.5.
            return new Selection(
                    immediate, others(live, immediate), false, "self_defence");
        }
        CombatTarget current = findById(live, currentEntityId);
        if (current != null
                && current.monster()
                && !current.player()
                && !current.creeper()
                && !current.rangedWeapon()
                && !current.drawingRanged()
                && current.distance() <= SELF_DEFENCE_RELEASE_RADIUS
                && priority(best) <= PRIORITY_RANGED_WEAPON
                && best.distance() > SELF_DEFENCE_PRIMARY_DISTANCE) {
            // Hysteresis: after the swap, keep the melee target until it is
            // beyond the release band; otherwise a step back to 4.6 would
            // immediately re-lock the bow.
            return new Selection(current, others(live, current), true, "self_defence_hold");
        }
        if (current == null) {
            CombatTarget leader = classLeader(live, priority(best));
            return new Selection(leader, others(live, leader), false, "best_available");
        }
        int currentPriority = priority(current);
        int bestPriority = priority(best);
        if (bestPriority < currentPriority) {
            CombatTarget leader = classLeader(live, bestPriority);
            return new Selection(leader, others(live, leader), false, "higher_priority");
        }
        if (bestPriority == currentPriority) {
            CombatTarget faster = fasterCandidate(live, current);
            if (faster != null) {
                return new Selection(faster, others(live, faster), false, "faster_same_class");
            }
            boolean sameType = best.type() != null && best.type().equals(current.type());
            if (!sameType && best.distance() < current.distance()) {
                return new Selection(best, others(live, best), false, "nearer_other_type");
            }
            if (sameType && best.distance() <= current.distance() - HYSTERESIS_DISTANCE) {
                return new Selection(best, others(live, best), false, "nearer_same_class");
            }
        }
        return new Selection(current, others(live, current), true, "retained_current");
    }

    private static CombatTarget immediateThreat(List<CombatTarget> live) {
        CombatTarget best = null;
        for (CombatTarget target : live) {
            if (target.player()
                    || target.creeper()
                    || target.rangedWeapon()
                    || target.drawingRanged()
                    || !target.monster()
                    || target.distance() > SELF_DEFENCE_SWING_RADIUS) {
                continue;
            }
            boolean touching = target.distance() <= SELF_DEFENCE_RADIUS;
            boolean attacking = target.swinging()
                    && target.distance() <= SELF_DEFENCE_SWING_RADIUS;
            if (!touching && !attacking) {
                continue;
            }
            if (best == null || ORDER.compare(target, best) < 0) {
                best = target;
            }
        }
        return best;
    }

    /** Target class; lower is more urgent. */
    static int priority(CombatTarget target) {
        if (target == null) {
            return PRIORITY_NORMAL;
        }
        if (target.drawingRanged()
                && target.rangedDrawTicks() >= CombatShield.LATE_DRAW_TICKS) {
            return PRIORITY_RANGED_DRAW;
        }
        if (target.rangedWeapon()) {
            return PRIORITY_RANGED_WEAPON;
        }
        if (target.movementSpeed() >= FAST_MELEE_SPEED) {
            return PRIORITY_FAST_MELEE;
        }
        if (target.swinging()) {
            return PRIORITY_MELEE;
        }
        return PRIORITY_NORMAL;
    }

    /**
     * Picks the same-class candidate by nearest distance, unless a clearly
     * faster one is within the acceptable distance margin. Ranged classes
     * never use speed to cross their safety ordering.
     */
    private static CombatTarget classLeader(List<CombatTarget> live, int classPriority) {
        CombatTarget nearest = null;
        CombatTarget fastest = null;
        for (CombatTarget target : live) {
            if (priority(target) != classPriority) {
                continue;
            }
            if (nearest == null || ORDER.compare(target, nearest) < 0) {
                nearest = target;
            }
            if (fastest == null
                    || target.movementSpeed() > fastest.movementSpeed()
                    || (target.movementSpeed() == fastest.movementSpeed()
                            && ORDER.compare(target, fastest) < 0)) {
                fastest = target;
            }
        }
        if (nearest == null || fastest == null || !isMeleeClass(classPriority)) {
            return nearest;
        }
        if (fastest.movementSpeed() >= nearest.movementSpeed() + SPEED_SWITCH_DELTA
                && fastest.distance()
                        <= nearest.distance() + SPEED_SWITCH_DISTANCE_MARGIN) {
            return fastest;
        }
        return nearest;
    }

    /** A same-class candidate that is clearly faster and not too far away. */
    private static CombatTarget fasterCandidate(List<CombatTarget> live, CombatTarget current) {
        if (!isMeleeClass(priority(current))) {
            return null;
        }
        CombatTarget faster = null;
        for (CombatTarget target : live) {
            if (target.entityId() == current.entityId()
                    || priority(target) != priority(current)
                    || target.movementSpeed() < current.movementSpeed() + SPEED_SWITCH_DELTA
                    || target.distance()
                            > current.distance() + SPEED_SWITCH_DISTANCE_MARGIN) {
                continue;
            }
            if (faster == null
                    || target.movementSpeed() > faster.movementSpeed()
                    || (target.movementSpeed() == faster.movementSpeed()
                            && ORDER.compare(target, faster) < 0)) {
                faster = target;
            }
        }
        return faster;
    }

    private static boolean isMeleeClass(int priority) {
        return priority >= PRIORITY_FAST_MELEE;
    }

    private static CombatTarget findById(List<CombatTarget> targets, int entityId) {
        for (CombatTarget target : targets) {
            if (target.entityId() == entityId) {
                return target;
            }
        }
        return null;
    }

    private static List<CombatTarget> others(List<CombatTarget> targets, CombatTarget primary) {
        List<CombatTarget> result = new ArrayList<>(Math.max(0, targets.size() - 1));
        for (CombatTarget target : targets) {
            if (target.entityId() != primary.entityId()) {
                result.add(target);
            }
        }
        return List.copyOf(result);
    }
}
