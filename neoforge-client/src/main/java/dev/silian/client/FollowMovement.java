package dev.silian.client;

/** Pure follow movement decisions, kept free of Minecraft classes for tests. */
final class FollowMovement {
    private FollowMovement() {}

    static boolean shouldMove(double distance, double requestedDistance) {
        return distance > requestedDistance + 0.25;
    }

    static boolean shouldJump(
            boolean horizontalCollision, boolean targetAbove, boolean inWater) {
        return horizontalCollision || targetAbove || inWater;
    }
}
