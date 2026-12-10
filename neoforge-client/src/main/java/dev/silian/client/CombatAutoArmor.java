package dev.silian.client;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure C2 auto-armor decision. It selects one known vanilla armour piece from
 * hotbar/main inventory and returns the shared {@link CombatItemSwapPlanner}
 * target facts; the controller runs the clicks only in a safe combat gap.
 *
 * <p>Shape informed by Meteor's {@code AutoArmor} (best-piece comparison plus a
 * durability threshold) and LiquidBounce's {@code ModuleAutoArmor} (a
 * durability save-armor option and inventory moves). Clean-room local rules:
 *
 * <ul>
 *   <li>Only an explicit vanilla armour id table is recognised. Modded,
 *       renamed or unknown items are never moved; a pumpkin/elytra/unknown
 *       stack already in an armour slot blocks that slot instead of being
 *       displaced.</li>
 *   <li>Empty slot: equip the highest material rank, then the least damaged
 *       piece, then the lowest source slot.</li>
 *   <li>Occupied slot: replace only with a strictly better material, or with
 *       the same material when the equipped piece is at/below the durability
 *       threshold and the candidate is meaningfully less damaged (+25%). This
 *       is the "补耐久" behaviour: C2 swaps a worn piece for a fresh one and
 *       does not attempt anvil/mending repair.</li>
 *   <li>One move at a time; the caller re-reads the inventory before the next
 *       move and verifies the target slot afterwards.</li>
 * </ul>
 */
final class CombatAutoArmor {
    /** Player armour inventory indices, feet first (vanilla order). */
    static final int BOOTS_SLOT = 36;
    static final int LEGGINGS_SLOT = 37;
    static final int CHESTPLATE_SLOT = 38;
    static final int HELMET_SLOT = 39;
    static final int MIN_DURABILITY_PERCENT = 0;
    static final int MAX_DURABILITY_PERCENT = 100;
    /** Durability gain required to replace an equally ranked worn piece. */
    static final double REPLACE_DURABILITY_GAIN = 0.25;
    /** Absolute floor; a nearly broken piece is always worth replacing. */
    static final double MIN_REPLACE_RATIO = 0.05;

    private CombatAutoArmor() {}

    enum Kind {
        HELMET,
        CHESTPLATE,
        LEGGINGS,
        BOOTS
    }

    record Piece(String itemId, Kind kind, int rank) {}

    /** One planned equip; {@code targetMenuSlot} is the vanilla InventoryMenu slot. */
    record Move(int sourceSlot, int targetSlot, int targetMenuSlot, String itemId, String reason) {
        Move {
            itemId = itemId == null ? "" : itemId;
            reason = reason == null ? "equip" : reason;
        }
    }

    private static final Map<String, Piece> PIECES = pieces();

    private static Map<String, Piece> pieces() {
        Map<String, Piece> map = new LinkedHashMap<>();
        add(map, "leather_helmet", Kind.HELMET, 1);
        add(map, "golden_helmet", Kind.HELMET, 2);
        add(map, "chainmail_helmet", Kind.HELMET, 3);
        add(map, "iron_helmet", Kind.HELMET, 4);
        add(map, "turtle_helmet", Kind.HELMET, 4);
        add(map, "diamond_helmet", Kind.HELMET, 5);
        add(map, "netherite_helmet", Kind.HELMET, 6);
        add(map, "leather_chestplate", Kind.CHESTPLATE, 1);
        add(map, "golden_chestplate", Kind.CHESTPLATE, 2);
        add(map, "chainmail_chestplate", Kind.CHESTPLATE, 3);
        add(map, "iron_chestplate", Kind.CHESTPLATE, 4);
        add(map, "diamond_chestplate", Kind.CHESTPLATE, 5);
        add(map, "netherite_chestplate", Kind.CHESTPLATE, 6);
        add(map, "leather_leggings", Kind.LEGGINGS, 1);
        add(map, "golden_leggings", Kind.LEGGINGS, 2);
        add(map, "chainmail_leggings", Kind.LEGGINGS, 3);
        add(map, "iron_leggings", Kind.LEGGINGS, 4);
        add(map, "diamond_leggings", Kind.LEGGINGS, 5);
        add(map, "netherite_leggings", Kind.LEGGINGS, 6);
        add(map, "leather_boots", Kind.BOOTS, 1);
        add(map, "golden_boots", Kind.BOOTS, 2);
        add(map, "chainmail_boots", Kind.BOOTS, 3);
        add(map, "iron_boots", Kind.BOOTS, 4);
        add(map, "diamond_boots", Kind.BOOTS, 5);
        add(map, "netherite_boots", Kind.BOOTS, 6);
        return Map.copyOf(map);
    }

    private static void add(Map<String, Piece> map, String path, Kind kind, int rank) {
        map.put("minecraft:" + path, new Piece("minecraft:" + path, kind, rank));
    }

    /** Known vanilla armour piece, or null for modded/unknown/non-armour. */
    static Piece piece(String itemId) {
        return itemId == null ? null : PIECES.get(itemId);
    }

    static int targetSlot(Kind kind) {
        return switch (kind) {
            case HELMET -> HELMET_SLOT;
            case CHESTPLATE -> CHESTPLATE_SLOT;
            case LEGGINGS -> LEGGINGS_SLOT;
            case BOOTS -> BOOTS_SLOT;
        };
    }

    /**
     * Chooses at most one equip from the current snapshot.
     *
     * @param minDurabilityPercent candidates below this remaining durability
     *     percentage are ignored (0..100; default 15 in combat.json)
     */
    static Move choose(InventorySnapshot snapshot, int minDurabilityPercent) {
        if (snapshot == null) {
            return null;
        }
        int minPercent = Math.max(
                MIN_DURABILITY_PERCENT, Math.min(MAX_DURABILITY_PERCENT, minDurabilityPercent));
        List<Candidate> candidates = new ArrayList<>();
        for (InventorySlot slot : snapshot.inventory()) {
            if (slot == null
                    || slot.isEmpty()
                    || slot.slot() < 0
                    || slot.slot() > 35) {
                continue;
            }
            Piece piece = piece(slot.id());
            if (piece == null) {
                continue;
            }
            double ratio = durabilityRatio(slot);
            if (ratio * 100.0 + 1.0E-9 < minPercent) {
                continue;
            }
            candidates.add(new Candidate(slot.slot(), slot.id(), piece, ratio));
        }
        if (candidates.isEmpty()) {
            return null;
        }
        // Head first: deterministic and matches the usual "most valuable slot"
        // repair order; a later tick handles the remaining pieces.
        for (int target : new int[] {HELMET_SLOT, CHESTPLATE_SLOT, LEGGINGS_SLOT, BOOTS_SLOT}) {
            Candidate best = bestFor(snapshot.slot(target), target, candidates);
            if (best == null) {
                continue;
            }
            InventorySlot current = snapshot.slot(target);
            boolean occupied = !current.isEmpty();
            String reason = occupied ? "replace_worn" : "equip_empty";
            return new Move(
                    best.sourceSlot,
                    target,
                    InventoryMenuSlots.menuSlot(target),
                    best.itemId,
                    reason);
        }
        return null;
    }

    private static Candidate bestFor(
            InventorySlot current, int targetSlot, List<Candidate> candidates) {
        Piece currentPiece = current.isEmpty() ? null : piece(current.id());
        if (!current.isEmpty() && currentPiece == null) {
            // Unknown/non-armour stack in an armour slot: never displace it.
            return null;
        }
        if (currentPiece != null && targetSlot(currentPiece.kind()) != targetSlot) {
            return null;
        }
        Candidate best = null;
        for (Candidate candidate : candidates) {
            if (targetSlot(candidate.piece.kind()) != targetSlot) {
                continue;
            }
            if (!improves(current, currentPiece, candidate)) {
                continue;
            }
            if (best == null || candidate.betterThan(best)) {
                best = candidate;
            }
        }
        return best;
    }

    private static boolean improves(
            InventorySlot current, Piece currentPiece, Candidate candidate) {
        if (current.isEmpty() || currentPiece == null) {
            return true;
        }
        if (candidate.piece.rank() > currentPiece.rank()) {
            return true;
        }
        if (candidate.piece.rank() < currentPiece.rank()) {
            return false;
        }
        double currentRatio = durabilityRatio(current);
        boolean worn = currentRatio <= Math.max(MIN_REPLACE_RATIO, durabilityThreshold(current));
        return worn
                && candidate.durabilityRatio
                        >= currentRatio + REPLACE_DURABILITY_GAIN;
    }

    /** Equipped pieces at/below 20% remaining are treated as worn. */
    static final double WORN_RATIO = 0.20;

    private static double durabilityThreshold(InventorySlot current) {
        return WORN_RATIO;
    }

    private static double durabilityRatio(InventorySlot slot) {
        if (slot == null || slot.isEmpty() || slot.maxDamage() <= 0) {
            return 1.0;
        }
        return Math.max(
                0.0,
                Math.min(
                        1.0,
                        (double) (slot.maxDamage() - slot.damage()) / slot.maxDamage()));
    }

    private record Candidate(int sourceSlot, String itemId, Piece piece, double durabilityRatio) {
        boolean betterThan(Candidate other) {
            if (other == null) {
                return true;
            }
            if (piece.rank() != other.piece.rank()) {
                return piece.rank() > other.piece.rank();
            }
            if (Math.abs(durabilityRatio - other.durabilityRatio) > 1.0E-6) {
                return durabilityRatio > other.durabilityRatio;
            }
            return sourceSlot < other.sourceSlot;
        }
    }
}
