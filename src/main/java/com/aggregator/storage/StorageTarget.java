package com.aggregator.storage;

import com.aggregator.model.StorageFormat;

import java.nio.file.Path;
import java.util.Objects;

public record StorageTarget(Path path, StorageFormat format) {

    public StorageTarget {
        Objects.requireNonNull(path, "path must not be null");
        Objects.requireNonNull(format, "format must not be null");
    }
}
