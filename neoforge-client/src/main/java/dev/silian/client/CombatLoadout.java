package dev.silian.client;

import java.util.List;

/**
 * Pure hotbar/offhand loadout for a duel or PvE session. It only reads an
 * immutable {@link InventorySnapshot}; it never moves items or switches slots.
 * Slots are inventory indices (0-8 hotbar), so the controller can pass them to
 * {@link CombatBody#selectHotbar(int)}.
 *
 * <p>Melee always remains possible (empty hand). The preferred melee order is
 * sword, axe, then an empty hotbar slot, so a missing sword never leaves the
 * controller without a melee option.
 *
 * <p>The sustained-fire choice is deliberately bow-first: a bow can be drawn
 * again immediately after release and benefits from Infinity, while a crossbow
 * must be reloaded for 25 ticks after every shot. A pre-charged crossbow is
 * kept as a one-shot opener because it needs no windup; once it fires the
 * controller replaces this loadout with {@link #withCrossbowSpent()} so the
 * next tick falls back to the bow.
 */
final class CombatLoadout {
    enum RangedChoice {
        NONE,
        BOW,
        CROSSBOW
    }

    record Weapon(int slot, String id, int rank) {
        boolean available() {
            return slot >= 0 && id != null && rank >= 0;
        }
    }

    private static final List<String> TIERS = List.of(
            "wooden", "stone", "iron", "golden", "diamond", "netherite");

    final Weapon sword;
    final Weapon axe;
    final Weapon bow;
    final Weapon crossbow;
    final int arrowCount;
    final boolean offhandShield;
    final boolean infiniteAmmo;
    final boolean crossbowCharged;
    final RangedChoice rangedChoice;
    /** Effective test modality (CombatSpec.LOADOUT_*); never null. */
    final String loadout;
    /**
     * First empty hotbar slot (0-8), or -1 when every hotbar slot is occupied.
     * Used to drop a ranged item after falling back to fists: leaving the bow
     * selected would keep the client visually drawing the wrong item even
     * though the style is already melee.
     */
    final int emptySlot;

    private CombatLoadout(
            Weapon sword,
            Weapon axe,
            Weapon bow,
            Weapon crossbow,
            int arrowCount,
            boolean offhandShield,
            boolean infiniteAmmo,
            boolean crossbowCharged,
            int emptySlot,
            String loadout) {
        this.sword = sword;
        this.axe = axe;
        this.bow = bow;
        this.crossbow = crossbow;
        this.arrowCount = Math.max(0, arrowCount);
        this.offhandShield = offhandShield;
        this.infiniteAmmo = infiniteAmmo;
        this.crossbowCharged = crossbowCharged;
        this.emptySlot = emptySlot;
        this.loadout = normalizeLoadout(loadout);
        this.rangedChoice = chooseRanged();
    }

    /** Historical auto shape. */
    static CombatLoadout from(InventorySnapshot inventory, boolean offhandShield) {
        return from(inventory, offhandShield, CombatSpec.LOADOUT_AUTO);
    }

    /**
     * Builds the loadout from an inventory snapshot, optionally narrowed to one
     * explicit test modality. Disallowed categories become an unavailable
     * weapon/slot rather than a fallback to another category: e.g. a
     * {@code bow} session with only a crossbow has no ranged option and falls
     * back to melee instead of using the crossbow.
     */
    static CombatLoadout from(
            InventorySnapshot inventory, boolean offhandShield, String loadoutMode) {
        String mode = normalizeLoadout(loadoutMode);
        if (inventory == null) {
            return new CombatLoadout(new Weapon(-1, null, -1), new Weapon(-1, null, -1),
                    new Weapon(-1, null, -1), new Weapon(-1, null, -1), 0, offhandShield, false,
                    false, -1, mode);
        }
        Weapon sword = allowsSword(mode) ? best(inventory, "sword") : new Weapon(-1, null, -1);
        Weapon axe = allowsAxe(mode) ? best(inventory, "axe") : new Weapon(-1, null, -1);
        Weapon bow = allowsBow(mode) ? item(inventory, "minecraft:bow") : new Weapon(-1, null, -1);
        Weapon crossbow = allowsCrossbow(mode)
                ? item(inventory, "minecraft:crossbow")
                : new Weapon(-1, null, -1);
        int arrows = 0;
        for (InventorySlot slot : inventory.inventory()) {
            if (slot != null && !slot.isEmpty() && "minecraft:arrow".equals(slot.id())) {
                arrows += Math.max(0, slot.count());
            }
        }
        boolean charged = crossbow.available() && inventory.slot(crossbow.slot()).crossbowCharged();
        // Infinity only matters for the bow. Reading it from a crossbow slot
        // (the old rangedSlot behavior) would wrongly mark a bow loadout
        // infinite when a crossbow happened to occupy the first ranged slot.
        boolean infinite = bow.available() && inventory.slot(bow.slot()).infiniteAmmo();
        return new CombatLoadout(
                sword,
                axe,
                bow,
                crossbow,
                arrows,
                offhandShield,
                infinite,
                charged,
                firstEmptyHotbarSlot(inventory),
                mode);
    }

    boolean hasSword() {
        return sword.available();
    }

    boolean hasAxe() {
        return axe.available();
    }

    boolean hasRanged() {
        return bow.available() || crossbow.available();
    }

    boolean hasBow() {
        return bow.available();
    }

    boolean hasCrossbow() {
        return crossbow.available();
    }

    int bowSlot() {
        return bow.slot();
    }

    int crossbowSlot() {
        return crossbow.slot();
    }

    boolean crossbowCharged() {
        return crossbowCharged;
    }

    RangedChoice rangedChoice() {
        return rangedChoice;
    }

    int rangedSlot() {
        return switch (rangedChoice) {
            case BOW -> bow.slot();
            case CROSSBOW -> crossbow.slot();
            default -> -1;
        };
    }

    String rangedId() {
        return switch (rangedChoice) {
            case BOW -> bow.id();
            case CROSSBOW -> crossbow.id();
            default -> null;
        };
    }

    boolean canShoot() {
        return hasRanged() && arrowCount > 0;
    }

    /**
     * Melee is always possible: an empty hand is a valid vanilla attack. The
     * controller therefore never has to abort a fight just because no sword or
     * axe was found.
     */
    boolean canMelee() {
        return true;
    }

    /**
     * Sword -> axe -> empty. The empty weapon has slot -1 and a null id; the
     * controller pairs it with {@link #emptySlot} (first free hotbar slot) so
     * it can put a bow away without pretending a weapon exists.
     */
    Weapon meleeWeapon() {
        if (hasSword()) {
            return sword;
        }
        if (hasAxe()) {
            return axe;
        }
        return new Weapon(-1, null, -1);
    }

    boolean hasMeleeWeapon() {
        return hasSword() || hasAxe();
    }

    int meleeSlot() {
        return meleeWeapon().slot();
    }

    /**
     * A charged crossbow fires once without a reload, then becomes an ordinary
     * uncharged crossbow. Recompute the choice so a bow is used next.
     */
    CombatLoadout withCrossbowSpent() {
        if (!crossbowCharged) {
            return this;
        }
        return new CombatLoadout(
                sword,
                axe,
                bow,
                crossbow,
                arrowCount,
                offhandShield,
                infiniteAmmo,
                false,
                emptySlot,
                loadout);
    }

    static String normalizeLoadout(String loadout) {
        if (loadout == null || loadout.isBlank()) {
            return CombatSpec.LOADOUT_AUTO;
        }
        return loadout;
    }

    private static boolean allowsSword(String loadout) {
        return CombatSpec.LOADOUT_AUTO.equals(loadout)
                || CombatSpec.LOADOUT_SWORD.equals(loadout)
                || CombatSpec.LOADOUT_MELEE.equals(loadout);
    }

    private static boolean allowsAxe(String loadout) {
        return CombatSpec.LOADOUT_AUTO.equals(loadout)
                || CombatSpec.LOADOUT_AXE.equals(loadout)
                || CombatSpec.LOADOUT_MELEE.equals(loadout);
    }

    private static boolean allowsBow(String loadout) {
        return CombatSpec.LOADOUT_AUTO.equals(loadout)
                || CombatSpec.LOADOUT_BOW.equals(loadout)
                || CombatSpec.LOADOUT_RANGED.equals(loadout);
    }

    private static boolean allowsCrossbow(String loadout) {
        return CombatSpec.LOADOUT_AUTO.equals(loadout)
                || CombatSpec.LOADOUT_CROSSBOW.equals(loadout)
                || CombatSpec.LOADOUT_RANGED.equals(loadout);
    }

    private RangedChoice chooseRanged() {
        if (bow.available()) {
            if (crossbow.available() && crossbowCharged) {
                return RangedChoice.CROSSBOW;
            }
            return RangedChoice.BOW;
        }
        return crossbow.available() ? RangedChoice.CROSSBOW : RangedChoice.NONE;
    }

    private static int firstEmptyHotbarSlot(InventorySnapshot inventory) {
        if (inventory == null) {
            return -1;
        }
        for (int slot = 0; slot <= 8; slot++) {
            InventorySlot candidate = inventory.slot(slot);
            if (candidate == null || candidate.isEmpty()) {
                return slot;
            }
        }
        return -1;
    }

    private static Weapon item(InventorySnapshot inventory, String id) {
        if (inventory == null) {
            return new Weapon(-1, null, -1);
        }
        for (InventorySlot slot : inventory.inventory()) {
            if (slot != null
                    && slot.slot() >= 0
                    && slot.slot() <= 8
                    && !slot.isEmpty()
                    && id.equals(slot.id())) {
                return new Weapon(slot.slot(), slot.id(), 0);
            }
        }
        return new Weapon(-1, null, -1);
    }

    private static Weapon best(InventorySnapshot inventory, String suffix) {
        if (inventory == null) {
            return new Weapon(-1, null, -1);
        }
        Weapon best = new Weapon(-1, null, -1);
        for (InventorySlot slot : inventory.inventory()) {
            if (slot == null
                    || slot.isEmpty()
                    || slot.slot() < 0
                    || slot.slot() > 8
                    || slot.id() == null
                    || !slot.id().startsWith("minecraft:")
                    || !slot.id().endsWith("_" + suffix)) {
                continue;
            }
            int rank = tierRank(slot.id());
            if (rank > best.rank()
                    || (rank == best.rank()
                            && (best.slot() < 0 || slot.slot() < best.slot()))) {
                best = new Weapon(slot.slot(), slot.id(), rank);
            }
        }
        return best;
    }

    private static int tierRank(String id) {
        for (int i = TIERS.size() - 1; i >= 0; i--) {
            if (id.startsWith("minecraft:" + TIERS.get(i) + "_")) {
                return i;
            }
        }
        return -1;
    }
}
