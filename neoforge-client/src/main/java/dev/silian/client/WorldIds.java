package dev.silian.client;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/**
 * World folder id and path rules. A request may name a world only through an
 * alias or an allowlisted id from {@code world.json}; the path is always
 * resolved under the Minecraft saves directory and must already exist.
 */
final class WorldIds {
    static final int MAX_LENGTH = 255;

    private WorldIds() {}

    static boolean isValid(String id) {
        if (id == null || id.isEmpty() || id.length() > MAX_LENGTH) {
            return false;
        }
        if (id.equals(".") || id.equals("..")) {
            return false;
        }
        if (id.indexOf('/') >= 0 || id.indexOf('\\') >= 0) {
            return false;
        }
        if (id.codePoints().anyMatch(codePoint -> codePoint == 0 || Character.isISOControl(codePoint))) {
            return false;
        }
        try {
            Path path = Path.of(id);
            return !path.isAbsolute() && path.getNameCount() == 1;
        } catch (InvalidPathException exception) {
            return false;
        }
    }

    static void requireValid(String id) throws ClientException {
        if (!isValid(id)) {
            throw new ClientException(400, "invalid_world_id", "The configured world id is invalid");
        }
    }

    /**
     * Resolves an existing world under the Minecraft saves directory. This is
     * called on the client thread before {@code validateAndCreateAccess}, so a
     * missing world is never created as a side effect.
     */
    static Path resolveExisting(Path baseDir, String id) throws ClientException {
        requireValid(id);
        Path base = baseDir.toAbsolutePath().normalize();
        Path world = base.resolve(id).normalize();
        if (world.getParent() == null || !world.getParent().equals(base)) {
            throw new ClientException(400, "invalid_world_id", "The configured world id is invalid");
        }
        if (Files.isSymbolicLink(world)) {
            throw new ClientException(403, "world_symlink_forbidden", "Symbolic-link worlds are not allowed");
        }
        if (!Files.isDirectory(world)) {
            throw new ClientException(404, "world_not_found", "The configured singleplayer world does not exist");
        }
        Path levelData = world.resolve("level.dat");
        if (Files.isSymbolicLink(levelData)) {
            throw new ClientException(403, "world_symlink_forbidden", "Symbolic-link world data is not allowed");
        }
        if (!Files.isRegularFile(levelData)) {
            throw new ClientException(404, "world_not_found", "The configured singleplayer world has no level.dat");
        }
        return world;
    }
}
