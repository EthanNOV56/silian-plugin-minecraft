package dev.silian.client;

/** Pure mapping from an owner-requested direction to the vanilla Input fields. */
record MovementPlan(
        boolean up,
        boolean down,
        boolean left,
        boolean right,
        float forwardImpulse,
        float leftImpulse) {
    static MovementPlan forDirection(String direction) {
        if (direction == null) {
            return null;
        }
        return switch (direction) {
            case "forward" -> new MovementPlan(true, false, false, false, 1.0F, 0.0F);
            case "back" -> new MovementPlan(false, true, false, false, -1.0F, 0.0F);
            case "left" -> new MovementPlan(false, false, true, false, 0.0F, 1.0F);
            case "right" -> new MovementPlan(false, false, false, true, 0.0F, -1.0F);
            default -> null;
        };
    }
}
