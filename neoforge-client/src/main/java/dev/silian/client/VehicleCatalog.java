package dev.silian.client;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Single source of truth for the vehicle entity types E6 exposes. The table is
 * intentionally exact: a modded or unrelated entity must never be reported as
 * a rideable vehicle just because its name contains "boat" or "minecart".
 *
 * <p>1.21.1 registers one {@code minecraft:boat} entity type and one
 * {@code minecraft:chest_boat} type; the wood/raft material is the
 * {@code Boat.Type} variant carried in entity data, not a separate entity id.
 * The per-wood item ids ({@code minecraft:oak_boat}, ...) are therefore not
 * entity types and never appear as {@code type} in vehicle facts.
 *
 * <p>{@code rideable} mirrors the vanilla interaction path this client uses
 * (right-click / use-entity): a plain minecart starts riding only when empty,
 * while chest/hopper minecarts open a container and furnace/tnt/spawner/
 * command-block minecarts do not mount at all. Horse-family animals, pigs and
 * striders still need the vanilla saddle/steering-item gates before the server
 * lets them be controlled; that gate is reported per entity as
 * {@code saddled}/{@code controllable}, not guessed here.
 */
final class VehicleCatalog {
    static final String KIND_BOAT = "boat";
    static final String KIND_MINECART = "minecart";
    static final String KIND_HORSE = "horse";
    static final String KIND_PIG = "pig";
    static final String KIND_STRIDER = "strider";
    static final String KIND_OTHER = "other";

    /** Hard bound for one bounded nearby-vehicle scan. */
    static final int MAX_NEARBY = 8;

    /** One catalog row: entity type id, vehicle kind, seats, rideable, steerable. */
    record Entry(String type, String kind, int seats, boolean rideable, boolean steerable) {}

    private static final Map<String, Entry> ENTRIES;

    static {
        Map<String, Entry> entries = new LinkedHashMap<>();
        // Boats: two seats (chest boats one); both are rideable and steerable.
        entries.put("minecraft:boat", new Entry("minecraft:boat", KIND_BOAT, 2, true, true));
        entries.put("minecraft:chest_boat", new Entry("minecraft:chest_boat", KIND_BOAT, 1, true, true));
        // Minecarts: only the plain cart is entered through a use-entity
        // interaction; the others open/act on their own block entity or do
        // nothing, so they are facts but are never mounted by E6.
        entries.put("minecraft:minecart", new Entry("minecraft:minecart", KIND_MINECART, 1, true, false));
        entries.put("minecraft:chest_minecart", new Entry("minecraft:chest_minecart", KIND_MINECART, 1, false, false));
        entries.put("minecraft:hopper_minecart", new Entry("minecraft:hopper_minecart", KIND_MINECART, 1, false, false));
        entries.put("minecraft:furnace_minecart", new Entry("minecraft:furnace_minecart", KIND_MINECART, 1, false, false));
        entries.put("minecraft:tnt_minecart", new Entry("minecraft:tnt_minecart", KIND_MINECART, 1, false, false));
        entries.put("minecraft:spawner_minecart", new Entry("minecraft:spawner_minecart", KIND_MINECART, 1, false, false));
        entries.put(
                "minecraft:command_block_minecart",
                new Entry("minecraft:command_block_minecart", KIND_MINECART, 1, false, false));
        // Rideable animals. Horse/donkey/mule share the AbstractHorse path;
        // pig and strider need their saddle plus vanilla steering item.
        entries.put("minecraft:horse", new Entry("minecraft:horse", KIND_HORSE, 1, true, true));
        entries.put("minecraft:donkey", new Entry("minecraft:donkey", KIND_HORSE, 1, true, true));
        entries.put("minecraft:mule", new Entry("minecraft:mule", KIND_HORSE, 1, true, true));
        entries.put("minecraft:pig", new Entry("minecraft:pig", KIND_PIG, 1, true, true));
        entries.put("minecraft:strider", new Entry("minecraft:strider", KIND_STRIDER, 1, true, true));
        ENTRIES = Map.copyOf(entries);
    }

    static final List<String> SUPPORTED = List.copyOf(ENTRIES.keySet());

    private VehicleCatalog() {}

    static Entry of(String entityType) {
        return entityType == null ? null : ENTRIES.get(entityType);
    }

    static boolean isSupported(String entityType) {
        return entityType != null && ENTRIES.containsKey(entityType);
    }

    /** Stable entity-type allowlist shared by the view filter and request parser. */
    static boolean isSupportedType(String type) {
        return isSupported(type);
    }
}
