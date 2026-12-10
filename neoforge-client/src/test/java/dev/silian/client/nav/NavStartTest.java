package dev.silian.client.nav;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Start-only tolerance rules shared by the v2 engine and A*.
 *
 * <p>A slab/stairs/carpet reaches the core as {@link NavBlockKind#SOLID}; the
 * supported-start rule accepts it only when the head is loaded/passable and the
 * cell below is also a support. Intermediate nodes and goals remain strict.
 */
class NavStartTest {

    private static final NavSettings WALK = NavSettings.builder()
            .allowSprint(false)
            .allowDiagonal(false)
            .build();

    @Test
    void supportedColumnIsAcceptedOnlyAsAStart() {
        NavWorldBuilder builder = base();
        builder.set(0, 1, 0, NavBlockKind.SOLID);

        ArrayNavWorld world = builder.build();

        assertFalse(NavStart.isNavigableCell(world, 0, 1, 0, WALK),
                "a partial support is not a regular standable cell");
        assertTrue(NavStart.isSupportedStartCell(world, 0, 1, 0, WALK));
    }

    @Test
    void supportedColumnNeedsLoadedHeadroomAndSupportBelow() {
        NavWorldBuilder blockedHead = base();
        blockedHead.set(0, 1, 0, NavBlockKind.SOLID);
        blockedHead.set(0, 2, 0, NavBlockKind.SOLID);
        assertFalse(NavStart.isSupportedStartCell(
                blockedHead.build(), 0, 1, 0, WALK));

        NavWorldBuilder floating = base();
        floating.set(0, 1, 0, NavBlockKind.SOLID);
        floating.set(0, 0, 0, NavBlockKind.PASSABLE);
        assertFalse(NavStart.isSupportedStartCell(
                floating.build(), 0, 1, 0, WALK));
    }

    @Test
    void supportedColumnOverWaterIsAcceptedLikeV1() {
        NavWorldBuilder builder = base();
        builder.set(0, 1, 0, NavBlockKind.SOLID);
        builder.set(0, 0, 0, NavBlockKind.WATER);
        assertTrue(NavStart.isSupportedStartCell(builder.build(), 0, 1, 0, WALK));
    }

    @Test
    void hazardOrDangerAdjacentColumnIsRejected() {
        NavWorldBuilder hazard = base();
        hazard.set(0, 1, 0, NavBlockKind.SOLID);
        hazard.set(0, 0, 0, NavBlockKind.LAVA);
        assertFalse(NavStart.isSupportedStartCell(hazard.build(), 0, 1, 0, WALK));

        NavWorldBuilder adjacent = base();
        adjacent.set(0, 1, 0, NavBlockKind.SOLID);
        adjacent.set(1, 1, 0, NavBlockKind.DANGER);
        assertFalse(NavStart.isSupportedStartCell(adjacent.build(), 0, 1, 0, WALK));
    }

    @Test
    void edgeSupportUsesThe3x3FootprintBelow() {
        NavWorldBuilder supported = base();
        supported.set(0, 0, 0, NavBlockKind.PASSABLE);
        assertFalse(NavStart.isNavigableCell(supported.build(), 0, 1, 0, WALK));
        assertTrue(NavStart.isSupportedStartCell(supported.build(), 0, 1, 0, WALK));

        NavWorldBuilder unsupported = base();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                unsupported.set(dx, 0, dz, NavBlockKind.PASSABLE);
            }
        }
        assertFalse(NavStart.isSupportedStartCell(unsupported.build(), 0, 1, 0, WALK));
    }

    private static NavWorldBuilder base() {
        NavWorldBuilder builder = new NavWorldBuilder();
        builder.fill(-2, 0, -2, 3, 0, 3, NavBlockKind.SOLID);
        builder.fill(-2, 1, -2, 3, 4, 3, NavBlockKind.PASSABLE);
        return builder;
    }
}
