package dev.silian.client;

/**
 * One-tick vanilla input plan produced by {@link VehicleController} and written
 * by {@link LocalPlayerController}. It only describes the rumble of Input
 * fields (up/down/left/right/jump/sneak); it carries no Minecraft reference so
 * the controller stays unit-testable.
 *
 * <p>{@code sneak} is the dismount plan: the vanilla passenger input packet
 * carries the sneak flag, and the server's {@code Player.rideTick} turns that
 * into {@code stopRiding}. It is never combined with steering, because a
 * dismount clears the control latch first.
 */
record VehicleInputPlan(
        boolean forward,
        boolean back,
        boolean left,
        boolean right,
        boolean jump,
        boolean sneak,
        long remainingMs) {
    static final VehicleInputPlan DISMOUNT =
            new VehicleInputPlan(false, false, false, false, false, true, 0L);

    float forwardImpulse() {
        return forward ? 1.0F : back ? -1.0F : 0.0F;
    }

    float leftImpulse() {
        return left ? 1.0F : right ? -1.0F : 0.0F;
    }
}
