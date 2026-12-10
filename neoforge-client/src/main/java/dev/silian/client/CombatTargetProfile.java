package dev.silian.client;

/**
 * Benchmark-only target profiles. {@code hostile} is the production default and
 * keeps the historical PvE allowlist unchanged (creepers and passive animals are
 * not attackable). The other profiles are gated by
 * {@code combat.json -> allow_test_targets} and exist only for the local fight
 * benchmark; they never include players, villagers or pets.
 *
 * <p>The profile id is the wire value used by {@code target_profile}; parsing is
 * strict and unknown values throw {@code invalid_target_profile}, which the RPC
 * layer maps to HTTP 400.
 */
public enum CombatTargetProfile {
    HOSTILE("hostile"),
    PASSIVE("passive"),
    CREEPER("creeper"),
    TEST_ALL("test_all");

    private final String id;

    CombatTargetProfile(String id) {
        this.id = id;
    }

    String id() {
        return id;
    }

    boolean isTestProfile() {
        return this != HOSTILE;
    }

    boolean allowsHostile() {
        return this == HOSTILE || this == TEST_ALL;
    }

    boolean allowsPassive() {
        return this == PASSIVE || this == TEST_ALL;
    }

    boolean allowsCreeper() {
        return this == CREEPER || this == TEST_ALL;
    }

    static CombatTargetProfile parse(String raw) {
        if (raw != null) {
            for (CombatTargetProfile profile : values()) {
                if (profile.id.equals(raw)) {
                    return profile;
                }
            }
        }
        throw new IllegalArgumentException("invalid_target_profile");
    }
}
