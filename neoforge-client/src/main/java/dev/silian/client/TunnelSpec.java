package dev.silian.client;

import java.util.Locale;
import java.util.Set;

/**
 * Read-only request for one straight 1x2 tunnel segment.
 *
 * <p>L1/L0 owns the strategic decision: direction, length, when to branch and
 * where to start. This primitive only translates the requested direction/length
 * into a bounded geometric plan from the <em>current player foot</em>. It does
 * not execute the plan, decide a length, select a site or choose a branch.
 */
public record TunnelSpec(String direction, int length, String profile) {
    public static final int MIN_LENGTH = 1;
    /** Hard length cap for one request; L1 may issue another segment afterwards. */
    public static final int MAX_LENGTH = 32;
    public static final String PROFILE_1X2 = "1x2";
    public static final Set<String> DIRECTIONS = Set.of("north", "south", "east", "west");

    public TunnelSpec {
        direction = direction == null ? null : direction.toLowerCase(Locale.ROOT);
        if (!DIRECTIONS.contains(direction)) {
            throw new IllegalArgumentException("direction must be north, south, east or west");
        }
        if (length < MIN_LENGTH || length > MAX_LENGTH) {
            throw new IllegalArgumentException("length must be between 1 and 32");
        }
        profile = profile == null || profile.isBlank() ? PROFILE_1X2 : profile.toLowerCase(Locale.ROOT);
        if (!PROFILE_1X2.equals(profile)) {
            throw new IllegalArgumentException("profile must be 1x2");
        }
    }

    public TunnelSpec(String direction, int length) {
        this(direction, length, PROFILE_1X2);
    }

    int dx() {
        return switch (direction) {
            case "east" -> 1;
            case "west" -> -1;
            default -> 0;
        };
    }

    int dz() {
        return switch (direction) {
            case "south" -> 1;
            case "north" -> -1;
            default -> 0;
        };
    }
}
