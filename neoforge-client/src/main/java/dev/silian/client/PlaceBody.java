package dev.silian.client;

import java.util.List;

/**
 * Client-thread world gates used by the L2 single-block place primitive. The
 * place controller owns no navigation, pickup or inventory behaviour; these
 * are the only world reads and the single placement click it needs.
 */
interface PlaceBody {
    NavPlayerState playerState() throws ClientException;

    /** Null when placing may continue, otherwise a cancellation code such as screen_open. */
    String cancellationReason();

    /** Null when safe, otherwise low_health/hurt/monster_nearby/dangerous. */
    String hazardReason();

    boolean isLoaded(GatherBlock block) throws ClientException;

    /** Registered block id at the target, or null when the chunk is not loaded. */
    String blockIdAt(GatherBlock block) throws ClientException;

    /** True for air, fluids and other blocks that can be replaced in place. */
    boolean isReplaceable(GatherBlock block) throws ClientException;

    /** True for a registered block that has a placeable item; no block whitelist. */
    boolean isPlaceableBlock(String blockId) throws ClientException;

    /**
     * True when the item for {@code blockId} is in the hotbar or offhand, so it
     * can be used without moving items into another slot.
     */
    boolean itemAvailable(String blockId) throws ClientException;

    /**
     * Adjacent support faces where the requested block can survive, ordered by
     * preference (nearest click point first). Empty when no neighbour works.
     */
    List<PlaceSupport> supports(GatherBlock target, String blockId) throws ClientException;

    /** Whether the unit cell at {@code block} collides with a player or entity. */
    boolean entityCollision(GatherBlock block) throws ClientException;

    /** Lava/fire/TNT/water at the target, its neighbours or the support's neighbours. */
    boolean hazardNear(GatherBlock target, PlaceSupport support) throws ClientException;

    double distanceFromEye(PlaceSupport support) throws ClientException;

    /** Eye-to-click-point clip must hit the supporting block. */
    boolean hasLineOfSight(PlaceSupport support) throws ClientException;

    double blockInteractionRange();

    /** One 10-degree-per-tick aim step; true once the click point is aimed at. */
    boolean aim(PlaceSupport support) throws ClientException;

    /**
     * One normal use-item-on click. Picks an already selected hotbar item or the
     * offhand item and switches the selected hotbar slot when needed; it never
     * moves items between slots.
     */
    void place(String blockId, PlaceSupport support) throws ClientException;

    /**
     * B4b world-border gate. Defaults to {@code true} for pre-B4b fakes; the
     * live body answers from the real world border. Both the target/headroom
     * and the clicked support must be inside it.
     */
    default boolean withinWorldBorder(GatherBlock block) throws ClientException {
        return true;
    }

    /**
     * B4b Baritone place-against gate for one support cell. Defaults to
     * {@code true} so a fake that models the old five-face support set keeps
     * working; the live body reproduces
     * {@code MovementHelper.canPlaceAgainst} (shape-full cube or glass, with the
     * reference's shape exclusions and world-border margin).
     */
    default boolean canPlaceAgainst(GatherBlock base) throws ClientException {
        return true;
    }

    /**
     * B4b detailed target/support/fluid rejection for one placement, or
     * {@code null} when the live cell is legal. Defaults to {@code null}; the
     * live body maps the real {@code BlockState} to
     * {@link PlacementRules} and returns the same stable tokens the planner
     * uses, so a rejected operation reports why instead of a generic failure.
     */
    default String placementBlocker(GatherBlock target, PlaceSupport support)
            throws ClientException {
        return null;
    }
}
