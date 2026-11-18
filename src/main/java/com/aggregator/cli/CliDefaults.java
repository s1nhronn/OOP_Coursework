package com.aggregator.cli;

import com.aggregator.model.StorageFormat;

import java.nio.file.Path;

final class CliDefaults {

    static final String DATA_DIRECTORY = "data";
    static final String DATA_FILE_NAME = "result";

    private CliDefaults() {
    }

    static Path defaultDataFile(StorageFormat formatOrNull) {
        StorageFormat format = formatOrNull != null ? formatOrNull : StorageFormat.JSON;
        return Path.of(DATA_DIRECTORY, DATA_FILE_NAME + "." + format.extension());
    }
}
