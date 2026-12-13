package com.aggregator.storage;

import com.aggregator.model.UnifiedRecord;
import com.aggregator.model.WriteMode;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.Lock;

@Service
public final class DataStorageService {

    private final StorageRegistry storageRegistry;
    private final StorageLockManager lockManager;

    public DataStorageService(StorageRegistry storageRegistry, StorageLockManager lockManager) {
        this.storageRegistry = Objects.requireNonNull(storageRegistry, "storageRegistry must not be null");
        this.lockManager = Objects.requireNonNull(lockManager, "lockManager must not be null");
    }

    public void prepareForSession(StorageTarget target, WriteMode mode) throws IOException, StorageException {
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(mode, "mode must not be null");
        if (mode == WriteMode.OVERWRITE) {
            storageRegistry.get(target.format()).save(target.path(), List.of(), WriteMode.OVERWRITE);
        }
    }

    public void appendRecords(StorageTarget target, List<UnifiedRecord> records) throws IOException, StorageException {
        Objects.requireNonNull(target, "target must not be null");
        Objects.requireNonNull(records, "records must not be null");
        if (records.isEmpty()) {
            return;
        }
        storageRegistry.get(target.format()).save(target.path(), records, WriteMode.APPEND);
    }

    public List<UnifiedRecord> readRecords(StorageTarget target, Optional<String> sourceFilter)
            throws IOException, StorageException {
        Objects.requireNonNull(target, "target must not be null");
        Lock readLock = lockManager.readLock(target.path());
        readLock.lock();
        try {
            if (!Files.exists(target.path())) {
                return List.of();
            }
            DataStorage storage = storageRegistry.get(target.format());
            if (sourceFilter != null && sourceFilter.isPresent()) {
                return storage.readBySource(target.path(), sourceFilter.get());
            }
            return storage.readAll(target.path());
        } finally {
            readLock.unlock();
        }
    }
}
