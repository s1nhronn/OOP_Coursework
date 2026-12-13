package com.aggregator.storage;

import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

@Component
public final class StorageLockManager {

    private final ConcurrentHashMap<Path, ReentrantReadWriteLock> locks = new ConcurrentHashMap<>();

    public Lock readLock(Path path) {
        return lockFor(path).readLock();
    }

    public Lock writeLock(Path path) {
        return lockFor(path).writeLock();
    }

    private ReentrantReadWriteLock lockFor(Path path) {
        Path normalized = Objects.requireNonNull(path, "path must not be null").toAbsolutePath().normalize();
        return locks.computeIfAbsent(normalized, ignored -> new ReentrantReadWriteLock());
    }
}
