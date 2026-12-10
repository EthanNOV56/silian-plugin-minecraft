package dev.silian.client;

/**
 * Compulsory shield axis of a combat session, independent of the offense
 * {@link CombatStance}. {@link #ALLOWED} keeps the existing reactive parry and
 * late-draw guard; {@link #NEVER} forbids every shield raise and releases a
 * shield that is already active, even when an offhand shield is present.
 */
public enum ShieldPolicy {
    NEVER("never", false),
    ALLOWED("allowed", true);

    private final String id;
    private final boolean allowsShield;

    ShieldPolicy(String id, boolean allowsShield) {
        this.id = id;
        this.allowsShield = allowsShield;
    }

    public String id() {
        return id;
    }

    public boolean allowsShield() {
        return allowsShield;
    }
}
