package dev.silian.client;

/**
 * Public output modality of a combat session: the cross product of the
 * compulsory {@link CombatStance} offense axis and the {@link ShieldPolicy}
 * axis, plus the legacy {@link #AUTO} sentinel.
 *
 * <p>This type is a request/status contract only: it does not duplicate the
 * inventory {@code loadout} filter. {@code loadout} still decides which weapons
 * a session may equip (including the empty-hand degradation cases); the output
 * mode decides what the policy is allowed to do with them.
 *
 * <p>{@link #allowsMelee()} and {@link #allowsRanged()} describe the
 * <em>proactive</em> offense axes of a concrete mode (both are true for
 * {@link #MIXED}). They are deliberately not a promise that a mode can never
 * swing: a RANGED session still degrades to an empty-hand melee fallback when
 * no ranged action is viable, and every mode swings with the empty hand when
 * no weapon is available.
 */
public enum CombatOutputMode {
    PURE_MELEE("pure_melee", CombatStance.MELEE, ShieldPolicy.NEVER),
    MELEE_SHIELD("melee_shield", CombatStance.MELEE, ShieldPolicy.ALLOWED),
    PURE_RANGED("pure_ranged", CombatStance.RANGED, ShieldPolicy.NEVER),
    RANGED_SHIELD("ranged_shield", CombatStance.RANGED, ShieldPolicy.ALLOWED),
    MIXED("mixed", CombatStance.MIXED, ShieldPolicy.NEVER),
    MIXED_SHIELD("mixed_shield", CombatStance.MIXED, ShieldPolicy.ALLOWED),
    AUTO("auto", null, null);

    public static final String AUTO_ID = "auto";

    private final String id;
    private final CombatStance stance;
    private final ShieldPolicy shieldPolicy;

    CombatOutputMode(String id, CombatStance stance, ShieldPolicy shieldPolicy) {
        this.id = id;
        this.stance = stance;
        this.shieldPolicy = shieldPolicy;
    }

    public String id() {
        return id;
    }

    public boolean isAuto() {
        return this == AUTO;
    }

    /** Offense axis; {@code null} only for the unresolved {@link #AUTO}. */
    public CombatStance stance() {
        return stance;
    }

    /** Shield axis; {@code null} only for the unresolved {@link #AUTO}. */
    public ShieldPolicy shieldPolicy() {
        return shieldPolicy;
    }

    /** True when melee is a permitted proactive offense axis. */
    public boolean allowsMelee() {
        return stance == CombatStance.MELEE || stance == CombatStance.MIXED;
    }

    /** True when ranged is a permitted proactive offense axis. */
    public boolean allowsRanged() {
        return stance == CombatStance.RANGED || stance == CombatStance.MIXED;
    }

    /**
     * True when the mode may pick melee without an emergency fallback; false
     * for RANGED, where melee is only reachable when no ranged action is
     * viable.
     */
    public boolean proactiveMelee() {
        return stance != null && stance.proactiveMelee();
    }

    /** True when shields may be raised at all. */
    public boolean allowsShield() {
        return shieldPolicy == ShieldPolicy.ALLOWED;
    }

    /** Parses an exact public id, throwing {@code invalid_output_mode}. */
    public static CombatOutputMode parse(String id) {
        if (id != null) {
            for (CombatOutputMode mode : values()) {
                if (mode.id.equals(id)) {
                    return mode;
                }
            }
        }
        throw new IllegalArgumentException("invalid_output_mode");
    }

    /** Parses an optional id; null/blank resolve to {@link #AUTO}. */
    public static CombatOutputMode parseNullable(String id) {
        if (id == null || id.isBlank()) {
            return AUTO;
        }
        return parse(id);
    }

    /** Builds a concrete mode from the two axes. */
    public static CombatOutputMode of(CombatStance stance, ShieldPolicy shieldPolicy) {
        if (stance == null) {
            throw new IllegalArgumentException("invalid_output_mode");
        }
        ShieldPolicy policy = shieldPolicy == null ? ShieldPolicy.NEVER : shieldPolicy;
        for (CombatOutputMode mode : values()) {
            if (mode.stance == stance && mode.shieldPolicy == policy) {
                return mode;
            }
        }
        throw new IllegalArgumentException("invalid_output_mode");
    }

    /**
     * Legacy derivation: an old request only carried {@code style}
     * (auto/melee/ranged) and a shield boolean. Loadout is deliberately not an
     * input here because it is an inventory filter, not a strategy.
     */
    public static CombatOutputMode derive(String legacyStyle, boolean shield) {
        CombatStance stance = switch (legacyStyle == null ? CombatSpec.STYLE_AUTO : legacyStyle) {
            case CombatSpec.STYLE_MELEE -> CombatStance.MELEE;
            case CombatSpec.STYLE_RANGED -> CombatStance.RANGED;
            default -> CombatStance.MIXED;
        };
        return of(stance, shield ? ShieldPolicy.ALLOWED : ShieldPolicy.NEVER);
    }

    /** Resolves an explicit mode or derives one from the legacy fields. */
    public static CombatOutputMode resolve(String outputMode, String legacyStyle, boolean shield) {
        CombatOutputMode parsed = parseNullable(outputMode);
        return parsed.isAuto() ? derive(legacyStyle, shield) : parsed;
    }

    /** True when {@code id} names one of the six concrete modes. */
    public static boolean isConcrete(String id) {
        return !parse(id).isAuto();
    }
}
