package dev.silian.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class RevengeDeathPersistenceTest {
    @TempDir
    Path gameDirectory;

    @Test
    void deathPathWritesTheKillerEvenWhenControllerAlreadyHoldsIt() {
        UUID killer = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd");
        List<UUID> restored = new ArrayList<>();

        assertTrue(LocalPlayerController.persistDeathKiller(
                gameDirectory, killer, restored::add));
        assertEquals(List.of(killer), restored);

        Path file = gameDirectory.resolve("silian-client").resolve(RevengeStore.FILE_NAME);
        assertTrue(Files.isRegularFile(file), "the death path must actually persist the killer");
        assertEquals(killer, RevengeStore.load(file));
    }

    @Test
    void persistenceStillHappensWhenRestoreThrows() {
        UUID killer = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee");
        assertTrue(LocalPlayerController.persistDeathKiller(
                gameDirectory,
                killer,
                ignored -> {
                    throw new IllegalStateException("controller restore failed");
                }));
        assertEquals(
                killer,
                RevengeStore.load(gameDirectory.resolve("silian-client").resolve(RevengeStore.FILE_NAME)));
    }
}
