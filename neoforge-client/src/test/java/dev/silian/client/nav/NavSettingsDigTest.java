package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** M4a settings defaults, wither/builder style, and validation. */
class NavSettingsDigTest {

    @Test
    void digDefaultsAreOffAndTickScale() {
        NavSettings settings = NavSettings.defaults();
        assertFalse(settings.allowBreak());
        assertFalse(settings.allowPlace());
        assertEquals(NavSettings.DEFAULT_BREAK_COST_SCALE, settings.breakCostScale());
        assertEquals(NavCosts.PLACE, settings.placeCost());
        assertEquals(20.0, NavCosts.PLACE, 1.0e-9);
    }

    @Test
    void miningIsOptInAndPreservedByBuilder() {
        NavSettings settings = NavSettings.builder().allowBreak(true).build();
        assertTrue(settings.allowBreak());
        assertFalse(settings.allowPlace());
    }

    @Test
    void placementIsOptInAndPreservedByBuilder() {
        NavSettings settings = NavSettings.builder().allowPlace(true).build();
        assertTrue(settings.allowPlace());
        assertFalse(settings.allowBreak());
    }

    @Test
    void builderOverridesBreakScaleAndPlaceCost() {
        NavSettings settings = NavSettings.builder()
                .allowBreak(true)
                .allowPlace(true)
                .breakCostScale(2.5)
                .placeCost(7.5)
                .build();
        assertEquals(2.5, settings.breakCostScale());
        assertEquals(7.5, settings.placeCost());
        assertTrue(settings.allowBreak());
        assertTrue(settings.allowPlace());
        assertEquals(20_000, settings.maxNodes());
        assertEquals(128, settings.maxPath());
    }

    @Test
    void withersReturnIndependentCopies() {
        NavSettings base = NavSettings.defaults();
        NavSettings changed = base.withAllowBreak(true)
                .withAllowPlace(true)
                .withBreakCostScale(3.0)
                .withPlaceCost(9.0);
        assertFalse(base.allowBreak());
        assertFalse(base.allowPlace());
        assertEquals(NavSettings.DEFAULT_BREAK_COST_SCALE, base.breakCostScale());
        assertEquals(NavCosts.PLACE, base.placeCost());
        assertTrue(changed.allowBreak());
        assertTrue(changed.allowPlace());
        assertEquals(3.0, changed.breakCostScale());
        assertEquals(9.0, changed.placeCost());
        assertFalse(changed.withAllowBreak(false).allowBreak());
        assertTrue(changed.allowBreak(), "wither must not mutate the original");
    }

    @Test
    void toBuilderPreservesAllDigFields() {
        NavSettings original = NavSettings.builder()
                .allowBreak(true)
                .allowPlace(true)
                .breakCostScale(0.25)
                .placeCost(0.0)
                .build();
        assertEquals(original, original.toBuilder().build());
    }

    @Test
    void negativeBreakScaleIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> NavSettings.builder().breakCostScale(-0.1).build());
    }

    @Test
    void infiniteBreakScaleIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> NavSettings.builder().breakCostScale(Double.POSITIVE_INFINITY).build());
    }

    @Test
    void nanBreakScaleIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> NavSettings.builder().breakCostScale(Double.NaN).build());
    }

    @Test
    void negativePlaceCostIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> NavSettings.builder().placeCost(-1.0).build());
    }

    @Test
    void infinitePlaceCostIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> NavSettings.builder().placeCost(Double.POSITIVE_INFINITY).build());
    }

    @Test
    void nanPlaceCostIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> NavSettings.builder().placeCost(Double.NaN).build());
    }

    @Test
    void zeroCostsAreAllowed() {
        NavSettings settings = NavSettings.builder()
                .breakCostScale(0.0)
                .placeCost(0.0)
                .build();
        assertEquals(0.0, settings.breakCostScale());
        assertEquals(0.0, settings.placeCost());
    }

    @Test
    void digFieldsParticipateInEquality() {
        NavSettings base = NavSettings.defaults();
        assertEquals(base, NavSettings.builder().build());
        assertFalse(base.equals(NavSettings.builder().allowBreak(true).build()));
        assertFalse(base.equals(NavSettings.builder().allowPlace(true).build()));
        assertFalse(base.equals(NavSettings.builder().breakCostScale(2.0).build()));
        assertFalse(base.equals(NavSettings.builder().placeCost(1.0).build()));
    }
}
