package com.aggregator.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

final class StorageFiles {

    private StorageFiles() {
    }

    static void ensureParentDirectories(Path path) {
        Path parent = path.toAbsolutePath().getParent();
        if (parent == null) {
            return;
        }
        try {
            Files.createDirectories(parent);
        } catch (IOException e) {
            throw new StorageException("Cannot create directory " + parent + ": " + e.getMessage(), e);
        }
    }

    static boolean hasContent(Path path) {
        try {
            return Files.isRegularFile(path) && Files.size(path) > 0;
        } catch (IOException e) {
            throw new StorageException("Cannot access file " + path + ": " + e.getMessage(), e);
        }
    }

    static void requireReadableFile(Path path) {
        if (!Files.exists(path)) {
            throw new StorageException("File not found: " + path);
        }
        if (!Files.isRegularFile(path)) {
            throw new StorageException("Not a regular file: " + path);
        }
    }
}
