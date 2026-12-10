package dev.silian.client;

/** Pure classification of a damage source for auto-retaliation. */
final class CombatDamageSource {
    private CombatDamageSource() {}

    static boolean isPlayer(
            boolean sourceEntityIsPlayer,
            boolean directEntityIsProjectile,
            boolean projectileOwnerIsPlayer,
            boolean sourceEntityIsPrimedTnt,
            boolean primedTntOwnerIsPlayer,
            boolean sourceEntityIsAreaEffectCloud,
            boolean areaEffectCloudOwnerIsPlayer) {
        return sourceEntityIsPlayer
                || (directEntityIsProjectile && projectileOwnerIsPlayer)
                || (sourceEntityIsPrimedTnt && primedTntOwnerIsPlayer)
                || (sourceEntityIsAreaEffectCloud && areaEffectCloudOwnerIsPlayer);
    }
}
