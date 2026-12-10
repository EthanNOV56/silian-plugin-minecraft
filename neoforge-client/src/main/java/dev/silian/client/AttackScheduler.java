package dev.silian.client;

/**
 * Pure melee attack cadence for the M3c combat-navigation mode.
 *
 * <p>This is a clean-room scheduling rule informed by the public behaviour of
 * {@code mineflayer-pvp} (MIT): its default attack range is 3.0 blocks, its
 * per-tick loop computes the entity distance, entering the range resets the
 * cooldown, and the full cooldown is {@code floor(20 / attackSpeed)} ticks
 * using the vanilla attack-speed table. No code, dependency or data file is
 * copied from that project. Unlike it, this class is only a scheduling gate:
 * the controller still requires the local {@link CombatCrit#MIN_CHARGE} attack
 * strength and keeps the existing crit, multi-target and creeper decisions.
 *
 * <p><b>Window vs. full cooldown.</b> The reference full cooldown (sword
 * 1.6 -> 12, axe 0.8/0.9/1.0 -> 25/22/20, pickaxe 1.2 -> 16, ...) is not the
 * local swing gate: the local policy requires {@code attackStrength >= 0.9}
 * and can start a crit jump exactly there. Opening the M3c window at the
 * reference full cooldown delayed every axe swing by the two ticks between 0.9
 * and 1.0 charge. This scheduler therefore uses the charge-adjusted window
 * {@code ceil(0.9 * 20 / attackSpeed)}: sword 12, axe 23/20/18, pickaxe 15,
 * shovel 18, trident 17, hoe 18 (wood/gold) / 9 (stone) / 6 (iron) / 5
 * (diamond/netherite), other 5. The final attack strength gate still runs on
 * top, so a window can never produce an undercharged hit.
 *
 * <p>Two extra M3c rules live here because they are timing, not strategy:
 *
 * <ul>
 *   <li>After a shield is explicitly released, an attack is deferred for
 *       {@value #SHIELD_DEACTIVATE_DELAY_TICKS} ticks (~100 ms) so the server
 *       sees the deactivation before the swing.</li>
 *   <li>For {@value #SHIELD_REACTIVATE_DELAY_TICKS} ticks (~150 ms) after a
 *       successful swing the shield is not re-raised. This is inside the local
 *       five-tick {@link CombatShield#WARMUP_TICKS} warmup and leaves the
 *       original shield decision in charge afterwards; creeper, EVADE,
 *       skeleton late-draw/ranged-guard and imminent-projectile safety bypass
 *       this hold-off.</li>
 * </ul>
 *
 * <p>The scheduler is stateful and single-threaded (client tick only). It never
 * touches Minecraft, the body, the camera, the shield or the hotbar. The
 * controller must call {@link #window} every combat tick so the range-entry
 * edge and the diagnostics stay current.
 *
 * <p>Vanilla attack speed is an item attribute; enchantments do not change it,
 * so no enchantment input is accepted. Unknown, empty-hand and non-weapon items
 * use the documented "other" attack-speed fallback of 4.0 (five-tick window).
 */
final class AttackScheduler {

    /** Same charge gate as the local crit policy; scheduling never bypasses it. */
    static final double MIN_ATTACK_STRENGTH = CombatCrit.MIN_CHARGE;
    /** Minecraft client ticks per second. */
    static final int TICKS_PER_SECOND = 20;

    /** Deactivate -> attack delay; mineflayer-pvp uses about 100 ms. */
    static final int SHIELD_DEACTIVATE_DELAY_TICKS = 2;
    /** Attack -> reactivate delay; mineflayer-pvp uses about 150 ms. */
    static final int SHIELD_REACTIVATE_DELAY_TICKS = 3;

    static final double SWORD_ATTACK_SPEED = 1.6;
    static final double DEFAULT_ATTACK_SPEED = 4.0;
    static final double PICKAXE_ATTACK_SPEED = 1.2;
    static final double SHOVEL_ATTACK_SPEED = 1.0;
    static final double TRIDENT_ATTACK_SPEED = 1.1;
    static final double WOODEN_OR_GOLDEN_HOE_ATTACK_SPEED = 1.0;
    static final double STONE_HOE_ATTACK_SPEED = 2.0;
    static final double IRON_HOE_ATTACK_SPEED = 3.0;
    static final double DIAMOND_OR_NETHERITE_HOE_ATTACK_SPEED = 4.0;
    static final double WOODEN_OR_STONE_AXE_ATTACK_SPEED = 0.8;
    static final double IRON_AXE_ATTACK_SPEED = 0.9;
    static final double GOLDEN_DIAMOND_OR_NETHERITE_AXE_ATTACK_SPEED = 1.0;

    static final String STATE_IDLE = "idle";
    static final String STATE_READY = "ready";
    static final String STATE_COOLDOWN = "cooldown";
    static final String STATE_NOT_CHARGED = "not_charged";
    static final String STATE_OUT_OF_RANGE = "out_of_range";
    static final String STATE_SHIELD_DEACTIVATING = "shield_deactivating";
    static final String STATE_DISABLED = "disabled";
    static final String STATE_CREEPER_BYPASS = "creeper_bypass";

    private boolean inRange;
    private int nextAttackTick = Integer.MIN_VALUE / 2;
    private int lastAttackTick = Integer.MIN_VALUE / 2;
    private int shieldDeactivatedTick = Integer.MIN_VALUE / 2;
    private String state = STATE_IDLE;

    /**
     * One evaluated attack window. {@code canAttack()} is deliberately strict:
     * only the {@code ready} state may swing.
     */
    record Window(
            int tick,
            boolean inRange,
            boolean charged,
            boolean cooldownReady,
            boolean shieldReady,
            int cooldownRemaining,
            String state) {
        boolean canAttack() {
            return STATE_READY.equals(state);
        }
    }

    /** Clears the cooldown, latch and shield timing. */
    void reset() {
        inRange = false;
        nextAttackTick = Integer.MIN_VALUE / 2;
        lastAttackTick = Integer.MIN_VALUE / 2;
        shieldDeactivatedTick = Integer.MIN_VALUE / 2;
        state = STATE_IDLE;
    }

    /**
     * Evaluates one tick. The caller passes the item currently held in the main
     * hand, the sampled vanilla attack strength and whether the target is
     * inside the melee attack reach.
     *
     * <p>Entering range ({@code false -> true}) resets the cooldown, matching
     * the reference rule. It does not bypass {@link #MIN_ATTACK_STRENGTH}; a
     * re-entered range still has to be fully charged.
     */
    Window window(
            int tick,
            String weaponItem,
            float attackStrength,
            boolean nowInRange) {
        observeRange(nowInRange, tick);
        boolean charged = attackStrength + 1.0E-6F >= (float) MIN_ATTACK_STRENGTH;
        boolean cooldownReady = tick >= nextAttackTick;
        boolean shieldReady =
                tick - shieldDeactivatedTick >= SHIELD_DEACTIVATE_DELAY_TICKS;
        int cooldownRemaining =
                cooldownReady ? 0 : Math.max(0, nextAttackTick - tick);
        String nextState;
        if (!inRange) {
            nextState = STATE_OUT_OF_RANGE;
        } else if (!charged) {
            nextState = STATE_NOT_CHARGED;
        } else if (!cooldownReady) {
            nextState = STATE_COOLDOWN;
        } else if (!shieldReady) {
            nextState = STATE_SHIELD_DEACTIVATING;
        } else {
            nextState = STATE_READY;
        }
        state = nextState;
        return new Window(
                tick,
                inRange,
                charged,
                cooldownReady,
                shieldReady,
                cooldownRemaining,
                nextState);
    }

    /** Observes the range edge; {@code false -> true} opens the window now. */
    void observeRange(boolean nowInRange, int tick) {
        if (nowInRange && !inRange) {
            nextAttackTick = tick;
        }
        inRange = nowInRange;
    }

    /**
     * Records a successful swing. The cooldown for the next window is derived
     * from the weapon actually used for this hit.
     */
    void onAttack(int tick, String weaponItem) {
        lastAttackTick = tick;
        nextAttackTick = tick + cooldownTicks(weaponItem);
        state = STATE_COOLDOWN;
    }

    /** Records an explicit shield release so the next swing can wait ~100 ms. */
    void onShieldReleased(int tick) {
        shieldDeactivatedTick = tick;
    }

    /**
     * True when the post-attack hold-off has elapsed and the shield may be
     * raised again by the local {@link CombatShield} decision. Creeper and
     * projectile safety are handled by the controller and do not consult this.
     */
    boolean shieldRaiseAllowed(int tick) {
        return tick - lastAttackTick >= SHIELD_REACTIVATE_DELAY_TICKS;
    }

    /** Ticks since the last successful swing; large when no swing happened yet. */
    int ticksSinceAttack(int tick) {
        return tick - lastAttackTick;
    }

    /** Next absolute tick at which the weapon cooldown has elapsed. */
    int nextAttackTick() {
        return nextAttackTick;
    }

    /** Cooldown ticks still remaining, or 0. */
    int cooldownRemaining(int tick) {
        return Math.max(0, nextAttackTick - tick);
    }

    /** Last evaluated state token; never {@code null}. */
    String state() {
        return state;
    }

    /** True after a target entered the melee range and before it leaves. */
    boolean inRange() {
        return inRange;
    }

    /**
     * Attack-speed table used by the M3c scheduler. Names are matched by their
     * path suffix so namespaced and modded ids with the same suffix behave
     * consistently; anything else uses the documented other-item fallback.
     */
    static double attackSpeed(String itemId) {
        String path = path(itemId);
        if (path.endsWith("_sword") || "sword".equals(path)) {
            return SWORD_ATTACK_SPEED;
        }
        if (path.endsWith("_axe") || "axe".equals(path)) {
            return axeAttackSpeed(path);
        }
        if (path.endsWith("_pickaxe") || "pickaxe".equals(path)) {
            return PICKAXE_ATTACK_SPEED;
        }
        if (path.endsWith("_shovel") || "shovel".equals(path)) {
            return SHOVEL_ATTACK_SPEED;
        }
        if (path.endsWith("_hoe") || "hoe".equals(path)) {
            return hoeAttackSpeed(path);
        }
        if ("trident".equals(path) || path.endsWith("_trident")) {
            return TRIDENT_ATTACK_SPEED;
        }
        return DEFAULT_ATTACK_SPEED;
    }

    /**
     * Local attack window at the 0.9 charge gate:
     * {@code ceil(0.9 * 20 / attackSpeed)}, at least one tick. This is two
     * ticks earlier than the reference full cooldown for a 0.8 axe and one tick
     * earlier for a 1.2 pickaxe, so a crit jump is not delayed past the local
     * charged state. The full-cooldown values remain the reference baseline.
     */
    static int cooldownTicks(String itemId) {
        double chargedTicks =
                MIN_ATTACK_STRENGTH * TICKS_PER_SECOND / attackSpeed(itemId);
        return Math.max(1, (int) Math.ceil(chargedTicks - 1.0E-9));
    }

    /**
     * Axe speeds follow the vanilla tiers used by the reference:
     * wooden/stone 0.8, iron 0.9, golden/diamond/netherite 1.0. An unknown axe
     * uses the slowest documented tier so the scheduler errs on the safe side.
     */
    private static double axeAttackSpeed(String path) {
        if (path.startsWith("golden_")
                || path.startsWith("diamond_")
                || path.startsWith("netherite_")) {
            return GOLDEN_DIAMOND_OR_NETHERITE_AXE_ATTACK_SPEED;
        }
        if (path.startsWith("iron_")) {
            return IRON_AXE_ATTACK_SPEED;
        }
        return WOODEN_OR_STONE_AXE_ATTACK_SPEED;
    }

    /**
     * Hoe speeds follow the vanilla tiers: wood/gold 1.0, stone 2.0, iron 3.0,
     * diamond/netherite 4.0. An unknown hoe uses the slowest documented tier.
     */
    private static double hoeAttackSpeed(String path) {
        if (path.startsWith("stone_")) {
            return STONE_HOE_ATTACK_SPEED;
        }
        if (path.startsWith("iron_")) {
            return IRON_HOE_ATTACK_SPEED;
        }
        if (path.startsWith("diamond_") || path.startsWith("netherite_")) {
            return DIAMOND_OR_NETHERITE_HOE_ATTACK_SPEED;
        }
        return WOODEN_OR_GOLDEN_HOE_ATTACK_SPEED;
    }

    private static String path(String itemId) {
        if (itemId == null || itemId.isBlank()) {
            return "";
        }
        String trimmed = itemId.trim().toLowerCase(java.util.Locale.ROOT);
        int colon = trimmed.indexOf(':');
        return colon >= 0 ? trimmed.substring(colon + 1) : trimmed;
    }
}
