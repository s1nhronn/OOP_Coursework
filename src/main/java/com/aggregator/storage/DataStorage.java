package com.aggregator.storage;

import com.aggregator.model.StorageFormat;
import com.aggregator.model.UnifiedRecord;
import com.aggregator.model.WriteMode;

import java.nio.file.Path;
import java.util.List;

public interface DataStorage {

    StorageFormat getFormat();

    void save(Path path, List<UnifiedRecord> records, WriteMode mode);

    List<UnifiedRecord> readAll(Path path);

    default List<UnifiedRecord> readBySource(Path path, String sourceName) {
        return readAll(path).stream()
                .filter(record -> record.source().equalsIgnoreCase(sourceName))
                .toList();
    }
}
