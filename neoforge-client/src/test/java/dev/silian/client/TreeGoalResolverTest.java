package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.silian.client.nav.NavGoalNear;
import org.junit.jupiter.api.Test;

/**
 * Shared L2 tree resolver: both engines must consume the same landmark target
 * and the v2 goal must be the resolved stand region, not a copied geometry
 * rule.
 */
final class TreeGoalResolverTest {

    @Test
    void resolvesTheV1LandmarkTargetAndStandGoal() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        NavTestWorld.addTree(builder, 0, 5, 3);
        NavSnapshot snapshot = NavTestWorld.snapshot(
                builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0));

        TreeGoalResolver.Resolution resolution =
                TreeGoalResolver.resolve(snapshot, 16, NavigationDiagnostics.NONE);

        assertTrue(resolution.found());
        assertNull(resolution.error());
        TreeTarget target = resolution.target();
        assertEquals("tree", target.kind());
        assertEquals(0, target.trunkX());
        assertEquals(64, target.trunkY());
        assertEquals(5, target.trunkZ());
        assertEquals(0, target.standX());
        assertEquals(64, target.standY());
        assertEquals(4, target.standZ());
        assertEquals("minecraft:oak_log", target.blockId());

        NavGoalNear goal = assertInstanceOf(NavGoalNear.class, resolution.goal());
        assertEquals(target.standX(), goal.x());
        assertEquals(target.standY(), goal.y());
        assertEquals(target.standZ(), goal.z());
        assertEquals(TreeGoalResolver.STAND_GOAL_RADIUS, goal.radius());
    }

    @Test
    void failureCarriesTheExistingLandmarkReason() {
        NavSnapshot snapshot = NavTestWorld.snapshot(
                NavTestWorld.flat(12), NavTestWorld.player(0, NavTestWorld.GROUND, 0));

        TreeGoalResolver.Resolution resolution =
                TreeGoalResolver.resolve(snapshot, 16, NavigationDiagnostics.NONE);

        assertFalse(resolution.found());
        assertNull(resolution.target());
        assertNull(resolution.goal());
        assertEquals("no_tree_in_range", resolution.error());
    }

    @Test
    void explicitRulesAreForwardedWithoutASecondGeometryPath() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        NavTestWorld.addTree(builder, 0, 5, 3);
        NavSnapshot snapshot = NavTestWorld.snapshot(
                builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0));

        TreeGoalResolver.Resolution found =
                TreeGoalResolver.resolve(snapshot, 16, NavigationDiagnostics.NONE, TreeRules.DEFAULTS);
        assertTrue(found.found());

        TreeGoalResolver.Resolution tooLarge = TreeGoalResolver.resolve(
                snapshot,
                16,
                NavigationDiagnostics.NONE,
                TreeRules.DEFAULTS.withSizeLimits(500, 2));
        assertFalse(tooLarge.found());
        assertNull(tooLarge.target());
        assertNull(tooLarge.goal());
        assertEquals("too_large", tooLarge.error());
    }

    @Test
    void speciesMismatchIsForwardedAsALandmarkReason() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(12);
        builder.set(0, NavTestWorld.GROUND, 5, NavBlockKind.LOG, "minecraft:oak_log");
        builder.set(1, NavTestWorld.GROUND, 5, NavBlockKind.LOG, "minecraft:birch_log");
        NavSnapshot snapshot = NavTestWorld.snapshot(
                builder.build(), NavTestWorld.player(0, NavTestWorld.GROUND, 0));

        TreeGoalResolver.Resolution resolution =
                TreeGoalResolver.resolve(snapshot, 16, NavigationDiagnostics.NONE);
        assertFalse(resolution.found());
        assertEquals("species_mismatch", resolution.error());
    }

    @Test
    void goalForRejectsAMissingTarget() {
        assertThrows(IllegalArgumentException.class, () -> TreeGoalResolver.goalFor(null));
    }
}
