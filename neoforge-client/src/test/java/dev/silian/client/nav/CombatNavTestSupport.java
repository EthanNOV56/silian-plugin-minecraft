package dev.silian.client.nav;

import java.util.ArrayList;
import java.util.List;

/** Shared fixtures for the M3a combat navigator tests. */
final class CombatNavTestSupport {

    static final double FOOT_Y = 1.0;
    static final double WALK_SPEED = 0.2;

    private CombatNavTestSupport() {}

    static ArrayNavWorld flat(int radius) {
        return NavTestSupport.open(radius, 0, 4);
    }

    static FakeNavPlayer player(double x, double z) {
        return new FakeNavPlayer(x, FOOT_Y, z);
    }

    static FakeNavPlayer playerAtCell(int x, int z) {
        return new FakeNavPlayer(x + 0.5, FOOT_Y, z + 0.5);
    }

    static CombatNavTarget target(double x, double z) {
        return new CombatNavTarget(x, FOOT_Y, z, 20.0, true, "zombie");
    }

    static CombatNavTarget target(double x, double z, boolean alive) {
        return new CombatNavTarget(x, FOOT_Y, z, 20.0, alive, "zombie");
    }

    static CombatNavTarget targetAtCell(int x, int z) {
        return target(x + 0.5, z + 0.5);
    }

    static CombatNavTarget targetWithHealth(double x, double z, double health, boolean alive) {
        return new CombatNavTarget(x, FOOT_Y, z, health, alive);
    }

    static double horizontalDistance(FakeNavPlayer player, CombatNavTarget target) {
        return target.horizontalDistanceTo(player.x(), player.z());
    }

    static NavPath stepPath(int sx, int sy, int sz, NavMove move) {
        return NavPath.of(
                new NavPathNode(sx, sy, sz, null, 0.0),
                new NavPathNode(sx + 1, sy, sz, move, 1.0));
    }

    static NavPath oneNodePath(int x, int y, int z) {
        return NavPath.of(new NavPathNode(x, y, z, null, 0.0));
    }

    static TickRun runUntilIdle(
            CombatNavigator navigator,
            FakeNavPlayer player,
            NavWorld world,
            CombatNavTarget target,
            CombatNavMode mode,
            int maxTicks) {
        List<NavInput> inputs = new ArrayList<>();
        int ticks = 0;
        while (ticks < maxTicks) {
            NavInput input = navigator.tick(player, world, target, mode);
            inputs.add(input);
            ticks++;
            if (!input.moving()) {
                break;
            }
            player.x += input.dx() * WALK_SPEED;
            player.z += input.dz() * WALK_SPEED;
            player.onGround(true);
            player.inWater(false);
            player.inLava(false);
        }
        return new TickRun(inputs, ticks, horizontalDistance(player, target));
    }

    /** Result of a deterministic, collision-free walk driven by navigator input. */
    record TickRun(List<NavInput> inputs, int ticks, double finalDistance) {}
}
