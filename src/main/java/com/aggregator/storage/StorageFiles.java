package com.aggregator.storage;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

final class StorageFiles {

    private StorageFiles() {
    }

    @FunctionalInterface
    interface PathWriter {
        void write(Path tempFile) throws IOException, StorageException;
    }

    static void ensureParentDirectories(Path path) throws IOException {
        Path parent = path.toAbsolutePath().normalize().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
    }

    static boolean hasContent(Path path) throws IOException {
        return Files.isRegularFile(path) && Files.size(path) > 0;
    }

    static void requireReadableFile(Path path) throws IOException {
        if (!Files.exists(path)) {
            throw new NoSuchFileException(path.toString(), null, "File not found");
        }
        if (!Files.isRegularFile(path)) {
            throw new IOException("Not a regular file: " + path);
        }
    }

    static void writeAtomically(Path target, PathWriter writer) throws IOException, StorageException {
        Path normalized = target.toAbsolutePath().normalize();
        ensureParentDirectories(normalized);
        Path parent = normalized.getParent();
        if (parent == null) {
            throw new IOException("Target path has no parent directory: " + target);
        }

        Path tempFile = Files.createTempFile(parent, normalized.getFileName().toString() + ".", ".tmp");
        boolean moved = false;
        Throwable primaryFailure = null;
        try {
            writer.write(tempFile);
            try {
                Files.move(tempFile, normalized, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tempFile, normalized, StandardCopyOption.REPLACE_EXISTING);
            }
            moved = true;
        } catch (Throwable t) {
            primaryFailure = t;
            throw t;
        } finally {
            if (!moved) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException cleanupException) {
                    if (primaryFailure != null) {
                        primaryFailure.addSuppressed(cleanupException);
                    }
                }
            }
        }
    }
}
