package dev.silian.client;

import java.util.List;
import java.util.Objects;
import net.minecraft.core.Direction;

/**
 * Pure policy helpers for the M4b1b2 live {@link dev.silian.client.nav.NavBlockOps}
 * adapter.
 *
 * <p>The class is deliberately free of client state: it only classifies block
 * ids and placement geometry. The live adapter reads the real hotbar/inventory,
 * support shapes, line of sight and reach; these helpers make the stable
 * decisions testable without starting Minecraft.
 *
 * <h2>Throwaway blocks</h2>
 * <p>A navigation placement is a disposable bridge or step-up block. It must not
 * be a bed, door, sign, container or other special block whose placement has
 * extra state or opens a screen. The id denylist is intentionally conservative
 * and is additionally backed by the live {@code BlockItem}/block-entity/
 * full-cube checks in {@link MinecraftNavBlockOps}. A block that is not listed
 * here but is not a generic full-cube {@code BlockItem} is still refused live.
 *
 * <h2>Placement faces</h2>
 * <p>A {@code PLACE} destination's support cell is one of five cells around the
 * placement cell: the four horizontal neighbours and the cell directly below.
 * The clicked support face always points from that support toward the placement
 * cell, so the mapping is fixed:
 *
 * <pre>
 * support at +X -> click WEST;  support at -X -> click EAST
 * support at +Z -> click NORTH; support at -Z -> click SOUTH
 * support below -> click UP
 * </pre>
 *
 * <p>The sixth possible neighbour (above the placement cell) is never a support:
 * that cell is the destination foot, which the M4a route requires to be
 * passable.
 */
final class NavBlockOpsPolicy {

    private NavBlockOpsPolicy() {}

    /**
     * True when a namespace:path block id is a plausible generic throwaway
     * block. This only applies the id denylist; the live adapter additionally
     * requires a {@code BlockItem}, a full collision cube, no block entity and a
     * successful support/placement context.
     */
    static boolean isGenericThrowaway(String blockId) {
        // One truth table for the planner inventory facts and the live adapter.
        return PlacementRules.isGenericThrowaway(blockId);
    }

    /**
     * Picks the first generic throwaway block from an ordered candidate list.
     *
     * <p>The live source orders candidates as selected hotbar slot, the other
     * hotbar slots, then the offhand, so the first accepted id is the one the
     * place primitive can use without moving items. Returns {@code null} when
     * the list is empty or every id is special/blank.
     */
    static String chooseThrowaway(List<String> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return null;
        }
        for (String candidate : candidates) {
            if (isGenericThrowaway(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * Maps a support offset from the placement cell to the support face that is
     * clicked. Returns {@code null} for the unsupported above-cell and any
     * non-adjacent offset.
     */
    static Direction supportFaceForOffset(int dx, int dy, int dz) {
        if (dx == 1 && dy == 0 && dz == 0) {
            return Direction.WEST;
        }
        if (dx == -1 && dy == 0 && dz == 0) {
            return Direction.EAST;
        }
        if (dx == 0 && dy == 0 && dz == 1) {
            return Direction.NORTH;
        }
        if (dx == 0 && dy == 0 && dz == -1) {
            return Direction.SOUTH;
        }
        if (dx == 0 && dy == -1 && dz == 0) {
            return Direction.UP;
        }
        return null;
    }

    /** True when the support belongs to the five legal placement faces. */
    static boolean isFiveFaceSupport(GatherBlock placementCell, PlaceSupport support) {
        if (placementCell == null || support == null || support.face() == null) {
            return false;
        }
        if (support.x() != placementCell.x()
                || support.y() != placementCell.y()
                || support.z() != placementCell.z()) {
            return false;
        }
        Direction expected = supportFaceForOffset(
                support.baseX() - placementCell.x(),
                support.baseY() - placementCell.y(),
                support.baseZ() - placementCell.z());
        return expected != null && expected == support.face();
    }

    /** True when at least one returned support is one of the five legal faces. */
    static boolean hasFiveFaceSupport(GatherBlock placementCell, List<PlaceSupport> supports) {
        if (supports == null) {
            return false;
        }
        for (PlaceSupport support : supports) {
            if (isFiveFaceSupport(placementCell, support)) {
                return true;
            }
        }
        return false;
    }

    /** Null-safe trim to an empty string; used for adapter reason tokens. */
    static String reasonOrEmpty(String reason) {
        return Objects.requireNonNullElse(reason, "").trim();
    }
}
