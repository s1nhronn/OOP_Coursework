package com.aggregator.storage;

import com.aggregator.model.StorageFormat;
import com.aggregator.model.UnifiedRecord;
import com.aggregator.model.WriteMode;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class JsonDataStorage implements DataStorage {

    private static final TypeReference<List<UnifiedRecord>> RECORD_LIST = new TypeReference<>() {
    };

    private final ObjectMapper mapper;

    public JsonDataStorage(ObjectMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper must not be null");
    }

    @Override
    public StorageFormat getFormat() {
        return StorageFormat.JSON;
    }

    @Override
    public void save(Path path, List<UnifiedRecord> records, WriteMode mode) {
        List<UnifiedRecord> toWrite = new ArrayList<>();
        if (mode == WriteMode.APPEND && StorageFiles.hasContent(path)) {

            toWrite.addAll(readAll(path));
        }
        toWrite.addAll(records);

        StorageFiles.ensureParentDirectories(path);
        try {
            mapper.writerWithDefaultPrettyPrinter().writeValue(path.toFile(), toWrite);
        } catch (IOException e) {
            throw new StorageException("Cannot write JSON file " + path + ": " + e.getMessage(), e);
        }
    }

    @Override
    public List<UnifiedRecord> readAll(Path path) {
        StorageFiles.requireReadableFile(path);
        if (!StorageFiles.hasContent(path)) {
            return List.of();
        }
        try {
            List<UnifiedRecord> records = mapper.readValue(path.toFile(), RECORD_LIST);
            return records == null ? List.of() : List.copyOf(records);
        } catch (IOException e) {
            throw new StorageException("Cannot read JSON file " + path + ": " + e.getMessage(), e);
        }
    }
}
