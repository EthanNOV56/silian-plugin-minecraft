package dev.silian.client;

import dev.silian.client.nav.NavSettings;
import dev.silian.client.nav.NavWorld;
import dev.silian.client.nav.NavWorldProvider;
import java.util.Objects;

/**
 * Live {@link NavWorldProvider} for the M4b1b2 block-operation executor.
 *
 * <p>Every call captures a fresh bounded client snapshot through
 * {@link SnapshotSource}, builds the explicit {@link HomeGuard} from the same
 * owner policy and returns a new {@link ClientNavWorld}. The executor calls this
 * before each operation and again after every completed operation; returning a
 * fresh snapshot is what makes the post-operation
 * {@link dev.silian.client.nav.NavPathRevalidator} see the server-confirmed
 * block change rather than the immutable A* planning snapshot.
 *
 * <p>A capture exception, a null snapshot or a null player mapping returns
 * {@code null}. {@link dev.silian.client.nav.NavBlockExecutor} maps that to the
 * fail-closed {@code world_unavailable}/replan path and never dereferences it.
 * The provider never mutates the world, never loads chunks and never plans.
 *
 * <p>Instances are mutable counters and are not thread-safe; use one per active
 * route and call {@link #world()} from the client tick thread only.
 */
final class LiveNavWorldProvider implements NavWorldProvider {

    /** Client-thread snapshot source (normally the real {@link NavBody}). */
    @FunctionalInterface
    interface SnapshotSource {
        NavSnapshot capture() throws ClientException;
    }

    private final SnapshotSource source;
    private final NavSettings settings;
    private final boolean protectHome;
    private final int homeRadius;
    private final boolean allowHomeOverride;
    private long version;
    private NavSnapshot lastSnapshot;
    private String lastFailure;

    LiveNavWorldProvider(
            SnapshotSource source,
            NavSettings settings,
            boolean protectHome,
            int homeRadius,
            boolean allowHomeOverride) {
        this.source = Objects.requireNonNull(source, "source");
        this.settings = Objects.requireNonNull(settings, "settings");
        this.protectHome = protectHome;
        this.homeRadius = homeRadius;
        this.allowHomeOverride = allowHomeOverride;
    }

    /**
     * Captures the latest client world view.
     *
     * @return a fresh {@link ClientNavWorld}, or {@code null} when the client
     *     cannot provide a snapshot; never throws
     */
    @Override
    public NavWorld world() {
        NavSnapshot snapshot;
        try {
            snapshot = source.capture();
        } catch (ClientException exception) {
            lastFailure = exception.code();
            return null;
        } catch (RuntimeException exception) {
            lastFailure = "snapshot_failed";
            return null;
        }
        if (snapshot == null) {
            lastFailure = "snapshot_null";
            return null;
        }
        version++;
        lastSnapshot = snapshot;
        lastFailure = null;
        try {
            HomeGuard guard =
                    HomeGuard.from(snapshot, protectHome, homeRadius, allowHomeOverride);
            return ClientNavWorld.of(snapshot, settings, guard);
        } catch (RuntimeException exception) {
            // A future guard/world-factory regression must not escape the
            // executor tick; fail closed exactly like an unavailable snapshot.
            version--;
            lastSnapshot = null;
            lastFailure = "world_factory_failed";
            return null;
        }
    }

    /** Monotonic number of successful captures; exposed for diagnostics/tests. */
    long version() {
        return version;
    }

    /** Snapshot returned by the most recent successful capture, or null. */
    NavSnapshot lastSnapshot() {
        return lastSnapshot;
    }

    /** Last failure token, or null after a successful capture. */
    String lastFailure() {
        return lastFailure;
    }
}
