package dev.silian.client;

/**
 * Pure M3c selection of the combat-navigation mode from the already-decided
 * {@link CombatPlan}. The controller keeps owning target/style/attack/shield;
 * this class only answers "should movement come from CHASE, HOLD, KITE,
 * RETREAT, or the existing local policy?".
 *
 * <p>Rules, in order:
 *
 * <ul>
 *   <li>No live target, an active blast creeper/EVADE, a swelling creeper
 *       inside the blast envelope, an exceeded leash or a target beyond the
 *       bounded capture distance keeps the existing local movement
 *       ({@link Mode#NONE}). A swelling secondary creeper is specifically a
 *       local-movement veto: the policy's attack-blast-volume rule requires
 *       non-zero spacing movement, and HOLD would stand in the blast.</li>
 *   <li>Low-health retreat is {@link Mode#RETREAT}; a creeper or a blast body
 *       keeps the existing creeper/escape movement instead.</li>
 *   <li>A creeper target is {@link Mode#KITE} only for the creeper hit-and-run
 *       retreat action ({@code CombatPlan.Action.RETREAT}); approach/attack
 *       ticks stay local so the creeper policy's own attack window is not
 *       replaced.</li>
 *   <li>Ranged style maintains the kite standoff with {@link Mode#KITE} while
 *       the target is visible; without real line of sight it closes with
 *       {@link Mode#CHASE} instead of kiting behind a wall.</li>
 *   <li>Melee/AXE style outside the hold band is {@link Mode#CHASE}, and inside
 *       {@link #holdBand} is {@link Mode#HOLD} (no route, no movement from the
 *       navigator) only when the target is actually visible. A target inside
 *       the band but behind a wall still needs a route around it, so it is
 *       {@link Mode#CHASE}.</li>
 * </ul>
 *
 * <p>The HOLD/CHASE boundary is the shared
 * {@link CombatAttackability#swing} gate, not the centre
 * {@link CombatReach#attackReach} budget. A target can be inside the centre
 * band but outside the AABB/vertical/LOS swing volume (a ledge or a wide
 * body); HOLD would stand there while C1B rejects every swing. Such targets
 * therefore CHASE and let the path/local step-up close the geometry.
 *
 * <p>Pure and stateless; it has no Minecraft/NeoForge dependency and does not
 * attack, aim, shield, use items or choose a weapon.
 */
final class CombatNavModeSelector {

    enum Mode {
        NONE,
        CHASE,
        HOLD,
        KITE,
        RETREAT
    }

    /**
     * Read-only inputs for one selection.
     *
     * @param retreating existing low-health retreat state
     * @param targetAlive current target alive fact
     * @param targetCreeper current target is a vanilla creeper
     * @param blastCreeper a swelling/blast creeper currently demands EVADE
     * @param swellingCreeperNearby a swelling creeper is inside its blast
     *     envelope (local movement required for attack-blast-volume spacing)
     * @param style policy style for this tick
     * @param action policy action for this tick
     * @param distance current eye-to-target distance
     * @param attackReach shared melee attack gate for the target
     * @param maxDistance bounded capture distance for navigator movement
     * @param withinLeash target inside the session radius leash
     * @param targetHasLos real target visibility fact (not a policy guess)
     * @param targetAttackable shared pre-swing AABB/vertical/LOS fact from
     *     {@link CombatAttackability#swing}; HOLD uses this, not the centre
     *     spacing budget
     */
    record Input(
            boolean retreating,
            boolean targetAlive,
            boolean targetCreeper,
            boolean blastCreeper,
            boolean swellingCreeperNearby,
            CombatPvpPolicy.Style style,
            CombatPlan.Action action,
            double distance,
            double attackReach,
            double maxDistance,
            boolean withinLeash,
            boolean targetHasLos,
            boolean targetAttackable) {

        /**
         * Shape before the shared attackability fact. Keeps source compatibility
         * for older tests/callers by deriving the old optimistic centre gate;
         * production callers must pass the explicit attackability fact.
         */
        Input(
                boolean retreating,
                boolean targetAlive,
                boolean targetCreeper,
                boolean blastCreeper,
                boolean swellingCreeperNearby,
                CombatPvpPolicy.Style style,
                CombatPlan.Action action,
                double distance,
                double attackReach,
                double maxDistance,
                boolean withinLeash,
                boolean targetHasLos) {
            this(
                    retreating,
                    targetAlive,
                    targetCreeper,
                    blastCreeper,
                    swellingCreeperNearby,
                    style,
                    action,
                    distance,
                    attackReach,
                    maxDistance,
                    withinLeash,
                    targetHasLos,
                    distance <= attackReach && targetHasLos);
        }

        /** Pre-LOS shape: no visibility/attackability fact available. */
        Input(
                boolean retreating,
                boolean targetAlive,
                boolean targetCreeper,
                boolean blastCreeper,
                boolean swellingCreeperNearby,
                CombatPvpPolicy.Style style,
                CombatPlan.Action action,
                double distance,
                double attackReach,
                double maxDistance,
                boolean withinLeash) {
            this(
                    retreating,
                    targetAlive,
                    targetCreeper,
                    blastCreeper,
                    swellingCreeperNearby,
                    style,
                    action,
                    distance,
                    attackReach,
                    maxDistance,
                    withinLeash,
                    true,
                    distance <= attackReach);
        }
    }

    private CombatNavModeSelector() {}

    static Mode select(Input input) {
        if (input == null || !input.targetAlive()) {
            return Mode.NONE;
        }
        if (input.swellingCreeperNearby()) {
            // The policy permits an attack at blast volume only while its
            // spacing movement is non-zero. Navigator movement (especially
            // HOLD) does not model the blast envelope, so keep this tick local.
            return Mode.NONE;
        }
        if (input.retreating()) {
            return input.targetCreeper() || input.blastCreeper()
                    ? Mode.NONE
                    : Mode.RETREAT;
        }
        if (input.blastCreeper()) {
            // Creeper blast escape/EVADE keeps the existing local sprint or
            // shield fallback; a path route would be slower and less direct.
            return Mode.NONE;
        }
        if (!input.withinLeash()) {
            return Mode.NONE;
        }
        if (input.distance() > input.maxDistance()) {
            // The immutable capture is bounded; beyond it the local approach
            // keeps closing the gap and a route would immediately be stale.
            return Mode.NONE;
        }
        CombatPvpPolicy.Style style = input.style();
        CombatPlan.Action action = input.action();
        if (input.targetCreeper()) {
            return action == CombatPlan.Action.RETREAT ? Mode.KITE : Mode.NONE;
        }
        if (style == CombatPvpPolicy.Style.RANGED) {
            // A shot needs real line of sight. Without it, close the distance
            // (the path goal is a LOS cell) instead of kiting along the wall.
            return input.targetHasLos() ? Mode.KITE : Mode.CHASE;
        }
        if (style != CombatPvpPolicy.Style.MELEE
                && style != CombatPvpPolicy.Style.AXE) {
            return Mode.NONE;
        }
        if (action != CombatPlan.Action.MELEE) {
            return Mode.NONE;
        }
        return input.targetAttackable() ? Mode.HOLD : Mode.CHASE;
    }
}
