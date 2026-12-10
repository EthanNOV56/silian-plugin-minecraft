package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.silian.client.nav.NavBlockKind;
import dev.silian.client.nav.NavSettings;
import dev.silian.client.nav.NavWorld;
import org.junit.jupiter.api.Test;

/** M4b1b2 live world provider: fresh snapshot, explicit guard, fail closed. */
final class LiveNavWorldProviderTest {

    private final NavPlayerState player = NavTestWorld.player(0, 64, 0);

    @Test
    void everyCallCapturesAndReturnsTheLatestSnapshot() {
        NavSnapshot first = snapshot(false);
        NavSnapshot second = snapshot(true);
        CapturingSource source = new CapturingSource(first, second);
        LiveNavWorldProvider provider = provider(source, NavSettings.defaults());

        NavWorld firstWorld = provider.world();
        NavWorld secondWorld = provider.world();

        assertNotNull(firstWorld);
        assertNotNull(secondWorld);
        assertEquals(2, provider.version());
        assertSame(second, provider.lastSnapshot());
        assertEquals(NavBlockKind.SOLID, secondWorld.kindAt(2, 64, 0));
        assertEquals(NavBlockKind.PASSABLE, firstWorld.kindAt(2, 64, 0));
        assertEquals(2, source.calls);
        assertNull(provider.lastFailure());
    }

    @Test
    void clientExceptionAndNullSnapshotReturnNullAndKeepTheVersion() {
        LiveNavWorldProvider failing = provider(() -> {
            throw new ClientException(409, "screen_open", "screen");
        }, NavSettings.defaults());
        assertNull(failing.world());
        assertEquals(0, failing.version());
        assertEquals("screen_open", failing.lastFailure());

        LiveNavWorldProvider nullSource = provider(() -> null, NavSettings.defaults());
        assertNull(nullSource.world());
        assertEquals(0, nullSource.version());
        assertEquals("snapshot_null", nullSource.lastFailure());
    }

    @Test
    void homeRadiusProtectionIsAppliedThroughTheExplicitGuard() {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(6);
        NavSnapshot withBed = new NavSnapshot(
                builder.build(),
                player,
                NavHomeAnchor.bed(1, 64, 0),
                NavEntityBoxes.empty(),
                false);
        LiveNavWorldProvider provider = new LiveNavWorldProvider(
                () -> withBed, NavSettings.defaults(), true, 16, false);

        NavWorld world = provider.world();

        assertNotNull(world);
        assertTrue(world.isProtected(2, 64, 0));
        assertFalse(world.isProtected(100, 64, 0));
    }

    @Test
    void worldFactoryFailureIsContained() {
        NavSnapshot snapshot = snapshot(false);
        LiveNavWorldProvider provider = new LiveNavWorldProvider(
                () -> snapshot, NavSettings.defaults(), true, 0, false);

        assertNull(provider.world());
        assertEquals(0, provider.version());
        assertEquals("world_factory_failed", provider.lastFailure());
    }

    @Test
    void runtimeExceptionIsContained() {
        LiveNavWorldProvider provider = provider(() -> {
            throw new IllegalStateException("boom");
        }, NavSettings.defaults());

        assertNull(provider.world());
        assertEquals(0, provider.version());
        assertEquals("snapshot_failed", provider.lastFailure());
    }

    private LiveNavWorldProvider provider(
            LiveNavWorldProvider.SnapshotSource source, NavSettings settings) {
        return new LiveNavWorldProvider(source, settings, true, 16, false);
    }

    private NavSnapshot snapshot(boolean wall) {
        NavWorldSnapshot.Builder builder = NavTestWorld.flatBuilder(6);
        if (wall) {
            builder.set(2, 64, 0, dev.silian.client.NavBlockKind.SOLID, "minecraft:stone");
        }
        return new NavSnapshot(builder.build(), player);
    }

    private static final class CapturingSource implements LiveNavWorldProvider.SnapshotSource {
        private final NavSnapshot[] snapshots;
        private int calls;

        private CapturingSource(NavSnapshot... snapshots) {
            this.snapshots = snapshots;
        }

        @Override
        public NavSnapshot capture() {
            return snapshots[Math.min(calls++, snapshots.length - 1)];
        }
    }
}
