package com.aggregator.storage;

import com.aggregator.model.StorageFormat;
import com.aggregator.model.UnifiedRecord;
import com.aggregator.model.WriteMode;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.Lock;

@Component
public final class JsonDataStorage implements DataStorage {

    private static final TypeReference<List<UnifiedRecord>> RECORD_LIST = new TypeReference<>() {
    };

    private final JsonMapper mapper;
    private final StorageLockManager lockManager;

    public JsonDataStorage(JsonMapper mapper, StorageLockManager lockManager) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
        this.lockManager = Objects.requireNonNull(lockManager, "lockManager must not be null");
    }

    @Override
    public StorageFormat getFormat() {
        return StorageFormat.JSON;
    }

    @Override
    public void save(Path path, List<UnifiedRecord> records, WriteMode mode) throws IOException, StorageException {
        Objects.requireNonNull(path, "path must not be null");
        Objects.requireNonNull(records, "records must not be null");
        Objects.requireNonNull(mode, "mode must not be null");

        Lock writeLock = lockManager.writeLock(path);
        writeLock.lock();
        try {
            List<UnifiedRecord> toWrite = new ArrayList<>();
            if (mode == WriteMode.APPEND && StorageFiles.hasContent(path)) {
                toWrite.addAll(readAllUnlocked(path));
            }
            toWrite.addAll(records);

            StorageFiles.writeAtomically(path, tempFile -> {
                try {
                    mapper.writerWithDefaultPrettyPrinter().writeValue(tempFile.toFile(), toWrite);
                } catch (JacksonException e) {
                    throw new StorageException("Failed to write JSON file " + path + ": " + e.getOriginalMessage(), e);
                }
            });
        } finally {
            writeLock.unlock();
        }
    }

    @Override
    public List<UnifiedRecord> readAll(Path path) throws IOException, StorageException {
        Objects.requireNonNull(path, "path must not be null");
        Lock readLock = lockManager.readLock(path);
        readLock.lock();
        try {
            return readAllUnlocked(path);
        } finally {
            readLock.unlock();
        }
    }

    private List<UnifiedRecord> readAllUnlocked(Path path) throws IOException, StorageException {
        StorageFiles.requireReadableFile(path);
        if (!StorageFiles.hasContent(path)) {
            return List.of();
        }
        try {
            List<UnifiedRecord> records = mapper.readValue(path.toFile(), RECORD_LIST);
            return records == null ? List.of() : List.copyOf(records);
        } catch (JacksonException e) {
            throw new StorageException("Failed to read JSON file " + path + ": " + e.getOriginalMessage(), e);
        }
    }
}
