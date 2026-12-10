package dev.silian.client;

import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One validated combat session request. RPC/JSON parsing happens outside this
 * record; the canonical constructor is the last line of defence and throws
 * {@link IllegalArgumentException} whose message is a stable contract error
 * code ({@code invalid_mode}, {@code invalid_duration}, ...).
 *
 * <p>{@code retreatHealth} is nullable on purpose: it is optional for PvE
 * (default 6.0) and forbidden for duels. A duel supplies exactly one of
 * {@code opponent} (UUID) or {@code opponentName}; both are request-only data
 * and never reach {@link CombatStatus}. {@code ownerAuthorized} is only set by
 * an explicit owner command and bypasses the duel allowlist after the target
 * is validated; auto-retaliation always uses false.
 *
 * <p>{@code targetProfile} defaults to {@link CombatTargetProfile#HOSTILE} and
 * is forbidden for duels. {@code weaponItem} is an optional hotbar item id
 * (namespace:path) that takes priority over the {@code weapon} preference; the
 * controller reports {@code weapon_unavailable} when it is not in slots 0-8.
 * {@code style} is {@code auto|melee|ranged} for both modes; an explicit
 * {@code ranged} PvE request is accepted but the controller soft-falls back to
 * melee when no bow/crossbow, arrows or line of sight are available.
 * {@code loadout} (default {@code auto}) optionally restricts which inventory
 * categories a test session may use:
 * {@code auto|sword|axe|bow|crossbow|melee|ranged|empty}. It is an inventory
 * weapon filter, never a strategy: a missing item degrades to an empty
 * hand/MELEE instead of retrying an unavailable mode.
 *
 * <p>{@code outputMode} (default {@code auto}) is the additive public modality
 * contract: one of the six concrete {@link CombatOutputMode} ids or
 * {@code auto}. The six ids already encode the {@link CombatStance} and
 * {@link ShieldPolicy} axes, so an explicit concrete mode must agree with the
 * legacy {@code shield} boolean (a {@code pure_melee} + {@code shield=true}
 * request is {@code invalid_output_mode}). {@code auto} derives the mode from
 * the legacy {@code style}+{@code shield} pair, which keeps every old request
 * compatible. {@code loadout} never conflicts with a mode.
 */
public record CombatSpec(
        String mode,
        int durationMs,
        int radius,
        Double retreatHealth,
        String weapon,
        boolean shield,
        UUID opponent,
        CombatTargetProfile targetProfile,
        String weaponItem,
        String opponentName,
        boolean ownerAuthorized,
        String style,
        String loadout,
        String outputMode,
        /** L1 local-revenge authorization; only valid for a duel. */
        boolean revenge) {
    public static final String MODE_PVE = "pve";
    public static final String MODE_DUEL = "duel";
    public static final String WEAPON_AUTO = "auto";
    public static final String WEAPON_SWORD = "sword";
    public static final String WEAPON_AXE = "axe";
    public static final String STYLE_AUTO = "auto";
    public static final String STYLE_MELEE = "melee";
    public static final String STYLE_RANGED = "ranged";
    public static final String LOADOUT_AUTO = "auto";
    public static final String LOADOUT_SWORD = "sword";
    public static final String LOADOUT_AXE = "axe";
    public static final String LOADOUT_BOW = "bow";
    public static final String LOADOUT_CROSSBOW = "crossbow";
    public static final String LOADOUT_MELEE = "melee";
    public static final String LOADOUT_RANGED = "ranged";
    public static final String LOADOUT_EMPTY = "empty";
    public static final String OUTPUT_MODE_AUTO = CombatOutputMode.AUTO_ID;

    public static final int MIN_DURATION_MS = 1_000;
    public static final int MAX_DURATION_MS = 300_000;
    public static final int DEFAULT_DURATION_MS = 30_000;
    public static final int MIN_RADIUS = 8;
    public static final int MAX_RADIUS = 128;
    /** Historical generic default retained for the Si contract. */
    public static final int DEFAULT_RADIUS = 64;
    /** PvE scan radius when the request omits radius. */
    public static final int PVE_DEFAULT_RADIUS = 16;
    /** Duel scan radius when the request omits radius. */
    public static final int DUEL_DEFAULT_RADIUS = 64;
    public static final double MIN_RETREAT_HEALTH = 0.0;
    public static final double MAX_RETREAT_HEALTH = 20.0;
    public static final double DEFAULT_RETREAT_HEALTH = 6.0;
    public static final int MAX_WEAPON_ITEM_LENGTH = 128;
    private static final Pattern ITEM_ID =
            Pattern.compile("[A-Za-z0-9_.-]+:[A-Za-z0-9_./-]+");
    public static final int MAX_OPPONENT_NAME_LENGTH = 16;
    private static final Pattern OPPONENT_NAME =
            Pattern.compile("[A-Za-z0-9_]{1," + MAX_OPPONENT_NAME_LENGTH + "}");

    /** Historical seven-field shape: hostile profile, no explicit weapon item. */
    public CombatSpec(
            String mode,
            int durationMs,
            int radius,
            Double retreatHealth,
            String weapon,
            boolean shield,
            UUID opponent) {
        this(
                mode,
                durationMs,
                radius,
                retreatHealth,
                weapon,
                shield,
                opponent,
                CombatTargetProfile.HOSTILE,
                null,
                null,
                false);
    }

    /** Historical nine-field shape: UUID duel, no owner bypass. */
    public CombatSpec(
            String mode,
            int durationMs,
            int radius,
            Double retreatHealth,
            String weapon,
            boolean shield,
            UUID opponent,
            CombatTargetProfile targetProfile,
            String weaponItem) {
        this(
                mode,
                durationMs,
                radius,
                retreatHealth,
                weapon,
                shield,
                opponent,
                targetProfile,
                weaponItem,
                null,
                false);
    }

    /** UUID/name shape before the style field was added. */
    public CombatSpec(
            String mode,
            int durationMs,
            int radius,
            Double retreatHealth,
            String weapon,
            boolean shield,
            UUID opponent,
            CombatTargetProfile targetProfile,
            String weaponItem,
            String opponentName,
            boolean ownerAuthorized) {
        this(
                mode,
                durationMs,
                radius,
                retreatHealth,
                weapon,
                shield,
                opponent,
                targetProfile,
                weaponItem,
                opponentName,
                ownerAuthorized,
                STYLE_AUTO);
    }

    /** Shape before the explicit test-loadout field was added. */
    public CombatSpec(
            String mode,
            int durationMs,
            int radius,
            Double retreatHealth,
            String weapon,
            boolean shield,
            UUID opponent,
            CombatTargetProfile targetProfile,
            String weaponItem,
            String opponentName,
            boolean ownerAuthorized,
            String style) {
        this(
                mode,
                durationMs,
                radius,
                retreatHealth,
                weapon,
                shield,
                opponent,
                targetProfile,
                weaponItem,
                opponentName,
                ownerAuthorized,
                style,
                LOADOUT_AUTO,
                OUTPUT_MODE_AUTO);
    }

    /** Full shape before the additive output_mode field was added. */
    public CombatSpec(
            String mode,
            int durationMs,
            int radius,
            Double retreatHealth,
            String weapon,
            boolean shield,
            UUID opponent,
            CombatTargetProfile targetProfile,
            String weaponItem,
            String opponentName,
            boolean ownerAuthorized,
            String style,
            String loadout) {
        this(
                mode,
                durationMs,
                radius,
                retreatHealth,
                weapon,
                shield,
                opponent,
                targetProfile,
                weaponItem,
                opponentName,
                ownerAuthorized,
                style,
                loadout,
                OUTPUT_MODE_AUTO);
    }

    /** Full shape before the additive revenge authorization was added. */
    public CombatSpec(
            String mode,
            int durationMs,
            int radius,
            Double retreatHealth,
            String weapon,
            boolean shield,
            UUID opponent,
            CombatTargetProfile targetProfile,
            String weaponItem,
            String opponentName,
            boolean ownerAuthorized,
            String style,
            String loadout,
            String outputMode) {
        this(mode, durationMs, radius, retreatHealth, weapon, shield, opponent,
                targetProfile, weaponItem, opponentName, ownerAuthorized, style,
                loadout, outputMode, false);
    }

    public CombatSpec {
        if (!MODE_PVE.equals(mode) && !MODE_DUEL.equals(mode)) {
            throw new IllegalArgumentException("invalid_mode");
        }
        if (revenge && !MODE_DUEL.equals(mode)) {
            throw new IllegalArgumentException("invalid_revenge");
        }
        // A duel may be unbounded (0 ms): the owner asked for no timeout.
        // PvE benchmarks keep the finite 1 s .. 5 min contract.
        if (durationMs == 0 && MODE_DUEL.equals(mode)) {
            // Accept the no-timeout sentinel only for a duel.
        } else if (durationMs < MIN_DURATION_MS || durationMs > MAX_DURATION_MS) {
            throw new IllegalArgumentException("invalid_duration");
        }
        if (radius < MIN_RADIUS || radius > MAX_RADIUS) {
            throw new IllegalArgumentException("invalid_radius");
        }
        if (weapon == null) {
            weapon = WEAPON_AUTO;
        }
        if (!WEAPON_AUTO.equals(weapon)
                && !WEAPON_SWORD.equals(weapon)
                && !WEAPON_AXE.equals(weapon)) {
            throw new IllegalArgumentException("invalid_weapon");
        }
        if (targetProfile == null) {
            targetProfile = CombatTargetProfile.HOSTILE;
        }
        if (MODE_DUEL.equals(mode) && targetProfile != CombatTargetProfile.HOSTILE) {
            throw new IllegalArgumentException("invalid_target_profile");
        }
        if (weaponItem != null
                && (weaponItem.length() > MAX_WEAPON_ITEM_LENGTH
                        || !ITEM_ID.matcher(weaponItem).matches())) {
            throw new IllegalArgumentException("invalid_weapon");
        }
        if (style == null) {
            style = STYLE_AUTO;
        }
        if (!STYLE_AUTO.equals(style)
                && !STYLE_MELEE.equals(style)
                && !STYLE_RANGED.equals(style)) {
            throw new IllegalArgumentException("invalid_style");
        }
        if (loadout == null) {
            loadout = LOADOUT_AUTO;
        }
        if (!LOADOUT_AUTO.equals(loadout)
                && !LOADOUT_SWORD.equals(loadout)
                && !LOADOUT_AXE.equals(loadout)
                && !LOADOUT_BOW.equals(loadout)
                && !LOADOUT_CROSSBOW.equals(loadout)
                && !LOADOUT_MELEE.equals(loadout)
                && !LOADOUT_RANGED.equals(loadout)
                && !LOADOUT_EMPTY.equals(loadout)) {
            throw new IllegalArgumentException("invalid_loadout");
        }
        if (outputMode == null) {
            outputMode = OUTPUT_MODE_AUTO;
        }
        CombatOutputMode parsedOutputMode;
        try {
            parsedOutputMode = CombatOutputMode.parse(outputMode);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("invalid_output_mode");
        }
        if (!parsedOutputMode.isAuto()
                && parsedOutputMode.shieldPolicy()
                        != (shield ? ShieldPolicy.ALLOWED : ShieldPolicy.NEVER)) {
            throw new IllegalArgumentException("invalid_output_mode");
        }
        if (opponentName != null
                && (opponentName.isBlank()
                        || opponentName.length() > MAX_OPPONENT_NAME_LENGTH
                        || !OPPONENT_NAME.matcher(opponentName).matches())) {
            throw new IllegalArgumentException("invalid_opponent");
        }
        if (MODE_PVE.equals(mode)) {
            if (opponent != null || opponentName != null || ownerAuthorized) {
                throw new IllegalArgumentException("invalid_opponent");
            }
            if (retreatHealth == null) {
                retreatHealth = DEFAULT_RETREAT_HEALTH;
            }
            if (!Double.isFinite(retreatHealth)
                    || retreatHealth < MIN_RETREAT_HEALTH
                    || retreatHealth > MAX_RETREAT_HEALTH) {
                throw new IllegalArgumentException("invalid_retreat_health");
            }
        } else {
            if (retreatHealth != null) {
                throw new IllegalArgumentException("invalid_retreat_health");
            }
            if ((opponent == null) == (opponentName == null)) {
                throw new IllegalArgumentException("invalid_opponent");
            }
        }
    }

    public static CombatSpec pve(int durationMs, int radius, double retreatHealth, String weapon, boolean shield) {
        return new CombatSpec(MODE_PVE, durationMs, radius, retreatHealth, weapon, shield, null);
    }

    public static CombatSpec pve(
            int durationMs,
            int radius,
            double retreatHealth,
            String weapon,
            boolean shield,
            CombatTargetProfile targetProfile,
            String weaponItem) {
        return new CombatSpec(
                MODE_PVE, durationMs, radius, retreatHealth, weapon, shield, null, targetProfile, weaponItem);
    }

    public static CombatSpec duel(UUID opponent, int durationMs, int radius, String weapon, boolean shield) {
        return new CombatSpec(MODE_DUEL, durationMs, radius, null, weapon, shield, opponent);
    }

    /** Auto-retaliation: ownerAuthorized may be true only when the owner set
     * auto_retaliate_allowlist_only=false; the controller still validates the
     * target. */
    public static CombatSpec duelAuto(
            UUID opponent,
            int durationMs,
            int radius,
            String weapon,
            boolean shield,
            boolean ownerAuthorized) {
        return new CombatSpec(
                MODE_DUEL,
                durationMs,
                radius,
                null,
                weapon,
                shield,
                opponent,
                CombatTargetProfile.HOSTILE,
                null,
                null,
                ownerAuthorized,
                STYLE_AUTO);
    }

    public static CombatSpec duelByName(
            String opponentName,
            int durationMs,
            int radius,
            String weapon,
            boolean shield,
            boolean ownerAuthorized) {
        return new CombatSpec(
                MODE_DUEL,
                durationMs,
                radius,
                null,
                weapon,
                shield,
                null,
                CombatTargetProfile.HOSTILE,
                null,
                opponentName,
                ownerAuthorized);
    }

    /** Concrete mode for this request: explicit or derived from style+shield. */
    public CombatOutputMode resolvedOutputMode() {
        return CombatOutputMode.resolve(outputMode, style, shield);
    }

    public boolean isRevenge() {
        return revenge;
    }

    public boolean isDuel() {
        return MODE_DUEL.equals(mode);
    }
}
