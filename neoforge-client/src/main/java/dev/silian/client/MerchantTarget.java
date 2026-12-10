package dev.silian.client;

/**
 * Bounded single-merchant target resolved before opening. It carries no
 * nearby-entity list and no scan radius; {@code distance} is the exact
 * player-to-entity distance checked against the bounded open radius.
 *
 * <p>{@code entityType} is always {@code minecraft:villager} or
 * {@code minecraft:wandering_trader}. {@code profession} is the villager
 * profession registry id, or null for a wandering trader.
 */
record MerchantTarget(
        int entityId,
        String entityType,
        String profession,
        double x,
        double y,
        double z,
        double distance) {}
