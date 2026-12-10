package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CombatNavSettingsTest {

    @Test
    void defaultsMatchTheDocumentedPolicy() {
        CombatNavSettings settings = CombatNavSettings.defaults();

        assertEquals(2.5, settings.chaseRange(), 1.0e-9);
        assertEquals(2.8, settings.holdRange(), 1.0e-9);
        assertEquals(10.0, settings.kiteRange(), 1.0e-9);
        assertEquals(8.0, settings.retreatDistance(), 1.0e-9);
        assertEquals(4, settings.retargetTicks());
        assertEquals(1.5, settings.targetMoveThreshold(), 1.0e-9);
        assertEquals(1.0, settings.arrivalTolerance(), 1.0e-9);
        assertEquals(10, settings.planRetryCooldownTicks());
        assertEquals(NavSettings.DEFAULT_MAX_FALL_BLOCKS, settings.maxFallBlocks());
        assertFalse(settings.allowWater());
        assertFalse(settings.allowParkour());
        assertFalse(settings.allowSupportedStart());
        assertEquals(NavSettings.DEFAULT_MAX_NODES, settings.maxNodes());
        assertEquals(NavSettings.DEFAULT_TIMEOUT_MS, settings.timeoutMs());
        assertEquals(CombatNavSettings.DEFAULT_SECONDARY_THREAT_RADIUS,
                settings.secondaryThreatRadius(), 1.0e-9);
        assertEquals(NavFollowerSettings.defaults(), settings.followerSettings());
    }

    @Test
    void defaultKiteRangeSitsInsideTheRecommendedBand() {
        double kite = CombatNavSettings.defaults().kiteRange();

        assertTrue(kite >= CombatNavSettings.RECOMMENDED_KITE_MIN_RANGE);
        assertTrue(kite <= CombatNavSettings.RECOMMENDED_KITE_MAX_RANGE);
    }

    @Test
    void toNavSettingsMapsTheAStarSubset() {
        CombatNavSettings settings = CombatNavSettings.builder()
                .maxFallBlocks(2)
                .allowWater(true)
                .allowParkour(true)
                .maxNodes(123)
                .timeoutMs(456)
                .build();

        NavSettings nav = settings.toNavSettings();

        assertEquals(123, nav.maxNodes());
        assertEquals(NavSettings.DEFAULT_MAX_PATH, nav.maxPath());
        assertEquals(2, nav.maxFallBlocks());
        assertTrue(nav.allowSprint());
        assertTrue(nav.allowDiagonal());
        assertTrue(nav.avoidDangerAdjacent());
        assertEquals(456L, nav.timeoutMs());
        assertTrue(nav.allowWater());
        assertTrue(nav.allowParkour());
    }

    @Test
    void rejectsNonPositiveChaseRange() {
        assertThrows(IllegalArgumentException.class,
                () -> CombatNavSettings.builder().chaseRange(0.0).build());
        assertThrows(IllegalArgumentException.class,
                () -> CombatNavSettings.builder().chaseRange(Double.NaN).build());
    }

    @Test
    void rejectsNonPositiveHoldRange() {
        assertThrows(IllegalArgumentException.class,
                () -> CombatNavSettings.builder().holdRange(-1.0).build());
    }

    @Test
    void rejectsChaseRangeLargerThanHoldRange() {
        assertThrows(IllegalArgumentException.class,
                () -> CombatNavSettings.builder().chaseRange(3.0).holdRange(2.0).build());
    }

    @Test
    void rejectsNonPositiveKiteRange() {
        assertThrows(IllegalArgumentException.class,
                () -> CombatNavSettings.builder().kiteRange(0.0).build());
    }

    @Test
    void rejectsNonPositiveRetreatDistance() {
        assertThrows(IllegalArgumentException.class,
                () -> CombatNavSettings.builder().retreatDistance(0.0).build());
    }

    @Test
    void rejectsRetargetTicksBelowOne() {
        assertThrows(IllegalArgumentException.class,
                () -> CombatNavSettings.builder().retargetTicks(0).build());
    }

    @Test
    void rejectsNegativeOrNonFiniteTargetMoveThreshold() {
        assertThrows(IllegalArgumentException.class,
                () -> CombatNavSettings.builder().targetMoveThreshold(-0.1).build());
        assertThrows(IllegalArgumentException.class,
                () -> CombatNavSettings.builder().targetMoveThreshold(Double.NaN).build());
    }

    @Test
    void rejectsNegativeOrNonFiniteArrivalTolerance() {
        assertThrows(IllegalArgumentException.class,
                () -> CombatNavSettings.builder().arrivalTolerance(-0.1).build());
        assertThrows(IllegalArgumentException.class,
                () -> CombatNavSettings.builder().arrivalTolerance(Double.NaN).build());
    }

    @Test
    void rejectsNegativePlanRetryCooldown() {
        assertThrows(IllegalArgumentException.class,
                () -> CombatNavSettings.builder().planRetryCooldownTicks(-1).build());
    }

    @Test
    void acceptsZeroArrivalToleranceAndZeroCooldown() {
        CombatNavSettings settings = CombatNavSettings.builder()
                .arrivalTolerance(0.0)
                .planRetryCooldownTicks(0)
                .build();

        assertEquals(0.0, settings.arrivalTolerance());
        assertEquals(0, settings.planRetryCooldownTicks());
    }

    @Test
    void rejectsSecondaryThreatRadiusOutsideTheConfiguredBand() {
        assertThrows(IllegalArgumentException.class,
                () -> CombatNavSettings.builder().secondaryThreatRadius(3.9).build());
        assertThrows(IllegalArgumentException.class,
                () -> CombatNavSettings.builder().secondaryThreatRadius(16.1).build());
        assertThrows(IllegalArgumentException.class,
                () -> CombatNavSettings.builder().secondaryThreatRadius(Double.NaN).build());
        assertThrows(IllegalArgumentException.class,
                () -> CombatNavSettings.builder().secondaryThreatRadius(-1.0).build());
    }

    @Test
    void secondaryThreatRadiusIsConfigurableAndPreservedByWithers() {
        CombatNavSettings base = CombatNavSettings.defaults().withSecondaryThreatRadius(7.5);
        CombatNavSettings changed = base.withKiteRange(11.0);

        assertEquals(7.5, changed.secondaryThreatRadius(), 1.0e-9);
        assertEquals(CombatNavSettings.DEFAULT_SECONDARY_THREAT_RADIUS,
                CombatNavSettings.defaults().secondaryThreatRadius(), 1.0e-9);
    }

    @Test
    void supportedStartIsOptIn() {
        assertFalse(CombatNavSettings.defaults().allowSupportedStart());
        assertTrue(CombatNavSettings.defaults().withAllowSupportedStart(true)
                .allowSupportedStart());
    }

    @Test
    void rejectsFallBudgetOutsideZeroToFour() {
        assertThrows(IllegalArgumentException.class,
                () -> CombatNavSettings.builder().maxFallBlocks(-1).build());
        assertThrows(IllegalArgumentException.class,
                () -> CombatNavSettings.builder().maxFallBlocks(5).build());
    }

    @Test
    void acceptsZeroFallBudgetAndZeroThreshold() {
        CombatNavSettings settings = CombatNavSettings.builder()
                .maxFallBlocks(0)
                .targetMoveThreshold(0.0)
                .build();

        assertEquals(0, settings.maxFallBlocks());
        assertEquals(0.0, settings.targetMoveThreshold());
    }

    @Test
    void rejectsNonPositiveMaxNodes() {
        assertThrows(IllegalArgumentException.class,
                () -> CombatNavSettings.builder().maxNodes(0).build());
    }

    @Test
    void rejectsNegativeTimeout() {
        assertThrows(IllegalArgumentException.class,
                () -> CombatNavSettings.builder().timeoutMs(-1L).build());
    }

    @Test
    void rejectsNullFollowerSettings() {
        assertThrows(NullPointerException.class,
                () -> CombatNavSettings.builder().followerSettings(null).build());
    }

    @Test
    void withersPreserveEveryOtherField() {
        CombatNavSettings base = CombatNavSettings.builder()
                .chaseRange(2.0)
                .holdRange(3.0)
                .kiteRange(9.0)
                .retreatDistance(7.0)
                .retargetTicks(6)
                .targetMoveThreshold(2.0)
                .arrivalTolerance(0.75)
                .planRetryCooldownTicks(3)
                .secondaryThreatRadius(9.5)
                .maxFallBlocks(4)
                .allowWater(true)
                .allowParkour(true)
                .allowSupportedStart(true)
                .maxNodes(777)
                .timeoutMs(888L)
                .followerSettings(NavFollowerSettings.defaults().withStuckTicks(5))
                .build();

        CombatNavSettings changed = base.withKiteRange(11.0);

        assertEquals(11.0, changed.kiteRange(), 1.0e-9);
        assertEquals(2.0, changed.chaseRange(), 1.0e-9);
        assertEquals(3.0, changed.holdRange(), 1.0e-9);
        assertEquals(7.0, changed.retreatDistance(), 1.0e-9);
        assertEquals(6, changed.retargetTicks());
        assertEquals(2.0, changed.targetMoveThreshold(), 1.0e-9);
        assertEquals(0.75, changed.arrivalTolerance(), 1.0e-9);
        assertEquals(3, changed.planRetryCooldownTicks());
        assertEquals(9.5, changed.secondaryThreatRadius(), 1.0e-9);
        assertEquals(4, changed.maxFallBlocks());
        assertTrue(changed.allowWater());
        assertTrue(changed.allowParkour());
        assertTrue(changed.allowSupportedStart());
        assertEquals(777, changed.maxNodes());
        assertEquals(888L, changed.timeoutMs());
        assertEquals(5, changed.followerSettings().stuckTicks());
    }

    @Test
    void toBuilderRoundTrips() {
        CombatNavSettings original = CombatNavSettings.builder()
                .chaseRange(1.5)
                .holdRange(2.0)
                .kiteRange(8.0)
                .retreatDistance(6.0)
                .retargetTicks(2)
                .targetMoveThreshold(0.5)
                .arrivalTolerance(0.5)
                .planRetryCooldownTicks(2)
                .secondaryThreatRadius(6.0)
                .maxFallBlocks(1)
                .allowWater(true)
                .allowSupportedStart(true)
                .maxNodes(100)
                .timeoutMs(200L)
                .build();

        assertEquals(original, original.toBuilder().build());
    }

    @Test
    void builderDefaultsMatchFactoryDefaults() {
        assertEquals(CombatNavSettings.defaults(), CombatNavSettings.builder().build());
    }

    @Test
    void followerSettingsAreStoredByReference() {
        NavFollowerSettings follower = NavFollowerSettings.defaults().withSprintEnabled(false);
        CombatNavSettings settings = CombatNavSettings.defaults().withFollowerSettings(follower);

        assertSame(follower, settings.followerSettings());
    }

    @Test
    void kiteRangeMayBeConfiguredOutsideTheRecommendedBand() {
        CombatNavSettings settings = CombatNavSettings.defaults().withKiteRange(6.0);

        assertEquals(6.0, settings.kiteRange(), 1.0e-9);
        assertNotEquals(CombatNavSettings.defaults(), settings);
    }
}
