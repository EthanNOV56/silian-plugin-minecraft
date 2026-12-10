package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class NavSettingsTest {

    @Test
    void defaultsMatchTheDocumentedBudgets() {
        NavSettings settings = NavSettings.defaults();
        assertEquals(20_000, settings.maxNodes());
        assertEquals(128, settings.maxPath());
        assertEquals(3, settings.maxFallBlocks());
        assertTrue(settings.allowSprint());
        assertTrue(settings.allowDiagonal());
        assertTrue(settings.avoidDangerAdjacent());
        assertEquals(500L, settings.timeoutMs());
        assertEquals(2_000L, settings.failureTimeoutMs());
        assertFalse(settings.allowWater(), "swimming must stay opt-in");
        assertFalse(settings.allowParkour(), "parkour must stay opt-in");
        assertFalse(settings.allowBreak(), "mining must stay opt-in");
        assertFalse(settings.allowPlace(), "placement must stay opt-in");
        assertFalse(settings.allowLadder(), "ladder movement must stay opt-in");
        assertFalse(settings.allowDoor(), "door opening must stay opt-in");
        assertFalse(settings.allowBackplace(), "backplace must stay opt-in");
        assertEquals(1.0, settings.breakCostScale());
        assertEquals(NavCosts.PLACE, settings.placeCost());
    }

    @Test
    void waterAndParkourAreOptInAndPreservedByBuilderAndWithers() {
        NavSettings settings = NavSettings.builder()
                .allowWater(true)
                .allowParkour(true)
                .build();
        assertTrue(settings.allowWater());
        assertTrue(settings.allowParkour());
        assertEquals(20_000, settings.maxNodes());
        assertEquals(128, settings.maxPath());
        assertEquals(3, settings.maxFallBlocks());
        assertTrue(settings.allowSprint());
        assertTrue(settings.allowDiagonal());
        assertTrue(settings.avoidDangerAdjacent());
        assertEquals(500L, settings.timeoutMs());

        NavSettings toggled = settings.withAllowWater(false).withAllowParkour(false);
        assertFalse(toggled.allowWater());
        assertFalse(toggled.allowParkour());
        assertTrue(settings.allowWater(), "withers must not mutate the original");
        assertTrue(settings.allowParkour());
    }

    @Test
    void b2bMovementFlagsAreOptInAndPreserved() {
        NavSettings settings = NavSettings.builder()
                .allowLadder(true)
                .allowDoor(true)
                .allowBackplace(true)
                .build();
        assertTrue(settings.allowLadder());
        assertTrue(settings.allowDoor());
        assertTrue(settings.allowBackplace());
        assertEquals(settings, settings.toBuilder().build());
        assertFalse(settings.withAllowPlace(false).allowPlace());
        assertTrue(settings.withAllowPlace(false).allowBackplace());

        NavSettings defaults = NavSettings.defaults();
        assertFalse(defaults.allowLadder());
        assertFalse(defaults.allowDoor());
        assertFalse(defaults.allowBackplace());
    }

    @Test
    void builderStartsFromDefaultsAndOverridesOnlyRequestedValues() {
        NavSettings settings = NavSettings.builder()
                .maxNodes(17)
                .allowDiagonal(false)
                .timeoutMs(90L)
                .build();
        assertEquals(17, settings.maxNodes());
        assertEquals(128, settings.maxPath());
        assertEquals(3, settings.maxFallBlocks());
        assertTrue(settings.allowSprint());
        assertFalse(settings.allowDiagonal());
        assertTrue(settings.avoidDangerAdjacent());
        assertEquals(90L, settings.timeoutMs());
    }

    @Test
    void withersReturnIndependentCopies() {
        NavSettings base = NavSettings.defaults();
        NavSettings changed = base.withMaxNodes(5).withMaxPath(9).withAllowSprint(false);
        assertNotSame(base, changed);
        assertEquals(20_000, base.maxNodes());
        assertEquals(128, base.maxPath());
        assertTrue(base.allowSprint());
        assertEquals(5, changed.maxNodes());
        assertEquals(9, changed.maxPath());
        assertFalse(changed.allowSprint());
        assertEquals(base.maxFallBlocks(), changed.maxFallBlocks());
        assertEquals(base.avoidDangerAdjacent(), changed.avoidDangerAdjacent());
        assertEquals(base.timeoutMs(), changed.timeoutMs());
        assertFalse(changed.allowWater());
        assertFalse(changed.allowParkour());
    }

    @Test
    void toBuilderPreservesEveryField() {
        NavSettings original = new NavSettings(
                3, 4, 1, false, false, false, 0L, 0L, true, true, true, true, 2.5, 7.5,
                true, true, true);
        NavSettings copy = original.toBuilder().build();
        assertEquals(original, copy);
        assertTrue(copy.allowWater());
        assertTrue(copy.allowParkour());
        assertTrue(copy.allowBreak());
        assertTrue(copy.allowPlace());
        assertTrue(copy.allowLadder());
        assertTrue(copy.allowDoor());
        assertTrue(copy.allowBackplace());
        assertEquals(2.5, copy.breakCostScale());
        assertEquals(7.5, copy.placeCost());
    }

    @Test
    void invalidBudgetsAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> NavSettings.builder().maxNodes(0).build());
        assertThrows(IllegalArgumentException.class,
                () -> NavSettings.builder().maxPath(0).build());
        assertThrows(IllegalArgumentException.class,
                () -> NavSettings.builder().maxFallBlocks(-1).build());
        assertThrows(IllegalArgumentException.class,
                () -> NavSettings.builder().maxFallBlocks(5).build());
        assertThrows(IllegalArgumentException.class,
                () -> NavSettings.builder().timeoutMs(-1L).build());
    }

    @Test
    void zeroTimeoutIsAllowedAndMeansDisabled() {
        NavSettings settings = NavSettings.builder().timeoutMs(0L).build();
        assertEquals(0L, settings.timeoutMs());
        assertEquals(2_000L, settings.failureTimeoutMs(),
                "the stored failure budget remains valid but is disabled by timeout=0");
    }

    @Test
    void failureTimeoutMustCoverThePrimaryBudget() {
        assertThrows(IllegalArgumentException.class,
                () -> NavSettings.builder().timeoutMs(500L).failureTimeoutMs(400L).build());
        NavSettings settings = NavSettings.builder()
                .timeoutMs(500L)
                .failureTimeoutMs(2_000L)
                .build();
        assertEquals(2_000L, settings.failureTimeoutMs());
        assertEquals(3_000L, settings.withFailureTimeoutMs(3_000L).failureTimeoutMs());
        assertEquals(3_000L, settings.withTimeoutMs(3_000L).failureTimeoutMs(),
                "raising the primary budget raises the failure budget with it");
        assertEquals(0L, settings.withTimeoutMs(0L).timeoutMs());
    }

    @Test
    void maxFallZeroDisablesDropsButKeepsOtherSettings() {
        NavSettings settings = NavSettings.builder().maxFallBlocks(0).build();
        assertEquals(0, settings.maxFallBlocks());
        assertTrue(settings.allowSprint());
        assertTrue(settings.allowDiagonal());
    }

    @Test
    void settingsWithSameValuesAreEqual() {
        assertEquals(NavSettings.defaults(), NavSettings.builder().build());
        assertEquals(NavSettings.defaults().hashCode(), NavSettings.builder().build().hashCode());
    }
}
