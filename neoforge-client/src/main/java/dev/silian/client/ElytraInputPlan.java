package dev.silian.client;

/**
 * One-tick vanilla input plan produced by {@link ElytraController} and applied
 * by {@link LocalPlayerController} on {@code MovementInputUpdateEvent}.
 *
 * <p>{@code jump} drives the elytra takeoff press/release edge (vanilla only
 * sends START_FALL_FLYING on a jump edge while airborne); {@code yaw}/
 * {@code pitch} are the look targets for a glide/land pulse. A null yaw/pitch
 * means "do not write rotation this tick". The plan never carries a velocity,
 * packet payload or destination beyond the fixed landing stand exposed for
 * diagnostics.
 */
record ElytraInputPlan(boolean jump, Float yaw, Float pitch, long remainingMs) {
    static ElytraInputPlan jump(boolean jump) {
        return new ElytraInputPlan(jump, null, null, 0L);
    }

    boolean rotating() {
        return yaw != null && pitch != null;
    }
}
