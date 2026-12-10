package dev.silian.client;

/**
 * Compulsory offense axis of a combat session: what a mode may use as its
 * <em>proactive</em> offense.
 *
 * <p>{@link #MELEE} never starts a ranged action (a live draw is cancelled),
 * {@link #RANGED} is a ranged-only offense whose melee swing is an emergency
 * fallback and never a proactive choice, and {@link #MIXED} treats both as
 * first-class. The shield is a separate {@link ShieldPolicy} axis; neither axis
 * is derived from the legacy {@code loadout} weapon filter.
 */
public enum CombatStance {
    MELEE("melee"),
    RANGED("ranged"),
    MIXED("mixed");

    private final String id;

    CombatStance(String id) {
        this.id = id;
    }

    public String id() {
        return id;
    }

    /** True when melee is part of this stance's proactive offense. */
    public boolean proactiveMelee() {
        return this != RANGED;
    }

    /** True when a ranged action can be chosen proactively. */
    public boolean allowsRanged() {
        return this != MELEE;
    }
}
