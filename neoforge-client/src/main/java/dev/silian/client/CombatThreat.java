package dev.silian.client;

/**
 * Pure per-tick threat fact used by the combat refactor seam. It contains no
 * world objects, coordinates, UUIDs, player names or entity ids: only the
 * threat kind, an optional impact estimate, the facing/lethality flags and the
 * source entity type id (the currently tracked target's type, or empty when
 * unknown). {@code ticksUntilImpact == -1} means unknown.
 */
record CombatThreat(
        Kind kind,
        int ticksUntilImpact,
        boolean frontal,
        boolean lethal,
        String sourceType) {

    enum Kind {
        EXPLOSION,
        PROJECTILE,
        MELEE,
        RANGED_DRAW,
        RANGED_WEAPON
    }

    CombatThreat {
        sourceType = sourceType == null ? "" : sourceType;
    }
}
