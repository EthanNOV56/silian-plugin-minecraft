package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

final class MineTargetFinderTest {
    private static final double REACH = 4.25;

    @Test
    void matchesStoneCoalAndDeepslateOrModdedIronOres() {
        NavWorldSnapshot.Builder builder = baseWorld(12);
        put(builder, 2, 64, 0, "minecraft:stone");
        put(builder, -2, 64, 0, "minecraft:coal_ore");
        put(builder, 0, 64, 2, "minecraft:deepslate_iron_ore");
        NavSnapshot snapshot = NavTestWorld.snapshot(builder.build(), player());

        MineTargetFinder.Result stone = MineTargetFinder.find(
                snapshot, new MineSpec(MineTargetKind.STONE, 8, 16), REACH);
        assertEquals(List.of(new GatherBlock(2, 64, 0)), blocks(stone));

        MineTargetFinder.Result coal = MineTargetFinder.find(
                snapshot, new MineSpec(MineTargetKind.COAL, 8, 16), REACH);
        assertEquals(List.of(new GatherBlock(-2, 64, 0)), blocks(coal));

        MineTargetFinder.Result iron = MineTargetFinder.find(
                snapshot, new MineSpec(MineTargetKind.IRON, 8, 16), REACH);
        assertEquals(List.of(new GatherBlock(0, 64, 2)), blocks(iron));

        assertTrue(MineTargetKind.COAL.matchesBlockId("terralith:coal_ore"));
        assertTrue(MineTargetKind.IRON.matchesBlockId("minecraft:deepslate_iron_ore"));
        assertFalse(MineTargetKind.STONE.matchesBlockId("minecraft:cobblestone"));
    }

    @Test
    void sealedTargetIsNotVisible() {
        NavWorldSnapshot.Builder builder = baseWorld(8);
        put(builder, 2, 64, 0, "minecraft:coal_ore");
        for (Direction direction : Direction.values()) {
            builder.set(
                    2 + direction.getStepX(),
                    64 + direction.getStepY(),
                    direction.getStepZ(),
                    NavBlockKind.SOLID,
                    "minecraft:dirt");
        }
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), player()),
                new MineSpec(MineTargetKind.COAL, 8, 16),
                REACH);
        assertTrue(result.targets().isEmpty());
        assertEquals(0, result.visible());
        assertEquals("no_visible_target", result.error());
    }

    @Test
    void blocksDeeperThanOneBelowFeetOrNextToWaterAreExcluded() {
        NavWorldSnapshot.Builder below = baseWorld(8);
        below.set(2, 63, 0, NavBlockKind.AIR, null);
        put(below, 2, 62, 0, "minecraft:coal_ore");
        MineTargetFinder.Result belowResult = MineTargetFinder.find(
                NavTestWorld.snapshot(below.build(), player()),
                new MineSpec(MineTargetKind.COAL, 8, 16),
                REACH);
        assertTrue(belowResult.targets().isEmpty());
        assertEquals(1, belowResult.visible());
        assertEquals("no_reachable_target", belowResult.error());

        NavWorldSnapshot.Builder water = baseWorld(8);
        put(water, 2, 64, 0, "minecraft:coal_ore");
        water.set(3, 64, 0, NavBlockKind.WATER, "minecraft:water");
        MineTargetFinder.Result waterResult = MineTargetFinder.find(
                NavTestWorld.snapshot(water.build(), player()),
                new MineSpec(MineTargetKind.COAL, 8, 16),
                REACH);
        assertTrue(waterResult.targets().isEmpty());
        assertEquals(1, waterResult.visible());
        assertEquals("no_reachable_target", waterResult.error());
    }

    @Test
    void adjacentBlockOneLayerBelowFeetIsTargetable() {
        NavWorldSnapshot.Builder builder = baseWorld(8);
        put(builder, 1, 63, 0, "minecraft:stone");
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), player()),
                new MineSpec(MineTargetKind.STONE, 8, 16),
                REACH);
        assertEquals(List.of(new GatherBlock(1, 63, 0)), blocks(result));
        assertNotNull(result.targets().get(0).stand());
        assertTrue(GatherPlanner.canReach(standing(result.targets().get(0)), result.targets().get(0).block(), REACH));
        assertTrue(NavGeometry.isStandable(
                builder.build(),
                result.targets().get(0).stand().x(),
                result.targets().get(0).stand().y(),
                result.targets().get(0).stand().z()));
    }

    @Test
    void playerSupportBlockIsNeverTargeted() {
        NavWorldSnapshot.Builder builder = baseWorld(8);
        put(builder, 0, 63, 0, "minecraft:stone");
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), player()),
                new MineSpec(MineTargetKind.STONE, 8, 16),
                REACH);
        assertTrue(result.targets().isEmpty());
        assertEquals(1, result.visible());
        assertEquals("no_reachable_target", result.error());
    }

    @Test
    void blocksTwoLayersBelowFeetAreStillRejected() {
        NavWorldSnapshot.Builder builder = baseWorld(8);
        builder.set(1, 63, 0, NavBlockKind.AIR, null);
        put(builder, 1, 62, 0, "minecraft:stone");
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), player()),
                new MineSpec(MineTargetKind.STONE, 8, 16),
                REACH);
        assertTrue(result.targets().isEmpty());
        assertEquals(1, result.visible());
        assertEquals("no_reachable_target", result.error());
    }

    @Test
    void sideExposedCoalTwoBlocksBelowFeetIsTargetable() {
        NavWorldSnapshot.Builder builder = baseWorld(8);
        builder.set(2, 63, 0, NavBlockKind.AIR, null);
        builder.set(1, 62, 0, NavBlockKind.AIR, null);
        put(builder, 2, 62, 0, "minecraft:coal_ore");
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), player()),
                new MineSpec(MineTargetKind.COAL, 8, 16),
                REACH);
        assertEquals(List.of(new GatherBlock(2, 62, 0)), blocks(result));
        MineTarget target = result.targets().get(0);
        assertTrue(target.stands().size() >= 1);
        assertTrue(NavGeometry.isStandable(
                builder.build(),
                target.stand().x(),
                target.stand().y(),
                target.stand().z()));
    }

    @Test
    void coalUnderLeavesIsTargetable() {
        NavWorldSnapshot.Builder builder = baseWorld(8);
        put(builder, 2, 64, 0, "minecraft:coal_ore");
        builder.set(2, 65, 0, NavBlockKind.LEAVES, "minecraft:oak_leaves");
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), player()),
                new MineSpec(MineTargetKind.COAL, 8, 16),
                REACH);
        assertTrue(result.targets().stream()
                .anyMatch(target -> target.block().equals(new GatherBlock(2, 64, 0))));
    }

    @Test
    void returnsSeveralOrderedStandsForTheSameTarget() {
        NavWorldSnapshot.Builder builder = baseWorld(12);
        put(builder, 4, 64, 0, "minecraft:coal_ore");
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), player()),
                new MineSpec(MineTargetKind.COAL, 8, 16),
                REACH);
        MineTarget target = result.targets().get(0);
        assertTrue(target.stands().size() >= 2,
                "the controller must have a fallback when the first path fails");
        assertEquals(target.stands().get(0), target.stand());
        assertTrue(GatherPlanner.reachDistance(standing(target), target.block())
                <= REACH - MineTargetFinder.STAND_REACH_MARGIN + 1.0E-9);
    }

    @Test
    void adjacentSameLevelBlockIsTargetable() {
        NavWorldSnapshot.Builder builder = baseWorld(8);
        put(builder, 1, 64, 0, "minecraft:stone");
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), player()),
                new MineSpec(MineTargetKind.STONE, 8, 16),
                REACH);
        assertEquals(List.of(new GatherBlock(1, 64, 0)), blocks(result));
        assertTrue(GatherPlanner.canReach(standing(result.targets().get(0)), result.targets().get(0).block(), REACH));
    }

    @Test
    void targetWithSolidCeilingIsRejected() {
        NavWorldSnapshot.Builder builder = baseWorld(8);
        put(builder, 2, 64, 0, "minecraft:coal_ore");
        put(builder, 2, 65, 0, "minecraft:stone");
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), player()),
                new MineSpec(MineTargetKind.COAL, 8, 16),
                REACH);
        assertTrue(result.targets().isEmpty());
        assertEquals(1, result.visible());
        assertEquals("no_reachable_target", result.error());
    }

    @Test
    void targetOverAirIsRejectedBecauseTheDropWouldFall() {
        NavWorldSnapshot.Builder builder = baseWorld(8);
        put(builder, 2, 64, 0, "minecraft:coal_ore");
        builder.set(2, 63, 0, NavBlockKind.AIR, null);
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), player()),
                new MineSpec(MineTargetKind.COAL, 8, 16),
                REACH);
        assertTrue(result.targets().isEmpty());
        assertEquals(1, result.visible());
        assertEquals("no_reachable_target", result.error());
    }

    @Test
    void surfaceTargetWithHeadroomAndFloorIsTargetable() {
        NavWorldSnapshot.Builder builder = baseWorld(8);
        put(builder, 2, 64, 0, "minecraft:stone");
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), player()),
                new MineSpec(MineTargetKind.STONE, 8, 16),
                REACH);
        assertEquals(List.of(new GatherBlock(2, 64, 0)), blocks(result));
        assertTrue(GatherPlanner.canReach(standing(result.targets().get(0)), result.targets().get(0).block(), REACH));
    }

    @Test
    void choosesStandClosestToTargetNotClosestToPlayer() {
        NavWorldSnapshot.Builder builder = baseWorld(16);
        put(builder, 8, 64, 0, "minecraft:stone");
        NavPlayerState player = NavTestWorld.player(5, 64, 0);
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), player),
                new MineSpec(MineTargetKind.STONE, 8, 16),
                REACH);

        assertEquals(1, result.targets().size());
        MineTarget target = result.targets().get(0);
        assertEquals(new NavPoint(7, 64, 0), target.stand());
        NavPlayerState standing = standing(target);
        assertTrue(GatherPlanner.reachDistance(standing, target.block())
                <= REACH - MineTargetFinder.STAND_REACH_MARGIN + 1.0E-9);
        assertTrue(GatherPlanner.canReach(standing, target.block(), REACH));

        // A point-navigation arrival may stop ~1.2 blocks off the stand.
        NavPlayerState shiftedAway = new NavPlayerState(
                standing.x() - 1.2, standing.y(), standing.z(), 0.0F, 0.0F, true,
                standing.footX(), standing.footY(), standing.footZ());
        assertTrue(GatherPlanner.canReach(shiftedAway, target.block(), REACH));
        NavPlayerState shiftedSideways = new NavPlayerState(
                standing.x(), standing.y(), standing.z() + 1.2, 0.0F, 0.0F, true,
                standing.footX(), standing.footY(), standing.footZ());
        assertTrue(GatherPlanner.canReach(shiftedSideways, target.block(), REACH));
    }

    @Test
    void edgeReachOnlyStandIsRejectedBeforeNavigation() {
        NavWorldSnapshot.Builder builder = airWorld(5);
        put(builder, 0, 64, 0, "minecraft:stone");
        put(builder, 0, 63, 0, "minecraft:dirt");
        put(builder, 3, 59, 0, "minecraft:dirt");
        // Keep the target's top stand unsafe so the only usable stand is the
        // far edge-reach one below.
        builder.set(0, 65, 1, NavBlockKind.WATER, "minecraft:water");
        NavPlayerState player = NavTestWorld.player(3, 60, 0);
        GatherBlock block = new GatherBlock(0, 64, 0);
        NavPlayerState edgeStanding = new NavPlayerState(
                3.5, 60.0, 0.5, 0.0F, 0.0F, true, 3, 60, 0);
        assertTrue(GatherPlanner.canReach(edgeStanding, block, REACH));
        assertTrue(GatherPlanner.reachDistance(edgeStanding, block)
                > REACH - MineTargetFinder.STAND_REACH_MARGIN);

        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), player),
                new MineSpec(MineTargetKind.STONE, 8, 16),
                REACH);
        assertTrue(result.targets().isEmpty());
        assertEquals(1, result.visible());
        assertEquals("no_reachable_target", result.error());
    }

    @Test
    void selectedStandMayBeOneBlockAboveTheTarget() {
        NavWorldSnapshot.Builder builder = airWorld(5);
        put(builder, 0, 64, 0, "minecraft:stone");
        put(builder, 0, 63, 0, "minecraft:dirt");
        put(builder, 1, 64, 0, "minecraft:dirt");
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(1, 65, 0)),
                new MineSpec(MineTargetKind.STONE, 8, 16),
                REACH);
        assertEquals(1, result.targets().size());
        assertEquals(new NavPoint(1, 65, 0), result.targets().get(0).stand());
        assertTrue(NavGeometry.isStandable(builder.build(), 1, 65, 0));
    }

    @Test
    void selectedStandMayBeOneBlockBelowTheTarget() {
        NavWorldSnapshot.Builder builder = airWorld(5);
        put(builder, 0, 64, 0, "minecraft:stone");
        put(builder, 0, 63, 0, "minecraft:dirt");
        put(builder, 1, 62, 0, "minecraft:dirt");
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(1, 63, 0)),
                new MineSpec(MineTargetKind.STONE, 8, 16),
                REACH);
        assertEquals(1, result.targets().size());
        assertEquals(new NavPoint(1, 63, 0), result.targets().get(0).stand());
        assertTrue(NavGeometry.isStandable(builder.build(), 1, 63, 0));
    }

    @Test
    void dangerousOnlyStandIsRejected() {
        NavWorldSnapshot.Builder builder = airWorld(5);
        put(builder, 0, 64, 0, "minecraft:stone");
        put(builder, 0, 63, 0, "minecraft:dirt");
        put(builder, 1, 63, 0, "minecraft:dirt");
        builder.set(1, 64, 1, NavBlockKind.WATER, "minecraft:water");
        builder.set(0, 65, 1, NavBlockKind.WATER, "minecraft:water");
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(1, 64, 0)),
                new MineSpec(MineTargetKind.STONE, 8, 16),
                REACH);
        assertTrue(result.targets().isEmpty());
        assertEquals(1, result.visible());
        assertEquals("no_reachable_target", result.error());
    }

    @Test
    void prefersAdjacentStandOverStandingOnTopOfTheTarget() {
        NavWorldSnapshot.Builder builder = baseWorld(8);
        put(builder, 0, 63, 0, "minecraft:stone");
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(2, 64, 0)),
                new MineSpec(MineTargetKind.STONE, 8, 16),
                REACH);
        assertEquals(1, result.targets().size());
        MineTarget target = result.targets().get(0);
        assertFalse(target.stand().equals(new NavPoint(0, 64, 0)));
        assertEquals(new NavPoint(1, 64, 0), target.stand());
        assertEquals(target.stand(), target.surfaceStand());
    }

    @Test
    void onlyTopStandIsAllowedWhenNoAdjacentStandExists() {
        NavWorldSnapshot.Builder builder = airWorld(5);
        put(builder, 0, 62, 0, "minecraft:dirt");
        put(builder, 0, 63, 0, "minecraft:stone");
        put(builder, 5, 63, 0, "minecraft:dirt");
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(5, 64, 0)),
                new MineSpec(MineTargetKind.STONE, 8, 16),
                REACH);
        assertEquals(1, result.targets().size());
        MineTarget target = result.targets().get(0);
        assertEquals(new NavPoint(0, 64, 0), target.stand());
        assertNull(target.surfaceStand());
    }

    @Test
    void targetOverTwoBlockGapIsStillRejected() {
        NavWorldSnapshot.Builder builder = baseWorld(8);
        put(builder, 2, 64, 0, "minecraft:stone");
        builder.set(2, 63, 0, NavBlockKind.AIR, null);
        builder.set(2, 62, 0, NavBlockKind.AIR, null);
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), player()),
                new MineSpec(MineTargetKind.STONE, 8, 16),
                REACH);
        assertTrue(result.targets().isEmpty());
        assertEquals(1, result.visible());
        assertEquals("no_reachable_target", result.error());
    }

    @Test
    void findsSafeStandInReachOfTheBlock() {
        NavWorldSnapshot.Builder builder = baseWorld(12);
        put(builder, 4, 64, 0, "minecraft:coal_ore");
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), player()),
                new MineSpec(MineTargetKind.COAL, 8, 16),
                REACH);
        assertEquals(1, result.targets().size());
        MineTarget target = result.targets().get(0);
        assertNotNull(target.face());
        assertNotNull(target.stand());
        NavPlayerState standing = new NavPlayerState(
                target.stand().x() + 0.5,
                target.stand().y(),
                target.stand().z() + 0.5,
                0.0F,
                0.0F,
                true,
                target.stand().x(),
                target.stand().y(),
                target.stand().z());
        assertTrue(GatherPlanner.canReach(standing, target.block(), REACH));
        assertTrue(NavGeometry.isStandable(
                builder.build(), target.stand().x(), target.stand().y(), target.stand().z()));
    }

    @Test
    void neverChoosesAStandDirectlyOnTopOfTheTarget() {
        NavWorldSnapshot.Builder builder = baseWorld(8);
        put(builder, 0, 64, 0, "minecraft:coal_ore");
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), player()),
                new MineSpec(MineTargetKind.COAL, 8, 16),
                REACH);
        assertEquals(1, result.targets().size());
        NavPoint stand = result.targets().get(0).stand();
        assertFalse(stand.equals(new NavPoint(0, 65, 0)));
        assertTrue(NavGeometry.isStandable(builder.build(), stand.x(), stand.y(), stand.z()));
    }

    @Test
    void targetWithoutAStandInsideReachReportsNoReachableTarget() {
        NavWorldSnapshot.Builder builder = baseWorld(8);
        put(builder, 0, 70, 0, "minecraft:coal_ore");
        // The top of the target is standable, but with a 0.5 block reach no
        // stand can interact with the block.
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), player()),
                new MineSpec(MineTargetKind.COAL, 8, 16),
                0.5);
        assertTrue(result.targets().isEmpty());
        assertTrue(result.visible() > 0);
        assertEquals("no_reachable_target", result.error());
    }

    @Test
    void targetsAreDistanceSortedAndCapped() {
        NavWorldSnapshot.Builder builder = baseWorld(20);
        for (int x = 6; x <= 20; x++) {
            for (int z = -4; z <= -1; z++) {
                put(builder, x, 64, z, "minecraft:coal_ore");
            }
        }
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), player()),
                new MineSpec(MineTargetKind.COAL, 64, 24),
                REACH);
        assertEquals(MineTargetFinder.MAX_TARGETS, result.targets().size());
        for (int index = 1; index < result.targets().size(); index++) {
            assertTrue(
                    result.targets().get(index - 1).distance() <= result.targets().get(index).distance(),
                    "targets must be sorted by distance");
        }
    }

    @Test
    void sealedCaveHasNoVisibleMineTargets() {
        NavWorldSnapshot.Builder builder = solidWorld(8);
        put(builder, 2, 64, 0, "minecraft:coal_ore");
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), player()),
                new MineSpec(MineTargetKind.COAL, 8, 16),
                REACH);
        assertEquals(0, result.visible());
        assertEquals(0, result.safe());
        assertEquals(0, result.withFace());
        assertEquals(0, result.withStand());
        assertTrue(result.targets().isEmpty());
        assertEquals("no_visible_target", result.error());
    }

    @Test
    void connectedCaveWithoutSafeStandReportsNoReachableTarget() {
        NavWorldSnapshot.Builder builder = solidWorld(8);
        // A one-block-high tunnel: the target is exposed and safe, but there is
        // no standable cell (a stand would need two passable blocks of height).
        for (int x = -8; x <= 8; x++) {
            for (int z = -8; z <= 8; z++) {
                builder.set(x, 64, z, NavBlockKind.AIR, null);
            }
        }
        builder.set(2, 65, 0, NavBlockKind.AIR, null);
        // Keep the player's own cell valid (head room) but outside the target's
        // +/-3 stand search radius so it cannot become the missing stand.
        builder.set(7, 65, 0, NavBlockKind.AIR, null);
        put(builder, 2, 64, 0, "minecraft:coal_ore");

        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), NavTestWorld.player(7, 64, 0)),
                new MineSpec(MineTargetKind.COAL, 8, 16),
                REACH);
        assertTrue(result.visible() > 0);
        assertTrue(result.safe() > 0);
        assertTrue(result.withFace() > 0);
        assertEquals(0, result.withStand());
        assertEquals(0, result.targets().size());
        assertEquals("no_reachable_target", result.error());
    }

    @Test
    void reachableCoalInCaveReportsCandidateTargets() {
        NavWorldSnapshot.Builder builder = baseWorld(8);
        put(builder, 2, 64, 0, "minecraft:coal_ore");
        MineTargetFinder.Result result = MineTargetFinder.find(
                NavTestWorld.snapshot(builder.build(), player()),
                new MineSpec(MineTargetKind.COAL, 8, 16),
                REACH);
        assertTrue(result.visible() > 0);
        assertTrue(result.withStand() > 0);
        assertTrue(result.targets().size() > 0);
        assertNull(result.error());
    }

    private static List<GatherBlock> blocks(MineTargetFinder.Result result) {
        List<GatherBlock> blocks = new ArrayList<>();
        for (MineTarget target : result.targets()) {
            blocks.add(target.block());
        }
        return blocks;
    }

    private static NavWorldSnapshot.Builder airWorld(int radius) {
        int minY = 56;
        NavWorldSnapshot.Builder builder =
                NavWorldSnapshot.builder(-radius, minY, -radius, radius * 2 + 1, 20, radius * 2 + 1);
        for (int y = minY; y < minY + 20; y++) {
            for (int x = -radius; x <= radius; x++) {
                for (int z = -radius; z <= radius; z++) {
                    builder.set(x, y, z, NavBlockKind.AIR, null);
                }
            }
        }
        return builder;
    }

    private static NavPlayerState standing(MineTarget target) {
        return new NavPlayerState(
                target.stand().x() + 0.5,
                target.stand().y(),
                target.stand().z() + 0.5,
                0.0F,
                0.0F,
                true,
                target.stand().x(),
                target.stand().y(),
                target.stand().z());
    }

    private static NavPlayerState player() {
        return NavTestWorld.player(0, 64, 0);
    }

    private static void put(NavWorldSnapshot.Builder builder, int x, int y, int z, String id) {
        builder.set(x, y, z, NavBlockKind.SOLID, id);
    }

    private static NavWorldSnapshot.Builder solidWorld(int radius) {
        NavWorldSnapshot.Builder builder =
                NavWorldSnapshot.builder(-radius, 60, -radius, radius * 2 + 1, 16, radius * 2 + 1);
        for (int y = 60; y < 76; y++) {
            for (int x = -radius; x <= radius; x++) {
                for (int z = -radius; z <= radius; z++) {
                    builder.set(x, y, z, NavBlockKind.SOLID, "minecraft:dirt");
                }
            }
        }
        return builder;
    }

    private static NavWorldSnapshot.Builder baseWorld(int radius) {
        NavWorldSnapshot.Builder builder =
                NavWorldSnapshot.builder(-radius, 60, -radius, radius * 2 + 1, 16, radius * 2 + 1);
        for (int y = 60; y < 76; y++) {
            for (int x = -radius; x <= radius; x++) {
                for (int z = -radius; z <= radius; z++) {
                    if (y < 64) {
                        builder.set(x, y, z, NavBlockKind.SOLID, "minecraft:dirt");
                    } else {
                        builder.set(x, y, z, NavBlockKind.AIR, null);
                    }
                }
            }
        }
        return builder;
    }
}
