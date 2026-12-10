package dev.silian.client;

/**
 * Pure vanilla pickup-reach rule shared by the pickup planner and tests.
 *
 * <p>Minecraft's player pickup scan uses the player bounding box inflated by
 * {@code (1.0, 0.5, 1.0)} and intersects it with the item entity's bounding box
 * (see {@code Player#aiStep}/{@code ItemEntity#playerTouch}).  A player standing
 * on the rim one block above a mined hole does <em>not</em> pick up the item in
 * the hole even though the centre distance is only about 1.25; the player has to
 * descend.  The old centre-distance radius could not express that.
 *
 * <p>This class models the item as the vanilla 0.25 x 0.25 x 0.25 item box
 * (position is the box minimum).  The real body still uses the actual
 * {@code ItemEntity} box; this pure rule is for stand planning and tests.
 */
final class GatherPickupReach {
    static final double PLAYER_HALF_WIDTH = 0.3;
    static final double PLAYER_HEIGHT = 1.8;
    static final double ITEM_HALF_WIDTH = 0.125;
    static final double ITEM_HEIGHT = 0.25;
    static final double PICKUP_INFLATE_HORIZONTAL = 1.0;
    static final double PICKUP_INFLATE_VERTICAL = 0.5;

    private GatherPickupReach() {}

    /**
     * Whether a player whose feet are at {@code (x, y, z)} would pick up an item
     * whose bottom-centre position is {@code (dropX, dropY, dropZ)}.
     */
    static boolean standCanPickup(
            int x, int y, int z, double dropX, double dropY, double dropZ) {
        double playerMinX = x + 0.5 - PLAYER_HALF_WIDTH - PICKUP_INFLATE_HORIZONTAL;
        double playerMaxX = x + 0.5 + PLAYER_HALF_WIDTH + PICKUP_INFLATE_HORIZONTAL;
        double playerMinY = y - PICKUP_INFLATE_VERTICAL;
        double playerMaxY = y + PLAYER_HEIGHT + PICKUP_INFLATE_VERTICAL;
        double playerMinZ = z + 0.5 - PLAYER_HALF_WIDTH - PICKUP_INFLATE_HORIZONTAL;
        double playerMaxZ = z + 0.5 + PLAYER_HALF_WIDTH + PICKUP_INFLATE_HORIZONTAL;

        double itemMinX = dropX - ITEM_HALF_WIDTH;
        double itemMaxX = dropX + ITEM_HALF_WIDTH;
        double itemMinY = dropY;
        double itemMaxY = dropY + ITEM_HEIGHT;
        double itemMinZ = dropZ - ITEM_HALF_WIDTH;
        double itemMaxZ = dropZ + ITEM_HALF_WIDTH;

        return playerMinX < itemMaxX
                && playerMaxX > itemMinX
                && playerMinY < itemMaxY
                && playerMaxY > itemMinY
                && playerMinZ < itemMaxZ
                && playerMaxZ > itemMinZ;
    }
}
