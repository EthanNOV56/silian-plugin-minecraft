package dev.silian.client;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;
import java.util.UUID;

public final class SecureFiles {
    private static final Set<PosixFilePermission> DIRECTORY_PERMISSIONS = PosixFilePermissions.fromString("rwx------");
    private static final Set<PosixFilePermission> FILE_PERMISSIONS = PosixFilePermissions.fromString("rw-------");

    private SecureFiles() {}

    public static void createPrivateDirectory(Path directory) throws IOException {
        Files.createDirectories(directory);
        Files.setPosixFilePermissions(directory, DIRECTORY_PERMISSIONS);
    }

    public static void requirePrivateFile(Path file) throws IOException {
        Files.setPosixFilePermissions(file, FILE_PERMISSIONS);
    }

    public static String readStringLimited(Path file, int maximumBytes) throws IOException {
        if (Files.size(file) > maximumBytes) {
            throw new IOException("File exceeds the configured size limit");
        }
        return Files.readString(file);
    }

    public static void writeAtomically(Path file, String content) throws IOException {
        createPrivateDirectory(file.getParent());
        Path temporary = file.resolveSibling("." + file.getFileName() + "." + UUID.randomUUID() + ".tmp");
        try {
            Files.createFile(temporary, PosixFilePermissions.asFileAttribute(FILE_PERMISSIONS));
            Files.writeString(temporary, content);
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
            requirePrivateFile(file);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
