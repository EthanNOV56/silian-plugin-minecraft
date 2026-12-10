package dev.silian.client;

/**
 * Pure survival-hazard policy shared by the break, pickup, place, craft and
 * smelt bodies. It replaces the previous "any missing health means damaged"
 * gate, which stopped every block action after a single point of damage until
 * the player was fully healed.
 *
 * <p>The persistent reason is {@code low_health}: health at or below half of
 * max health, or at or below three hearts (6.0 health points), whichever is
 * higher, capped one point below max health so a tiny modded health pool is not
 * always "low". The transient reason is {@code hurt}: vanilla
 * {@code hurtTime > 0} (the 10-tick damage flash). A one-point hit at full
 * health therefore only blocks while {@code hurtTime} is counting down, and a
 * normal break/place/pickup start succeeds again right after it expires.
 */
final class SurvivalHazardPolicy {
    static final String LOW_HEALTH = "low_health";
    static final String HURT = "hurt";
    /** Three vanilla hearts, in health points. */
    static final float LOW_HEALTH_ABSOLUTE = 6.0F;
    static final float LOW_HEALTH_FRACTION = 0.5F;

    private SurvivalHazardPolicy() {}

    /**
     * Returns {@code low_health}, {@code hurt} or {@code null} when the player
     * may act. {@code low_health} always wins because it is persistent; the
     * transient hurt gate only applies while vanilla {@code hurtTime} is
     * positive.
     */
    static String hazardReason(float health, float maxHealth, int hurtTime) {
        if (health <= lowHealthThreshold(maxHealth)) {
            return LOW_HEALTH;
        }
        if (hurtTime > 0) {
            return HURT;
        }
        return null;
    }

    /**
     * Low-health threshold: {@code max(maxHealth * 0.5, 6)}, capped at
     * {@code maxHealth - 1} (and never below zero) so full health is always
     * considered healthy.
     */
    static float lowHealthThreshold(float maxHealth) {
        if (!(maxHealth > 0.0F)) {
            return 0.0F;
        }
        float threshold = Math.max(maxHealth * LOW_HEALTH_FRACTION, LOW_HEALTH_ABSOLUTE);
        return Math.max(0.0F, Math.min(threshold, maxHealth - 1.0F));
    }
}
