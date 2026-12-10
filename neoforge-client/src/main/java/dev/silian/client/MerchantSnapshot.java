package dev.silian.client;

import java.util.List;

/**
 * Immutable snapshot of the currently open merchant menu: the generic container
 * window plus merchant level/xp/restock facts and the parsed offer list. This is
 * the L2 equivalent of mineflayer's {@code villager.trades}/{@code selectedTrade}
 * window facts.
 */
record MerchantSnapshot(
        int containerId,
        String type,
        String title,
        int level,
        int xp,
        boolean canRestock,
        List<MerchantOfferFacts> offers,
        ContainerSnapshot container) {
    MerchantSnapshot {
        offers = offers == null ? List.of() : List.copyOf(offers);
    }
}
