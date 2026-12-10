package dev.silian.client;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Pure, deterministic threat-to-intent ranking. It performs no world reads,
 * no state mutation and no randomness: the same threat list always produces the
 * same intent list. Phase 1 of the combat refactor uses it as a diagnostic
 * seam only; the controller still executes the existing shield/attack logic.
 *
 * <p>Priority follows the threat kind: explosion 0, projectile 1, melee 2,
 * ranged draw 3, ranged weapon 4. Lower values are more urgent. Within one
 * kind, estimates are ordered by {@code ticksUntilImpact} ascending, with
 * unknown ticks (-1) last; ties fall back to source type and kind for stable
 * ordering.
 */
final class CombatThreatArbiter {
    private static final Comparator<CombatThreat> THREAT_ORDER =
            Comparator.comparingInt((CombatThreat threat) -> priority(threat.kind()))
                    .thenComparingInt(CombatThreatArbiter::impactTicks)
                    .thenComparing(CombatThreat::sourceType)
                    .thenComparingInt(threat -> threat.kind().ordinal());

    private CombatThreatArbiter() {}

    /**
     * Sorts threats by the same deterministic priority order used by
     * {@link #rank(List)}; null threats/kinds are dropped.
     */
    static List<CombatThreat> order(List<CombatThreat> threats) {
        if (threats == null || threats.isEmpty()) {
            return List.of();
        }
        List<CombatThreat> ordered = new ArrayList<>(threats.size());
        for (CombatThreat threat : threats) {
            if (threat != null && threat.kind() != null) {
                ordered.add(threat);
            }
        }
        if (ordered.isEmpty()) {
            return List.of();
        }
        ordered.sort(THREAT_ORDER);
        return List.copyOf(ordered);
    }

    /** Sorts threats and maps each to a defense intent; empty input -> empty. */
    static List<CombatIntent> rank(List<CombatThreat> threats) {
        List<CombatThreat> ordered = order(threats);
        if (ordered.isEmpty()) {
            return List.of();
        }
        List<CombatIntent> intents = new ArrayList<>(ordered.size());
        for (CombatThreat threat : ordered) {
            intents.add(toIntent(threat));
        }
        return List.copyOf(intents);
    }

    /** The most urgent intent, if any threat exists. */
    static Optional<CombatIntent> highest(List<CombatThreat> threats) {
        List<CombatIntent> ranked = rank(threats);
        return ranked.isEmpty() ? Optional.empty() : Optional.of(ranked.get(0));
    }

    /** Threat-kind priority; lower is more urgent. */
    static int priority(CombatThreat.Kind kind) {
        if (kind == null) {
            return Integer.MAX_VALUE;
        }
        return switch (kind) {
            case EXPLOSION -> 0;
            case PROJECTILE -> 1;
            case MELEE -> 2;
            case RANGED_DRAW -> 3;
            case RANGED_WEAPON -> 4;
        };
    }

    /** Defense intent selected for a threat kind in phase 1. */
    static CombatIntent.Kind defenseIntent(CombatThreat.Kind kind) {
        if (kind == null) {
            return CombatIntent.Kind.APPROACH;
        }
        return switch (kind) {
            case EXPLOSION -> CombatIntent.Kind.KITE;
            case PROJECTILE -> CombatIntent.Kind.PARRY;
            case MELEE -> CombatIntent.Kind.SHIELD;
            case RANGED_DRAW -> CombatIntent.Kind.PARRY;
            case RANGED_WEAPON -> CombatIntent.Kind.SHIELD;
        };
    }

    private static int impactTicks(CombatThreat threat) {
        return threat.ticksUntilImpact() < 0
                ? Integer.MAX_VALUE
                : threat.ticksUntilImpact();
    }

    private static CombatIntent toIntent(CombatThreat threat) {
        String reason = threat.kind()
                + " ticks="
                + threat.ticksUntilImpact()
                + " frontal="
                + threat.frontal()
                + " lethal="
                + threat.lethal()
                + " source="
                + threat.sourceType();
        return new CombatIntent(
                defenseIntent(threat.kind()), priority(threat.kind()), reason);
    }
}
