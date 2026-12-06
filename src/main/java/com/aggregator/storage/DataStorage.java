package com.aggregator.storage;

import com.aggregator.model.StorageFormat;
import com.aggregator.model.UnifiedRecord;
import com.aggregator.model.WriteMode;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

public interface DataStorage {

    StorageFormat getFormat();

    void save(Path path, List<UnifiedRecord> records, WriteMode mode) throws IOException, StorageException;

    List<UnifiedRecord> readAll(Path path) throws IOException, StorageException;

    default List<UnifiedRecord> readBySource(Path path, String sourceName) throws IOException, StorageException {
        return readAll(path).stream()
                .filter(record -> record.source().equalsIgnoreCase(sourceName))
                .toList();
    }
}
