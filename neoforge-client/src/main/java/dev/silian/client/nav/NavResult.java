package dev.silian.client.nav;

import java.util.Objects;

/**
 * Result of one bounded A* search.
 *
 * @param status terminal status
 * @param path reconstructed waypoints, empty unless {@code status} is
 *     {@code FOUND} or {@code SEGMENT}
 * @param expanded number of nodes popped from the open set
 * @param elapsedMs wall-clock time spent in the search, in milliseconds
 */
public record NavResult(NavStatus status, NavPath path, int expanded, long elapsedMs) {

    public NavResult {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(path, "path");
        if (expanded < 0) {
            throw new IllegalArgumentException("expanded must be >= 0: " + expanded);
        }
        if (elapsedMs < 0) {
            throw new IllegalArgumentException("elapsedMs must be >= 0: " + elapsedMs);
        }
        if (status != NavStatus.FOUND && status != NavStatus.SEGMENT && !path.isEmpty()) {
            throw new IllegalArgumentException(
                    "only FOUND/SEGMENT results may carry a path: " + status);
        }
        if (status == NavStatus.SEGMENT && path.isEmpty()) {
            throw new IllegalArgumentException("a SEGMENT result must carry a path");
        }
    }

    /** True only when the route actually reaches the requested goal. */
    public boolean found() {
        return status == NavStatus.FOUND;
    }

    /** Alias for {@link #found()} kept explicit at call sites. */
    public boolean complete() {
        return status == NavStatus.FOUND;
    }

    /**
     * True when a usable route is present: a complete route to the goal
     * ({@link NavStatus#FOUND}) or a Baritone best-so-far segment
     * ({@link NavStatus#SEGMENT}). The v2 engine follows either; legacy
     * consumers that require a goal should keep using {@link #found()}.
     */
    public boolean hasPath() {
        return status == NavStatus.FOUND || status == NavStatus.SEGMENT;
    }

    /** Creates a successful result. */
    public static NavResult found(NavPath path, int expanded, long elapsedMs) {
        return new NavResult(NavStatus.FOUND, path, expanded, elapsedMs);
    }

    /**
     * Creates a Baritone best-so-far segment result. The path is legal but its
     * end is not the requested goal.
     */
    public static NavResult segment(NavPath path, int expanded, long elapsedMs) {
        if (path == null || path.isEmpty()) {
            throw new IllegalArgumentException("a segment result needs a non-empty path");
        }
        return new NavResult(NavStatus.SEGMENT, path, expanded, elapsedMs);
    }

    /** Creates a failed result with an empty path. */
    public static NavResult failure(NavStatus status, int expanded, long elapsedMs) {
        if (status == NavStatus.FOUND) {
            throw new IllegalArgumentException("failure status must not be FOUND");
        }
        return new NavResult(status, NavPath.empty(), expanded, elapsedMs);
    }
}
