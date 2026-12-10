package dev.silian.client.nav;

import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic one-tick input/movement loop for follower behaviour tests.
 *
 * <p>This is intentionally a small game-model, not a Minecraft simulation and not
 * production physics. It applies the returned horizontal unit vector at a fixed
 * walk/sprint speed, blocks movement into a column whose body volume intersects a
 * solid cell, and applies a simple constant-gravity jump/fall/water model over
 * the supplied {@link ArrayNavWorld}. It exists so tests observe decisions across
 * ticks instead of only calling getters.
 */
final class NavFollowerWalker {

    private static final double GRAVITY = 0.08;
    private static final double JUMP_VELOCITY = 0.5;
    private static final double FLOOR_SNAP = 1.0e-9;
    private static final double PLAYER_HALF_WIDTH = 0.3;
    private static final double PLAYER_HEIGHT = 1.8;
    private static final double COLLISION_EPSILON = 1.0e-7;

    private final ArrayNavWorld world;
    private final NavPathFollower follower;
    private final FakeNavPlayer player;
    private final List<NavInput> inputs = new ArrayList<>();
    private double verticalVelocity;
    private boolean frozen;
    private int ticks;
    private int blockedHorizontalSteps;

    NavFollowerWalker(ArrayNavWorld world, NavPathFollower follower, FakeNavPlayer player) {
        this.world = world;
        this.follower = follower;
        this.player = player;
        this.player.onGround = true;
        this.player.inWater = waterAt(player.x, player.y, player.z);
        this.player.inLava = lavaAt(player.x, player.y, player.z);
    }

    NavInput step() {
        NavInput input = follower.tick(player);
        inputs.add(input);
        ticks++;
        if (frozen) {
            return input;
        }
        applyHorizontal(input);
        applyVertical(input);
        return input;
    }

    void step(int count) {
        for (int i = 0; i < count; i++) {
            step();
        }
    }

    /** Freezes the player position but still ticks the follower. */
    void freeze() {
        frozen = true;
    }

    void unfreeze() {
        frozen = false;
    }

    void teleport(double x, double y, double z) {
        player.position(x, y, z);
        verticalVelocity = 0.0;
        refreshMedium();
    }

    void setOnGround(boolean value) {
        player.onGround = value;
    }

    FakeNavPlayer player() {
        return player;
    }

    NavPathFollower follower() {
        return follower;
    }

    List<NavInput> inputs() {
        return List.copyOf(inputs);
    }

    NavInput lastInput() {
        return inputs.get(inputs.size() - 1);
    }

    int ticks() {
        return ticks;
    }

    /** Number of horizontal moves rejected by the 0.6-wide body collision. */
    int blockedHorizontalSteps() {
        return blockedHorizontalSteps;
    }

    private void applyHorizontal(NavInput input) {
        if (input.stop() || !input.moving()) {
            return;
        }
        double speed = input.sprint() ? NavFollowerFixtures.SPRINT_SPEED
                : NavFollowerFixtures.WALK_SPEED;
        double nextX = player.x + input.dx() * speed;
        double nextZ = player.z + input.dz() * speed;
        if (bodyBlocked(nextX, nextZ, player.y)) {
            blockedHorizontalSteps++;
        } else {
            player.x = nextX;
            player.z = nextZ;
        }
    }

    private void applyVertical(NavInput input) {
        boolean inWater = waterAt(player.x, player.y, player.z);
        if (input.jump()) {
            if (inWater || player.onGround) {
                verticalVelocity = JUMP_VELOCITY;
                player.onGround = false;
            }
        }
        verticalVelocity -= GRAVITY;
        player.y += verticalVelocity;

        double floor = floorTop(player.x, player.z, player.y + 0.6);
        if (player.y <= floor + FLOOR_SNAP) {
            player.y = floor;
            verticalVelocity = 0.0;
            player.onGround = true;
        } else {
            player.onGround = false;
        }
        refreshMedium();
    }

    private void refreshMedium() {
        player.inWater = waterAt(player.x, player.y, player.z);
        player.inLava = lavaAt(player.x, player.y, player.z);
        if (player.inWater) {
            player.onGround = player.y <= floorTop(player.x, player.z, player.y + 0.6)
                    + FLOOR_SNAP;
        }
    }

    private boolean bodyBlocked(double x, double z, double footY) {
        double minX = x - PLAYER_HALF_WIDTH + COLLISION_EPSILON;
        double maxX = x + PLAYER_HALF_WIDTH - COLLISION_EPSILON;
        double minZ = z - PLAYER_HALF_WIDTH + COLLISION_EPSILON;
        double maxZ = z + PLAYER_HALF_WIDTH - COLLISION_EPSILON;
        int fromY = floor(footY + 0.01);
        int toY = floor(footY + PLAYER_HEIGHT - 0.01);
        for (int bx = floor(minX); bx <= floor(maxX); bx++) {
            for (int bz = floor(minZ); bz <= floor(maxZ); bz++) {
                for (int y = fromY; y <= toY; y++) {
                    if (isSolid(bx, y, bz)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** True when the player's current body box intersects a solid cell. */
    boolean overlapsSolid() {
        return bodyBlocked(player.x, player.z, player.y);
    }

    private double floorTop(double x, double z, double ceiling) {
        int bx = floor(x);
        int bz = floor(z);
        for (int y = world.maxY(); y >= world.minY(); y--) {
            if (!isSolid(bx, y, bz)) {
                continue;
            }
            double top = y + 1.0;
            if (top <= ceiling) {
                return top;
            }
        }
        return world.minY();
    }

    private boolean waterAt(double x, double y, double z) {
        int by = floor(y + 0.01);
        return world.isLoaded(floor(x), by, floor(z))
                && world.kindAt(floor(x), by, floor(z)) == NavBlockKind.WATER;
    }

    private boolean lavaAt(double x, double y, double z) {
        int by = floor(y + 0.01);
        return world.isLoaded(floor(x), by, floor(z))
                && world.kindAt(floor(x), by, floor(z)) == NavBlockKind.LAVA;
    }

    private boolean isSolid(int x, int y, int z) {
        return world.isLoaded(x, y, z) && world.kindAt(x, y, z) == NavBlockKind.SOLID;
    }

    private static int floor(double value) {
        return (int) Math.floor(value);
    }
}
