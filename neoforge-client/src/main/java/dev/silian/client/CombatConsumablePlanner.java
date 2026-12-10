package dev.silian.client;

import java.util.List;
import java.util.Set;

/**
 * Pure C2 combat-gap consumable selection. The controller only calls this when
 * {@code CombatController.safeToEat()} says the current fight has a safe
 * window, so a gapple/potion is never started under a near hostile, an
 * incoming projectile or a creeper fuse.
 *
 * <p>Safety rules:
 *
 * <ul>
 *   <li>Hotbar only; the item-use primitive selects that slot and restores the
 *       previous slot afterwards.</li>
 *   <li>Golden apples are exact vanilla ids. Regular golden apple is preferred
 *       over the enchanted one, matching the conservative "do not burn the
 *       best consumable first" ordering.</li>
 *   <li>Potions are accepted only when the body marked the exact slot as a
 *       drinkable {@code minecraft:potion} whose every effect is beneficial.
 *       Splash/lingering potions, mixed-effect potions and unknown/modded
 *       contents are never used automatically.</li>
 *   <li>Health thresholds are independent for gapple and potion; either gate
 *       can be disabled.</li>
 * </ul>
 *
 * <p>Reference shape: Meteor's {@code AutoGap} health/potion settings and
 * LiquidBounce's consumable/auto-block ordering; this is a clean-room local
 * implementation with no code or dependency copied.
 */
final class CombatConsumablePlanner {
    static final String GOLDEN_APPLE = "minecraft:golden_apple";
    static final String ENCHANTED_GOLDEN_APPLE = "minecraft:enchanted_golden_apple";
    static final String POTION = "minecraft:potion";

    private CombatConsumablePlanner() {}

    enum Kind {
        GOLDEN_APPLE,
        POTION
    }

    record Choice(int slot, String itemId, Kind kind, String reason) {}

    /**
     * @param gappleEnabled {@code auto_gapple}
     * @param potionEnabled {@code auto_potion}
     * @param inventory current inventory
     * @param beneficialPotionSlots exact hotbar/main slots the body verified as
     *     drinkable with only beneficial effects; null/empty disables potions
     * @param health current health
     * @param gappleHealth gapple threshold
     * @param potionHealth potion threshold
     * @param safeWindow {@code safeToEat()} (no live near threat/projectile)
     * @param useChannelFree shared right-click lock is free and no inventory
     *     click plan is in flight
     */
    static Choice plan(
            boolean gappleEnabled,
            boolean potionEnabled,
            InventorySnapshot inventory,
            Set<Integer> beneficialPotionSlots,
            float health,
            int gappleHealth,
            int potionHealth,
            boolean safeWindow,
            boolean useChannelFree) {
        if (!safeWindow || !useChannelFree || inventory == null) {
            return null;
        }
        float safeHealth = Float.isFinite(health) ? Math.max(0.0F, health) : 20.0F;
        if (gappleEnabled && safeHealth <= Math.max(1, gappleHealth)) {
            int regular = firstHotbar(inventory, GOLDEN_APPLE);
            if (regular >= 0) {
                return new Choice(regular, GOLDEN_APPLE, Kind.GOLDEN_APPLE, "golden_apple");
            }
            int enchanted = firstHotbar(inventory, ENCHANTED_GOLDEN_APPLE);
            if (enchanted >= 0) {
                return new Choice(
                        enchanted,
                        ENCHANTED_GOLDEN_APPLE,
                        Kind.GOLDEN_APPLE,
                        "enchanted_golden_apple");
            }
        }
        if (potionEnabled && safeHealth <= Math.max(1, potionHealth)) {
            Set<Integer> allowed = beneficialPotionSlots == null
                    ? Set.of()
                    : beneficialPotionSlots;
            for (InventorySlot slot : inventory.inventory()) {
                if (slot == null
                        || slot.isEmpty()
                        || !InventoryMenuSlots.isHotbarSlot(slot.slot())
                        || !POTION.equals(slot.id())
                        || !allowed.contains(slot.slot())) {
                    continue;
                }
                return new Choice(slot.slot(), POTION, Kind.POTION, "beneficial_potion");
            }
        }
        return null;
    }

    /** First hotbar slot holding {@code itemId}, or -1. */
    static int firstHotbar(InventorySnapshot inventory, String itemId) {
        if (inventory == null || itemId == null) {
            return -1;
        }
        List<InventorySlot> slots = inventory.inventory();
        for (InventorySlot slot : slots) {
            if (slot != null
                    && !slot.isEmpty()
                    && InventoryMenuSlots.isHotbarSlot(slot.slot())
                    && itemId.equals(slot.id())) {
                return slot.slot();
            }
        }
        return -1;
    }
}
