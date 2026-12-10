package dev.silian.client;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.Direction;

/** Client-thread Minecraft operations shared by the break and pickup primitives. */
interface GatherBody {
    void executeOnClientThread(Runnable task);

    NavSnapshot captureSnapshot(int maxDistance) throws ClientException;

    NavPlayerState playerState() throws ClientException;

    /** Null when gather may continue, otherwise a cancellation code such as owner_input/screen_open. */
    String cancellationReason();

    /** Null when safe, otherwise low_health/hurt/monster_nearby/dangerous/chunk_unloaded. */
    String hazardReason();

    double blockInteractionRange();

    GatherTool selectTool(GatherBlock block) throws ClientException;

    /** Best face to aim at; null when requireExposed and every neighbour is sealed. */
    Direction bestFace(GatherBlock block, boolean requireExposed) throws ClientException;

    void aimAt(GatherBlock block, Direction face) throws ClientException;

    boolean aimReady(GatherBlock block, Direction face);

    double aimErrorDegrees(GatherBlock block, Direction face);

    void startBreak(GatherBlock block, Direction face) throws ClientException;

    void stopBreak(GatherBlock block, Direction face) throws ClientException;

    void abortBreak(GatherBlock block, Direction face);

    void swing(GatherBlock block);

    void showBreakProgress(GatherBlock block, int stage);

    void clearBreakProgress(GatherBlock block);

    boolean isAir(GatherBlock block) throws ClientException;

    int breakTicks(GatherBlock block, GatherTool tool);

    List<UUID> scanDrops(List<GatherBlock> blocks, Set<String> dropItemIds) throws ClientException;

    /** Wide player-centred scan for drops that fell outside the broken-block AABBs. */
    List<UUID> scanDropsNear(Set<String> dropItemIds, double radius) throws ClientException;

    boolean dropExists(UUID uuid);

    double dropDistance(UUID uuid);

    /**
     * Whether the real player/item boxes overlap under the vanilla pickup scan
     * (inflate 1.0/0.5/1.0). The default preserves fake/legacy bodies; the
     * Minecraft body uses the actual item AABB.
     */
    default boolean dropInPickupRange(UUID uuid) {
        return dropDistance(uuid) <= PickupSpec.DEFAULT_RADIUS;
    }

    /** Null when no safe stand is within the pickup radius of the drop. */
    NavPoint safeStandNearDrop(UUID uuid, double pickupRadius) throws ClientException;

    /**
     * Ordered safe stands near a drop. The default preserves fake/legacy bodies;
     * the Minecraft body returns several so the pickup loop can try the next
     * stand when one is inaccessible.
     */
    default List<NavPoint> safeStandsNearDrop(
            UUID uuid, double pickupRadius, int limit) throws ClientException {
        NavPoint stand = safeStandNearDrop(uuid, pickupRadius);
        return stand == null ? List.of() : List.of(stand);
    }

    /**
     * @param requirePickupReach true for final pickup stands, false for an
     *     approach-only stand search that is allowed to stop short.
     */
    default List<NavPoint> safeStandsNearDrop(
            UUID uuid, double pickupRadius, int limit, boolean requirePickupReach)
            throws ClientException {
        return safeStandsNearDrop(uuid, pickupRadius, limit);
    }

    int inventoryCount();

    /** Counts matching item ids in the player inventory, including offhand. */
    int countItems(Set<String> itemIds);

    boolean inventoryFull();

    NavigationStatus navigatePoint(NavPoint point) throws ClientException;

    /**
     * Point navigation that requires the final foot level (pickup stands and
     * climbing out of a one-block hole). Default preserves fake/legacy bodies.
     */
    default NavigationStatus navigatePointExact(NavPoint point) throws ClientException {
        return navigatePoint(point);
    }

    NavigationStatus navigationStatus();

    void stopNavigation();

    void clearInput();
}
