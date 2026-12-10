package dev.silian.client;

/**
 * Client-thread world reads and one-shot interactions used by the farm
 * primitive. The same seam is used by the facts view so maturity, hydration,
 * light and animal facts cannot drift between {@code views.farm} and the
 * operations.
 *
 * <p>All block interactions are normal vanilla client interactions: a real
 * {@code BlockHitResult} on the requested face goes through
 * {@code MultiPlayerGameMode.useItemOn}; an entity interaction goes through
 * {@code MultiPlayerGameMode.interact} (the same packet path mineflayer uses
 * for {@code activateBlock}/{@code activateEntity}). The body never invents a
 * block update, moves items between slots, navigates or clicks a screen.
 */
interface FarmBody {
    NavPlayerState playerState() throws ClientException;

    /** Null when interaction may continue, otherwise screen_open/owner_input/dead/... */
    String cancellationReason();

    double blockInteractionRange();

    double entityInteractionRange();

    /** True when every main-inventory slot is occupied (hotbar included). */
    boolean inventoryFull() throws ClientException;

    /** True when the item is already in the hotbar or offhand and can be used without moving it. */
    boolean hasUsableItem(String itemId) throws ClientException;

    /** Bounded crop/farmland/water/animal scan around the current player. */
    FarmScan scan(double radius) throws ClientException;

    /** Crop/farmland facts for one target block. */
    BlockProbe probe(GatherBlock pos) throws ClientException;

    /** Seed placement gates for one farmland/soil block. */
    PlantCheck plantCheck(String seedItem, GatherBlock soil) throws ClientException;

    /** Hoe/till gates for one dirt-like block. */
    TillCheck tillCheck(String hoeItem, GatherBlock pos) throws ClientException;

    /**
     * Animal facts plus whether {@code itemId} is food for it. A null item id
     * evaluates the currently held main-hand item.
     */
    AnimalProbe probeAnimal(int entityId, String itemId) throws ClientException;

    /**
     * One normal right-click on the top face of {@code pos} with {@code itemId}
     * selected from the hotbar/offhand. Returns {@code success}, {@code pass}
     * or {@code fail} from the client interaction result.
     */
    String useItemOnBlock(String itemId, GatherBlock pos) throws ClientException;

    /**
     * Right-click {@code pos} with an empty main hand (sweet-berry-style block
     * harvest). Fails closed when no empty hand slot is available.
     */
    String useEmptyHandOnBlock(GatherBlock pos) throws ClientException;

    /**
     * One normal entity interaction with {@code itemId} selected. Returns the
     * client interaction result name.
     */
    String interactEntity(String itemId, int entityId) throws ClientException;
}
