package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Deterministic fake-world reproduction of the live skeleton+zombie line
 * regression: the old slow blocked approach accidentally let the zombie enter
 * the eight-block formation gate, while the faster post-starvation approach
 * walked straight into the illegal player-between state.
 */
final class CombatLiveRegressionDiagnosisTest {
    private record LineStats(
            int middleTicks,
            int totalTicks,
            int firstNonMiddleTick,
            int longestMiddleStreak,
            int longestMiddleStreakAfterFirstEscape) {}

    private static CombatArena.Run run(
            String name, double skeletonZ, double zombieZ, int ticks) {
        return CombatArena.run(
                name,
                new CombatSpec(
                        CombatSpec.MODE_PVE,
                        300_000,
                        16,
                        6.0,
                        CombatSpec.WEAPON_AUTO,
                        true,
                        null,
                        CombatTargetProfile.HOSTILE,
                        null,
                        null,
                        false,
                        CombatSpec.STYLE_AUTO,
                        CombatSpec.LOADOUT_SWORD),
                List.of(
                        CombatArena.MobSpec.skeleton(0.0, skeletonZ),
                        CombatArena.MobSpec.zombie(0.0, zombieZ)),
                ticks);
    }

    private static boolean middle(CombatArena.Snapshot frame) {
        CombatArena.MobFrame skeleton = null;
        CombatArena.MobFrame zombie = null;
        for (CombatArena.MobFrame mob : frame.mobs()) {
            if ("minecraft:skeleton".equals(mob.type())) {
                skeleton = mob;
            } else if ("minecraft:zombie".equals(mob.type())) {
                zombie = mob;
            }
        }
        if (skeleton == null || zombie == null) {
            return false;
        }
        return skeleton.relativeX() * zombie.relativeX()
                        + skeleton.relativeZ() * zombie.relativeZ()
                < 0.0;
    }

    private static LineStats stats(CombatArena.Run run) {
        int middleCount = 0;
        int total = 0;
        int firstNonMiddle = -1;
        int streak = 0;
        int longest = 0;
        int afterStreak = 0;
        int longestAfter = 0;
        for (CombatArena.Snapshot frame : run.frames()) {
            boolean hasSkeleton = false;
            boolean hasZombie = false;
            for (CombatArena.MobFrame mob : frame.mobs()) {
                hasSkeleton |= "minecraft:skeleton".equals(mob.type());
                hasZombie |= "minecraft:zombie".equals(mob.type());
            }
            if (!hasSkeleton || !hasZombie) {
                continue;
            }
            total++;
            if (middle(frame)) {
                middleCount++;
                streak++;
                longest = Math.max(longest, streak);
                if (firstNonMiddle >= 0) {
                    afterStreak++;
                    longestAfter = Math.max(longestAfter, afterStreak);
                }
            } else {
                streak = 0;
                afterStreak = 0;
                if (firstNonMiddle < 0) {
                    firstNonMiddle = frame.tick();
                }
            }
        }
        return new LineStats(middleCount, total, firstNonMiddle, longest, longestAfter);
    }




    /**
     * Legacy 57a4ea6 blocked forward was 0.35 with left=1, which normalizes to
     * about 0.33*0.216 = 0.073 blocks/tick. The post-08a3d9f full approach is
     * 0.216. This kinematic comparison shows why the old slow approach was
     * accidentally successful: the zombie reached the eight-block formation
     * gate before the player contacted the skeleton, while the fast approach
     * contacts the skeleton first with the zombie still outside the gate.
     */
    @Test
    void slowBlockedApproachWasAnAccidentalLineGate() {
        double fullContactZombieDistance = contactZombieDistance(0.216);
        double legacyContactZombieDistance = contactZombieDistance(0.073);
        assertTrue(
                fullContactZombieDistance > 10.0,
                "full approach should contact with the zombie far behind, got "
                        + fullContactZombieDistance);
        assertTrue(
                legacyContactZombieDistance < 8.5,
                "legacy blocked approach lets the zombie enter the 8-block gate, got "
                        + legacyContactZombieDistance);
        assertTrue(
                fullContactZombieDistance - legacyContactZombieDistance > 2.0,
                "the old success was a speed side effect, full=" + fullContactZombieDistance
                        + " legacy=" + legacyContactZombieDistance);
    }

    private static double contactZombieDistance(double playerStep) {
        double skeletonZ = 10.0;
        double zombieZ = -10.0;
        double playerZ = 0.0;
        for (int tick = 0; tick < 400; tick++) {
            skeletonZ -= 0.12;
            zombieZ += 0.15;
            playerZ += playerStep;
            if (skeletonZ - playerZ <= 3.0) {
                return Math.abs(playerZ - zombieZ);
            }
        }
        throw new AssertionError("contact never happened");
    }
}
