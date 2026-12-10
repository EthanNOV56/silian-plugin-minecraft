package dev.silian.client.nav;

/**
 * High-level combat movement intent consumed by {@link CombatNavigator}.
 *
 * <p>The mode is supplied by the caller each tick; {@code CombatNavigator} does
 * not choose it from a target profile and performs no attack, aim, shield, item,
 * or camera decision. M3a only turns the intent into a navigation route and a
 * per-tick {@link NavInput}.
 *
 * <ul>
 *   <li>{@link #CHASE}: approach the target until the configured hold band is
 *       reached.</li>
 *   <li>{@link #HOLD}: do not move and do not plan.</li>
 *   <li>{@link #KITE}: move to the configured standoff distance from the target,
 *       moving away when too close and closing when too far.</li>
 *   <li>{@link #RETREAT}: move radially away from the target until at least the
 *       configured retreat distance is reached.</li>
 * </ul>
 */
public enum CombatNavMode {
    /** Approach the target. */
    CHASE,
    /** Hold position without planning or moving. */
    HOLD,
    /** Maintain a standoff distance from the target. */
    KITE,
    /** Increase the distance from the target. */
    RETREAT
}
